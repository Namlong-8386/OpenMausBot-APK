package com.openmausbot.android.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
}
