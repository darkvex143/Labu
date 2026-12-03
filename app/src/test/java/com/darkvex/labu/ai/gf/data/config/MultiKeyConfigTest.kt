package com.darkvex.labu.ai.gf.data.config

import com.darkvex.labu.ai.gf.workflow.AgentRole
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiKeyConfigTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun multiKeyAndAgentProfilesAndConnectorAnimationSerializeCleanly() {
        val cfg = LabuConfig(
            geminiApiKeys = listOf(
                GeminiApiKeySlot("k1", "Primary", "enc:v1:abc", "AIza...1111"),
                GeminiApiKeySlot("k2", "Backup", "enc:v1:def", "AIza...2222", enabled = true)
            ),
            activeApiKeyId = "k1",
            connectorAnimation = ConnectorAnimationConfig(
                enabled = true,
                onlyWhenActive = true,
                speedMs = 900,
                particleCount = 3,
                orbPulseEnabled = true
            )
        )
        val encoded = json.encodeToString(cfg)
        val decoded = json.decodeFromString<LabuConfig>(encoded)

        assertEquals(LabuConfig.STRICT_GEMINI_LIVE_MODEL, decoded.geminiModel)
        assertEquals(2, decoded.geminiApiKeys.size)
        assertEquals("k1", decoded.activeApiKeyId)
        assertEquals(AgentRole.entries.size, decoded.agentProfiles.size)
        assertEquals(900, decoded.connectorAnimation.speedMs)
        assertEquals(3, decoded.connectorAnimation.particleCount)
        assertTrue(decoded.autoRotateApiKeys)
        assertTrue(decoded.disableThinkingForSpeed)
        assertTrue(decoded.superAdmin.superAdminEnabled)
        assertTrue(decoded.plugins.isNotEmpty())
        assertEquals("http://127.0.0.1:8765", decoded.hybridBridge.bridgeBaseUrl)
    }
}
