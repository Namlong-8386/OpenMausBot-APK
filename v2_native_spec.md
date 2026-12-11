# OpenMausBot Native Android v2.0 — Shared Kotlin Contract

Package root: `com.openmausbot.android` (applicationId: `ai.mausbot`, `minSdk = 24`, `targetSdk = 28`, `compileSdk = 35`).
NO WebView, NO bundled `assets/web/` or `assets/server/`. 100% Native Kotlin + Jetpack Compose (Material 3) + Native PTY/Termux Shell.

## Module Ownership & Exact Interfaces

### 1. Agent 1 — Data & AI Engine (`com.openmausbot.android.data` & `com.openmausbot.android.ai`)
- `data/Models.kt`:
  - `enum class ProviderType { GROK, OPENAI, ANTHROPIC, GEMINI, DEEPSEEK, OPENROUTER, OLLAMA, CUSTOM }`
  - `enum class ShellMode { AUTO, ASK, OFF }`
  - `data class ProviderConfig(val id: String, val type: ProviderType, val name: String, val baseUrl: String, val apiKey: String, val defaultModel: String)`
  - `data class AgentProfile(val id: String, val name: String, val role: String, val systemPrompt: String, val providerId: String, val model: String, val shellMode: ShellMode = ShellMode.ASK, val avatarColor: Long = 0xFF4F46E5)`
  - `data class ChatThread(val id: String, val title: String, val isGroup: Boolean, val agentIds: List<String>, val updatedAt: Long)`
  - `data class ToolCallRecord(val id: String, val name: String, val argsJson: String, val output: String? = null, val exitCode: Int? = null, val status: String = "pending")`
  - `data class ChatMessage(val id: String, val threadId: String, val senderId: String, val senderName: String, val isUser: Boolean, val content: String, val toolCalls: List<ToolCallRecord> = emptyList(), val timestamp: Long)`
- `data/MausDatabase.kt`: SQLiteOpenHelper (zero KSP/Room annotation issues) storing providers, agents, threads, messages; pre-seeds default providers (Grok xAI, OpenAI, Anthropic, DeepSeek, OpenRouter, Ollama) and 3 starter agents (Grok Lead, Coder Shell, Researcher) + 1 starter Group Room.
- `ai/LlmClient.kt`: OkHttp streaming client supporting OpenAI-compatible SSE (`tool_calls`) and Anthropic Messages API (`tool_use`).
- `ai/AgentRunner.kt`: Executes a user turn (1:1 or multi-agent group), runs the agentic tool loop against `NativeShellExecutor`, invokes `suspend fun requestApproval(cmd: String): Boolean` when `shellMode == ShellMode.ASK`, emits live `StateFlow` / callbacks for UI streaming.

### 2. Agent 2 — Native Terminal & Shell Engine (`com.openmausbot.android.shell` & `com.openmausbot.android.terminal`)
- Reuse `libopenmaus_pty.so` + `TermuxBootstrapManager.kt` (`ai.mausbot` byte-patched Termux bootstrap).
- `shell/NativeShellExecutor.kt`:
  - `suspend fun exec(command: String, cwd: String? = null, timeoutMs: Long = 30_000L): ShellExecResult`
  - `fun createSession(cwd: String? = null): String`
  - `fun writeSession(sessionId: String, input: String)`
  - `fun readSession(sessionId: String, tailChars: Int = 8192): String`
  - `fun killSession(sessionId: String)`
  - `fun readFile(path: String): String`
  - `fun writeFile(path: String, content: String)`
  - `fun listFiles(path: String): List<String>`
  - `data class ShellExecResult(val ok: Boolean, val exitCode: Int, val stdout: String, val stderr: String, val timedOut: Boolean)`
- `terminal/AnsiTerminalEmulator.kt` & `terminal/TerminalController.kt`:
  - Clean native VT100/ANSI screen buffer + color parser + live PTY session manager (`StateFlow<List<TerminalTab>>`, `StateFlow<AnnotatedString>` or structured styled lines) so Compose renders a crisp, real-time colored terminal with multi-session tabs, scrollback, and extra keys (`ESC`, `TAB`, `CTRL`, `ALT`, `↑`, `↓`, `←`, `→`).

### 3. Agent 3 — 100% Native Jetpack Compose UI (`com.openmausbot.android.ui`)
- `ui/MainActivity.kt` (ComponentActivity with `setContent { OpenMausBotApp(...) }`)
- `ui/theme/Theme.kt`: Dark/Light Material 3 theme inspired by OpenMausBot.
- 4 bottom-nav screens:
  1. `ui/screens/AgentsScreen.kt`: List/create/edit Agents & Group Rooms, tap to open Chat.
  2. `ui/screens/ChatScreen.kt`: Native chat UI with streaming assistant bubbles, code blocks, interactive Tool Call Approval Cards (Approve / Deny + live stdout/stderr output), quick button to jump to Terminal.
  3. `ui/screens/TerminalScreen.kt`: Multi-tab native ANSI Terminal view + extra-key bar + Termux Bootstrap 1-tap installer banner/progress.
  4. `ui/screens/SettingsScreen.kt`: Manage API providers/keys/models, default Shell approval mode, workspace directory, Termux bootstrap status.

### 4. Agent 4 — Gradle Compose Config, Clean Native Build & CI
- Update `android-app/app/build.gradle.kts` & `android-app/build.gradle.kts` to enable Jetpack Compose (Kotlin 2.x Compose compiler plugin, Material 3, Material Icons Extended, OkHttp 4.12, Coroutines, org.json).
- Remove `android-app/app/src/main/assets/web/` and `android-app/app/src/main/assets/server/` so APK is pure native & lightweight (~8–12 MB).
- Update `build_apk.sh`, `.github/workflows/build-apk.yml`, and `README.md` for v2.0.0 Native.
