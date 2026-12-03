package com.darkvex.labu.ai.gf.memory

import com.darkvex.labu.ai.gf.core.security.InputSanitizer
import com.darkvex.labu.ai.gf.data.storage.ConversationTurnRecord
import com.darkvex.labu.ai.gf.data.storage.LabuCoreDatabase
import com.darkvex.labu.ai.gf.data.storage.LongTermMemoryEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Dual-tier Memory + RAG System backed by the single `labu_core.db`:
 * - Long-Term Memory: user preferences, settings, important history, project knowledge, AI learning state
 * - Short-Term Memory: rolling latest 10 conversations with fast in-memory cache & deterministic summarization
 * - RAG: fast keyword/BM25 context retrieval injected before session/response
 */
class MemorySystem(
    private val database: LabuCoreDatabase
) {
    private val cacheMutex = Mutex()
    @Volatile
    private var shortTermCache: List<ConversationTurnRecord>? = null
    @Volatile
    private var longTermCache: List<LongTermMemoryEntry>? = null

    private val _recentChatCount = MutableStateFlow(0)
    val recentChatCount: StateFlow<Int> = _recentChatCount.asStateFlow()

    suspend fun warmCache() {
        cacheMutex.withLock {
            val recent = database.getRecentConversations(SHORT_TERM_LIMIT)
            shortTermCache = recent
            _recentChatCount.value = recent.size
            longTermCache = database.getLongTermMemories(limit = 30)
        }
    }

    suspend fun rememberFact(
        key: String,
        category: String,
        value: String,
        confidence: Float = 1.0f
    ) {
        val cleanKey = InputSanitizer.sanitizeText(key, 128).trim()
        val cleanCat = InputSanitizer.sanitizeText(category, 64).trim().ifBlank { "general" }
        val cleanVal = InputSanitizer.sanitizeText(value, 2048).trim()
        if (cleanKey.isBlank() || cleanVal.isBlank()) return

        database.upsertLongTermMemory(cleanKey, cleanCat, cleanVal, confidence.coerceIn(0f, 1f))
        database.upsertRagChunk(
            sourceKey = "ltm:$cleanKey",
            title = "$cleanCat:$cleanKey",
            content = cleanVal,
            keywords = LocalRagEngine.extractKeywords("$cleanKey $cleanCat $cleanVal")
        )
        cacheMutex.withLock {
            longTermCache = database.getLongTermMemories(limit = 30)
        }
    }

    suspend fun indexKnowledge(sourceKey: String, title: String, content: String) {
        val cleanKey = InputSanitizer.sanitizeText(sourceKey, 128).trim()
        val cleanTitle = InputSanitizer.sanitizeText(title, 256).trim()
        val cleanContent = InputSanitizer.sanitizeText(content, 8192).trim()
        if (cleanKey.isBlank() || cleanContent.isBlank()) return
        database.upsertRagChunk(
            sourceKey = cleanKey,
            title = cleanTitle,
            content = cleanContent,
            keywords = LocalRagEngine.extractKeywords("$cleanTitle $cleanContent")
        )
    }

    suspend fun recordConversationTurn(
        sessionId: String,
        userTranscript: String,
        assistantTranscript: String
    ) {
        val cleanUser = summarizeUtterance(userTranscript, 280)
        val cleanAssistant = summarizeUtterance(assistantTranscript, 280)
        if (cleanUser.isBlank() && cleanAssistant.isBlank()) return

        val tags = LocalRagEngine.extractKeywords("$cleanUser $cleanAssistant", maxKeywords = 6)
        database.insertShortTermConversation(
            sessionId = sessionId,
            userUtterance = cleanUser.ifBlank { "(voice input)" },
            assistantSummary = cleanAssistant.ifBlank { "(voice response)" },
            topicTags = tags,
            maxEntries = SHORT_TERM_LIMIT
        )
        cacheMutex.withLock {
            val recent = database.getRecentConversations(SHORT_TERM_LIMIT)
            shortTermCache = recent
            _recentChatCount.value = recent.size
        }
    }

    suspend fun deleteMemoryFact(key: String): Boolean {
        val ok = database.deleteLongTermMemory(key.trim())
        if (ok) {
            cacheMutex.withLock {
                longTermCache = database.getLongTermMemories(limit = 30)
            }
        }
        return ok
    }

    suspend fun searchMemory(query: String): String {
        val ltmHits = database.searchLongTermMemories(query, limit = 8)
        val ragHits = queryRelevantContext(query, maxHits = 4)
        return buildString {
            if (ltmHits.isNotEmpty()) {
                appendLine("Long-Term Matches:")
                ltmHits.forEach { appendLine("- [${it.category}] ${it.key}: ${it.value}") }
            }
            if (ragHits.isNotBlank()) {
                appendLine("RAG Matches:")
                appendLine(ragHits)
            }
        }.trim()
    }

    suspend fun searchChats(query: String): List<ConversationTurnRecord> {
        val q = query.trim().lowercase()
        val turns = getRecentTurns()
        if (q.isBlank()) return turns
        return turns.filter {
            it.userUtterance.lowercase().contains(q) ||
                it.assistantSummary.lowercase().contains(q) ||
                it.topicTags.lowercase().contains(q)
        }
    }

    suspend fun summarizeChats(): String {
        val turns = getRecentTurns()
        if (turns.isEmpty()) return "No recent chat turns recorded yet."
        return buildString {
            appendLine("Chat Summary (${turns.size} recent turn(s)):")
            turns.forEachIndexed { idx, t ->
                appendLine("${idx + 1}. User: ${t.userUtterance} -> Labu: ${t.assistantSummary}")
            }
        }.trim()
    }

    suspend fun getLongTermSnapshot(): List<LongTermMemoryEntry> {
        longTermCache?.let { return it }
        return cacheMutex.withLock {
            longTermCache ?: database.getLongTermMemories(limit = 30).also { longTermCache = it }
        }
    }

    suspend fun getRecentTurns(): List<ConversationTurnRecord> {
        shortTermCache?.let { return it }
        return cacheMutex.withLock {
            shortTermCache ?: database.getRecentConversations(SHORT_TERM_LIMIT).also {
                shortTermCache = it
            }
        }
    }

    suspend fun queryRelevantContext(query: String, maxHits: Int = 4): String {
        val chunks = database.getAllRagChunks(limit = 200)
        val hits = LocalRagEngine.search(query, chunks, topK = maxHits)
        if (hits.isEmpty()) return ""
        return hits.joinToString("\n") { hit ->
            "- [${hit.chunk.title}] ${hit.chunk.content.take(320)}"
        }
    }

    /**
     * Builds compact memory context injected into Gemini Live `systemInstruction` at session start
     * or via mid-session context updates.
     */
    suspend fun buildSessionContextBlock(queryHint: String = ""): String {
        val longTerm = longTermCache ?: cacheMutex.withLock {
            longTermCache ?: database.getLongTermMemories(limit = 20).also { longTermCache = it }
        }
        val recent = getRecentTurns()
        val ragSection = if (queryHint.isNotBlank()) queryRelevantContext(queryHint, maxHits = 3) else ""

        return buildString {
            if (longTerm.isNotEmpty()) {
                appendLine("## Long-Term Memory")
                longTerm.take(12).forEach { entry ->
                    appendLine("- [${entry.category}] ${entry.key}: ${entry.value}")
                }
            }
            if (recent.isNotEmpty()) {
                appendLine("## Recent Conversations (Last ${recent.size})")
                recent.forEachIndexed { idx, turn ->
                    appendLine("${idx + 1}. User: ${turn.userUtterance} | Labu: ${turn.assistantSummary}")
                }
            }
            if (ragSection.isNotBlank()) {
                appendLine("## Retrieved Knowledge")
                appendLine(ragSection)
            }
        }.trim()
    }

    private fun summarizeUtterance(raw: String, maxChars: Int): String {
        val cleaned = InputSanitizer.sanitizeText(raw, maxLength = 2048)
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.length <= maxChars) return cleaned
        return cleaned.take(maxChars - 3).trimEnd() + "..."
    }

    companion object {
        const val SHORT_TERM_LIMIT = 10
    }
}
