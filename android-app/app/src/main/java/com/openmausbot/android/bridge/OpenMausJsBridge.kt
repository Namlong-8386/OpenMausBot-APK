package com.openmausbot.android.bridge

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.openmausbot.android.OpenMausApp
import com.openmausbot.android.shell.LocalShellHttpServer
import com.openmausbot.android.shell.ShellExecutor
import com.openmausbot.android.shell.ShellService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/**
 * Exposes Android native Shell & Terminal capabilities to OpenMausBot's WebView UI
 * via window.OpenMausAndroid, plus injects a convenient Promise API (window.openMausShell).
 */
class OpenMausJsBridge(
    private val context: Context,
    private val webView: WebView,
    private val serviceProvider: () -> ShellService?,
    private val onOpenTerminal: (String?) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.IO)

    @JavascriptInterface
    fun getShellBridgeInfo(): String {
        val svc = serviceProvider()
        return JSONObject().apply {
            put("platform", "android")
            put("httpUrl", "http://127.0.0.1:${LocalShellHttpServer.DEFAULT_PORT}")
            put("token", svc?.httpBridge?.authToken ?: "")
            put("aiShellEnabled", svc?.shellExecutor?.aiShellEnabled ?: false)
            put("bootstrapInstalled", svc?.bootstrap?.isBootstrapInstalled() ?: false)
            put("nodeInstalled", svc?.bootstrap?.isNodeInstalled() ?: false)
            put("home", svc?.bootstrap?.homeDir?.absolutePath ?: "")
            put("prefix", svc?.bootstrap?.prefixDir?.absolutePath ?: "")
            put("workspace", svc?.bootstrap?.workspaceDir?.absolutePath ?: "")
        }.toString()
    }

    @JavascriptInterface
    fun exec(command: String, cwd: String?, timeoutMs: Long): String {
        val svc = serviceProvider() ?: return JSONObject()
            .put("exitCode", -1)
            .put("stderr", "ShellService not bound yet")
            .toString()
        val effectiveTimeout = if (timeoutMs <= 0L) ShellExecutor.DEFAULT_TIMEOUT_MS else timeoutMs
        val result = runBlocking {
            svc.shellExecutor.exec(command, cwd?.ifBlank { null }, effectiveTimeout)
        }
        return result.toJson().toString()
    }

    @JavascriptInterface
    fun execAsync(requestId: String, command: String, cwd: String?, timeoutMs: Long) {
        val svc = serviceProvider()
        if (svc == null) {
            deliverAsyncResult(
                requestId,
                JSONObject().put("exitCode", -1).put("stderr", "ShellService not bound").toString()
            )
            return
        }
        val effectiveTimeout = if (timeoutMs <= 0L) ShellExecutor.DEFAULT_TIMEOUT_MS else timeoutMs
        scope.launch {
            val res = svc.shellExecutor.exec(command, cwd?.ifBlank { null }, effectiveTimeout)
            deliverAsyncResult(requestId, res.toJson().toString())
        }
    }

    @JavascriptInterface
    fun openTerminal(initialCommand: String?) {
        mainHandler.post {
            onOpenTerminal(initialCommand?.ifBlank { null })
        }
    }

    @JavascriptInterface
    fun getServerUrl(): String {
        val prefs = context.getSharedPreferences(OpenMausApp.PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(OpenMausApp.KEY_SERVER_URL, OpenMausApp.BUNDLED_ASSET_URL)
            ?: OpenMausApp.BUNDLED_ASSET_URL
    }

    @JavascriptInterface
    fun setServerUrl(url: String) {
        val prefs = context.getSharedPreferences(OpenMausApp.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(OpenMausApp.KEY_SERVER_URL, url.trim()).apply()
    }

    private fun deliverAsyncResult(requestId: String, jsonPayload: String) {
        val escapedId = JSONObject.quote(requestId)
        val script = "window.__onOpenMausShellResult && window.__onOpenMausShellResult($escapedId, $jsonPayload);"
        mainHandler.post {
            webView.evaluateJavascript(script, null)
        }
    }

    companion object {
        const val JS_OBJECT_NAME = "OpenMausAndroid"

        val POLYFILL_JS: String = """
            (function() {
              if (window.openMausShell) return;
              const pending = new Map();
              let seq = 0;
              window.__onOpenMausShellResult = function(id, res) {
                const entry = pending.get(id);
                if (!entry) return;
                pending.delete(id);
                entry.resolve(res);
              };
              window.openMausShell = {
                info: function() {
                  return JSON.parse(window.OpenMausAndroid.getShellBridgeInfo());
                },
                exec: function(command, opts) {
                  opts = opts || {};
                  return new Promise(function(resolve) {
                    const id = 'req_' + (++seq) + '_' + Date.now();
                    pending.set(id, { resolve: resolve });
                    window.OpenMausAndroid.execAsync(
                      id,
                      String(command || ''),
                      opts.cwd ? String(opts.cwd) : '',
                      Number(opts.timeoutMs || 30000)
                    );
                  });
                },
                openTerminal: function(cmd) {
                  window.OpenMausAndroid.openTerminal(cmd ? String(cmd) : '');
                }
              };
            })();
        """.trimIndent()
    }
}
