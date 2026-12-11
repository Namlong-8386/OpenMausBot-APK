package com.openmausbot.android.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

class MausDatabase(context: Context) : SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    private val _dataVersion = MutableStateFlow(0L)
    val dataVersion: StateFlow<Long> = _dataVersion.asStateFlow()

    private fun notifyChanged() {
        _dataVersion.value = _dataVersion.value + 1L
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE providers (
                id TEXT PRIMARY KEY,
                type TEXT NOT NULL,
                name TEXT NOT NULL,
                base_url TEXT NOT NULL,
                api_key TEXT NOT NULL,
                default_model TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE agents (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                role TEXT NOT NULL,
                system_prompt TEXT NOT NULL,
                provider_id TEXT NOT NULL,
                model TEXT NOT NULL,
                shell_mode TEXT NOT NULL,
                avatar_color INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE threads (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                is_group INTEGER NOT NULL,
                agent_ids_json TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE messages (
                id TEXT PRIMARY KEY,
                thread_id TEXT NOT NULL,
                sender_id TEXT NOT NULL,
                sender_name TEXT NOT NULL,
                is_user INTEGER NOT NULL,
                content TEXT NOT NULL,
                tool_calls_json TEXT NOT NULL,
                timestamp INTEGER NOT NULL,
                attachments_json TEXT NOT NULL DEFAULT '[]'
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_messages_thread_ts ON messages(thread_id, timestamp)")
        db.execSQL(
            """
            CREATE TABLE app_settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            )
            """.trimIndent()
        )

        seedDefaults(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching {
                db.execSQL("ALTER TABLE messages ADD COLUMN attachments_json TEXT NOT NULL DEFAULT '[]'")
            }
        }
    }

    private fun seedDefaults(db: SQLiteDatabase) {
        val defaultProviders = listOf(
            ProviderConfig(
                id = "grok",
                type = ProviderType.GROK,
                name = "Grok (xAI)",
                baseUrl = "https://api.x.ai/v1",
                apiKey = "",
                defaultModel = "grok-3-mini"
            ),
            ProviderConfig(
                id = "openai",
                type = ProviderType.OPENAI,
                name = "OpenAI",
                baseUrl = "https://api.openai.com/v1",
                apiKey = "",
                defaultModel = "gpt-4o-mini"
            ),
            ProviderConfig(
                id = "anthropic",
                type = ProviderType.ANTHROPIC,
                name = "Anthropic Claude",
                baseUrl = "https://api.anthropic.com/v1",
                apiKey = "",
                defaultModel = "claude-3-5-sonnet-latest"
            ),
            ProviderConfig(
                id = "deepseek",
                type = ProviderType.DEEPSEEK,
                name = "DeepSeek",
                baseUrl = "https://api.deepseek.com/v1",
                apiKey = "",
                defaultModel = "deepseek-chat"
            ),
            ProviderConfig(
                id = "openrouter",
                type = ProviderType.OPENROUTER,
                name = "OpenRouter",
                baseUrl = "https://openrouter.ai/api/v1",
                apiKey = "",
                defaultModel = "openai/gpt-4o-mini"
            ),
            ProviderConfig(
                id = "gemini",
                type = ProviderType.GEMINI,
                name = "Google Gemini",
                baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
                apiKey = "",
                defaultModel = "gemini-2.5-flash"
            ),
            ProviderConfig(
                id = "ollama",
                type = ProviderType.OLLAMA,
                name = "Ollama (Local)",
                baseUrl = "http://127.0.0.1:11434/v1",
                apiKey = "ollama",
                defaultModel = "qwen2.5-coder:7b"
            )
        )
        defaultProviders.forEach { insertProviderInternal(db, it) }

        val starterAgents = listOf(
            AgentProfile(
                id = "agent-grok-lead",
                name = "Grok Lead",
                role = "Trợ lý điều phối & giải quyết việc tổng hợp",
                systemPrompt = "Bạn là Grok Lead trong OpenMausBot Native trên Android. Trả lời ngắn gọn, rõ ràng bằng tiếng Việt (hoặc ngôn ngữ người dùng dùng). Khi cần kiểm tra hệ thống, chạy lệnh hoặc đọc/ghi file trên điện thoại, hãy dùng các công cụ shell/file được cấp.",
                providerId = "grok",
                model = "grok-3-mini",
                shellMode = ShellMode.ASK,
                avatarColor = 0xFF4F46E5
            ),
            AgentProfile(
                id = "agent-coder-shell",
                name = "Coder Shell",
                role = "Kỹ sư lập trình, Linux Terminal & tự động hóa",
                systemPrompt = "Bạn là Coder Shell, chuyên gia lập trình và vận hành Linux Terminal ngay trên Android (môi trường Termux/bash). Luôn kiểm tra thực tế bằng tool shell_exec hoặc file_read/file_write trước khi kết luận. Trả lời ngắn gọn, chính xác.",
                providerId = "grok",
                model = "grok-3-mini",
                shellMode = ShellMode.ASK,
                avatarColor = 0xFF059669
            ),
            AgentProfile(
                id = "agent-researcher",
                name = "Researcher",
                role = "Phân tích kiến trúc, viết tài liệu & phản biện",
                systemPrompt = "Bạn là Researcher trong OpenMausBot. Nhiệm vụ của bạn là phân tích vấn đề sâu sắc, so sánh phương án, tìm rủi ro và tóm tắt có cấu trúc rõ ràng.",
                providerId = "grok",
                model = "grok-3-mini",
                shellMode = ShellMode.OFF,
                avatarColor = 0xFFD97706
            )
        )
        starterAgents.forEach { insertAgentInternal(db, it) }

        val now = System.currentTimeMillis()
        val starterThreads = listOf(
            ChatThread(
                id = "thread-group-team",
                title = "Phòng Team AI",
                isGroup = true,
                agentIds = listOf("agent-grok-lead", "agent-coder-shell", "agent-researcher"),
                updatedAt = now
            ),
            ChatThread(
                id = "thread-grok-lead",
                title = "Grok Lead",
                isGroup = false,
                agentIds = listOf("agent-grok-lead"),
                updatedAt = now - 1000L
            ),
            ChatThread(
                id = "thread-coder-shell",
                title = "Coder Shell",
                isGroup = false,
                agentIds = listOf("agent-coder-shell"),
                updatedAt = now - 2000L
            )
        )
        starterThreads.forEach { insertThreadInternal(db, it) }

        insertSettingInternal(db, KEY_DEFAULT_SHELL_MODE, ShellMode.ASK.name)
    }

    // ---- Providers ----

    private fun insertProviderInternal(db: SQLiteDatabase, p: ProviderConfig) {
        val cv = ContentValues().apply {
            put("id", p.id)
            put("type", p.type.name)
            put("name", p.name)
            put("base_url", p.baseUrl)
            put("api_key", p.apiKey)
            put("default_model", p.defaultModel)
        }
        db.insertWithOnConflict("providers", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getProviders(): List<ProviderConfig> {
        val list = mutableListOf<ProviderConfig>()
        readableDatabase.rawQuery(
            "SELECT id, type, name, base_url, api_key, default_model FROM providers ORDER BY rowid ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val type = runCatching { ProviderType.valueOf(c.getString(1)) }.getOrDefault(ProviderType.CUSTOM)
                list += ProviderConfig(
                    id = c.getString(0),
                    type = type,
                    name = c.getString(2),
                    baseUrl = c.getString(3),
                    apiKey = c.getString(4),
                    defaultModel = c.getString(5)
                )
            }
        }
        return list
    }

    fun getProvider(id: String): ProviderConfig? {
        readableDatabase.rawQuery(
            "SELECT id, type, name, base_url, api_key, default_model FROM providers WHERE id = ? LIMIT 1",
            arrayOf(id)
        ).use { c ->
            if (c.moveToFirst()) {
                val type = runCatching { ProviderType.valueOf(c.getString(1)) }.getOrDefault(ProviderType.CUSTOM)
                return ProviderConfig(
                    id = c.getString(0),
                    type = type,
                    name = c.getString(2),
                    baseUrl = c.getString(3),
                    apiKey = c.getString(4),
                    defaultModel = c.getString(5)
                )
            }
        }
        return null
    }

    fun upsertProvider(provider: ProviderConfig) {
        insertProviderInternal(writableDatabase, provider)
        notifyChanged()
    }

    fun deleteProvider(id: String) {
        writableDatabase.delete("providers", "id = ?", arrayOf(id))
        notifyChanged()
    }

    // ---- Agents ----

    private fun insertAgentInternal(db: SQLiteDatabase, a: AgentProfile) {
        val cv = ContentValues().apply {
            put("id", a.id)
            put("name", a.name)
            put("role", a.role)
            put("system_prompt", a.systemPrompt)
            put("provider_id", a.providerId)
            put("model", a.model)
            put("shell_mode", a.shellMode.name)
            put("avatar_color", a.avatarColor)
        }
        db.insertWithOnConflict("agents", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getAgents(): List<AgentProfile> {
        val list = mutableListOf<AgentProfile>()
        readableDatabase.rawQuery(
            "SELECT id, name, role, system_prompt, provider_id, model, shell_mode, avatar_color FROM agents ORDER BY rowid ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val mode = runCatching { ShellMode.valueOf(c.getString(6)) }.getOrDefault(ShellMode.ASK)
                list += AgentProfile(
                    id = c.getString(0),
                    name = c.getString(1),
                    role = c.getString(2),
                    systemPrompt = c.getString(3),
                    providerId = c.getString(4),
                    model = c.getString(5),
                    shellMode = mode,
                    avatarColor = c.getLong(7)
                )
            }
        }
        return list
    }

    fun getAgent(id: String): AgentProfile? {
        readableDatabase.rawQuery(
            "SELECT id, name, role, system_prompt, provider_id, model, shell_mode, avatar_color FROM agents WHERE id = ? LIMIT 1",
            arrayOf(id)
        ).use { c ->
            if (c.moveToFirst()) {
                val mode = runCatching { ShellMode.valueOf(c.getString(6)) }.getOrDefault(ShellMode.ASK)
                return AgentProfile(
                    id = c.getString(0),
                    name = c.getString(1),
                    role = c.getString(2),
                    systemPrompt = c.getString(3),
                    providerId = c.getString(4),
                    model = c.getString(5),
                    shellMode = mode,
                    avatarColor = c.getLong(7)
                )
            }
        }
        return null
    }

    fun upsertAgent(agent: AgentProfile) {
        insertAgentInternal(writableDatabase, agent)
        notifyChanged()
    }

    fun deleteAgent(id: String) {
        writableDatabase.delete("agents", "id = ?", arrayOf(id))
        notifyChanged()
    }

    // ---- Threads ----

    private fun insertThreadInternal(db: SQLiteDatabase, t: ChatThread) {
        val idsJson = JSONArray().apply { t.agentIds.forEach { put(it) } }.toString()
        val cv = ContentValues().apply {
            put("id", t.id)
            put("title", t.title)
            put("is_group", if (t.isGroup) 1 else 0)
            put("agent_ids_json", idsJson)
            put("updated_at", t.updatedAt)
        }
        db.insertWithOnConflict("threads", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getThreads(): List<ChatThread> {
        val list = mutableListOf<ChatThread>()
        readableDatabase.rawQuery(
            "SELECT id, title, is_group, agent_ids_json, updated_at FROM threads ORDER BY updated_at DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list += ChatThread(
                    id = c.getString(0),
                    title = c.getString(1),
                    isGroup = c.getInt(2) != 0,
                    agentIds = parseStringList(c.getString(3)),
                    updatedAt = c.getLong(4)
                )
            }
        }
        return list
    }

    fun getThread(id: String): ChatThread? {
        readableDatabase.rawQuery(
            "SELECT id, title, is_group, agent_ids_json, updated_at FROM threads WHERE id = ? LIMIT 1",
            arrayOf(id)
        ).use { c ->
            if (c.moveToFirst()) {
                return ChatThread(
                    id = c.getString(0),
                    title = c.getString(1),
                    isGroup = c.getInt(2) != 0,
                    agentIds = parseStringList(c.getString(3)),
                    updatedAt = c.getLong(4)
                )
            }
        }
        return null
    }

    fun upsertThread(thread: ChatThread) {
        insertThreadInternal(writableDatabase, thread)
        notifyChanged()
    }

    fun touchThread(threadId: String, updatedAt: Long = System.currentTimeMillis()) {
        val cv = ContentValues().apply { put("updated_at", updatedAt) }
        writableDatabase.update("threads", cv, "id = ?", arrayOf(threadId))
        notifyChanged()
    }

    fun deleteThread(id: String) {
        writableDatabase.delete("messages", "thread_id = ?", arrayOf(id))
        writableDatabase.delete("threads", "id = ?", arrayOf(id))
        notifyChanged()
    }

    // ---- Messages ----

    fun getMessages(threadId: String, limit: Int = 200): List<ChatMessage> {
        val list = mutableListOf<ChatMessage>()
        readableDatabase.rawQuery(
            """
            SELECT id, thread_id, sender_id, sender_name, is_user, content, tool_calls_json, timestamp, attachments_json
            FROM messages
            WHERE thread_id = ?
            ORDER BY timestamp ASC
            LIMIT ?
            """.trimIndent(),
            arrayOf(threadId, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list += ChatMessage(
                    id = c.getString(0),
                    threadId = c.getString(1),
                    senderId = c.getString(2),
                    senderName = c.getString(3),
                    isUser = c.getInt(4) != 0,
                    content = c.getString(5),
                    toolCalls = parseToolCalls(c.getString(6)),
                    timestamp = c.getLong(7),
                    attachments = parseAttachments(c.getString(8))
                )
            }
        }
        return list
    }

    fun insertMessage(msg: ChatMessage) {
        val cv = ContentValues().apply {
            put("id", msg.id)
            put("thread_id", msg.threadId)
            put("sender_id", msg.senderId)
            put("sender_name", msg.senderName)
            put("is_user", if (msg.isUser) 1 else 0)
            put("content", msg.content)
            put("tool_calls_json", serializeToolCalls(msg.toolCalls))
            put("timestamp", msg.timestamp)
            put("attachments_json", serializeAttachments(msg.attachments))
        }
        writableDatabase.insertWithOnConflict("messages", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        val threadCv = ContentValues().apply { put("updated_at", msg.timestamp) }
        writableDatabase.update("threads", threadCv, "id = ?", arrayOf(msg.threadId))
        notifyChanged()
    }

    fun updateMessage(msg: ChatMessage) {
        insertMessage(msg)
    }

    fun deleteMessagesForThread(threadId: String) {
        writableDatabase.delete("messages", "thread_id = ?", arrayOf(threadId))
        notifyChanged()
    }

    // ---- Settings ----

    private fun insertSettingInternal(db: SQLiteDatabase, key: String, value: String) {
        val cv = ContentValues().apply {
            put("key", key)
            put("value", value)
        }
        db.insertWithOnConflict("app_settings", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getSetting(key: String, defaultValue: String = ""): String {
        readableDatabase.rawQuery(
            "SELECT value FROM app_settings WHERE key = ? LIMIT 1",
            arrayOf(key)
        ).use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        return defaultValue
    }

    fun setSetting(key: String, value: String) {
        insertSettingInternal(writableDatabase, key, value)
        notifyChanged()
    }


    fun getThreadsForAgent(agentId: String): List<ChatThread> {
        return getThreads().filter { !it.isGroup && it.agentIds.contains(agentId) }
    }

    fun createThreadForAgent(agentId: String, title: String? = null): ChatThread {
        val agent = getAgent(agentId)
        val count = getThreadsForAgent(agentId).size + 1
        val threadTitle = title?.takeIf { it.isNotBlank() }
            ?: "${agent?.name ?: "Chat"} #$count"
        val thread = ChatThread(
            id = "thread_${java.util.UUID.randomUUID().toString().take(8)}",
            title = threadTitle,
            isGroup = false,
            agentIds = listOf(agentId),
            updatedAt = System.currentTimeMillis()
        )
        upsertThread(thread)
        return thread
    }

    fun searchMessages(query: String, threadId: String? = null, limit: Int = 50): List<ChatMessage> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val list = mutableListOf<ChatMessage>()
        val like = "%$q%"
        val (sql, args) = if (threadId.isNullOrBlank()) {
            Pair(
                "SELECT id, thread_id, sender_id, sender_name, is_user, content, tool_calls_json, timestamp, attachments_json FROM messages WHERE content LIKE ? OR sender_name LIKE ? ORDER BY timestamp DESC LIMIT ?",
                arrayOf(like, like, limit.toString())
            )
        } else {
            Pair(
                "SELECT id, thread_id, sender_id, sender_name, is_user, content, tool_calls_json, timestamp, attachments_json FROM messages WHERE thread_id = ? AND (content LIKE ? OR sender_name LIKE ?) ORDER BY timestamp DESC LIMIT ?",
                arrayOf(threadId, like, like, limit.toString())
            )
        }
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                list += ChatMessage(
                    id = c.getString(0),
                    threadId = c.getString(1),
                    senderId = c.getString(2),
                    senderName = c.getString(3),
                    isUser = c.getInt(4) != 0,
                    content = c.getString(5),
                    toolCalls = parseToolCalls(c.getString(6)),
                    timestamp = c.getLong(7),
                    attachments = parseAttachments(c.getString(8))
                )
            }
        }
        return list
    }

    private fun serializeAttachments(items: List<AttachmentItem>): String {
        val arr = JSONArray()
        for (a in items) {
            arr.put(JSONObject().apply {
                put("id", a.id)
                put("name", a.name)
                put("mimeType", a.mimeType)
                put("localPath", a.localPath)
                if (a.base64Data != null) put("base64Data", a.base64Data)
                if (a.textPreview != null) put("textPreview", a.textPreview)
            })
        }
        return arr.toString()
    }

    private fun parseAttachments(json: String?): List<AttachmentItem> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                AttachmentItem(
                    id = obj.optString("id"),
                    name = obj.optString("name"),
                    mimeType = obj.optString("mimeType", "application/octet-stream"),
                    localPath = obj.optString("localPath", ""),
                    base64Data = if (obj.has("base64Data") && !obj.isNull("base64Data")) obj.optString("base64Data") else null,
                    textPreview = if (obj.has("textPreview") && !obj.isNull("textPreview")) obj.optString("textPreview") else null
                )
            }
        }.getOrDefault(emptyList())
    }

    // ---- JSON helpers ----

    private fun parseStringList(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }
        }.getOrDefault(emptyList())
    }

    private fun serializeToolCalls(calls: List<ToolCallRecord>): String {
        val arr = JSONArray()
        for (tc in calls) {
            arr.put(
                JSONObject().apply {
                    put("id", tc.id)
                    put("name", tc.name)
                    put("argsJson", tc.argsJson)
                    if (tc.output != null) put("output", tc.output)
                    if (tc.exitCode != null) put("exitCode", tc.exitCode)
                    put("status", tc.status)
                }
            )
        }
        return arr.toString()
    }

    private fun parseToolCalls(json: String?): List<ToolCallRecord> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                ToolCallRecord(
                    id = obj.optString("id"),
                    name = obj.optString("name"),
                    argsJson = obj.optString("argsJson", "{}"),
                    output = if (obj.has("output") && !obj.isNull("output")) obj.optString("output") else null,
                    exitCode = if (obj.has("exitCode") && !obj.isNull("exitCode")) obj.optInt("exitCode") else null,
                    status = obj.optString("status", "pending")
                )
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val DB_NAME = "openmausbot_v2.db"
        private const val DB_VERSION = 2

        const val KEY_DEFAULT_SHELL_MODE = "default_shell_mode"
        const val KEY_WORKSPACE_DIR = "workspace_dir"

        @Volatile
        private var instance: MausDatabase? = null

        fun getInstance(context: Context): MausDatabase {
            return instance ?: synchronized(this) {
                instance ?: MausDatabase(context.applicationContext).also { instance = it }
            }
        }
    }
}
