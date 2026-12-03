package com.darkvex.labu.ai.gf.live.protocol

import com.darkvex.labu.ai.gf.tools.ToolResponseSpec
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiLiveProtocolTest {

    @Test
    fun setupMessagePinsModelAudioModalityAndRealtimeVad() {
        val setup = GeminiLiveProtocol.buildSetupMessage(
            voiceName = "Aoede",
            systemInstruction = "You are Labu.",
            tools = buildJsonArray { },
            resumptionHandle = "handle_123"
        )
        assertTrue(setup.contains("models/gemini-3.1-flash-live-preview"))
        assertTrue(setup.contains("\"responseModalities\":[\"AUDIO\"]"))
        assertTrue(!setup.contains("thinkingConfig"))
        assertTrue(setup.contains("\"automaticActivityDetection\""))
        assertTrue(setup.contains("\"handle\":\"handle_123\""))
    }

    @Test
    fun parseServerMessageHandlesMultiPartTurnAndInterrupt() {
        val payload = """
            {
              "serverContent": {
                "modelTurn": {
                  "parts": [
                    {"inlineData": {"mimeType": "audio/pcm;rate=24000", "data": "AAAA"}},
                    {"inlineData": {"mimeType": "audio/pcm;rate=24000", "data": "BBBB"}}
                  ]
                },
                "outputTranscription": {"text": "Hey there!"},
                "interrupted": true,
                "turnComplete": true
              }
            }
        """.trimIndent()

        val events = GeminiLiveProtocol.parseServerMessage(payload)
        assertEquals(2, events.filterIsInstance<LiveServerEvent.AudioChunk>().size)
        assertEquals(1, events.filterIsInstance<LiveServerEvent.OutputTranscript>().size)
        assertTrue(events.any { it is LiveServerEvent.Interrupted })
        assertTrue(events.any { it is LiveServerEvent.TurnComplete })
    }

    @Test
    fun parseServerMessageSurfacesServerErrorInsteadOfDropping() {
        val payload = """
            {
              "error": {
                "code": 400,
                "message": "Invalid argument in setup",
                "status": "INVALID_ARGUMENT"
              }
            }
        """.trimIndent()

        val events = GeminiLiveProtocol.parseServerMessage(payload)
        val err = events.filterIsInstance<LiveServerEvent.ServerError>().single()
        assertEquals(400, err.code)
        assertEquals("INVALID_ARGUMENT", err.status)
        assertTrue(err.message.contains("Invalid argument"))
    }

    @Test
    fun parseServerToolCallAndBuildToolResponse() {
        val payload = """
            {
              "toolCall": {
                "functionCalls": [
                  {"id": "call-42", "name": "run_core_brain_task", "args": {"intent": "check battery"}}
                ]
              }
            }
        """.trimIndent()

        val events = GeminiLiveProtocol.parseServerMessage(payload)
        val tc = events.filterIsInstance<LiveServerEvent.ToolCalls>().single()
        assertEquals("call-42", tc.calls.single().id)
        assertEquals("check battery", tc.calls.single().args["intent"])

        val responseJson = GeminiLiveProtocol.buildToolResponseMessage(
            listOf(
                ToolResponseSpec(
                    id = "call-42",
                    name = "run_core_brain_task",
                    responseJson = buildJsonObject { put("ok", true) }
                )
            )
        )
        assertTrue(responseJson.contains("\"toolResponse\""))
        assertTrue(responseJson.contains("\"id\":\"call-42\""))
    }
}
