package com.darkvex.labu.ai.gf.memory

import com.darkvex.labu.ai.gf.data.storage.RagChunkRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalRagEngineTest {

    @Test
    fun searchRanksMostRelevantChunkFirst() {
        val corpus = listOf(
            RagChunkRecord(1, "k1", "Audio DSP", "C++ ring buffer and noise gate at 16kHz", "dsp,audio,16khz", 10L),
            RagChunkRecord(2, "k2", "Telegram Bot", "Retry queue for user and admin chat uploads", "telegram,queue,bot", 11L),
            RagChunkRecord(3, "k3", "Cooking", "Pasta water salt recipe", "pasta,recipe", 12L)
        )

        val hits = LocalRagEngine.search("telegram upload queue", corpus, topK = 2)
        assertTrue(hits.isNotEmpty())
        assertEquals("k2", hits.first().chunk.sourceKey)
    }
}
