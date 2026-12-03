package com.darkvex.labu.ai.gf.mcp.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
data class McpToolDescriptor(
    val name: String,
    val description: String,
    val serverId: String,
    val isLocal: Boolean,
    val serverName: String = serverId,
    val transport: String = if (isLocal) "LOCAL" else "HTTP"
)

@Serializable
data class McpJsonRpcRequest(
    val jsonrpc: String = "2.0",
    val id: String,
    val method: String,
    val params: JsonObject? = null
)

@Serializable
data class McpJsonRpcError(
    val code: Int,
    val message: String
)

@Serializable
data class McpJsonRpcResponse(
    val jsonrpc: String = "2.0",
    val id: String? = null,
    val result: JsonElement? = null,
    val error: McpJsonRpcError? = null
)

data class McpExecutionResult(
    val ok: Boolean,
    val summary: String,
    val payloadJson: String
)
