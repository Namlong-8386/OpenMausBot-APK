package com.openmausbot.android.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Native storage for full OpenMausBot workspace features:
 * - Long-term Memory (shared + per-agent)
 * - Task Tracker
 * - Reusable Skills
 * - Scheduled Routines
 *
 * Uses the same SQLite database as [MausDatabase] with idempotent CREATE TABLE IF NOT EXISTS.
 */
class OpenMausFeaturesStore(private val dbHelper: MausDatabase) {

    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    init {
        ensureTables(dbHelper.writableDatabase)
    }

    private fun bump() {
        _version.value = _version.value + 1L
    }

    private fun ensureTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS memories (
                id TEXT PRIMARY KEY,
                scope TEXT NOT NULL,
                content TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS tasks (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                status TEXT NOT NULL,
                agent_id TEXT,
                notes TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS skills (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                description TEXT NOT NULL,
                prompt_template TEXT NOT NULL,
                enabled INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS routines (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                agent_id TEXT NOT NULL,
                thread_id TEXT NOT NULL,
                prompt TEXT NOT NULL,
                interval_minutes INTEGER NOT NULL,
                enabled INTEGER NOT NULL,
                last_run_at INTEGER NOT NULL
            )
            """.trimIndent()
        )


        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS always_allow_rules (
                id TEXT PRIMARY KEY,
                command_prefix TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS usage_logs (
                id TEXT PRIMARY KEY,
                provider_id TEXT NOT NULL,
                model TEXT NOT NULL,
                prompt_tokens INTEGER NOT NULL,
                completion_tokens INTEGER NOT NULL,
                timestamp INTEGER NOT NULL
            )
            """.trimIndent()
        )

        // Seed starter skills once if empty
        val hasSkills = db.rawQuery("SELECT COUNT(*) FROM skills", null).use { c ->
            c.moveToFirst() && c.getInt(0) > 0
        }
        if (!hasSkills) {
            val defaults = listOf(
                SkillItem(
                    id = "skill-shell-debug",
                    name = "Linux Shell & Debug",
                    description = "Kiểm tra môi trường Termux, chạy lệnh và chẩn đoán lỗi thực tế trước khi kết luận.",
                    promptTemplate = "Khi người dùng hỏi về file, mã nguồn, tiến trình hay hệ thống Android, ưu tiên dùng tool shell_exec/file_read để xác minh dữ liệu thật thay vì đoán.",
                    enabled = true
                ),
                SkillItem(
                    id = "skill-concise-vi",
                    name = "Trả lời ngắn gọn kiểu OpenMausBot",
                    description = "Đi thẳng vào kết quả, súc tích, không dài dòng mở bài.",
                    promptTemplate = "Trả lời thẳng vào trọng tâm, rõ ràng, dùng tiếng Việt tự nhiên và định dạng code block sạch sẽ khi có lệnh hoặc mã nguồn.",
                    enabled = true
                ),
                SkillItem(
                    id = "skill-memory-first",
                    name = "Tự ghi nhớ thông tin quan trọng",
                    description = "Lưu sở thích, dự án và ngữ cảnh dài hạn vào Memory bằng tool memory_save.",
                    promptTemplate = "Khi người dùng chia sẻ sở thích, mục tiêu dài hạn hoặc quy ước làm việc quan trọng, hãy chủ động gọi memory_save để ghi nhớ cho các phiên sau.",
                    enabled = true
                )
            )
            defaults.forEach { upsertSkillInternal(db, it) }
        }
    }

    // ---- Memories ----

    fun getMemories(scope: String? = null): List<MemoryFact> {
        val list = mutableListOf<MemoryFact>()
        val sql = if (scope == null) {
            "SELECT id, scope, content, updated_at FROM memories ORDER BY updated_at DESC"
        } else {
            "SELECT id, scope, content, updated_at FROM memories WHERE scope = ? OR scope = 'shared' ORDER BY updated_at DESC"
        }
        val args = if (scope == null) null else arrayOf(scope)
        dbHelper.readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                list += MemoryFact(
                    id = c.getString(0),
                    scope = c.getString(1),
                    content = c.getString(2),
                    updatedAt = c.getLong(3)
                )
            }
        }
        return list
    }

    fun upsertMemory(fact: MemoryFact) {
        val cv = ContentValues().apply {
            put("id", fact.id)
            put("scope", fact.scope)
            put("content", fact.content)
            put("updated_at", fact.updatedAt)
        }
        dbHelper.writableDatabase.insertWithOnConflict("memories", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        bump()
    }

    fun deleteMemory(id: String) {
        dbHelper.writableDatabase.delete("memories", "id = ?", arrayOf(id))
        bump()
    }

    // ---- Tasks ----

    fun getTasks(): List<TaskItem> {
        val list = mutableListOf<TaskItem>()
        dbHelper.readableDatabase.rawQuery(
            "SELECT id, title, status, agent_id, notes, updated_at FROM tasks ORDER BY updated_at DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list += TaskItem(
                    id = c.getString(0),
                    title = c.getString(1),
                    status = c.getString(2),
                    agentId = if (c.isNull(3)) null else c.getString(3),
                    notes = c.getString(4),
                    updatedAt = c.getLong(5)
                )
            }
        }
        return list
    }

    fun upsertTask(task: TaskItem) {
        val cv = ContentValues().apply {
            put("id", task.id)
            put("title", task.title)
            put("status", task.status)
            put("agent_id", task.agentId)
            put("notes", task.notes)
            put("updated_at", task.updatedAt)
        }
        dbHelper.writableDatabase.insertWithOnConflict("tasks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        bump()
    }

    fun deleteTask(id: String) {
        dbHelper.writableDatabase.delete("tasks", "id = ?", arrayOf(id))
        bump()
    }

    // ---- Skills ----

    private fun upsertSkillInternal(db: SQLiteDatabase, skill: SkillItem) {
        val cv = ContentValues().apply {
            put("id", skill.id)
            put("name", skill.name)
            put("description", skill.description)
            put("prompt_template", skill.promptTemplate)
            put("enabled", if (skill.enabled) 1 else 0)
        }
        db.insertWithOnConflict("skills", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getSkills(onlyEnabled: Boolean = false): List<SkillItem> {
        val list = mutableListOf<SkillItem>()
        val sql = if (onlyEnabled) {
            "SELECT id, name, description, prompt_template, enabled FROM skills WHERE enabled = 1 ORDER BY rowid ASC"
        } else {
            "SELECT id, name, description, prompt_template, enabled FROM skills ORDER BY rowid ASC"
        }
        dbHelper.readableDatabase.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                list += SkillItem(
                    id = c.getString(0),
                    name = c.getString(1),
                    description = c.getString(2),
                    promptTemplate = c.getString(3),
                    enabled = c.getInt(4) != 0
                )
            }
        }
        return list
    }

    fun upsertSkill(skill: SkillItem) {
        upsertSkillInternal(dbHelper.writableDatabase, skill)
        bump()
    }

    fun deleteSkill(id: String) {
        dbHelper.writableDatabase.delete("skills", "id = ?", arrayOf(id))
        bump()
    }

    // ---- Routines ----

    fun getRoutines(): List<RoutineItem> {
        val list = mutableListOf<RoutineItem>()
        dbHelper.readableDatabase.rawQuery(
            "SELECT id, name, agent_id, thread_id, prompt, interval_minutes, enabled, last_run_at FROM routines ORDER BY rowid DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list += RoutineItem(
                    id = c.getString(0),
                    name = c.getString(1),
                    agentId = c.getString(2),
                    threadId = c.getString(3),
                    prompt = c.getString(4),
                    intervalMinutes = c.getInt(5),
                    enabled = c.getInt(6) != 0,
                    lastRunAt = c.getLong(7)
                )
            }
        }
        return list
    }

    fun upsertRoutine(routine: RoutineItem) {
        val cv = ContentValues().apply {
            put("id", routine.id)
            put("name", routine.name)
            put("agent_id", routine.agentId)
            put("thread_id", routine.threadId)
            put("prompt", routine.prompt)
            put("interval_minutes", routine.intervalMinutes)
            put("enabled", if (routine.enabled) 1 else 0)
            put("last_run_at", routine.lastRunAt)
        }
        dbHelper.writableDatabase.insertWithOnConflict("routines", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        bump()
    }

    fun markRoutineRun(id: String, timestamp: Long = System.currentTimeMillis()) {
        val cv = ContentValues().apply { put("last_run_at", timestamp) }
        dbHelper.writableDatabase.update("routines", cv, "id = ?", arrayOf(id))
        bump()
    }

    fun deleteRoutine(id: String) {
        dbHelper.writableDatabase.delete("routines", "id = ?", arrayOf(id))
        bump()
    }

    // ---- About Me (matching server/about-me.ts) ----

    fun getAboutMe(): String = dbHelper.getSetting("about_me", "")

    fun setAboutMe(text: String) {
        dbHelper.setSetting("about_me", text)
        bump()
    }

    // ---- Always-Allow Shell Rules (matching server/always-allow.ts) ----

    fun getAlwaysAllowRules(): List<AlwaysAllowRule> {
        val list = mutableListOf<AlwaysAllowRule>()
        dbHelper.readableDatabase.rawQuery(
            "SELECT id, command_prefix, created_at FROM always_allow_rules ORDER BY created_at DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list += AlwaysAllowRule(c.getString(0), c.getString(1), c.getLong(2))
            }
        }
        return list
    }

    fun addAlwaysAllowRule(commandPrefix: String) {
        val clean = commandPrefix.trim()
        if (clean.isEmpty()) return
        val cv = ContentValues().apply {
            put("id", "rule_${clean.hashCode()}")
            put("command_prefix", clean)
            put("created_at", System.currentTimeMillis())
        }
        dbHelper.writableDatabase.insertWithOnConflict("always_allow_rules", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        bump()
    }

    fun deleteAlwaysAllowRule(id: String) {
        dbHelper.writableDatabase.delete("always_allow_rules", "id = ?", arrayOf(id))
        bump()
    }

    fun matchesAlwaysAllow(command: String): Boolean {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return false
        return getAlwaysAllowRules().any { rule ->
            val prefix = rule.commandPrefix.trim()
            prefix.isNotEmpty() && (trimmed == prefix || trimmed.startsWith("$prefix "))
        }
    }

    // ---- Usage Tracking (matching src/components/usage/) ----

    fun recordUsage(record: UsageRecord) {
        val cv = ContentValues().apply {
            put("id", record.id)
            put("provider_id", record.providerId)
            put("model", record.model)
            put("prompt_tokens", record.promptTokens)
            put("completion_tokens", record.completionTokens)
            put("timestamp", record.timestamp)
        }
        dbHelper.writableDatabase.insertWithOnConflict("usage_logs", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        bump()
    }

    fun getUsageSummary(): UsageSummary {
        dbHelper.readableDatabase.rawQuery(
            "SELECT COUNT(*), COALESCE(SUM(prompt_tokens), 0), COALESCE(SUM(completion_tokens), 0) FROM usage_logs",
            null
        ).use { c ->
            if (c.moveToFirst()) {
                return UsageSummary(
                    totalRequests = c.getInt(0),
                    totalPromptTokens = c.getInt(1),
                    totalCompletionTokens = c.getInt(2)
                )
            }
        }
        return UsageSummary(0, 0, 0)
    }

    fun getRecentUsage(limit: Int = 50): List<UsageRecord> {
        val list = mutableListOf<UsageRecord>()
        dbHelper.readableDatabase.rawQuery(
            "SELECT id, provider_id, model, prompt_tokens, completion_tokens, timestamp FROM usage_logs ORDER BY timestamp DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list += UsageRecord(
                    id = c.getString(0),
                    providerId = c.getString(1),
                    model = c.getString(2),
                    promptTokens = c.getInt(3),
                    completionTokens = c.getInt(4),
                    timestamp = c.getLong(5)
                )
            }
        }
        return list
    }

    // ---- Full Workspace Backup Export / Import (JSON) ----

    fun exportWorkspaceJson(includeApiKeys: Boolean = false): String {
        val root = JSONObject()
        root.put("format", "openmausbot-android-backup")
        root.put("version", 2)
        root.put("exportedAt", System.currentTimeMillis())
        root.put("aboutMe", getAboutMe())

        val providersArr = JSONArray()
        for (p in dbHelper.getProviders()) {
            providersArr.put(JSONObject().apply {
                put("id", p.id)
                put("type", p.type.name)
                put("name", p.name)
                put("baseUrl", p.baseUrl)
                put("apiKey", if (includeApiKeys) p.apiKey else "")
                put("defaultModel", p.defaultModel)
            })
        }
        root.put("providers", providersArr)

        val agentsArr = JSONArray()
        for (a in dbHelper.getAgents()) {
            agentsArr.put(JSONObject().apply {
                put("id", a.id)
                put("name", a.name)
                put("role", a.role)
                put("systemPrompt", a.systemPrompt)
                put("providerId", a.providerId)
                put("model", a.model)
                put("shellMode", a.shellMode.name)
                put("avatarColor", a.avatarColor)
            })
        }
        root.put("agents", agentsArr)

        val threadsArr = JSONArray()
        val messagesArr = JSONArray()
        for (t in dbHelper.getThreads()) {
            threadsArr.put(JSONObject().apply {
                put("id", t.id)
                put("title", t.title)
                put("isGroup", t.isGroup)
                put("agentIds", JSONArray(t.agentIds))
                put("updatedAt", t.updatedAt)
            })
            for (m in dbHelper.getMessages(t.id, limit = 500)) {
                messagesArr.put(JSONObject().apply {
                    put("id", m.id)
                    put("threadId", m.threadId)
                    put("senderId", m.senderId)
                    put("senderName", m.senderName)
                    put("isUser", m.isUser)
                    put("content", m.content)
                    put("timestamp", m.timestamp)
                })
            }
        }
        root.put("threads", threadsArr)
        root.put("messages", messagesArr)

        val memArr = JSONArray()
        for (mem in getMemories()) {
            memArr.put(JSONObject().apply {
                put("id", mem.id)
                put("scope", mem.scope)
                put("content", mem.content)
                put("updatedAt", mem.updatedAt)
            })
        }
        root.put("memories", memArr)

        val taskArr = JSONArray()
        for (tk in getTasks()) {
            taskArr.put(JSONObject().apply {
                put("id", tk.id)
                put("title", tk.title)
                put("status", tk.status)
                put("agentId", tk.agentId ?: JSONObject.NULL)
                put("notes", tk.notes)
                put("updatedAt", tk.updatedAt)
            })
        }
        root.put("tasks", taskArr)

        val skillArr = JSONArray()
        for (sk in getSkills()) {
            skillArr.put(JSONObject().apply {
                put("id", sk.id)
                put("name", sk.name)
                put("description", sk.description)
                put("promptTemplate", sk.promptTemplate)
                put("enabled", sk.enabled)
            })
        }
        root.put("skills", skillArr)

        val routineArr = JSONArray()
        for (rt in getRoutines()) {
            routineArr.put(JSONObject().apply {
                put("id", rt.id)
                put("name", rt.name)
                put("agentId", rt.agentId)
                put("threadId", rt.threadId)
                put("prompt", rt.prompt)
                put("intervalMinutes", rt.intervalMinutes)
                put("enabled", rt.enabled)
                put("lastRunAt", rt.lastRunAt)
            })
        }
        root.put("routines", routineArr)

        val rulesArr = JSONArray()
        for (rl in getAlwaysAllowRules()) {
            rulesArr.put(rl.commandPrefix)
        }
        root.put("alwaysAllowRules", rulesArr)

        return root.toString(2)
    }

    fun importWorkspaceJson(jsonText: String): Int {
        val root = JSONObject(jsonText)
        var imported = 0

        if (root.has("aboutMe")) {
            setAboutMe(root.optString("aboutMe", ""))
        }

        root.optJSONArray("providers")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                val existing = dbHelper.getProvider(id)
                val keyFromFile = o.optString("apiKey", "")
                val finalKey = if (keyFromFile.isNotBlank()) keyFromFile else existing?.apiKey.orEmpty()
                val type = runCatching { ProviderType.valueOf(o.optString("type")) }.getOrDefault(ProviderType.CUSTOM)
                dbHelper.upsertProvider(
                    ProviderConfig(
                        id = id,
                        type = type,
                        name = o.optString("name", id),
                        baseUrl = o.optString("baseUrl", ""),
                        apiKey = finalKey,
                        defaultModel = o.optString("defaultModel", "")
                    )
                )
                imported++
            }
        }

        root.optJSONArray("agents")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val mode = runCatching { ShellMode.valueOf(o.optString("shellMode")) }.getOrDefault(ShellMode.ASK)
                dbHelper.upsertAgent(
                    AgentProfile(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        role = o.optString("role", ""),
                        systemPrompt = o.optString("systemPrompt", ""),
                        providerId = o.optString("providerId", "grok"),
                        model = o.optString("model", ""),
                        shellMode = mode,
                        avatarColor = o.optLong("avatarColor", 0xFF4F46E5)
                    )
                )
                imported++
            }
        }

        root.optJSONArray("threads")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val idsArr = o.optJSONArray("agentIds")
                val agentIds = mutableListOf<String>()
                if (idsArr != null) {
                    for (j in 0 until idsArr.length()) {
                        idsArr.optString(j).takeIf { it.isNotBlank() }?.let { agentIds += it }
                    }
                }
                dbHelper.upsertThread(
                    ChatThread(
                        id = o.optString("id"),
                        title = o.optString("title", "Chat"),
                        isGroup = o.optBoolean("isGroup", false),
                        agentIds = agentIds,
                        updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
                imported++
            }
        }

        root.optJSONArray("messages")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                dbHelper.insertMessage(
                    ChatMessage(
                        id = o.optString("id"),
                        threadId = o.optString("threadId"),
                        senderId = o.optString("senderId"),
                        senderName = o.optString("senderName"),
                        isUser = o.optBoolean("isUser", false),
                        content = o.optString("content", ""),
                        timestamp = o.optLong("timestamp", System.currentTimeMillis())
                    )
                )
                imported++
            }
        }

        root.optJSONArray("memories")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                upsertMemory(
                    MemoryFact(
                        id = o.optString("id"),
                        scope = o.optString("scope", "shared"),
                        content = o.optString("content", ""),
                        updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
                imported++
            }
        }

        root.optJSONArray("tasks")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                upsertTask(
                    TaskItem(
                        id = o.optString("id"),
                        title = o.optString("title", ""),
                        status = o.optString("status", "queued"),
                        agentId = if (o.isNull("agentId")) null else o.optString("agentId"),
                        notes = o.optString("notes", ""),
                        updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
                imported++
            }
        }

        root.optJSONArray("skills")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                upsertSkill(
                    SkillItem(
                        id = o.optString("id"),
                        name = o.optString("name", ""),
                        description = o.optString("description", ""),
                        promptTemplate = o.optString("promptTemplate", ""),
                        enabled = o.optBoolean("enabled", true)
                    )
                )
                imported++
            }
        }

        root.optJSONArray("routines")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                upsertRoutine(
                    RoutineItem(
                        id = o.optString("id"),
                        name = o.optString("name", ""),
                        agentId = o.optString("agentId", ""),
                        threadId = o.optString("threadId", ""),
                        prompt = o.optString("prompt", ""),
                        intervalMinutes = o.optInt("intervalMinutes", 60),
                        enabled = o.optBoolean("enabled", true),
                        lastRunAt = o.optLong("lastRunAt", 0L)
                    )
                )
                imported++
            }
        }

        root.optJSONArray("alwaysAllowRules")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i).takeIf { it.isNotBlank() }?.let {
                    addAlwaysAllowRule(it)
                    imported++
                }
            }
        }

        return imported
    }
}
