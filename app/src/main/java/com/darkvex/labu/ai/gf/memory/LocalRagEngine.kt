package com.darkvex.labu.ai.gf.memory

import com.darkvex.labu.ai.gf.data.storage.RagChunkRecord
import kotlin.math.ln

data class RagSearchHit(
    val chunk: RagChunkRecord,
    val score: Double
)

/**
 * Lightweight on-device BM25/TF-IDF scorer over unified SQLite RAG chunks.
 * Runs cleanly without external vector DB overhead or extra files.
 */
object LocalRagEngine {

    private val stopWords = setOf(
        "the", "a", "an", "and", "or", "of", "to", "in", "on", "for", "with", "is", "are", "was",
        "be", "this", "that", "it", "at", "by", "from", "as", "i", "you", "we", "they", "my"
    )

    fun tokenize(text: String): List<String> {
        return text.lowercase()
            .split(Regex("[^a-z0-9_]+"))
            .filter { it.length >= 2 && it !in stopWords }
    }

    fun extractKeywords(text: String, maxKeywords: Int = 12): String {
        val counts = LinkedHashMap<String, Int>()
        for (tok in tokenize(text)) {
            counts[tok] = (counts[tok] ?: 0) + 1
        }
        return counts.entries
            .sortedByDescending { it.value }
            .take(maxKeywords)
            .joinToString(",") { it.key }
    }

    fun search(query: String, corpus: List<RagChunkRecord>, topK: Int = 4): List<RagSearchHit> {
        val queryTokens = tokenize(query).distinct()
        if (queryTokens.isEmpty() || corpus.isEmpty()) return emptyList()

        val docs = corpus.map { chunk ->
            val tokens = tokenize("${chunk.title} ${chunk.keywords} ${chunk.content}")
            chunk to tokens
        }
        val avgLen = docs.map { it.second.size }.average().coerceAtLeast(1.0)
        val totalDocs = docs.size.toDouble()

        val docFreq = HashMap<String, Int>()
        for (qt in queryTokens) {
            docFreq[qt] = docs.count { (_, tokens) -> qt in tokens }
        }

        val k1 = 1.5
        val b = 0.75

        return docs.mapNotNull { (chunk, docTokens) ->
            if (docTokens.isEmpty()) return@mapNotNull null
            val tfMap = HashMap<String, Int>()
            for (t in docTokens) {
                tfMap[t] = (tfMap[t] ?: 0) + 1
            }

            var score = 0.0
            for (qt in queryTokens) {
                val tf = tfMap[qt]?.toDouble() ?: 0.0
                if (tf <= 0.0) continue
                val df = docFreq[qt]?.toDouble() ?: 0.0
                val idf = ln(1.0 + (totalDocs - df + 0.5) / (df + 0.5))
                val denom = tf + k1 * (1.0 - b + b * (docTokens.size / avgLen))
                score += idf * ((tf * (k1 + 1.0)) / denom)
            }

            if (score > 0.0) RagSearchHit(chunk, score) else null
        }
            .sortedByDescending { it.score }
            .take(topK)
    }
}
