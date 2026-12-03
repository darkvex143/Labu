package com.darkvex.labu.ai.gf.telegram.model

import kotlinx.serialization.Serializable

enum class TelegramTargetRole(val wire: String) {
    USER("user"),
    ADMIN("admin")
}

enum class TelegramPayloadType(val wire: String) {
    MESSAGE("message"),
    DOCUMENT("document"),
    PHOTO("photo"),
    VIDEO("video"),
    REPORT("report"),
    LOG("log")
}

@Serializable
data class TelegramApiResponse(
    val ok: Boolean = false,
    val description: String? = null
)

data class TelegramQueueStatus(
    val pendingCount: Int = 0,
    val lastResult: String = "Idle"
)
