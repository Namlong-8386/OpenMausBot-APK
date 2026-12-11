#!/usr/bin/env node
/**
 * OpenMausBot Android Shell MCP Server (stdio JSON-RPC 2.0)
 * Bridges every AI agent in OpenMausBot to the Android ShellService HTTP loopback
 * (127.0.0.1:18799, inspired by AntiGem's Termux/PTY architecture) with an optional
 * direct child_process fallback when OMB_ANDROID_DIRECT_SHELL=1.
 */
import { spawn } from "node:child_process";
import { readFile, writeFile, mkdir } from "node:fs/promises";
import { dirname } from "node:path";
import { createInterface } from "node:readline";

const SHELL_URL = (process.env.OMB_ANDROID_SHELL_URL || "").replace(/\/+$/, "");
const SHELL_TOKEN = process.env.OMB_ANDROID_SHELL_TOKEN || "";
const DIRECT_SHELL = process.env.OMB_ANDROID_DIRECT_SHELL === "1";
const MAX_OUTPUT = 64 * 1024;

function clip(s: string): string {
  if (s.length <= MAX_OUTPUT) return s;
  return `${s.slice(0, MAX_OUTPUT)}\n...[truncated ${s.length - MAX_OUTPUT} bytes]`;
}

async function callBridge(method: string, path: string, body?: unknown): Promise<unknown> {
  if (!SHELL_URL) throw new Error("OMB_ANDROID_SHELL_URL is not configured");
  const headers: Record<string, string> = { "Content-Type": "application/json" };
  if (SHELL_TOKEN) {
    headers["Authorization"] = `Bearer ${SHELL_TOKEN}`;
    headers["X-OMB-Token"] = SHELL_TOKEN;
  }
  const res = await fetch(`${SHELL_URL}${path}`, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  if (!res.ok) throw new Error(`ShellService HTTP ${res.status}: ${clip(text)}`);
  try {
    return JSON.parse(text);
  } catch {
    return { raw: text };
  }
}

async function directExec(command: string, cwd?: string, timeoutMs = 30000): Promise<unknown> {
  const shellBin = process.env.SHELL || "/bin/sh";
  return await new Promise((resolve) => {
    const child = spawn(shellBin, ["-c", command], {
      cwd: cwd || process.env.HOME || process.cwd(),
      env: process.env,
    });
    let stdout = "";
    let stderr = "";
    let killed = false;
    const timer = setTimeout(() => {
      killed = true;
      child.kill("SIGKILL");
    }, Math.min(Math.max(timeoutMs, 1000), 120000));
    child.stdout?.on("data", (d) => { stdout = clip(stdout + d.toString("utf8")); });
    child.stderr?.on("data", (d) => { stderr = clip(stderr + d.toString("utf8")); });
    child.on("close", (code) => {
      clearTimeout(timer);
      resolve({ ok: !killed && code === 0, exitCode: code ?? -1, timedOut: killed, stdout, stderr });
    });
    child.on("error", (err) => {
      clearTimeout(timer);
      resolve({ ok: false, exitCode: -1, stdout, stderr: String(err) });
    });
  });
}

const TOOLS = [
  {
    name: "shell_exec",
    description: "Execute a shell command in the Android Termux/bash environment and return stdout, stderr, and exitCode.",
    inputSchema: {
      type: "object",
      properties: {
        command: { type: "string", description: "Shell command to execute" },
        cwd: { type: "string", description: "Working directory (optional)" },
        timeoutMs: { type: "number", description: "Timeout in milliseconds (default 30000, max 120000)" },
      },
      required: ["command"],
    },
  },
  {
    name: "terminal_create",
    description: "Create a persistent interactive PTY terminal session on Android.",
    inputSchema: {
      type: "object",
      properties: {
        cwd: { type: "string", description: "Initial working directory" },
        cols: { type: "number", description: "Terminal columns (default 80)" },
        rows: { type: "number", description: "Terminal rows (default 24)" },
      },
    },
  },
  {
    name: "terminal_write",
    description: "Send input text or keystrokes (e.g. commands ending with \\n) to a PTY terminal session.",
    inputSchema: {
      type: "object",
      properties: {
        sessionId: { type: "string", description: "PTY session ID" },
        input: { type: "string", description: "Input text to send" },
      },
      required: ["sessionId", "input"],
    },
  },
  {
    name: "terminal_read",
    description: "Read recent output from a PTY terminal session.",
    inputSchema: {
      type: "object",
      properties: {
        sessionId: { type: "string", description: "PTY session ID" },
        tail: { type: "number", description: "Max bytes/lines to return" },
      },
      required: ["sessionId"],
    },
  },
  {
    name: "terminal_kill",
    description: "Terminate a PTY terminal session.",
    inputSchema: {
      type: "object",
      properties: { sessionId: { type: "string", description: "PTY session ID" } },
      required: ["sessionId"],
    },
  },
  {
    name: "file_read",
    description: "Read a UTF-8 text file from the Android workspace.",
    inputSchema: {
      type: "object",
      properties: { path: { type: "string", description: "File path" } },
      required: ["path"],
    },
  },
  {
    name: "file_write",
    description: "Write UTF-8 text content to a file in the Android workspace.",
    inputSchema: {
      type: "object",
      properties: {
        path: { type: "string", description: "File path" },
        content: { type: "string", description: "File content" },
      },
      required: ["path", "content"],
    },
  },
];

async function handleToolCall(name: string, args: Record<string, unknown>): Promise<unknown> {
  if (SHELL_URL) {
    switch (name) {
      case "shell_exec":
        return await callBridge("POST", "/v1/shell/exec", {
          command: String(args.command ?? ""),
          cwd: args.cwd ? String(args.cwd) : undefined,
          timeoutMs: typeof args.timeoutMs === "number" ? args.timeoutMs : 30000,
        });
      case "terminal_create":
        return await callBridge("POST", "/v1/shell/sessions", {
          cwd: args.cwd ? String(args.cwd) : undefined,
          cols: typeof args.cols === "number" ? args.cols : 80,
          rows: typeof args.rows === "number" ? args.rows : 24,
        });
      case "terminal_write":
        return await callBridge("POST", `/v1/shell/sessions/${encodeURIComponent(String(args.sessionId))}/input`, {
          input: String(args.input ?? ""),
        });
      case "terminal_read":
        return await callBridge("GET", `/v1/shell/sessions/${encodeURIComponent(String(args.sessionId))}/output?tail=${Number(args.tail ?? 8192)}`);
      case "terminal_kill":
        return await callBridge("DELETE", `/v1/shell/sessions/${encodeURIComponent(String(args.sessionId))}`);
      case "file_read":
        return await callBridge("GET", `/v1/shell/files/read?path=${encodeURIComponent(String(args.path ?? ""))}`);
      case "file_write":
        return await callBridge("POST", "/v1/shell/files/write", {
          path: String(args.path ?? ""),
          content: String(args.content ?? ""),
        });
      default:
        throw new Error(`Unknown tool: ${name}`);
    }
  }
  if (DIRECT_SHELL) {
    if (name === "shell_exec") {
      return await directExec(String(args.command ?? ""), args.cwd ? String(args.cwd) : undefined, Number(args.timeoutMs ?? 30000));
    }
    if (name === "file_read") {
      return { content: clip(await readFile(String(args.path), "utf8")) };
    }
    if (name === "file_write") {
      const p = String(args.path);
      await mkdir(dirname(p), { recursive: true });
      await writeFile(p, String(args.content ?? ""), "utf8");
      return { ok: true, path: p };
    }
    throw new Error(`Tool ${name} requires OMB_ANDROID_SHELL_URL`);
  }
  throw new Error("Android Shell bridge is not configured (set OMB_ANDROID_SHELL_URL or OMB_ANDROID_DIRECT_SHELL=1)");
}

function send(msg: Record<string, unknown>): void {
  process.stdout.write(`${JSON.stringify(msg)}\n`);
}

const rl = createInterface({ input: process.stdin, crlfDelay: Infinity });
rl.on("line", async (line) => {
  const trimmed = line.trim();
  if (!trimmed) return;
  let req: { id?: unknown; method?: string; params?: Record<string, unknown> };
  try {
    req = JSON.parse(trimmed);
  } catch {
    return;
  }
  const { id, method, params } = req;
  if (id === undefined || id === null) return;
  try {
    if (method === "initialize") {
      send({
        jsonrpc: "2.0",
        id,
        result: {
          protocolVersion: "2024-11-05",
          capabilities: { tools: {} },
          serverInfo: { name: "openmausbot-android-shell", version: "1.0.0" },
        },
      });
    } else if (method === "tools/list") {
      send({ jsonrpc: "2.0", id, result: { tools: TOOLS } });
    } else if (method === "tools/call") {
      const toolName = String(params?.name ?? "");
      const toolArgs = (params?.arguments ?? {}) as Record<string, unknown>;
      const data = await handleToolCall(toolName, toolArgs);
      send({
        jsonrpc: "2.0",
        id,
        result: { content: [{ type: "text", text: clip(typeof data === "string" ? data : JSON.stringify(data, null, 2)) }] },
      });
    } else if (method === "ping") {
      send({ jsonrpc: "2.0", id, result: {} });
    } else {
      send({ jsonrpc: "2.0", id, error: { code: -32601, message: `Method not found: ${method}` } });
    }
  } catch (err) {
    send({
      jsonrpc: "2.0",
      id,
      result: { isError: true, content: [{ type: "text", text: err instanceof Error ? err.message : String(err) }] },
    });
  }
});
