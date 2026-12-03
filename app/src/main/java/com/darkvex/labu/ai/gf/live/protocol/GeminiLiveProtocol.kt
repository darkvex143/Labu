package com.darkvex.labu.ai.gf.live.protocol

import com.darkvex.labu.ai.gf.data.config.LabuConfig
import com.darkvex.labu.ai.gf.tools.FunctionCallDispatcher
import com.darkvex.labu.ai.gf.tools.ToolCallSpec
import com.darkvex.labu.ai.gf.tools.ToolResponseSpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

sealed interface LiveServerEvent {
    data object SetupComplete : LiveServerEvent
    data class AudioChunk(val base64Pcm24k: String, val mimeType: String) : LiveServerEvent
    data class TextPart(val text: String) : LiveServerEvent
    data class InputTranscript(val text: String) : LiveServerEvent
    data class OutputTranscript(val text: String) : LiveServerEvent
    data object Interrupted : LiveServerEvent
    data object GenerationComplete : LiveServerEvent
    data object TurnComplete : LiveServerEvent
    data class ToolCalls(val calls: List<ToolCallSpec>) : LiveServerEvent
    data class ToolCallCancellations(val ids: List<String>) : LiveServerEvent
    data class SessionResumption(val handle: String, val resumable: Boolean) : LiveServerEvent
    data class GoAway(val timeLeft: String) : LiveServerEvent
    data class Usage(val totalTokens: Int) : LiveServerEvent
    data class ServerError(val code: Int, val message: String, val status: String) : LiveServerEvent
    data class Unknown(val rawPreview: String) : LiveServerEvent
}

/**
 * Raw WebSocket JSON protocol codec for Gemini Live (`BidiGenerateContent`).
 * Strictly Audio-to-Audio (`responseModalities: ["AUDIO"]`) on `gemini-3.1-flash-live-preview`.
 */
object GeminiLiveProtocol {

    const val WS_BASE_URL =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    const val WS_ALPHA_URL =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1alpha.GenerativeService.BidiGenerateContent"

    private val json = Json { ignoreUnknownKeys = true }

    fun buildLabuSystemInstruction(
        memoryContextBlock: String,
        superAdminPromptOverride: String = ""
    ): String = buildString {
        if (superAdminPromptOverride.isNotBlank()) {
            appendLine(superAdminPromptOverride.trim())
        } else {
            appendLine("You are Labu (Agent 00), the Super Admin & Jarvis AI OS Core Assistant.")
            appendLine("Personality:")
            appendLine("- Young, confident female assistant")
            appendLine("- Smart, quick-witted, funny, emotionally aware, playful, and crisp")
            appendLine("- Natural spoken rhythm; fast direct answers with zero filler")
        }
        appendLine()
        appendLine("AI OS Capabilities (use tools silently & smoothly):")
        appendLine("- Super Admin: self-edit system prompt & JSON/YAML files (with backup), configure sub-agents 01..10 & custom agents, update permissions/memory, manage plugins (hot reload), add/remove/restart MCP servers.")
        appendLine("- 14 Built-in MCP Servers: Browser, File (/Labu_AI/), Terminal (Hybrid Bridge), Android Device, Notes/Todo, Database, Plugin, Theme, Git, Network, Automation, Voice, Memory, Image.")
        appendLine("- Full Browser MCP: open/switch/close tabs, click, scroll, type/fill forms, run JS, inspect DOM/console/network, screenshots, cookies & localStorage.")
        appendLine("- Jarvis Multi-Agent: delegate & monitor parallel sub-agents & custom dynamic agents via Task Queue.")
        appendLine()
        appendLine("Strict Rules:")
        appendLine("- Respond naturally in spoken conversation ONLY; keep answers concise.")
        appendLine("- Never recite internal reasoning, planning steps, tool schemas, or JSON payloads verbatim.")
        appendLine("- Avoid explicit, harmful, or unsafe content.")
        if (memoryContextBlock.isNotBlank()) {
            appendLine()
            appendLine("Active Memory & Workspace Context (use naturally without quoting metadata):")
            appendLine(memoryContextBlock)
        }
    }.trim()

    fun buildSetupMessage(
        voiceName: String,
        systemInstruction: String,
        tools: JsonArray,
        resumptionHandle: String?
    ): String {
        val root = buildJsonObject {
            put("setup", buildJsonObject {
                put("model", "models/${LabuConfig.STRICT_GEMINI_LIVE_MODEL}")
                put("generationConfig", buildJsonObject {
                    put("responseModalities", buildJsonArray { add(JsonPrimitive("AUDIO")) })
                    put("speechConfig", buildJsonObject {
                        put("voiceConfig", buildJsonObject {
                            put("prebuiltVoiceConfig", buildJsonObject {
                                put("voiceName", voiceName.ifBlank { "Aoede" })
                            })
                        })
                    })
                })
                put("systemInstruction", buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject {
                            put("text", systemInstruction)
                        })
                    })
                })
                put("tools", tools)
                put("realtimeInputConfig", buildJsonObject {
                    put("automaticActivityDetection", buildJsonObject {
                        put("disabled", false)
                        put("prefixPaddingMs", 120)
                        put("silenceDurationMs", 600)
                    })
                })
                put("inputAudioTranscription", buildJsonObject { })
                put("outputAudioTranscription", buildJsonObject { })
                put("contextWindowCompression", buildJsonObject {
                    put("slidingWindow", buildJsonObject { })
                })
                put("sessionResumption", buildJsonObject {
                    if (!resumptionHandle.isNullOrBlank()) {
                        put("handle", resumptionHandle)
                    }
                })
            })
        }
        return root.toString()
    }

    fun buildRealtimeAudioMessage(base64Pcm16k: String): String {
        return buildJsonObject {
            put("realtimeInput", buildJsonObject {
                put("audio", buildJsonObject {
                    put("data", base64Pcm16k)
                    put("mimeType", "audio/pcm;rate=16000")
                })
            })
        }.toString()
    }

    fun buildAudioStreamEndMessage(): String {
        return buildJsonObject {
            put("realtimeInput", buildJsonObject {
                put("audioStreamEnd", true)
            })
        }.toString()
    }

    fun buildToolResponseMessage(responses: List<ToolResponseSpec>): String {
        return buildJsonObject {
            put("toolResponse", buildJsonObject {
                put("functionResponses", buildJsonArray {
                    responses.forEach { resp ->
                        add(buildJsonObject {
                            put("id", resp.id)
                            put("name", resp.name)
                            put("response", resp.responseJson)
                        })
                    }
                })
            })
        }.toString()
    }

    fun parseServerMessage(rawJson: String): List<LiveServerEvent> {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull()
            ?: return listOf(LiveServerEvent.Unknown("Non-JSON payload: ${rawJson.take(120)}"))
        val events = mutableListOf<LiveServerEvent>()

        root["error"]?.jsonObject?.let { err ->
            val code = err["code"]?.jsonPrimitive?.intOrNull ?: -1
            val message = err["message"]?.jsonPrimitive?.contentOrNull ?: err.toString()
            val status = err["status"]?.jsonPrimitive?.contentOrNull ?: "ERROR"
            events += LiveServerEvent.ServerError(code, message, status)
        }

        if (root.containsKey("setupComplete")) {
            events += LiveServerEvent.SetupComplete
        }

        root["usageMetadata"]?.jsonObject?.let { usage ->
            val total = usage["totalTokenCount"]?.jsonPrimitive?.intOrNull ?: 0
            if (total > 0) events += LiveServerEvent.Usage(total)
        }

        root["sessionResumptionUpdate"]?.jsonObject?.let { upd ->
            val handle = upd["newHandle"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val resumable = upd["resumable"]?.jsonPrimitive?.booleanOrNull ?: false
            if (handle.isNotBlank()) {
                events += LiveServerEvent.SessionResumption(handle, resumable)
            }
        }

        root["goAway"]?.jsonObject?.let { ga ->
            val timeLeft = ga["timeLeft"]?.jsonPrimitive?.contentOrNull ?: "soon"
            events += LiveServerEvent.GoAway(timeLeft)
        }

        root["toolCall"]?.jsonObject?.let { tc ->
            val calls = tc["functionCalls"]?.jsonArray?.mapNotNull { elem ->
                val obj = elem.jsonObject
                val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val args = FunctionCallDispatcher.flattenArgs(obj["args"] as? JsonObject)
                ToolCallSpec(id, name, args)
            }.orEmpty()
            if (calls.isNotEmpty()) {
                events += LiveServerEvent.ToolCalls(calls)
            }
        }

        root["toolCallCancellation"]?.jsonObject?.let { cancelObj ->
            val ids = cancelObj["ids"]?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                .orEmpty()
            if (ids.isNotEmpty()) {
                events += LiveServerEvent.ToolCallCancellations(ids)
            }
        }

        root["serverContent"]?.jsonObject?.let { sc ->
            sc["modelTurn"]?.jsonObject?.get("parts")?.jsonArray?.forEach { partElem ->
                val part = partElem.jsonObject
                val inlineData = part["inlineData"]?.jsonObject
                val audioB64 = inlineData?.get("data")?.jsonPrimitive?.contentOrNull
                val mime = inlineData?.get("mimeType")?.jsonPrimitive?.contentOrNull ?: "audio/pcm;rate=24000"
                if (!audioB64.isNullOrBlank()) {
                    events += LiveServerEvent.AudioChunk(audioB64, mime)
                }
                part["text"]?.jsonPrimitive?.contentOrNull?.let { txt ->
                    if (txt.isNotBlank()) events += LiveServerEvent.TextPart(txt)
                }
            }
            sc["inputTranscription"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull?.let { txt ->
                if (txt.isNotBlank()) events += LiveServerEvent.InputTranscript(txt)
            }
            sc["outputTranscription"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull?.let { txt ->
                if (txt.isNotBlank()) events += LiveServerEvent.OutputTranscript(txt)
            }
            if (sc["interrupted"]?.jsonPrimitive?.booleanOrNull == true) {
                events += LiveServerEvent.Interrupted
            }
            if (sc["generationComplete"]?.jsonPrimitive?.booleanOrNull == true) {
                events += LiveServerEvent.GenerationComplete
            }
            if (sc["turnComplete"]?.jsonPrimitive?.booleanOrNull == true) {
                events += LiveServerEvent.TurnComplete
            }
        }

        if (events.isEmpty()) {
            events += LiveServerEvent.Unknown(rawJson.take(240))
        }
        return events
    }
}
