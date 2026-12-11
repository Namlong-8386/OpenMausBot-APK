package com.openmausbot.android.terminal

import android.content.Context
import com.openmausbot.android.shell.PtySession
import com.openmausbot.android.shell.TermuxBootstrapManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class TerminalTab(
    val id: String,
    val title: String,
    val isRunning: Boolean,
    val exitCode: Int? = null,
    val cwd: String = ""
)

sealed class BootstrapState {
    data object NotInstalled : BootstrapState()
    data class Installing(val status: String) : BootstrapState()
    data object Installed : BootstrapState()
    data class Error(val message: String) : BootstrapState()
}

enum class QuickPackage(
    val id: String,
    val label: String,
    val pkgName: String,
    val verifyBin: String
) {
    GIT("git", "Git", "git", "git"),
    PYTHON("python", "Python", "python", "python3"),
    NODEJS("nodejs", "Node.js", "nodejs", "node")
}

data class QuickPackageState(
    val installed: Set<QuickPackage> = emptySet(),
    val installing: QuickPackage? = null,
    val statusMessage: String? = null
)

enum class ExtraKey(val label: String, val sequence: String) {
    ESC("ESC", "\u001B"),
    TAB("TAB", "\t"),
    UP("↑", "\u001B[A"),
    DOWN("↓", "\u001B[B"),
    LEFT("←", "\u001B[D"),
    RIGHT("→", "\u001B[C"),
    HOME("HOME", "\u001B[H"),
    END("END", "\u001B[F"),
    PIPE("|", "|"),
    SLASH("/", "/"),
    DASH("-", "-"),
    TILDE("~", "~")
}

/**
 * Multi-tab native PTY terminal controller connecting PtySession (libopenmaus_pty.so),
 * TermuxBootstrapManager, and AnsiTerminalEmulator to Jetpack Compose via StateFlow.
 */
class TerminalController(
    val bootstrap: TermuxBootstrapManager
) {
    constructor(context: Context) : this(TermuxBootstrapManager(context.applicationContext))

    private data class TabEntry(
        val id: String,
        var baseTitle: String,
        val cwd: String,
        val session: PtySession,
        val emulator: AnsiTerminalEmulator
    )

    private val lock = Any()
    private val tabOrder = ArrayList<String>()
    private val entries = ConcurrentHashMap<String, TabEntry>()
    private val tabSeq = AtomicInteger(0)

    private var currentRows = 28
    private var currentCols = 80

    private val _tabs = MutableStateFlow<List<TerminalTab>>(emptyList())
    val tabs: StateFlow<List<TerminalTab>> = _tabs.asStateFlow()

    private val _activeTabId = MutableStateFlow<String?>(null)
    val activeTabId: StateFlow<String?> = _activeTabId.asStateFlow()

    private val _activeSnapshot = MutableStateFlow(TerminalSnapshot.empty(currentRows, currentCols))
    val activeSnapshot: StateFlow<TerminalSnapshot> = _activeSnapshot.asStateFlow()

    private val _ctrlArmed = MutableStateFlow(false)
    val ctrlArmed: StateFlow<Boolean> = _ctrlArmed.asStateFlow()

    private val _altArmed = MutableStateFlow(false)
    val altArmed: StateFlow<Boolean> = _altArmed.asStateFlow()

    private val _bootstrapState = MutableStateFlow<BootstrapState>(
        if (bootstrap.isBootstrapInstalled()) BootstrapState.Installed else BootstrapState.NotInstalled
    )
    val bootstrapState: StateFlow<BootstrapState> = _bootstrapState.asStateFlow()

    private val _quickPackages = MutableStateFlow(QuickPackageState())
    val quickPackages: StateFlow<QuickPackageState> = _quickPackages.asStateFlow()

    init {
        bootstrap.ensureBaseDirs()
        refreshQuickPackages()
    }

    fun ensureDefaultTab(): String {
        val existing = _activeTabId.value
        if (existing != null && entries.containsKey(existing)) return existing
        return createTab()
    }

    fun createTab(title: String? = null, cwd: String? = null): String {
        bootstrap.ensureBaseDirs()
        val num = tabSeq.incrementAndGet()
        val id = "tab-$num"
        val resolvedTitle = title?.takeIf { it.isNotBlank() } ?: "Shell $num"
        val resolvedCwd = cwd?.takeIf { it.isNotBlank() } ?: bootstrap.workspaceDir.absolutePath

        val emulator = AnsiTerminalEmulator(initialRows = currentRows, initialCols = currentCols)
        val session = PtySession(
            id = id,
            title = resolvedTitle,
            bootstrap = bootstrap,
            initialCwd = resolvedCwd,
            initialRows = currentRows,
            initialCols = currentCols
        )

        val entry = TabEntry(
            id = id,
            baseTitle = resolvedTitle,
            cwd = resolvedCwd,
            session = session,
            emulator = emulator
        )

        session.addListener(object : PtySession.Listener {
            override fun onOutput(sessionId: String, chunk: String) {
                emulator.feed(chunk)
                if (_activeTabId.value == sessionId) {
                    _activeSnapshot.value = emulator.snapshot()
                }
                val oscTitle = emulator.snapshot().title
                if (!oscTitle.isNullOrBlank() && oscTitle != entry.baseTitle) {
                    entry.baseTitle = oscTitle.take(24)
                    publishTabs()
                }
            }

            override fun onExit(sessionId: String, exitCode: Int) {
                emulator.feed("\r\n\u001B[90m[Process exited with code $exitCode]\u001B[0m\r\n")
                if (_activeTabId.value == sessionId) {
                    _activeSnapshot.value = emulator.snapshot()
                }
                publishTabs()
            }
        })

        synchronized(lock) {
            entries[id] = entry
            tabOrder.add(id)
        }

        val shellName = bootstrap.resolveShellExecutable().substringAfterLast('/')
        val bootHint = if (bootstrap.isBootstrapInstalled()) {
            "\u001B[32mOpenMausBot Native Terminal\u001B[0m ($shellName • Termux ready)\r\n"
        } else {
            "\u001B[33mOpenMausBot Native Terminal\u001B[0m ($shellName • Bấm 'Cài Termux' để dùng bash/pkg/git/python/node)\r\n"
        }
        emulator.feed(bootHint)

        session.start()
        selectTab(id)
        publishTabs()
        refreshQuickPackages()
        return id
    }

    fun selectTab(tabId: String) {
        val entry = entries[tabId] ?: return
        _activeTabId.value = tabId
        _activeSnapshot.value = entry.emulator.snapshot()
    }

    fun closeTab(tabId: String) {
        val removed: TabEntry?
        val nextActiveId: String?
        synchronized(lock) {
            removed = entries.remove(tabId)
            tabOrder.remove(tabId)
            nextActiveId = if (_activeTabId.value == tabId) tabOrder.lastOrNull() else _activeTabId.value
        }
        removed?.session?.kill()
        if (nextActiveId == null) {
            _activeTabId.value = null
            _activeSnapshot.value = TerminalSnapshot.empty(currentRows, currentCols)
        } else if (nextActiveId != _activeTabId.value) {
            selectTab(nextActiveId)
        }
        publishTabs()
    }

    fun toggleCtrl() {
        _ctrlArmed.value = !_ctrlArmed.value
    }

    fun toggleAlt() {
        _altArmed.value = !_altArmed.value
    }

    fun sendInput(text: String) {
        if (text.isEmpty()) return
        val entry = activeEntry() ?: return
        val ctrl = _ctrlArmed.value
        val alt = _altArmed.value
        if (ctrl) _ctrlArmed.value = false
        if (alt) _altArmed.value = false

        val payload = when {
            ctrl && text.length == 1 -> encodeCtrlChar(text[0])
            alt -> "\u001B$text"
            else -> text
        }
        entry.session.write(payload)
    }

    fun sendCommand(command: String) {
        val entry = activeEntry() ?: run {
            val id = ensureDefaultTab()
            entries[id]
        } ?: return
        entry.session.write(if (command.endsWith("\n")) command else "$command\n")
    }

    fun sendExtraKey(key: ExtraKey) {
        val entry = activeEntry() ?: return
        val alt = _altArmed.value
        if (alt) _altArmed.value = false
        val seq = if (alt && !key.sequence.startsWith("\u001B")) "\u001B${key.sequence}" else key.sequence
        entry.session.write(seq)
    }

    fun sendCtrlC() {
        _ctrlArmed.value = false
        activeEntry()?.session?.sendSigInt()
    }

    fun resizeActive(rows: Int, cols: Int) {
        val r = rows.coerceIn(8, 120)
        val c = cols.coerceIn(24, 240)
        currentRows = r
        currentCols = c
        val entry = activeEntry() ?: return
        entry.emulator.resize(r, c)
        entry.session.resize(r, c)
        _activeSnapshot.value = entry.emulator.snapshot()
    }

    fun clearActive() {
        val entry = activeEntry() ?: return
        entry.emulator.clear()
        _activeSnapshot.value = entry.emulator.snapshot()
    }

    fun refreshQuickPackages() {
        val installed = QuickPackage.entries.filterTo(LinkedHashSet()) { pkg ->
            File(bootstrap.binDir, pkg.verifyBin).canExecute()
        }
        _quickPackages.value = _quickPackages.value.copy(installed = installed)
    }

    /**
     * Quick-install a Termux toolchain package (git / python / nodejs) directly inside
     * the active Terminal tab so the user sees live progress, or via background pkg runner.
     */
    fun installQuickPackageInTerminal(pkg: QuickPackage) {
        if (!bootstrap.isBootstrapInstalled()) {
            activeEntry()?.let { entry ->
                entry.emulator.feed("\u001B[33m[pkg]\u001B[0m Vui lòng cài Termux Bootstrap trước khi cài ${pkg.label}.\r\n")
                if (_activeTabId.value == entry.id) {
                    _activeSnapshot.value = entry.emulator.snapshot()
                }
            }
            return
        }
        ensureDefaultTab()
        _quickPackages.value = _quickPackages.value.copy(
            installing = pkg,
            statusMessage = "Đang cài ${pkg.label}..."
        )
        sendCommand("pkg update -y && pkg install -y ${pkg.pkgName} && echo '[OK] Installed ${pkg.pkgName}'")
    }

    suspend fun installQuickPackage(pkg: QuickPackage): Boolean = withContext(Dispatchers.IO) {
        if (!bootstrap.isBootstrapInstalled()) {
            _quickPackages.value = _quickPackages.value.copy(
                installing = null,
                statusMessage = "Cần cài Termux Bootstrap trước."
            )
            return@withContext false
        }
        _quickPackages.value = _quickPackages.value.copy(
            installing = pkg,
            statusMessage = "Đang cài ${pkg.label}..."
        )
        val shell = bootstrap.resolveShellExecutable()
        val ok = try {
            val pb = ProcessBuilder(
                shell,
                "-c",
                "DEBIAN_FRONTEND=noninteractive pkg update -y && pkg install -y ${pkg.pkgName}"
            ).apply {
                directory(bootstrap.workspaceDir)
                redirectErrorStream(true)
                environment().clear()
                environment().putAll(bootstrap.buildEnvironment())
            }
            val proc = pb.start()
            proc.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    activeEntry()?.let { entry ->
                        entry.emulator.feed("\u001B[36m[pkg]\u001B[0m $line\r\n")
                        if (_activeTabId.value == entry.id) {
                            _activeSnapshot.value = entry.emulator.snapshot()
                        }
                    }
                }
            }
            proc.waitFor() == 0
        } catch (t: Throwable) {
            activeEntry()?.let { entry ->
                entry.emulator.feed("\u001B[31m[pkg error]\u001B[0m ${t.message}\r\n")
                if (_activeTabId.value == entry.id) {
                    _activeSnapshot.value = entry.emulator.snapshot()
                }
            }
            false
        }
        refreshQuickPackages()
        _quickPackages.value = _quickPackages.value.copy(
            installing = null,
            statusMessage = if (ok) "Đã cài xong ${pkg.label}" else "Cài ${pkg.label} thất bại"
        )
        ok
    }

    suspend fun installBootstrap(onLog: ((String) -> Unit)? = null): Boolean {
        if (_bootstrapState.value is BootstrapState.Installing) return false
        _bootstrapState.value = BootstrapState.Installing("Đang chuẩn bị Termux bootstrap...")
        val result = bootstrap.installBootstrap { progress ->
            _bootstrapState.value = BootstrapState.Installing(progress)
            onLog?.invoke(progress)
            activeEntry()?.let { entry ->
                entry.emulator.feed("\u001B[36m[bootstrap]\u001B[0m $progress\r\n")
                if (_activeTabId.value == entry.id) {
                    _activeSnapshot.value = entry.emulator.snapshot()
                }
            }
        }
        return result.fold(
            onSuccess = {
                _bootstrapState.value = BootstrapState.Installed
                refreshQuickPackages()
                createTab(title = "Termux")
                true
            },
            onFailure = { err ->
                val msg = err.message ?: "Bootstrap install failed"
                _bootstrapState.value = BootstrapState.Error(msg)
                activeEntry()?.let { entry ->
                    entry.emulator.feed("\u001B[31m[bootstrap error]\u001B[0m $msg\r\n")
                    if (_activeTabId.value == entry.id) {
                        _activeSnapshot.value = entry.emulator.snapshot()
                    }
                }
                false
            }
        )
    }

    fun dispose() {
        synchronized(lock) {
            entries.values.forEach { entry ->
                try {
                    entry.session.kill()
                } catch (_: Throwable) {
                }
            }
            entries.clear()
            tabOrder.clear()
        }
        _tabs.value = emptyList()
        _activeTabId.value = null
    }

    private fun activeEntry(): TabEntry? = _activeTabId.value?.let { entries[it] }

    private fun publishTabs() {
        val list = synchronized(lock) {
            tabOrder.mapNotNull { id ->
                entries[id]?.let { entry ->
                    TerminalTab(
                        id = entry.id,
                        title = entry.baseTitle,
                        isRunning = entry.session.isRunning,
                        exitCode = entry.session.exitCode,
                        cwd = entry.cwd
                    )
                }
            }
        }
        _tabs.value = list
    }

    private fun encodeCtrlChar(ch: Char): String {
        val upper = ch.uppercaseChar()
        return when {
            upper in 'A'..'Z' -> ((upper.code - 'A'.code) + 1).toChar().toString()
            ch == '[' || ch == '3' -> "\u001B"
            ch == '\\' || ch == '4' -> "\u001C"
            ch == ']' || ch == '5' -> "\u001D"
            ch == '^' || ch == '6' -> "\u001E"
            ch == '_' || ch == '7' -> "\u001F"
            ch == '?' || ch == '8' -> "\u007F"
            else -> ch.toString()
        }
    }
}
