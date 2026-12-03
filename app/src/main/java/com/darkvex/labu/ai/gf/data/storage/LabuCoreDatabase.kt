package com.darkvex.labu.ai.gf.data.storage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class LongTermMemoryEntry(
    val key: String,
    val category: String,
    val value: String,
    val confidence: Float,
    val updatedAt: Long,
    val accessCount: Int
)

data class ConversationTurnRecord(
    val id: Long,
    val sessionId: String,
    val userUtterance: String,
    val assistantSummary: String,
    val topicTags: String,
    val createdAt: Long
)

data class RagChunkRecord(
    val id: Long,
    val sourceKey: String,
    val title: String,
    val content: String,
    val keywords: String,
    val updatedAt: Long
)

data class TelegramQueueItem(
    val id: Long,
    val payloadType: String,
    val filePath: String,
    val caption: String,
    val targetRole: String,
    val status: String,
    val retryCount: Int,
    val nextRetryAt: Long,
    val createdAt: Long
)

data class NoteTodoRecord(
    val id: Long,
    val kind: String, // NOTE | TODO
    val title: String,
    val body: String,
    val completed: Boolean,
    val updatedAt: Long
)

data class AutomationRuleRecord(
    val id: String,
    val name: String,
    val triggerType: String, // SCHEDULE | FILE_WATCH | WORKFLOW
    val triggerSpec: String,
    val actionIntent: String,
    val enabled: Boolean,
    val lastRunAt: Long
)

/**
 * Single main SQLite database (`filesDir/core/labu_core.db`) using WAL mode and single-writer mutex.
 * Stores Long-Term Memory, rolling Short-Term Conversations (max 10), RAG chunks, Task history,
 * and Telegram offline retry queue.
 */
class LabuCoreDatabase(
    context: Context,
    fileSystem: FileSystemManager
) : SQLiteOpenHelper(context, fileSystem.mainDatabaseFile().absolutePath, null, DB_VERSION) {

    private val dbMutex = Mutex()

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS long_term_memory (
                mem_key TEXT PRIMARY KEY,
                category TEXT NOT NULL,
                mem_value TEXT NOT NULL,
                confidence REAL NOT NULL DEFAULT 1.0,
                updated_at INTEGER NOT NULL,
                access_count INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_ltm_category ON long_term_memory(category, updated_at DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS short_term_conversations (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                session_id TEXT NOT NULL,
                user_utterance TEXT NOT NULL,
                assistant_summary TEXT NOT NULL,
                topic_tags TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_stc_created ON short_term_conversations(created_at DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS rag_chunks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                source_key TEXT UNIQUE NOT NULL,
                title TEXT NOT NULL,
                content TEXT NOT NULL,
                keywords TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS task_history (
                task_id TEXT PRIMARY KEY,
                intent TEXT NOT NULL,
                status TEXT NOT NULL,
                result_summary TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                completed_at INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS telegram_queue (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                payload_type TEXT NOT NULL,
                file_path TEXT NOT NULL DEFAULT '',
                caption TEXT NOT NULL DEFAULT '',
                target_role TEXT NOT NULL,
                status TEXT NOT NULL,
                retry_count INTEGER NOT NULL DEFAULT 0,
                next_retry_at INTEGER NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tg_pending ON telegram_queue(status, next_retry_at ASC)")
        ensureExtendedTables(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        ensureExtendedTables(db)
    }

    private fun ensureExtendedTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS notes_todos (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                kind TEXT NOT NULL,
                title TEXT NOT NULL,
                body TEXT NOT NULL DEFAULT '',
                completed INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_notes_updated ON notes_todos(updated_at DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS automation_rules (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                trigger_type TEXT NOT NULL,
                trigger_spec TEXT NOT NULL,
                action_intent TEXT NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 1,
                last_run_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
    }

    suspend fun upsertLongTermMemory(
        key: String,
        category: String,
        value: String,
        confidence: Float = 1.0f
    ) = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val db = writableDatabase
            val now = System.currentTimeMillis()
            val cv = ContentValues().apply {
                put("mem_key", key)
                put("category", category)
                put("mem_value", value)
                put("confidence", confidence)
                put("updated_at", now)
            }
            db.insertWithOnConflict("long_term_memory", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    suspend fun deleteLongTermMemory(key: String): Boolean = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            writableDatabase.delete("long_term_memory", "mem_key = ?", arrayOf(key)) > 0
        }
    }

    suspend fun searchLongTermMemories(query: String, limit: Int = 25): List<LongTermMemoryEntry> =
        withContext(Dispatchers.IO) {
            dbMutex.withLock {
                val pattern = "%${query.trim()}%"
                val out = mutableListOf<LongTermMemoryEntry>()
                readableDatabase.query(
                    "long_term_memory",
                    arrayOf("mem_key", "category", "mem_value", "confidence", "updated_at", "access_count"),
                    "mem_key LIKE ? OR mem_value LIKE ? OR category LIKE ?",
                    arrayOf(pattern, pattern, pattern),
                    null,
                    null,
                    "updated_at DESC",
                    limit.toString()
                ).use { c ->
                    while (c.moveToNext()) {
                        out += LongTermMemoryEntry(
                            key = c.getString(0),
                            category = c.getString(1),
                            value = c.getString(2),
                            confidence = c.getFloat(3),
                            updatedAt = c.getLong(4),
                            accessCount = c.getInt(5)
                        )
                    }
                }
                out
            }
        }

    suspend fun getLongTermMemories(category: String? = null, limit: Int = 25): List<LongTermMemoryEntry> =
        withContext(Dispatchers.IO) {
            dbMutex.withLock {
                val db = readableDatabase
                val selection = if (category != null) "category = ?" else null
                val args = if (category != null) arrayOf(category) else null
                val out = mutableListOf<LongTermMemoryEntry>()
                db.query(
                    "long_term_memory",
                    arrayOf("mem_key", "category", "mem_value", "confidence", "updated_at", "access_count"),
                    selection,
                    args,
                    null,
                    null,
                    "updated_at DESC",
                    limit.toString()
                ).use { c ->
                    while (c.moveToNext()) {
                        out += LongTermMemoryEntry(
                            key = c.getString(0),
                            category = c.getString(1),
                            value = c.getString(2),
                            confidence = c.getFloat(3),
                            updatedAt = c.getLong(4),
                            accessCount = c.getInt(5)
                        )
                    }
                }
                out
            }
        }

    /**
     * Inserts a short-term conversation summary and automatically trims the table to keep
     * strictly the latest `maxEntries` (default 10) conversations.
     */
    suspend fun insertShortTermConversation(
        sessionId: String,
        userUtterance: String,
        assistantSummary: String,
        topicTags: String,
        maxEntries: Int = 10
    ) = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val db = writableDatabase
            db.beginTransaction()
            try {
                val cv = ContentValues().apply {
                    put("session_id", sessionId)
                    put("user_utterance", userUtterance)
                    put("assistant_summary", assistantSummary)
                    put("topic_tags", topicTags)
                    put("created_at", System.currentTimeMillis())
                }
                db.insert("short_term_conversations", null, cv)
                db.execSQL(
                    """
                    DELETE FROM short_term_conversations
                    WHERE id NOT IN (
                        SELECT id FROM short_term_conversations
                        ORDER BY created_at DESC, id DESC
                        LIMIT ?
                    )
                    """.trimIndent(),
                    arrayOf(maxEntries)
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    suspend fun getRecentConversations(limit: Int = 10): List<ConversationTurnRecord> =
        withContext(Dispatchers.IO) {
            dbMutex.withLock {
                val db = readableDatabase
                val out = mutableListOf<ConversationTurnRecord>()
                db.query(
                    "short_term_conversations",
                    arrayOf("id", "session_id", "user_utterance", "assistant_summary", "topic_tags", "created_at"),
                    null,
                    null,
                    null,
                    null,
                    "created_at DESC, id DESC",
                    limit.toString()
                ).use { c ->
                    while (c.moveToNext()) {
                        out += ConversationTurnRecord(
                            id = c.getLong(0),
                            sessionId = c.getString(1),
                            userUtterance = c.getString(2),
                            assistantSummary = c.getString(3),
                            topicTags = c.getString(4),
                            createdAt = c.getLong(5)
                        )
                    }
                }
                out.reversed()
            }
        }

    suspend fun upsertRagChunk(sourceKey: String, title: String, content: String, keywords: String) =
        withContext(Dispatchers.IO) {
            dbMutex.withLock {
                val db = writableDatabase
                val cv = ContentValues().apply {
                    put("source_key", sourceKey)
                    put("title", title)
                    put("content", content)
                    put("keywords", keywords)
                    put("updated_at", System.currentTimeMillis())
                }
                db.insertWithOnConflict("rag_chunks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }

    suspend fun getAllRagChunks(limit: Int = 200): List<RagChunkRecord> =
        withContext(Dispatchers.IO) {
            dbMutex.withLock {
                val db = readableDatabase
                val out = mutableListOf<RagChunkRecord>()
                db.query(
                    "rag_chunks",
                    arrayOf("id", "source_key", "title", "content", "keywords", "updated_at"),
                    null,
                    null,
                    null,
                    null,
                    "updated_at DESC",
                    limit.toString()
                ).use { c ->
                    while (c.moveToNext()) {
                        out += RagChunkRecord(
                            id = c.getLong(0),
                            sourceKey = c.getString(1),
                            title = c.getString(2),
                            content = c.getString(3),
                            keywords = c.getString(4),
                            updatedAt = c.getLong(5)
                        )
                    }
                }
                out
            }
        }

    suspend fun recordTaskHistory(
        taskId: String,
        intent: String,
        status: String,
        resultSummary: String,
        createdAt: Long
    ) = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val db = writableDatabase
            val cv = ContentValues().apply {
                put("task_id", taskId)
                put("intent", intent)
                put("status", status)
                put("result_summary", resultSummary)
                put("created_at", createdAt)
                put("completed_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("task_history", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            // Keep task history bounded to prevent DB bloat
            db.execSQL(
                "DELETE FROM task_history WHERE task_id NOT IN (SELECT task_id FROM task_history ORDER BY completed_at DESC LIMIT 100)"
            )
        }
    }

    suspend fun enqueueTelegramItem(
        payloadType: String,
        filePath: String,
        caption: String,
        targetRole: String
    ): Long = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val db = writableDatabase
            val now = System.currentTimeMillis()
            val cv = ContentValues().apply {
                put("payload_type", payloadType)
                put("file_path", filePath)
                put("caption", caption)
                put("target_role", targetRole)
                put("status", "PENDING")
                put("retry_count", 0)
                put("next_retry_at", now)
                put("created_at", now)
            }
            db.insert("telegram_queue", null, cv)
        }
    }

    suspend fun fetchDueTelegramItems(nowMs: Long = System.currentTimeMillis()): List<TelegramQueueItem> =
        withContext(Dispatchers.IO) {
            dbMutex.withLock {
                val db = readableDatabase
                val out = mutableListOf<TelegramQueueItem>()
                db.query(
                    "telegram_queue",
                    arrayOf("id", "payload_type", "file_path", "caption", "target_role", "status", "retry_count", "next_retry_at", "created_at"),
                    "status = 'PENDING' AND next_retry_at <= ?",
                    arrayOf(nowMs.toString()),
                    null,
                    null,
                    "created_at ASC",
                    "15"
                ).use { c ->
                    while (c.moveToNext()) {
                        out += TelegramQueueItem(
                            id = c.getLong(0),
                            payloadType = c.getString(1),
                            filePath = c.getString(2),
                            caption = c.getString(3),
                            targetRole = c.getString(4),
                            status = c.getString(5),
                            retryCount = c.getInt(6),
                            nextRetryAt = c.getLong(7),
                            createdAt = c.getLong(8)
                        )
                    }
                }
                out
            }
        }

    suspend fun updateTelegramItemStatus(id: Long, status: String, retryCount: Int, nextRetryAt: Long) =
        withContext(Dispatchers.IO) {
            dbMutex.withLock {
                val db = writableDatabase
                val cv = ContentValues().apply {
                    put("status", status)
                    put("retry_count", retryCount)
                    put("next_retry_at", nextRetryAt)
                }
                db.update("telegram_queue", cv, "id = ?", arrayOf(id.toString()))
                db.execSQL("DELETE FROM telegram_queue WHERE status = 'SENT' AND created_at < ?", arrayOf(System.currentTimeMillis() - 86_400_000L))
            }
        }

    suspend fun countPendingTelegramItems(): Int = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val db = readableDatabase
            db.rawQuery("SELECT COUNT(*) FROM telegram_queue WHERE status = 'PENDING'", null).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
        }
    }

    // --- Notes & Todos (Notes MCP) ---

    suspend fun upsertNoteOrTodo(
        id: Long? = null,
        kind: String,
        title: String,
        body: String,
        completed: Boolean = false
    ): Long = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val db = writableDatabase
            val cv = ContentValues().apply {
                put("kind", kind)
                put("title", title)
                put("body", body)
                put("completed", if (completed) 1 else 0)
                put("updated_at", System.currentTimeMillis())
            }
            if (id != null && id > 0) {
                db.update("notes_todos", cv, "id = ?", arrayOf(id.toString()))
                id
            } else {
                db.insert("notes_todos", null, cv)
            }
        }
    }

    suspend fun listNotesAndTodos(kind: String? = null, limit: Int = 50): List<NoteTodoRecord> =
        withContext(Dispatchers.IO) {
            dbMutex.withLock {
                val db = readableDatabase
                val out = mutableListOf<NoteTodoRecord>()
                val sel = if (kind.isNullOrBlank()) null else "kind = ?"
                val args = if (kind.isNullOrBlank()) null else arrayOf(kind)
                db.query(
                    "notes_todos",
                    arrayOf("id", "kind", "title", "body", "completed", "updated_at"),
                    sel,
                    args,
                    null,
                    null,
                    "updated_at DESC",
                    limit.toString()
                ).use { c ->
                    while (c.moveToNext()) {
                        out += NoteTodoRecord(
                            id = c.getLong(0),
                            kind = c.getString(1),
                            title = c.getString(2),
                            body = c.getString(3),
                            completed = c.getInt(4) == 1,
                            updatedAt = c.getLong(5)
                        )
                    }
                }
                out
            }
        }

    suspend fun deleteNoteOrTodo(id: Long): Boolean = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            writableDatabase.delete("notes_todos", "id = ?", arrayOf(id.toString())) > 0
        }
    }

    // --- Automation Rules (Automation MCP) ---

    suspend fun upsertAutomationRule(rule: AutomationRuleRecord) = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val cv = ContentValues().apply {
                put("id", rule.id)
                put("name", rule.name)
                put("trigger_type", rule.triggerType)
                put("trigger_spec", rule.triggerSpec)
                put("action_intent", rule.actionIntent)
                put("enabled", if (rule.enabled) 1 else 0)
                put("last_run_at", rule.lastRunAt)
            }
            writableDatabase.insertWithOnConflict("automation_rules", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    suspend fun listAutomationRules(): List<AutomationRuleRecord> = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val out = mutableListOf<AutomationRuleRecord>()
            readableDatabase.query(
                "automation_rules",
                arrayOf("id", "name", "trigger_type", "trigger_spec", "action_intent", "enabled", "last_run_at"),
                null, null, null, null, "name ASC"
            ).use { c ->
                while (c.moveToNext()) {
                    out += AutomationRuleRecord(
                        id = c.getString(0),
                        name = c.getString(1),
                        triggerType = c.getString(2),
                        triggerSpec = c.getString(3),
                        actionIntent = c.getString(4),
                        enabled = c.getInt(5) == 1,
                        lastRunAt = c.getLong(6)
                    )
                }
            }
            out
        }
    }

    // --- Safe Database MCP Schema & Count Inspector ---

    suspend fun inspectDatabaseTables(): Map<String, Int> = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val db = readableDatabase
            val tables = mutableListOf<String>()
            db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name", null).use { c ->
                while (c.moveToNext()) {
                    tables += c.getString(0)
                }
            }
            val counts = linkedMapOf<String, Int>()
            tables.forEach { t ->
                val count = runCatching {
                    db.rawQuery("SELECT COUNT(*) FROM \"$t\"", null).use { cc ->
                        if (cc.moveToFirst()) cc.getInt(0) else 0
                    }
                }.getOrDefault(0)
                counts[t] = count
            }
            counts
        }
    }

    companion object {
        private const val DB_VERSION = 2
    }
}
