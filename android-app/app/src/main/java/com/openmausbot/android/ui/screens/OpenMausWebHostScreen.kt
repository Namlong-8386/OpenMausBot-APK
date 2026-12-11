package com.openmausbot.android.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.openmausbot.android.R
import com.openmausbot.android.shell.ServerState
import com.openmausbot.android.shell.ShellService
import com.openmausbot.android.terminal.TerminalController
import com.openmausbot.android.ui.theme.MonoTextStyle

const val OPENMAUSBOT_LOCAL_URL = "http://127.0.0.1:8799"

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun OpenMausWebHostScreen(
    serverUrl: String = OPENMAUSBOT_LOCAL_URL,
    terminalController: TerminalController,
    onRequestFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean,
    onOpenTerminal: () -> Unit
) {
    val context = LocalContext.current
    val serverManager by ShellService.serverManagerFlow.collectAsState()
    val serverState by (serverManager?.state?.collectAsState() ?: remember { mutableStateOf<ServerState>(ServerState.Idle) })
    val bootLogs by (serverManager?.logs?.collectAsState() ?: remember { mutableStateOf(emptyList<String>()) })

    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val runningUrl = (serverState as? ServerState.Running)?.url

    BackHandler(enabled = runningUrl != null && (webViewRef?.canGoBack() == true)) {
        webViewRef?.goBack()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF121212))
            .imePadding()
    ) {
        if (runningUrl != null) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(AndroidColor.parseColor("#121212"))
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            allowFileAccess = true
                            allowContentAccess = true
                            mediaPlaybackRequiresUserGesture = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            setSupportZoom(false)
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                if (request?.isForMainFrame == true) {
                                    view?.postDelayed({ view.reload() }, 1500)
                                }
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onShowFileChooser(
                                webView: WebView?,
                                filePathCallback: ValueCallback<Array<Uri>>,
                                fileChooserParams: FileChooserParams
                            ): Boolean {
                                return onRequestFileChooser(filePathCallback, fileChooserParams)
                            }
                        }
                        loadUrl(runningUrl)
                        webViewRef = this
                    }
                },
                update = { view ->
                    webViewRef = view
                }
            )
        } else {
            // Authentic OpenMausBot Boot / Splash Screen wired live to OpenMausServerManager
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_openmausbot_logo),
                    contentDescription = "OpenMausBot Logo",
                    modifier = Modifier
                        .size(96.dp)
                        .clip(RoundedCornerShape(24.dp))
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "OpenMausBot",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFF5F5F5)
                )
                Spacer(Modifier.height(6.dp))
                Image(
                    painter = painterResource(id = R.drawable.ic_mausbot_mascot),
                    contentDescription = "MausBot Mascot",
                    modifier = Modifier.size(52.dp)
                )
                Spacer(Modifier.height(18.dp))

                when (val st = serverState) {
                    is ServerState.Booting -> {
                        val pct = (st.progress.coerceIn(0f, 1f) * 100).toInt()
                        LinearProgressIndicator(
                            progress = { st.progress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = Color(0xFF1084FE),
                            trackColor = Color(0xFF282828)
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "${st.step} ($pct%)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFF5F5F5),
                            textAlign = TextAlign.Center
                        )
                    }
                    is ServerState.Error -> {
                        Text(
                            text = "Lỗi khởi động: ${st.message}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFFF5667),
                            textAlign = TextAlign.Center
                        )
                    }
                    else -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            color = Color(0xFF1084FE),
                            strokeWidth = 3.dp
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "Đang chuẩn bị server OpenMausBot tại $serverUrl...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFA8A8A8),
                            textAlign = TextAlign.Center
                        )
                    }
                }

                if (bootLogs.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF1F1F1F),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = bootLogs.takeLast(5).joinToString("\n"),
                            style = MonoTextStyle,
                            color = Color(0xFFA8A8A8),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            val mgr = serverManager
                            if (mgr != null) {
                                mgr.restartAsync()
                            } else {
                                runCatching {
                                    val intent = Intent(context, ShellService::class.java).apply {
                                        action = ShellService.ACTION_RESTART_SERVER
                                    }
                                    ContextCompat.startForegroundService(context, intent)
                                }
                            }
                        }
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Khởi động lại")
                    }
                    Button(onClick = onOpenTerminal) {
                        Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Mở Terminal PTY")
                    }
                }
            }
        }
    }
}
