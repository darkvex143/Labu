package com.darkvex.labu.ai.gf.mcp

import com.darkvex.labu.ai.gf.core.debug.DebugLogger
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import com.darkvex.labu.ai.gf.core.security.InputSanitizer
import com.darkvex.labu.ai.gf.core.security.SecureVault
import com.darkvex.labu.ai.gf.data.config.LabuConfigStore
import com.darkvex.labu.ai.gf.mcp.protocol.McpExecutionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Hybrid Termux / Remote Server Bridge client (`http://127.0.0.1:8765` by default).
 * Allows Labu OS to run Python, Node, PHP, Git CLI, SSH, and STDIO MCP servers cleanly
 * whenever a companion bridge process is listening locally or over TLS.
 */
class TermuxBridgeClient(
    private val httpClient: OkHttpClient,
    private val configStore: LabuConfigStore,
    private val vault: SecureVault,
    private val logger: DebugLogger
) {
    suspend fun checkHealth(): McpExecutionResult = withContext(Dispatchers.IO) {
        val cfg = configStore.current.hybridBridge
        if (!cfg.enabled) {
            return@withContext McpExecutionResult(false, "Hybrid bridge disabled in config", """{"ok":false,"disabled":true}""")
        }
        val base = InputSanitizer.validateUrl(cfg.bridgeBaseUrl)
            ?: return@withContext McpExecutionResult(false, "Invalid bridge URL", """{"ok":false,"error":"invalid_url"}""")

        val target = "${base.trimEnd('/')}/health"
        runCatching {
            val req = requestBuilder(target).get().build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                logger.i(LogCategory.TOOL, "TermuxBridge", "Bridge online at $base")
                McpExecutionResult(true, "Hybrid Bridge Online ($base)", body.ifBlank { """{"ok":true}""" })
            }
        }.getOrElse { err ->
            McpExecutionResult(
                ok = false,
                summary = "Hybrid bridge offline at $base (${err.message ?: "not running"})",
                payloadJson = """{"ok":false,"bridgeUrl":"$base","hint":"Start your Termux/Node bridge daemon or switch endpoint in Settings."}"""
            )
        }
    }

    suspend fun executeBridgeAction(
        endpointPath: String,
        payload: Map<String, String>
    ): McpExecutionResult = withContext(Dispatchers.IO) {
        val cfg = configStore.current.hybridBridge
        if (!cfg.enabled) {
            return@withContext McpExecutionResult(false, "Hybrid bridge disabled", """{"ok":false,"disabled":true}""")
        }
        val base = InputSanitizer.validateUrl(cfg.bridgeBaseUrl)
            ?: return@withContext McpExecutionResult(false, "Invalid bridge URL", """{"ok":false,"error":"invalid_url"}""")

        val url = "${base.trimEnd('/')}/${endpointPath.trimStart('/')}"
        val jsonBody = buildJsonObject {
            payload.forEach { (k, v) -> put(k, InputSanitizer.sanitizeText(v, 8192)) }
        }.toString()

        runCatching {
            val req = requestBuilder(url)
                .post(jsonBody.toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body.string()
                if (!resp.isSuccessful) error("HTTP ${resp.code}: ${raw.take(240)}")
                logger.i(LogCategory.TOOL, "TermuxBridge", "Executed $endpointPath (${resp.code})")
                McpExecutionResult(true, "Bridge executed $endpointPath", raw.ifBlank { """{"ok":true}""" })
            }
        }.getOrElse { err ->
            logger.w(LogCategory.TOOL, "TermuxBridge", "$endpointPath failed: ${err.message}")
            McpExecutionResult(
                ok = false,
                summary = "Bridge unavailable (${err.message ?: "offline"}). Local Termux daemon needed for Python/Node/PHP/Git CLI.",
                payloadJson = """{"ok":false,"offline":true,"error":${org.json.JSONObject.quote(err.message ?: "offline")}}"""
            )
        }
    }

    private fun requestBuilder(url: String): Request.Builder {
        val builder = Request.Builder().url(url)
        val encrypted = configStore.current.hybridBridge.encryptedBridgeToken
        if (encrypted.isNotBlank()) {
            val token = vault.decrypt(encrypted)
            if (token.isNotBlank()) {
                builder.header("Authorization", "Bearer $token")
            }
        }
        return builder
    }
}
