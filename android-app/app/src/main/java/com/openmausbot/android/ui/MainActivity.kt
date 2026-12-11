package com.openmausbot.android.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import com.openmausbot.android.shell.ShellService
import com.openmausbot.android.shell.TermuxBootstrapManager
import com.openmausbot.android.terminal.TerminalController
import com.openmausbot.android.ui.screens.OPENMAUSBOT_LOCAL_URL
import com.openmausbot.android.ui.screens.OpenMausWebHostScreen
import com.openmausbot.android.ui.screens.TerminalScreen
import com.openmausbot.android.ui.theme.OpenMausBotTheme

class MainActivity : ComponentActivity() {

    private lateinit var bootstrap: TermuxBootstrapManager
    private lateinit var terminalController: TerminalController
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val cb = pendingFileCallback
        pendingFileCallback = null
        if (cb == null) return@registerForActivityResult

        val data = result.data
        val uris: Array<Uri>? = when {
            result.resultCode != RESULT_OK || data == null -> null
            data.clipData != null -> {
                val clip = data.clipData!!
                Array(clip.itemCount) { i -> clip.getItemAt(i).uri }
            }
            data.data != null -> arrayOf(data.data!!)
            else -> null
        }
        cb.onReceiveValue(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        bootstrap = TermuxBootstrapManager(applicationContext).apply { ensureBaseDirs() }
        terminalController = TerminalController(bootstrap)

        try {
            ContextCompat.startForegroundService(this, Intent(this, ShellService::class.java))
        } catch (_: Throwable) {
        }

        setContent {
            OpenMausBotTheme(darkTheme = true) {
                OpenMausV3HostApp(
                    terminalController = terminalController,
                    onRequestFileChooser = { callback, params ->
                        pendingFileCallback?.onReceiveValue(null)
                        pendingFileCallback = callback
                        val intent = runCatching { params.createIntent() }.getOrElse {
                            Intent(Intent.ACTION_GET_CONTENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE)
                                type = "*/*"
                                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                            }
                        }
                        runCatching {
                            filePickerLauncher.launch(intent)
                            true
                        }.getOrElse {
                            pendingFileCallback = null
                            callback.onReceiveValue(null)
                            false
                        }
                    }
                )
            }
        }
    }

    override fun onDestroy() {
        pendingFileCallback?.onReceiveValue(null)
        pendingFileCallback = null
        terminalController.dispose()
        super.onDestroy()
    }
}

@Composable
private fun OpenMausV3HostApp(
    terminalController: TerminalController,
    onRequestFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean
) {
    var selectedTab by remember { mutableIntStateOf(0) }

    Scaffold(
        containerColor = Color(0xFF121212),
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF0E0E0E)) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.SmartToy, contentDescription = "OpenMausBot") },
                    label = { Text("OpenMausBot") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Terminal, contentDescription = "Terminal PTY") },
                    label = { Text("Terminal PTY") }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (selectedTab == 0) {
                OpenMausWebHostScreen(
                    serverUrl = OPENMAUSBOT_LOCAL_URL,
                    terminalController = terminalController,
                    onRequestFileChooser = onRequestFileChooser,
                    onOpenTerminal = { selectedTab = 1 }
                )
            } else {
                TerminalScreen(controller = terminalController)
            }
        }
    }
}
