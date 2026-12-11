package com.openmausbot.android.ui.screens

import android.annotation.SuppressLint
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.openmausbot.android.R
import com.openmausbot.android.terminal.BootstrapState
import com.openmausbot.android.terminal.TerminalController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

const val OPENMAUSBOT_LOCAL_URL = "http://127.0.0.1:8799"

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun OpenMausWebHostScreen(
    serverUrl: String = OPENMAUSBOT_LOCAL_URL,
    terminalController: TerminalController,
    onRequestFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean,
    onOpenTerminal: () -> Unit
) {
    val bootstrapState by terminalController.bootstrapState.collectAsState()
    var serverReady by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf("Đang khởi động OpenMausBot server nội bộ...") }
    var retryTick by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    // Poll local OpenMausBot Node.js server until ready
    LaunchedEffect(serverUrl, retryTick) {
        serverReady = false
        while (!serverReady) {
            val reachable = checkServerReachable(serverUrl)
            if (reachable) {
                serverReady = true
                statusMessage = "OpenMausBot sẵn sàng"
            } else {
                statusMessage = when (val bs = bootstrapState) {
                    is BootstrapState.Installing -> "Đang cài Termux Bootstrap: ${bs.status}"
                    is BootstrapState.Error -> "Lỗi Bootstrap: ${bs.message}"
                    is BootstrapState.NotInstalled -> "Đang chờ cài Termux Bootstrap + Node.js để chạy OpenMausBot ($serverUrl)..."
                    is BootstrapState.Installed -> "Đang khởi chạy server OpenMausBot tại $serverUrl..."
                }
                delay(1500)
            }
        }
    }

    BackHandler(enabled = serverReady && (webViewRef?.canGoBack() == true)) {
        webViewRef?.goBack()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF121212))
            .imePadding()
    ) {
        if (serverReady) {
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
                                    serverReady = false
                                    retryTick++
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
                        loadUrl(serverUrl)
                        webViewRef = this
                    }
                },
                update = { view ->
                    webViewRef = view
                }
            )
        } else {
            // Authentic OpenMausBot Boot / Splash Screen using original logo & mascot
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 28.dp),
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
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "OpenMausBot",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFF5F5F5)
                )
                Spacer(Modifier.height(8.dp))
                Image(
                    painter = painterResource(id = R.drawable.ic_mausbot_mascot),
                    contentDescription = "MausBot Mascot",
                    modifier = Modifier.size(56.dp)
                )
                Spacer(Modifier.height(20.dp))
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    color = Color(0xFF1084FE),
                    strokeWidth = 3.dp
                )
                Spacer(Modifier.height(14.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF1F1F1F),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = statusMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFA8A8A8),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(14.dp)
                    )
                }
                Spacer(Modifier.height(20.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(onClick = { retryTick++ }) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Thử lại")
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

private suspend fun checkServerReachable(urlStr: String): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 1200
            readTimeout = 1200
            requestMethod = "GET"
            instanceFollowRedirects = true
        }
        try {
            val code = conn.responseCode
            code in 200..499
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(false)
}
