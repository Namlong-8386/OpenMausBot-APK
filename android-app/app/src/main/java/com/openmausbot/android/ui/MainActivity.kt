package com.openmausbot.android.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.ContextCompat
import com.openmausbot.android.ai.AgentRunner
import com.openmausbot.android.data.AgentProfile
import com.openmausbot.android.data.ChatThread
import com.openmausbot.android.data.MausDatabase
import com.openmausbot.android.data.ShellMode
import com.openmausbot.android.shell.NativeShellExecutor
import com.openmausbot.android.shell.ShellService
import com.openmausbot.android.shell.TermuxBootstrapManager
import com.openmausbot.android.terminal.TerminalController
import com.openmausbot.android.ui.screens.AgentsScreen
import com.openmausbot.android.ui.screens.ChatScreen
import com.openmausbot.android.ui.screens.SettingsScreen
import com.openmausbot.android.ui.screens.TerminalScreen
import com.openmausbot.android.ui.screens.WorkspaceScreen
import com.openmausbot.android.ui.theme.OpenMausBotTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.UUID

private enum class MainTab(val label: String, val icon: ImageVector) {
    AGENTS("Agents", Icons.Default.Groups),
    CHAT("Chat", Icons.AutoMirrored.Filled.Chat),
    WORKSPACE("Workspace", Icons.Default.AutoAwesome),
    TERMINAL("Terminal", Icons.Default.Terminal),
    SETTINGS("Cài đặt", Icons.Default.Settings)
}

class MainActivity : ComponentActivity() {

    private lateinit var db: MausDatabase
    private lateinit var bootstrap: TermuxBootstrapManager
    private lateinit var shellExecutor: NativeShellExecutor
    private lateinit var terminalController: TerminalController
    private lateinit var agentRunner: AgentRunner

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        db = MausDatabase.getInstance(applicationContext)
        bootstrap = TermuxBootstrapManager(applicationContext).apply { ensureBaseDirs() }
        shellExecutor = NativeShellExecutor(bootstrap)
        terminalController = TerminalController(bootstrap)
        agentRunner = AgentRunner(db = db, shell = shellExecutor)

        try {
            ContextCompat.startForegroundService(this, Intent(this, ShellService::class.java))
        } catch (_: Throwable) {
        }

        setContent {
            OpenMausBotTheme(darkTheme = true) {
                OpenMausBotApp(
                    db = db,
                    terminalController = terminalController,
                    agentRunner = agentRunner
                )
            }
        }
    }

    override fun onDestroy() {
        terminalController.dispose()
        super.onDestroy()
    }
}

@Composable
fun OpenMausBotApp(
    db: MausDatabase,
    terminalController: TerminalController,
    agentRunner: AgentRunner
) {
    val scope = rememberCoroutineScope()
    val dataVersion by db.dataVersion.collectAsState()
    val streamingState by agentRunner.streamingState.collectAsState()
    val pendingApproval by agentRunner.pendingApproval.collectAsState()

    var selectedTabIndex by remember { mutableIntStateOf(0) }
    var activeThreadId by remember { mutableStateOf<String?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    val providers = remember(dataVersion) { db.getProviders() }
    val agents = remember(dataVersion) { db.getAgents() }
    val threads = remember(dataVersion) { db.getThreads() }

    LaunchedEffect(threads) {
        if (activeThreadId == null && threads.isNotEmpty()) {
            activeThreadId = threads.first().id
        }
    }

    val activeThread = remember(threads, activeThreadId) {
        threads.firstOrNull { it.id == activeThreadId }
    }
    val activeMessages = remember(dataVersion, activeThreadId) {
        activeThreadId?.let { db.getMessages(it) } ?: emptyList()
    }

    val defaultShellMode = remember(dataVersion) {
        runCatching { ShellMode.valueOf(db.getSetting("default_shell_mode", ShellMode.ASK.name)) }
            .getOrDefault(ShellMode.ASK)
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                MainTab.entries.forEachIndexed { idx, tab ->
                    NavigationBarItem(
                        selected = selectedTabIndex == idx,
                        onClick = { selectedTabIndex = idx },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label, maxLines = 1) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (MainTab.entries[selectedTabIndex]) {
                MainTab.AGENTS -> {
                    AgentsScreen(
                        agents = agents,
                        threads = threads,
                        providers = providers,
                        onOpenThread = { thread ->
                            activeThreadId = thread.id
                            selectedTabIndex = MainTab.CHAT.ordinal
                        },
                        onStartDirectChat = { agent: AgentProfile ->
                            val existing = threads.firstOrNull {
                                !it.isGroup && it.agentIds.size == 1 && it.agentIds.first() == agent.id
                            }
                            val target = existing ?: ChatThread(
                                id = "thread_${UUID.randomUUID().toString().take(8)}",
                                title = agent.name,
                                isGroup = false,
                                agentIds = listOf(agent.id),
                                updatedAt = System.currentTimeMillis()
                            ).also { db.upsertThread(it) }
                            activeThreadId = target.id
                            selectedTabIndex = MainTab.CHAT.ordinal
                        },
                        onSaveAgent = { db.upsertAgent(it) },
                        onDeleteAgent = { db.deleteAgent(it) },
                        onCreateGroupRoom = { title, ids ->
                            val room = ChatThread(
                                id = "room_${UUID.randomUUID().toString().take(8)}",
                                title = title,
                                isGroup = true,
                                agentIds = ids,
                                updatedAt = System.currentTimeMillis()
                            )
                            db.upsertThread(room)
                            activeThreadId = room.id
                            selectedTabIndex = MainTab.CHAT.ordinal
                        },
                        onDeleteThread = { id ->
                            db.deleteThread(id)
                            if (activeThreadId == id) activeThreadId = null
                        }
                    )
                }

                MainTab.CHAT -> {
                    ChatScreen(
                        thread = activeThread,
                        messages = activeMessages,
                        streaming = streamingState,
                        pendingApproval = pendingApproval,
                        onSendMessage = { text ->
                            val tid = activeThread?.id ?: return@ChatScreen
                            activeJob?.cancel()
                            activeJob = scope.launch {
                                runCatching {
                                    agentRunner.runUserTurn(threadId = tid, userText = text)
                                }
                            }
                        },
                        onStopGeneration = {
                            activeJob?.cancel()
                            activeJob = null
                        },
                        onApproveShell = {
                            pendingApproval?.let { agentRunner.resolveApproval(it.id, true) }
                        },
                        onDenyShell = {
                            pendingApproval?.let { agentRunner.resolveApproval(it.id, false) }
                        },
                        onClearMessages = {
                            activeThread?.id?.let { db.deleteMessagesForThread(it) }
                        },
                        onOpenTerminal = {
                            selectedTabIndex = MainTab.TERMINAL.ordinal
                        },
                        onBackToAgents = {
                            selectedTabIndex = MainTab.AGENTS.ordinal
                        }
                    )
                }

                MainTab.WORKSPACE -> {
                    WorkspaceScreen(
                        features = agentRunner.features,
                        agents = agents,
                        threads = threads,
                        onRunRoutineNow = { routine ->
                            activeThreadId = routine.threadId
                            selectedTabIndex = MainTab.CHAT.ordinal
                            activeJob?.cancel()
                            activeJob = scope.launch {
                                runCatching {
                                    agentRunner.runRoutineNow(routine.id)
                                }
                            }
                        }
                    )
                }

                MainTab.TERMINAL -> {
                    TerminalScreen(controller = terminalController)
                }

                MainTab.SETTINGS -> {
                    SettingsScreen(
                        providers = providers,
                        defaultShellMode = defaultShellMode,
                        terminalController = terminalController,
                        onSaveProvider = { db.upsertProvider(it) },
                        onChangeDefaultShellMode = { mode ->
                            db.setSetting("default_shell_mode", mode.name)
                            agents.forEach { a ->
                                db.upsertAgent(a.copy(shellMode = mode))
                            }
                        }
                    )
                }
            }
        }
    }
}
