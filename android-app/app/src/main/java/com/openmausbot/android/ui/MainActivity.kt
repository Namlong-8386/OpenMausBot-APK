package com.openmausbot.android.ui

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewAssetLoader
import com.openmausbot.android.OpenMausApp
import com.openmausbot.android.R
import com.openmausbot.android.bridge.OpenMausJsBridge
import com.openmausbot.android.databinding.ActivityMainBinding
import com.openmausbot.android.shell.LocalShellHttpServer
import com.openmausbot.android.shell.PtyNative
import com.openmausbot.android.shell.PtySession
import com.openmausbot.android.shell.ShellService

class MainActivity : AppCompatActivity(), PtySession.Listener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var assetLoader: WebViewAssetLoader

    private var shellService: ShellService? = null
    private var serviceBound = false
    private var activeSession: PtySession? = null

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = (binder as? ShellService.LocalBinder)?.getService() ?: return
            shellService = svc
            serviceBound = true
            svc.onBootstrapStatusChanged = { msg, _ ->
                runOnUiThread {
                    binding.txtBootstrapLog.text = msg
                    refreshBridgeStatus()
                }
            }
            attachSession(svc.getOrCreateDefaultSession())
            binding.switchAiShell.isChecked = svc.shellExecutor.aiShellEnabled
            refreshBridgeStatus()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceBound = false
            shellService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        setupWebView()
        setupTerminalUi()
        setupSettingsUi()
        setupBottomNav()
        setupBackNavigation()
        startAndBindShellService()
    }

    override fun onDestroy() {
        activeSession?.removeListener(this)
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
        binding.webView.destroy()
        super.onDestroy()
    }

    private fun startAndBindShellService() {
        val intent = Intent(this, ShellService::class.java)
        ContextCompat.startForegroundService(this, intent)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val wv = binding.webView
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            userAgentString = "$userAgentString OpenMausBotAndroid/1.0"
        }

        val jsBridge = OpenMausJsBridge(
            context = this,
            webView = wv,
            serviceProvider = { shellService },
            onOpenTerminal = { cmd ->
                binding.bottomNav.selectedItemId = R.id.nav_terminal
                if (!cmd.isNullOrBlank()) {
                    activeSession?.write(if (cmd.endsWith("\n")) cmd else "$cmd\n")
                }
            }
        )
        wv.addJavascriptInterface(jsBridge, OpenMausJsBridge.JS_OBJECT_NAME)

        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest
            ): WebResourceResponse? {
                return assetLoader.shouldInterceptRequest(request.url)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                binding.webProgress.visibility = View.VISIBLE
                view?.evaluateJavascript(OpenMausJsBridge.POLYFILL_JS, null)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                binding.webProgress.visibility = View.GONE
                view?.evaluateJavascript(OpenMausJsBridge.POLYFILL_JS, null)
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                binding.webProgress.progress = newProgress
            }
        }

        val prefs = getSharedPreferences(OpenMausApp.PREFS_NAME, Context.MODE_PRIVATE)
        val initialUrl = prefs.getString(OpenMausApp.KEY_SERVER_URL, OpenMausApp.BUNDLED_ASSET_URL)
            ?: OpenMausApp.BUNDLED_ASSET_URL
        binding.edtServerUrl.setText(initialUrl)
        wv.loadUrl(initialUrl)
    }

    private fun setupTerminalUi() {
        val extraKeys = listOf(
            "ESC" to "\u001B",
            "TAB" to "\t",
            "CTRL+C" to "\u0003",
            "CTRL+D" to "\u0004",
            "↑" to "\u001B[A",
            "↓" to "\u001B[B",
            "←" to "\u001B[D",
            "→" to "\u001B[C",
            "|" to "|",
            "/" to "/",
            "-" to "-",
            "~" to "~"
        )

        val row = binding.extraKeysRow
        extraKeys.forEach { (label, seq) ->
            val btn = Button(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = label
                textSize = 11.5f
                minWidth = 0
                minimumWidth = 0
                setPadding(20, 4, 20, 4)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    88
                ).apply { setMargins(4, 0, 4, 0) }
                setOnClickListener {
                    if (label == "CTRL+C") {
                        activeSession?.sendSigInt()
                    } else {
                        activeSession?.write(seq)
                    }
                }
            }
            row.addView(btn)
        }

        val sendCommand = {
            val cmd = binding.edtCommand.text?.toString() ?: ""
            activeSession?.write("$cmd\n")
            binding.edtCommand.text?.clear()
        }

        binding.btnRunCmd.setOnClickListener { sendCommand() }
        binding.edtCommand.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEND ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                sendCommand()
                true
            } else {
                false
            }
        }

        binding.btnNewSession.setOnClickListener {
            val svc = shellService ?: return@setOnClickListener
            val created = svc.createSession()
            attachSession(created)
            Toast.makeText(this, "Opened ${created.title}", Toast.LENGTH_SHORT).show()
        }

        binding.btnClearTerm.setOnClickListener {
            activeSession?.clearTranscript()
            binding.txtTerminalOutput.text = ""
        }
    }

    private fun attachSession(session: PtySession) {
        activeSession?.removeListener(this)
        activeSession = session
        session.addListener(this)
        runOnUiThread {
            val mode = if (PtyNative.isLoaded) "PTY" else "Pipe"
            binding.txtSessionTitle.text = "${session.title} ($mode, pid=${session.pid})"
            binding.txtTerminalOutput.text = AnsiStripper.clean(session.getTranscript())
            scrollTerminalToBottom()
        }
    }

    private fun scrollTerminalToBottom() {
        binding.termScrollView.post {
            binding.termScrollView.fullScroll(View.FOCUS_DOWN)
        }
    }

    override fun onOutput(sessionId: String, chunk: String) {
        if (activeSession?.id != sessionId) return
        val full = AnsiStripper.clean(activeSession?.getTranscript() ?: "")
        runOnUiThread {
            binding.txtTerminalOutput.text = full
            scrollTerminalToBottom()
        }
    }

    override fun onExit(sessionId: String, exitCode: Int) {
        if (activeSession?.id != sessionId) return
        runOnUiThread {
            binding.txtTerminalOutput.append("\n[Process exited with code $exitCode]\n")
            scrollTerminalToBottom()
        }
    }

    private fun setupSettingsUi() {
        binding.btnSaveUrl.setOnClickListener {
            val url = binding.edtServerUrl.text?.toString()?.trim().orEmpty()
            if (url.isBlank()) return@setOnClickListener
            getSharedPreferences(OpenMausApp.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(OpenMausApp.KEY_SERVER_URL, url)
                .apply()
            binding.webView.loadUrl(url)
            binding.bottomNav.selectedItemId = R.id.nav_web
        }

        binding.btnUseBundled.setOnClickListener {
            binding.edtServerUrl.setText(OpenMausApp.BUNDLED_ASSET_URL)
            getSharedPreferences(OpenMausApp.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(OpenMausApp.KEY_SERVER_URL, OpenMausApp.BUNDLED_ASSET_URL)
                .apply()
            binding.webView.loadUrl(OpenMausApp.BUNDLED_ASSET_URL)
            binding.bottomNav.selectedItemId = R.id.nav_web
        }

        binding.switchAiShell.setOnCheckedChangeListener { _, isChecked ->
            shellService?.setAiShellEnabled(isChecked)
            refreshBridgeStatus()
        }

        binding.btnInstallBootstrap.setOnClickListener {
            val svc = shellService
            if (svc == null) {
                Toast.makeText(this, "ShellService chưa sẵn sàng", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val started = svc.triggerBootstrapInstall()
            if (!started) {
                Toast.makeText(this, "Bootstrap đang tải rồi...", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun refreshBridgeStatus() {
        val svc = shellService ?: return
        val info = buildString {
            appendLine("Package ID : $packageName (Android ${Build.VERSION.RELEASE})")
            appendLine("HTTP Bridge: http://127.0.0.1:${LocalShellHttpServer.DEFAULT_PORT}/v1/shell/*")
            appendLine("Native PTY : ${if (PtyNative.isLoaded) "Active (/dev/ptmx)" else "Fallback"}")
            appendLine("Bootstrap  : ${if (svc.bootstrap.isBootstrapInstalled()) "Installed" else "Not installed (using /system/bin/sh)"}")
            appendLine("Node.js    : ${if (svc.bootstrap.isNodeInstalled()) "Installed" else "Not installed (run: pkg install nodejs)"}")
            appendLine("AI Shell   : ${if (svc.shellExecutor.aiShellEnabled) "ENABLED" else "DISABLED"}")
            appendLine("PREFIX     : ${svc.bootstrap.prefixDir.absolutePath}")
            appendLine("WORKSPACE  : ${svc.bootstrap.workspaceDir.absolutePath}")
        }
        binding.txtBridgeStatus.text = info
    }

    private fun setupBottomNav() {
        binding.bottomNav.setOnItemSelectedListener { item ->
            binding.panelWeb.visibility = if (item.itemId == R.id.nav_web) View.VISIBLE else View.GONE
            binding.panelTerminal.visibility = if (item.itemId == R.id.nav_terminal) View.VISIBLE else View.GONE
            binding.panelSettings.visibility = if (item.itemId == R.id.nav_settings) View.VISIBLE else View.GONE
            if (item.itemId == R.id.nav_settings) {
                refreshBridgeStatus()
            }
            true
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.panelWeb.visibility == View.VISIBLE && binding.webView.canGoBack()) {
                    binding.webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }
}
