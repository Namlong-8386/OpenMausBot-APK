# Kế hoạch Chuyển đổi OpenMausBot sang Android APK & Thiết kế AI Shell Bridge

> **Phụ trách:** Agent 2  
> **Nguồn phân tích:** `/workspace/OpenMausBot` (`openmausbot` v0.1.193)  
> **Mục tiêu:** Đóng gói giao diện + máy chủ OpenMausBot chạy trên Android (WebView + Termux/Node local server + chế độ server ngoài) và xây dựng cầu nối MCP/HTTP để **mọi AI agent** trong OpenMausBot gọi trực tiếp shell/PTY trên máy Android.

---

## 1. Phân tích hiện trạng `/workspace/OpenMausBot`

| Thành phần | Công nghệ / Chi tiết thực tế | Khả năng chạy trên Android |
|---|---|---|
| **Frontend (`src/`)** | React 19 + Vite 7 + Tailwind v4, build ra `dist/` gồm 2 entry `index.html` & `rail.html`. | **Rất tốt.** `index.html` đã có sẵn `viewport-fit=cover`, `mobile-web-app-capable`, `manifest.webmanifest`. Đã hỗ trợ chạy trình duyệt thuần khi không có `window.ogb` (Electron preload). |
| **Backend (`server/`)** | Node.js ESM (`"engines": { "node": ">=24" }`), HTTP + SSE + WebSocket, mặc định port `8799`. | **Rất tốt.** `pnpm build:server` (`scripts/bundle-server.mjs`) dùng esbuild đóng gói toàn bộ `server/` thành `dist-server/` **không cần `node_modules`** cho core runtime. |
| **Database** | `node:sqlite` (`DatabaseSync`) tích hợp sẵn trong Node >= 22.5 / Node 24 (`message-db.ts`, `runtime/store.ts`, `burst/store.ts`, `cloud-sync-store.ts`). | **Chạy native** trên Node 24+ ARM64 trong Termux/proot, không cần biên dịch native addon. |
| **Native Addons tùy chọn** | `@duckdb/node-api`, `@resvg/resvg-js`, `@1password/sdk`. | Được nạp lazy qua `nativeRequire()` chỉ khi gọi đúng tính năng đó → **không chặn khởi động server** nếu thiếu trên Android ARM64. |
| **Electron (`electron/`)** | `electron/preload.cjs` gắn `window.ogb` (quản lý cửa sổ desktop, `cua-driver`, local VM). | **Bỏ qua trên APK.** Các tính năng `cua-driver`/Docker VM tự động tắt khi không có desktop/VM; thay bằng **Android Shell MCP**. |
| **Hệ thống Tool của AI** | Mọi AI driver (`server/drivers/openai-chat.ts` cho Grok/OpenAI-compat/Mistral/Groq/Ollama/Minimax... và `server/drivers/turn-mcp.ts` cho Claude/Codex/Gemini/Kimi/OpenCode/Pi...) đều nhận tool thông qua **MCP servers** gắn trong `turn.integrations`. | **Điểm móc lý tưởng:** Chỉ cần thêm 1 MCP server nội bộ (`android_shell`) vào `turn.integrations` là **100% AI agent** trong OpenMausBot tự có tool chạy shell Android. |

---

## 2. Bản build Web (`vite build`) & Tích hợp Android WebView

### 2.1. Cách build và phục vụ Frontend
- Lệnh build:
  ```bash
  cd /workspace/OpenMausBot
  pnpm build          # -> dist/ (index.html, assets/*, manifest.webmanifest...)
  pnpm build:server   # -> dist-server/ (index.js, desktop-entry.mjs, workers, proxies, models-dev.snapshot.json)
  ```
- `server/static-files.ts` đã phục vụ trực tiếp thư mục `dist/` thông qua biến môi trường `OMB_STATIC_DIR` (kèm SPA fallback và cache in-memory 4 MB).
- **Lợi ích khi tải qua `http://127.0.0.1:8799` trong WebView:**
  - Cùng origin (`same-origin`) → toàn bộ `serverFetch("/api/...")`, SSE (`text/event-stream`), WebSocket (`src/lib/websocket-events.ts`), cookie phiên làm việc chạy **nguyên bản không dính CORS**.
  - `server/index.ts` (dòng 11923, 12319) tự động nhận diện kết nối loopback (`auth.kind === "loopback"`) là chủ sở hữu → **vào thẳng giao diện chat, không bị chặn màn hình pairing/login** khi chạy local server.

### 2.2. Hai chế độ hoạt động trên APK
1. **Chế độ Local (mặc định — khuyến nghị):**
   - `ShellService` (Android Foreground Service của Agent 3) khởi động Node 24 chạy `dist-server/desktop-entry.mjs` tại `127.0.0.1:8799` với `OMB_STATIC_DIR` trỏ tới bản `dist/` giải nén từ assets APK.
   - WebView mở `http://127.0.0.1:8799/`.
2. **Chế độ Remote Server (kết nối server OpenMausBot ngoài trên PC/VPS):**
   - Người dùng nhập URL server (VD: `http://192.168.1.10:8799` hoặc `https://omb.example.com`) trong màn hình Settings của APK.
   - WebView mở thẳng URL đó; quy trình ghép nối `/pair` (`src/main.tsx` dòng 49–56) của OpenMausBot hoạt động sẵn.
   - Tab Terminal cục bộ trên APK vẫn hoạt động độc lập, và WebView vẫn inject `window.AndroidShell` (nếu cần gửi lệnh nhanh từ UI).

### 2.3. Yêu cầu cấu hình WebView (cho Agent 3) & tinh chỉnh nhẹ Frontend
- **WebView settings bắt buộc:**
  - `javaScriptEnabled = true`, `domStorageEnabled = true`, `databaseEnabled = true`
  - `allowFileAccess = true`, `mixedContentMode = MIXED_CONTENT_COMPATIBILITY_MODE` (khi nối LAN HTTP)
  - `setSupportMultipleWindows(false)` (mở link ngoài qua Custom Tabs / Intent)
  - Gắn `addJavascriptInterface(AndroidShellJsBridge(...), "AndroidShell")`
- **Lưu ý bảo mật header ở `server/static-files.ts`:**
  - `PAGE_HEADERS` đặt `frame-ancestors 'none'` và `x-frame-options: DENY` — điều này **không ảnh hưởng** WebView tải top-level URL (`loadUrl`), chỉ chặn nhúng iframe.
- **Responsive / Mobile UX:**
  - Thêm CSS safe-area padding (`env(safe-area-inset-top)`, `env(safe-area-inset-bottom)`) và ẩn các nút thuần desktop không khả dụng trên Android (như mở Local VM / Electron rail) khi phát hiện `window.AndroidShell` tồn tại.

---

## 3. Chạy `server/` trong môi trường Termux / Node trên Android

### 3.1. Cấu trúc thư mục runtime trên thiết bị Android
```text
/data/data/<package_name>/files/
├── usr/                      # Termux bootstrap (bash, coreutils, node >= 24, python, git, curl...)
├── home/                     # $HOME (thư mục làm việc mặc định của Terminal & AI Shell)
├── openmausbot/
│   ├── dist/                 # Static frontend từ `pnpm build`
│   ├── dist-server/          # Bundled backend từ `pnpm build:server`
│   ├── data/                 # OMB_USER_DATA (SQLite DB, cấu hình bot, phiên chat, secrets)
│   └── compile-cache/        # OMB_SERVER_COMPILE_CACHE (tăng tốc khởi động Node lần sau)
└── tmp/                      # TMPDIR
```

### 3.2. Biến môi trường khởi chạy Node server
```bash
export HOME="$FILES_DIR/home"
export PREFIX="$FILES_DIR/usr"
export PATH="$PREFIX/bin:/system/bin"
export TMPDIR="$FILES_DIR/tmp"

export OMB_PORT=8799
export OMB_STATIC_DIR="$FILES_DIR/openmausbot/dist"
export OMB_USER_DATA="$FILES_DIR/openmausbot/data"
export OMB_RESOURCES_PATH="$FILES_DIR/openmausbot/dist-server"
export OMB_SERVER_COMPILE_CACHE="$FILES_DIR/openmausbot/compile-cache"
export OMB_LOCAL_VM=0

# Cầu nối AI Shell tới ShellService của Android
export OMB_ANDROID_SHELL_URL="http://127.0.0.1:18799"
export OMB_ANDROID_SHELL_TOKEN="<random-32-byte-hex-per-boot>"

exec "$PREFIX/bin/node" "$FILES_DIR/openmausbot/dist-server/desktop-entry.mjs"
```

### 3.3. Điểm cần lưu ý khi chạy trên Android ARM64
1. **Phiên bản Node:** Bắt buộc **Node >= 24** (hoặc tối thiểu 22.13+ có `node:sqlite` bật sẵn không cần flag) — nên dùng gói `nodejs` từ Termux repository (hiện tại đã là Node 24 ARM64) hoặc bản build sẵn trong bootstrap.
2. **Spawn child process (`ELECTRON_RUN_AS_NODE`):** Trong `server/drivers/turn-mcp.ts` và `server/mcp-gate-config.ts`, OpenMausBot truyền `ELECTRON_RUN_AS_NODE: "1"` khi spawn `process.execPath`. Khi `process.execPath` là binary `node` thuần của Termux, biến môi trường này hoàn toàn vô hại và được bỏ qua.
3. **Không có Docker/Podman/CUA desktop:** Đặt `OMB_LOCAL_VM=0` và không khởi chạy `cua-driver`; server sẽ không lỗi và chuyển sang gắn MCP `android_shell` làm môi trường thực thi chính cho AI.
4. **Tối ưu RAM & pin:** Giới hạn heap Node bằng `NODE_OPTIONS="--max-old-space-size=512"` để tránh Android LMK (Low Memory Killer) giết service chạy nền.

---

## 4. Thiết kế Cầu nối AI Shell Bridge (OpenMausBot ↔ Android Terminal/PTY)

### 4.1. Luồng kiến trúc tổng thể
```text
┌─────────────────────────────────────────────────────────────────────────┐
│                       OpenMausBot APK (Android)                         │
│                                                                         │
│  ┌──────────────────────┐        ┌───────────────────────────────────┐  │
│  │  Tab 1: WebView UI   │        │  Tab 2: Terminal (Termux PTY)     │  │
│  │  http://127.0.0.1:8799│       │  termux-terminal-emulator view    │  │
│  └──────────┬───────────┘        └────────────────▲──────────────────┘  │
│             │ HTTP/WS/SSE                         │ chia sẻ PTY session │
│  ┌──────────▼─────────────────────────────────────┴──────────────────┐  │
│  │        OpenMausBot Node Server (dist-server, port 8799)           │  │
│  │  • Chat Completions drivers (Grok/OpenAI/Ollama/...)              │  │
│  │  • ACP/CLI drivers (Claude/Codex/Gemini/Pi/...)                   │  │
│  │  • Approval Gate (xin phép / auto-allow theo cấu hình bot)        │  │
│  │                         │                                         │  │
│  │                         ▼ stdio MCP (auto-mounted per turn)       │  │
│  │           `android-shell-mcp.js` (server/android-shell-mcp.ts)    │  │
│  └─────────────────────────┬─────────────────────────────────────────┘  │
│                            │ HTTP loopback + Bearer Token               │
│                            │ http://127.0.0.1:18799/v1/shell/*          │
│  ┌─────────────────────────▼─────────────────────────────────────────┐  │
│  │     Android ShellService (Kotlin Foreground Service - Agent 3)    │  │
│  │  • Quản lý Termux bootstrap + PTY sessions (kiểu AntiGem)         │  │
│  │  • Thực thi lệnh stateless (`exec`) & stateful PTY (`session`)    │  │
│  │  • Mirror log/output lệnh AI sang Tab Terminal để user theo dõi   │  │
│  └───────────────────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────────────────┘
```

### 4.2. Hợp đồng HTTP API giữa `android-shell-mcp.js` và Android `ShellService`
- **Base URL:** `http://127.0.0.1:18799` (chỉ bind `127.0.0.1`, sinh token ngẫu nhiên `OMB_ANDROID_SHELL_TOKEN` mỗi lần khởi động app).
- **Header bắt buộc:** `Authorization: Bearer <OMB_ANDROID_SHELL_TOKEN>`, `Content-Type: application/json`.

| Endpoint | Method | Body / Query | Kết quả JSON | Mục đích |
|---|---|---|---|---|
| `/v1/shell/health` | `GET` | — | `{ ok, shell, home, nodeVersion, sessions }` | Kiểm tra sẵn sàng |
| `/v1/shell/exec` | `POST` | `{ command, cwd?, timeoutMs?, env?, sessionMirror? }` | `{ exitCode, stdout, stderr, durationMs, truncated }` | Chạy lệnh 1 lần (timeout mặc định 30s, tối đa 300s, giới hạn output 64 KB) |
| `/v1/shell/sessions` | `GET` | — | `{ sessions: [{ id, title, cwd, alive, createdAt }] }` | Liệt kê các tab/PTY đang mở |
| `/v1/shell/sessions` | `POST` | `{ title?, cwd?, command? }` | `{ id, title, cwd }` | Mở phiên PTY mới (hiện ngay trên Tab Terminal) |
| `/v1/shell/sessions/:id/write` | `POST` | `{ input, enter? }` | `{ ok: true }` | Gửi lệnh/phím vào PTY đang chạy (hỗ trợ tiến trình tương tác) |
| `/v1/shell/sessions/:id/read` | `GET` | `?tailLines=100` | `{ id, alive, output }` | Đọc buffer màn hình hiện tại của PTY |
| `/v1/shell/files/read` | `POST` | `{ path, encoding? }` | `{ path, content, size }` | Đọc file nhanh (tối đa 5 MB) |
| `/v1/shell/files/write` | `POST` | `{ path, content, overwrite? }` | `{ path, bytes }` | Ghi file nhanh trong sandbox/Termux |
| `/v1/shell/files/list` | `POST` | `{ path? }` | `{ path, entries: [{ name, type, size }] }` | Liệt kê thư mục |

### 4.3. Danh sách Tool MCP cung cấp cho mọi AI trong OpenMausBot
Server MCP `android_shell` expose đúng 7 tool với JSON Schema chặt chẽ:
1. `shell_exec(command: string, cwd?: string, timeout_ms?: number)` — Chạy lệnh bash trong môi trường Termux/Android.
2. `shell_list_sessions()` — Xem các phiên terminal PTY đang mở.
3. `shell_session_write(session_id: string, input: string, enter?: boolean)` — Nhập lệnh hoặc phím điều khiển (`\x03` = Ctrl+C) vào PTY.
4. `shell_session_read(session_id: string, tail_lines?: number)` — Đọc output gần nhất của PTY.
5. `shell_read_file(path: string)` — Đọc nội dung file trên máy Android.
6. `shell_write_file(path: string, content: string, overwrite?: boolean)` — Tạo/sửa file.
7. `shell_list_dir(path?: string)` — Liệt kê thư mục (mặc định `$HOME`).

> **Fallback trực tiếp:** Nếu `OMB_ANDROID_SHELL_URL` chưa sẵn sàng nhưng đang chạy trên Android/Termux (`OMB_ANDROID_DIRECT_SHELL=1`), `android-shell-mcp.js` có thể fallback chạy trực tiếp `child_process.spawn(process.env.SHELL || "/bin/sh", ["-c", command])` để AI vẫn có shell ngay cả khi HTTP bridge đang khởi động lại.

### 4.4. Bảo mật & Cơ chế xin phép (Approval)
- Mọi lời gọi tool của `android_shell` tự động đi qua `createChatToolApproval` trong `server/drivers/openai-chat.ts` và `shellOff(turn)` (`server/drivers/shell-off.ts`):
  - **Guest / link-limited turn:** tự động **không mount** `android_shell` (`shellOff(turn) === true`).
  - **Owner turn:** tuân thủ đúng chế độ duyệt lệnh của bot (hỏi xác nhận từng lệnh hoặc cho phép cả phiên).
- **Chống rò rỉ secret:** Token `OMB_ANDROID_SHELL_TOKEN` chỉ truyền qua env của process con, không ghi ra log và bị strip khỏi môi trường của lệnh con chạy trong `shell_exec`.

---

## 5. Danh sách Patch cần thực hiện trên `/workspace/OpenMausBot`

Tất cả patch được thiết kế **nhỏ gọn, không phá vỡ bản Desktop/Web hiện tại** (chỉ kích hoạt khi có biến môi trường `OMB_ANDROID_SHELL_URL` hoặc `OMB_ANDROID_DIRECT_SHELL=1`):

### Patch 1 — Tạo MCP Server mới: `server/android-shell-mcp.ts`
- **Vai trò:** Stdio MCP server (dùng JSON-RPC 2.0 trên `stdin`/`stdout`, tái sử dụng pattern của `server/host-file-tools.ts` và `server/mcp-bridge.ts`).
- **Hành vi:**
  - Nhận `OMB_ANDROID_SHELL_URL` & `OMB_ANDROID_SHELL_TOKEN` từ `process.env`.
  - Trả về danh sách 7 tool trên trong `tools/list`.
  - Trong `tools/call`, chuyển tiếp HTTP `fetch` tới `ShellService` (hoặc fallback `spawn` nếu bật `OMB_ANDROID_DIRECT_SHELL=1`), cắt output nếu vượt 64 KB và trả về chuẩn MCP `{ content: [{ type: "text", text }] }`.

### Patch 2 — Đăng ký entry point bundle: `scripts/bundle-server.mjs` & `server/proxy-paths.ts`
- **`scripts/bundle-server.mjs`:** Thêm `"android-shell-mcp.ts"` vào mảng `ENTRY_POINTS` (sau dòng 48) để esbuild xuất ra `dist-server/android-shell-mcp.js`.
- **`server/proxy-paths.ts`:** Thêm key `androidShell` trỏ tới `"android-shell-mcp.js"` trong `SPAWNED_PROXIES`.

### Patch 3 — Tự động gắn `android_shell` vào mọi turn: `server/contracts.ts`, `server/index.ts`, `server/drivers/turn-mcp.ts`, `server/drivers/chat-mcp-tools.ts`
- **`server/contracts.ts`:** Thêm tùy chọn `androidShell?: { command: string; args: string[]; env?: Record<string, string> }` vào `SendTurnInput["integrations"]`.
- **`server/index.ts` (quanh dòng 7757–7820, chỗ khởi tạo `const integrations = {}`):**
  ```ts
  if ((process.env.OMB_ANDROID_SHELL_URL || process.env.OMB_ANDROID_DIRECT_SHELL === "1") && !shellOff({ guestConfined, linkLimited })) {
    integrations.androidShell = {
      command: process.execPath,
      args: [SPAWNED_PROXIES.androidShell],
      env: {
        ...(process.env.OMB_ANDROID_SHELL_URL ? { OMB_ANDROID_SHELL_URL: process.env.OMB_ANDROID_SHELL_URL } : {}),
        ...(process.env.OMB_ANDROID_SHELL_TOKEN ? { OMB_ANDROID_SHELL_TOKEN: process.env.OMB_ANDROID_SHELL_TOKEN } : {}),
        ...(process.env.OMB_ANDROID_DIRECT_SHELL ? { OMB_ANDROID_DIRECT_SHELL: process.env.OMB_ANDROID_DIRECT_SHELL } : {}),
      },
    };
  }
  ```
- **`server/drivers/turn-mcp.ts` (sau dòng 37 `add("computer", ...)`):**
  ```ts
  add("android_shell", turn.integrations?.androidShell);
  ```
- **`server/drivers/chat-mcp-tools.ts`:** Mount `turn.integrations?.androidShell` với tên `"android_shell"` tương tự các built-in server khác (để các Chat Completions drivers như Grok, OpenAI, Ollama, DeepSeek, Mistral... đều thấy tool `android_shell_shell_exec`, v.v.).
- **System prompt bổ sung (trong `server/index.ts` quanh dòng 8227):** Khi `integrations.androidShell` được gắn, thêm 1 dòng gợi ý ngắn cho AI biết nó đang chạy trên thiết bị Android có môi trường Termux/bash qua các tool `android_shell_*`.

### Patch 4 — Tinh chỉnh nhẹ Frontend cho Android WebView: `src/styles.css` & `src/lib/android-bridge.ts`
- **`src/lib/android-bridge.ts` (file mới ~30 dòng):** Khai báo TypeScript type cho `window.AndroidShell` (`openTerminalTab()`, `getServerMode()`, `setServerUrl(url)`, `copyToClipboard(text)`).
- **`src/styles.css`:** Bổ sung biến CSS safe-area (`padding-top: env(safe-area-inset-top)`, `padding-bottom: env(safe-area-inset-bottom)`) cho thanh header và ô nhập chat trên màn hình tai thỏ / cử chỉ Android.

---

## 6. Thứ tự tích hợp đề xuất cho Team

1. **Agent 3 (Android App):** Cài đặt HTTP server loopback trên cổng `18799` trong `ShellService` đúng theo hợp đồng Mục 4.2, khởi chạy Node server với bộ env Mục 3.2, và load `http://127.0.0.1:8799` vào WebView.
2. **Grok Bot (Tích hợp):** Áp dụng 4 patch ở Mục 5 vào `/workspace/OpenMausBot`, chạy `pnpm build && pnpm build:server`, đóng gói `dist/` + `dist-server/` vào `android-app/app/src/main/assets/openmausbot/` (hoặc nén `.tar.gz` giải nén lần đầu mở app để giảm dung lượng APK và tăng tốc copy).
3. **Agent 4 (Build & Manifest):** Đảm bảo `AndroidManifest.xml` có `INTERNET`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `WAKE_LOCK`, `usesCleartextTraffic="true"` (cho loopback `127.0.0.1`), và `extractNativeLibs="true"` (bắt buộc cho binary Termux trên Android 10+).
