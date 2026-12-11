package com.openmausbot.android.ai

import com.openmausbot.android.data.AgentProfile
import com.openmausbot.android.data.AttachmentItem
import com.openmausbot.android.data.ChatMessage
import com.openmausbot.android.data.ChatThread
import com.openmausbot.android.data.MausDatabase
import com.openmausbot.android.data.MemoryFact
import com.openmausbot.android.data.OpenMausFeaturesStore
import com.openmausbot.android.data.TaskItem
import com.openmausbot.android.data.UsageRecord
import com.openmausbot.android.data.PendingShellApproval
import com.openmausbot.android.data.ShellMode
import com.openmausbot.android.data.StreamingMessageState
import com.openmausbot.android.data.ToolCallRecord
import com.openmausbot.android.shell.NativeShellExecutor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class AgentRunner(
    private val db: MausDatabase,
    private val shell: NativeShellExecutor,
    private val llmClient: LlmClient = LlmClient(),
    val features: OpenMausFeaturesStore = OpenMausFeaturesStore(db)
) {
    private val _streamingState = MutableStateFlow<StreamingMessageState?>(null)
    val streamingState: StateFlow<StreamingMessageState?> = _streamingState.asStateFlow()

    private val _pendingApproval = MutableStateFlow<PendingShellApproval?>(null)
    val pendingApproval: StateFlow<PendingShellApproval?> = _pendingApproval.asStateFlow()

    private val approvalWaiters = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    fun resolveApproval(approvalId: String, approved: Boolean) {
        approvalWaiters.remove(approvalId)?.complete(approved)
        if (_pendingApproval.value?.id == approvalId) {
            _pendingApproval.value = null
        }
    }

    /**
     * Runs a user message turn in a 1:1 or multi-agent group thread.
     * Persists the user message and each responding agent's final message into SQLite.
     *
     * @param requestApproval Optional custom approval callback; if omitted, uses [pendingApproval] StateFlow + [resolveApproval].
     */
    suspend fun runUserTurn(
        threadId: String,
        userText: String,
        onStreamUpdate: ((StreamingMessageState) -> Unit)? = null,
        requestApproval: (suspend (cmd: String) -> Boolean)? = null,
        attachments: List<AttachmentItem> = emptyList()
    ): List<ChatMessage> = withContext(Dispatchers.IO) {
        val thread = db.getThread(threadId)
            ?: throw IllegalArgumentException("Không tìm thấy cuộc trò chuyện: $threadId")

        val userMsg = ChatMessage(
            id = "msg_${UUID.randomUUID()}",
            threadId = threadId,
            senderId = "user",
            senderName = "Bạn",
            isUser = true,
            content = expandSlashSkill(userText.trim()),
            timestamp = System.currentTimeMillis(),
            attachments = attachments
        )
        db.insertMessage(userMsg)

        val allAgents = db.getAgents().associateBy { it.id }
        val participants = thread.agentIds.mapNotNull { allAgents[it] }
        if (participants.isEmpty()) {
            val sysErr = ChatMessage(
                id = "msg_${UUID.randomUUID()}",
                threadId = threadId,
                senderId = "system",
                senderName = "Hệ thống",
                isUser = false,
                content = "Phòng chat chưa có AI nào. Hãy thêm ít nhất 1 Agent để bắt đầu.",
                timestamp = System.currentTimeMillis()
            )
            db.insertMessage(sysErr)
            return@withContext listOf(sysErr)
        }

        val targetAgents = selectRespondingAgents(thread, participants, userText)
        val produced = mutableListOf<ChatMessage>()

        for (agent in targetAgents) {
            val msg = runSingleAgentTurn(
                thread = thread,
                agent = agent,
                groupParticipants = participants,
                onStreamUpdate = onStreamUpdate,
                externalApproval = requestApproval
            )
            produced += msg
        }

        produced
    }


    private fun expandSlashSkill(raw: String): String {
        if (!raw.startsWith("/")) return raw
        val firstSpace = raw.indexOf(' ')
        val token = (if (firstSpace > 0) raw.substring(1, firstSpace) else raw.substring(1)).trim().lowercase()
        val rest = if (firstSpace > 0) raw.substring(firstSpace + 1).trim() else ""
        val matched = features.getSkills(onlyEnabled = false).firstOrNull { skill ->
            val slug = skill.name.lowercase().replace(Regex("[^a-z0-9]+"), "-")
            skill.id.lowercase() == token || slug == token || skill.name.lowercase() == token
        } ?: return raw
        return buildString {
            append("[Skill: ${matched.name}]\n")
            append(matched.promptTemplate)
            if (rest.isNotEmpty()) append("\n\nYêu cầu: ").append(rest)
        }
    }

    private fun selectRespondingAgents(
        thread: ChatThread,
        participants: List<AgentProfile>,
        userText: String
    ): List<AgentProfile> {
        if (!thread.isGroup || participants.size <= 1) return participants
        val lower = userText.lowercase()
        val mentioned = participants.filter { agent ->
            lower.contains("@${agent.name.lowercase()}") ||
                lower.contains("@${agent.name.lowercase().replace(" ", "")}")
        }
        return if (mentioned.isNotEmpty()) mentioned else participants
    }

    private suspend fun runSingleAgentTurn(
        thread: ChatThread,
        agent: AgentProfile,
        groupParticipants: List<AgentProfile>,
        onStreamUpdate: ((StreamingMessageState) -> Unit)?,
        externalApproval: (suspend (String) -> Boolean)?
    ): ChatMessage {
        val provider = db.getProvider(agent.providerId)
            ?: db.getProviders().firstOrNull()
            ?: return persistErrorMessage(
                thread.id,
                agent,
                "Không tìm thấy cấu hình API Provider (${agent.providerId}). Hãy kiểm tra tab Cài đặt."
            )

        val tools = workspaceTools() + if (agent.shellMode == ShellMode.OFF) emptyList() else nativeShellTools()
        val conversation = buildLlmHistory(thread, agent, groupParticipants)

        val recordedTools = mutableListOf<ToolCallRecord>()
        val finalTextBuilder = StringBuilder()

        fun emitStream(partial: String, running: Boolean = true) {
            val state = StreamingMessageState(
                threadId = thread.id,
                agentId = agent.id,
                agentName = agent.name,
                partialContent = partial,
                activeToolCalls = recordedTools.toList(),
                isRunning = running
            )
            _streamingState.value = if (running) state else null
            onStreamUpdate?.invoke(state)
        }

        emitStream("", running = true)

        try {
            var iteration = 0
            while (iteration < MAX_TOOL_ITERATIONS) {
                iteration++
                val roundText = StringBuilder()

                val response = llmClient.streamChat(
                    provider = provider,
                    model = agent.model.ifBlank { provider.defaultModel },
                    messages = conversation,
                    tools = tools,
                    onDelta = { delta ->
                        roundText.append(delta)
                        val combined = if (finalTextBuilder.isEmpty()) {
                            roundText.toString()
                        } else {
                            finalTextBuilder.toString() + "\n\n" + roundText.toString()
                        }
                        emitStream(combined, running = true)
                    }
                )

                val promptChars = conversation.sumOf { it.content.length }
                val completionChars = response.content.length + response.toolCalls.sumOf { it.argumentsJson.length }
                runCatching {
                    features.recordUsage(
                        UsageRecord(
                            id = "use_${UUID.randomUUID().toString().take(10)}",
                            providerId = provider.id,
                            model = agent.model.ifBlank { provider.defaultModel },
                            promptTokens = (promptChars / 4).coerceAtLeast(1),
                            completionTokens = (completionChars / 4).coerceAtLeast(1),
                            timestamp = System.currentTimeMillis()
                        )
                    )
                }

                if (response.content.isNotBlank()) {
                    if (finalTextBuilder.isNotEmpty()) finalTextBuilder.append("\n\n")
                    finalTextBuilder.append(response.content.trim())
                }

                if (response.toolCalls.isEmpty()) {
                    break
                }

                // Append assistant message with tool_calls to conversation
                conversation += LlmMessage(
                    role = "assistant",
                    content = response.content,
                    toolCalls = response.toolCalls
                )

                // Execute each tool call and feed results back
                for (tc in response.toolCalls) {
                    val pendingRec = ToolCallRecord(
                        id = tc.id,
                        name = tc.name,
                        argsJson = tc.argumentsJson,
                        status = "running"
                    )
                    recordedTools += pendingRec
                    emitStream(finalTextBuilder.toString(), running = true)

                    val completedRec = executeTool(
                        threadId = thread.id,
                        agent = agent,
                        toolCall = tc,
                        externalApproval = externalApproval
                    )

                    val idx = recordedTools.indexOfLast { it.id == tc.id }
                    if (idx >= 0) recordedTools[idx] = completedRec
                    emitStream(finalTextBuilder.toString(), running = true)

                    conversation += LlmMessage(
                        role = "tool",
                        toolCallId = tc.id,
                        name = tc.name,
                        content = completedRec.output.orEmpty().take(MAX_TOOL_OUTPUT_CHARS)
                    )
                }
            }

            val finalContent = finalTextBuilder.toString().ifBlank {
                if (recordedTools.isNotEmpty()) "Đã hoàn thành chạy ${recordedTools.size} công cụ." else "(Không có phản hồi)"
            }

            val assistantMsg = ChatMessage(
                id = "msg_${UUID.randomUUID()}",
                threadId = thread.id,
                senderId = agent.id,
                senderName = agent.name,
                isUser = false,
                content = finalContent,
                toolCalls = recordedTools.toList(),
                timestamp = System.currentTimeMillis()
            )
            db.insertMessage(assistantMsg)
            emitStream(finalContent, running = false)
            return assistantMsg
        } catch (ce: CancellationException) {
            _streamingState.value = null
            _pendingApproval.value = null
            throw ce
        } catch (e: Exception) {
            val errMsg = persistErrorMessage(
                thread.id,
                agent,
                "Lỗi khi gọi ${provider.name}: ${e.message ?: e.javaClass.simpleName}",
                recordedTools.toList()
            )
            emitStream(errMsg.content, running = false)
            return errMsg
        }
    }

    private fun persistErrorMessage(
        threadId: String,
        agent: AgentProfile,
        errorText: String,
        toolCalls: List<ToolCallRecord> = emptyList()
    ): ChatMessage {
        val msg = ChatMessage(
            id = "msg_${UUID.randomUUID()}",
            threadId = threadId,
            senderId = agent.id,
            senderName = agent.name,
            isUser = false,
            content = errorText,
            toolCalls = toolCalls,
            timestamp = System.currentTimeMillis()
        )
        db.insertMessage(msg)
        return msg
    }

    private fun buildLlmHistory(
        thread: ChatThread,
        agent: AgentProfile,
        participants: List<AgentProfile>
    ): MutableList<LlmMessage> {
        val list = mutableListOf<LlmMessage>()

        val sysPrompt = buildString {
            append(agent.systemPrompt.trim())
            if (thread.isGroup) {
                val others = participants.filter { it.id != agent.id }.joinToString(", ") { "${it.name} (${it.role})" }
                append("\n\nBạn đang ở trong phòng chat nhóm '${thread.title}' cùng với: $others. ")
                append("Hãy trả lời đúng vai trò '${agent.role}' của bạn, không lặp lại nội dung đồng đội đã nói.")
            }
            when (agent.shellMode) {
                ShellMode.AUTO -> append("\n\nBạn có quyền chạy trực tiếp các tool Linux Shell/Terminal/File trên máy Android này.")
                ShellMode.ASK -> append("\n\nBạn có tool Linux Shell/Terminal/File trên máy Android này; lệnh chạy shell/ghi file sẽ hiện thẻ để người dùng bấm Duyệt.")
                ShellMode.OFF -> append("\n\nQuyền chạy Shell hiện đang tắt cho bạn.")
            }
            val aboutMe = features.getAboutMe().trim()
            if (aboutMe.isNotEmpty()) {
                append("\n\n## Hồ sơ chủ nhân (About Me)\n").append(aboutMe)
            }
            val memories = features.getMemories(agent.id).take(15)
            if (memories.isNotEmpty()) {
                append("\n\n## Bộ nhớ đã lưu (Memory)\n")
                memories.forEach { m -> append("- [${m.scope}] ${m.content}\n") }
            }
            val activeSkills = features.getSkills(onlyEnabled = true)
            if (activeSkills.isNotEmpty()) {
                append("\n\n## Kỹ năng đang bật (Skills)\n")
                activeSkills.forEach { s -> append("- ${s.name}: ${s.promptTemplate}\n") }
            }
        }
        list += LlmMessage(role = "system", content = sysPrompt)

        val history = db.getMessages(thread.id, limit = 40)
        for (m in history) {
            if (m.isUser) {
                list += LlmMessage(role = "user", content = m.content, attachments = m.attachments)
            } else if (m.senderId == agent.id) {
                list += LlmMessage(role = "assistant", content = m.content)
            } else {
                // In group chats, show other agents' replies as user-side context with their name
                list += LlmMessage(role = "user", content = "[${m.senderName}]: ${m.content}")
            }
        }
        return list
    }

    private suspend fun executeTool(
        threadId: String,
        agent: AgentProfile,
        toolCall: LlmToolCall,
        externalApproval: (suspend (String) -> Boolean)?
    ): ToolCallRecord {
        val args = runCatching { JSONObject(toolCall.argumentsJson) }.getOrDefault(JSONObject())

        when (toolCall.name) {
            "memory_save" -> {
                val content = args.optString("content", "").trim()
                val shared = args.optBoolean("shared", true)
                if (content.isEmpty()) {
                    return ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, "Thiếu nội dung memory.", -1, "error")
                }
                val fact = MemoryFact(
                    id = "mem_${UUID.randomUUID().toString().take(8)}",
                    scope = if (shared) "shared" else agent.id,
                    content = content,
                    updatedAt = System.currentTimeMillis()
                )
                features.upsertMemory(fact)
                return ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, "Đã lưu vào bộ nhớ (${fact.scope}): $content", 0, "done")
            }
            "memory_list" -> {
                val items = features.getMemories(agent.id)
                val out = if (items.isEmpty()) "(chưa có bộ nhớ nào)" else items.joinToString("\n") { "- [${it.scope}] ${it.content}" }
                return ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, out, 0, "done")
            }
            "task_upsert" -> {
                val title = args.optString("title", "").trim()
                val status = args.optString("status", "in_progress").trim()
                val notes = args.optString("notes", "")
                val id = args.optString("id", "").ifBlank { "task_${UUID.randomUUID().toString().take(8)}" }
                if (title.isEmpty()) {
                    return ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, "Thiếu title cho task.", -1, "error")
                }
                features.upsertTask(TaskItem(id = id, title = title, status = status, agentId = agent.id, notes = notes, updatedAt = System.currentTimeMillis()))
                return ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, "Đã cập nhật task [$id] ($status): $title", 0, "done")
            }
            "task_list" -> {
                val items = features.getTasks()
                val out = if (items.isEmpty()) "(chưa có task nào)" else items.joinToString("\n") { "- [${it.id}] (${it.status}) ${it.title}" }
                return ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, out, 0, "done")
            }
            "web_fetch" -> {
                val url = args.optString("url", "").trim()
                val maxChars = args.optInt("max_chars", 10_000).coerceIn(500, 24_000)
                if (url.isEmpty()) {
                    return ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, "Thiếu URL.", -1, "error")
                }
                return try {
                    val body = llmClient.fetchUrl(url, maxChars)
                    ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, body.ifEmpty { "(trang trống)" }, 0, "done")
                } catch (e: Exception) {
                    ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, "Lỗi web_fetch: ${e.message}", -1, "error")
                }
            }
            "web_search" -> {
                val query = args.optString("query", "").trim()
                val maxResults = args.optInt("max_results", 5).coerceIn(1, 10)
                if (query.isEmpty()) {
                    return ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, "Thiếu từ khóa tìm kiếm.", -1, "error")
                }
                return try {
                    val res = llmClient.searchWeb(query, maxResults)
                    ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, res, 0, "done")
                } catch (e: Exception) {
                    ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, "Lỗi web_search: ${e.message}", -1, "error")
                }
            }
        }

        if (agent.shellMode == ShellMode.OFF) {
            return ToolCallRecord(
                id = toolCall.id,
                name = toolCall.name,
                argsJson = toolCall.argumentsJson,
                output = "Quyền Shell đang bị tắt cho agent ${agent.name}.",
                exitCode = -1,
                status = "denied"
            )
        }

        return try {
            when (toolCall.name) {
                "shell_exec" -> {
                    val cmd = args.optString("command", "").trim()
                    val cwd = args.optString("cwd", "").ifBlank { null }
                    val timeoutMs = args.optLong("timeout_ms", 30_000L).coerceIn(1_000L, 120_000L)
                    if (cmd.isEmpty()) {
                        return ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, "Thiếu tham số command", -1, "error")
                    }
                    if (!checkApproval(threadId, agent, toolCall.name, cmd, "Chạy lệnh Shell", externalApproval)) {
                        return ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, "Người dùng đã từ chối lệnh này.", -1, "denied")
                    }
                    val res = shell.exec(command = cmd, cwd = cwd, timeoutMs = timeoutMs)
                    val combined = buildString {
                        if (res.stdout.isNotEmpty()) append(res.stdout)
                        if (res.stderr.isNotEmpty()) {
                            if (isNotEmpty()) append("\n")
                            append("[stderr]\n").append(res.stderr)
                        }
                        if (res.timedOut) {
                            if (isNotEmpty()) append("\n")
                            append("[timed out sau ${timeoutMs}ms]")
                        }
                        if (isEmpty()) append("(không có output, exitCode=${res.exitCode})")
                    }
                    ToolCallRecord(
                        id = toolCall.id,
                        name = toolCall.name,
                        argsJson = toolCall.argumentsJson,
                        output = combined,
                        exitCode = res.exitCode,
                        status = if (res.ok) "done" else "error"
                    )
                }

                "terminal_create" -> {
                    val cwd = args.optString("cwd", "").ifBlank { null }
                    val sessionId = shell.createSession(cwd)
                    ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, "Đã tạo phiên terminal: $sessionId", 0, "done")
                }

                "terminal_write" -> {
                    val sessionId = args.optString("session_id", "").trim()
                    val input = args.optString("input", "")
                    if (!checkApproval(threadId, agent, toolCall.name, input.trim(), "Gửi lệnh vào Terminal $sessionId", externalApproval)) {
                        return ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, "Người dùng đã từ chối gửi lệnh vào Terminal.", -1, "denied")
                    }
                    shell.writeSession(sessionId, input)
                    ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, "Đã gửi input vào phiên $sessionId", 0, "done")
                }

                "terminal_read" -> {
                    val sessionId = args.optString("session_id", "").trim()
                    val tailChars = args.optInt("tail_chars", 8192).coerceIn(256, 32768)
                    val out = shell.readSession(sessionId, tailChars)
                    ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, out.ifEmpty { "(buffer trống)" }, 0, "done")
                }

                "terminal_kill" -> {
                    val sessionId = args.optString("session_id", "").trim()
                    shell.killSession(sessionId)
                    ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, "Đã đóng phiên terminal $sessionId", 0, "done")
                }

                "file_read" -> {
                    val path = args.optString("path", "").trim()
                    val content = shell.readFile(path)
                    ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, content, 0, "done")
                }

                "file_write" -> {
                    val path = args.optString("path", "").trim()
                    val content = args.optString("content", "")
                    if (!checkApproval(threadId, agent, toolCall.name, "write $path (${content.length} chars)", "Ghi file $path", externalApproval)) {
                        return ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, "Người dùng đã từ chối ghi file.", -1, "denied")
                    }
                    shell.writeFile(path, content)
                    ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, "Đã ghi ${content.length} ký tự vào $path", 0, "done")
                }

                "file_list" -> {
                    val path = args.optString("path", ".").trim()
                    val entries = shell.listFiles(path)
                    val out = if (entries.isEmpty()) "(thư mục trống)" else entries.joinToString("\n")
                    ToolCallRecord(toolCall.id, toolCall.name, toolCall.argumentsJson, out, 0, "done")
                }

                else -> ToolCallRecord(
                    id = toolCall.id,
                    name = toolCall.name,
                    argsJson = toolCall.argumentsJson,
                    output = "Tool không được hỗ trợ: ${toolCall.name}",
                    exitCode = -1,
                    status = "error"
                )
            }
        } catch (e: Exception) {
            ToolCallRecord(
                id = toolCall.id,
                name = toolCall.name,
                argsJson = toolCall.argumentsJson,
                output = "Lỗi thực thi ${toolCall.name}: ${e.message ?: e.javaClass.simpleName}",
                exitCode = -1,
                status = "error"
            )
        }
    }

    private suspend fun checkApproval(
        threadId: String,
        agent: AgentProfile,
        toolName: String,
        command: String,
        summary: String,
        externalApproval: (suspend (String) -> Boolean)?
    ): Boolean {
        if (agent.shellMode == ShellMode.AUTO) return true
        if (agent.shellMode == ShellMode.OFF) return false
        if (toolName == "shell_exec" && features.matchesAlwaysAllow(command)) return true

        if (externalApproval != null) {
            return externalApproval(command)
        }

        val approvalId = "apr_${UUID.randomUUID()}"
        val deferred = CompletableDeferred<Boolean>()
        approvalWaiters[approvalId] = deferred
        _pendingApproval.value = PendingShellApproval(
            id = approvalId,
            threadId = threadId,
            agentName = agent.name,
            toolName = toolName,
            command = command,
            summary = summary
        )
        return try {
            deferred.await()
        } finally {
            approvalWaiters.remove(approvalId)
            if (_pendingApproval.value?.id == approvalId) {
                _pendingApproval.value = null
            }
        }
    }

    private fun nativeShellTools(): List<LlmToolDef> = listOf(
        LlmToolDef(
            name = "shell_exec",
            description = "Run a Linux shell command directly on this Android device (Termux bash / /system/bin/sh) and return stdout, stderr, and exitCode.",
            parametersSchema = JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("command", JSONObject().put("type", "string").put("description", "Shell command to execute"))
                    put("cwd", JSONObject().put("type", "string").put("description", "Optional working directory"))
                    put("timeout_ms", JSONObject().put("type", "integer").put("description", "Timeout in milliseconds (default 30000)"))
                })
                put("required", JSONArray().put("command"))
            }
        ),
        LlmToolDef(
            name = "terminal_create",
            description = "Create a new persistent interactive PTY terminal session and return its session_id.",
            parametersSchema = JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("cwd", JSONObject().put("type", "string").put("description", "Optional starting directory"))
                })
            }
        ),
        LlmToolDef(
            name = "terminal_write",
            description = "Write command or keystrokes into an active PTY terminal session (append \\n to execute).",
            parametersSchema = JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("session_id", JSONObject().put("type", "string"))
                    put("input", JSONObject().put("type", "string"))
                })
                put("required", JSONArray().put("session_id").put("input"))
            }
        ),
        LlmToolDef(
            name = "terminal_read",
            description = "Read recent output from an active PTY terminal session.",
            parametersSchema = JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("session_id", JSONObject().put("type", "string"))
                    put("tail_chars", JSONObject().put("type", "integer"))
                })
                put("required", JSONArray().put("session_id"))
            }
        ),
        LlmToolDef(
            name = "terminal_kill",
            description = "Terminate and close an active PTY terminal session.",
            parametersSchema = JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("session_id", JSONObject().put("type", "string"))
                })
                put("required", JSONArray().put("session_id"))
            }
        ),
        LlmToolDef(
            name = "file_read",
            description = "Read a text file from the Android workspace or filesystem.",
            parametersSchema = JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("path", JSONObject().put("type", "string"))
                })
                put("required", JSONArray().put("path"))
            }
        ),
        LlmToolDef(
            name = "file_write",
            description = "Write or overwrite a text file in the Android workspace.",
            parametersSchema = JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("path", JSONObject().put("type", "string"))
                    put("content", JSONObject().put("type", "string"))
                })
                put("required", JSONArray().put("path").put("content"))
            }
        ),
        LlmToolDef(
            name = "file_list",
            description = "List files and directories inside a path.",
            parametersSchema = JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("path", JSONObject().put("type", "string"))
                })
                put("required", JSONArray().put("path"))
            }
        )
    )


    suspend fun runRoutineNow(
        routineId: String,
        onStreamUpdate: ((StreamingMessageState) -> Unit)? = null,
        requestApproval: (suspend (cmd: String) -> Boolean)? = null
    ): List<ChatMessage> {
        val routine = features.getRoutines().firstOrNull { it.id == routineId }
            ?: throw IllegalArgumentException("Không tìm thấy routine: $routineId")
        features.markRoutineRun(routine.id)
        return runUserTurn(
            threadId = routine.threadId,
            userText = "[Routine: ${routine.name}] ${routine.prompt}",
            onStreamUpdate = onStreamUpdate,
            requestApproval = requestApproval
        )
    }

    private fun workspaceTools(): List<LlmToolDef> = listOf(
        LlmToolDef(
            name = "web_fetch",
            description = "Fetch a public web page URL and return its readable text content.",
            parametersSchema = JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("url", JSONObject().put("type", "string").put("description", "HTTP/HTTPS URL to fetch"))
                    put("max_chars", JSONObject().put("type", "integer").put("description", "Max characters to return (default 10000)"))
                })
                put("required", JSONArray().put("url"))
            }
        ),
        LlmToolDef(
            name = "web_search",
            description = "Search the public web for up-to-date information and return top titles, URLs, and snippets.",
            parametersSchema = JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("query", JSONObject().put("type", "string").put("description", "Search query"))
                    put("max_results", JSONObject().put("type", "integer").put("description", "Number of results (default 5)"))
                })
                put("required", JSONArray().put("query"))
            }
        ),
        LlmToolDef(
            name = "memory_save",
            description = "Save a durable fact or user preference to long-term Memory.",
            parametersSchema = JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("content", JSONObject().put("type", "string").put("description", "Fact to remember"))
                    put("shared", JSONObject().put("type", "boolean").put("description", "True for shared user memory across all agents"))
                })
                put("required", JSONArray().put("content"))
            }
        ),
        LlmToolDef(
            name = "memory_list",
            description = "List all saved Memory facts available to this agent.",
            parametersSchema = JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject())
            }
        ),
        LlmToolDef(
            name = "task_upsert",
            description = "Create or update a tracked task (queued, in_progress, done).",
            parametersSchema = JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("id", JSONObject().put("type", "string"))
                    put("title", JSONObject().put("type", "string"))
                    put("status", JSONObject().put("type", "string").put("enum", JSONArray().put("queued").put("in_progress").put("done")))
                    put("notes", JSONObject().put("type", "string"))
                })
                put("required", JSONArray().put("title"))
            }
        ),
        LlmToolDef(
            name = "task_list",
            description = "List all tracked tasks in the workspace.",
            parametersSchema = JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject())
            }
        )
    )

    companion object {
        private const val MAX_TOOL_ITERATIONS = 8
        private const val MAX_TOOL_OUTPUT_CHARS = 12_000
    }
}
