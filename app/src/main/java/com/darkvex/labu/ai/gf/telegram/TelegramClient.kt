package com.darkvex.labu.ai.gf.telegram

import com.darkvex.labu.ai.gf.core.security.InputSanitizer
import com.darkvex.labu.ai.gf.telegram.model.TelegramApiResponse
import com.darkvex.labu.ai.gf.telegram.model.TelegramPayloadType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

/**
 * Telegram Bot API HTTP client supporting text reports/logs, documents, photos, and videos.
 */
class TelegramClient(
    private val httpClient: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun testConnection(botToken: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(botToken.isNotBlank()) { "Telegram bot token is not configured" }
            val req = Request.Builder()
                .url("https://api.telegram.org/bot$botToken/getMe")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body.string()
                val parsed = runCatching { json.decodeFromString<TelegramApiResponse>(body) }.getOrNull()
                if (!resp.isSuccessful || parsed?.ok == false) {
                    error("HTTP ${resp.code}: ${parsed?.description ?: body.take(180)}")
                }
                "Connected to Telegram Bot API (HTTP ${resp.code})"
            }
        }
    }

    suspend fun dispatch(
        botToken: String,
        chatId: String,
        payloadType: TelegramPayloadType,
        caption: String,
        file: File? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(botToken.isNotBlank()) { "Telegram bot token is not configured" }
            require(chatId.isNotBlank()) { "Telegram target chat ID is not configured" }

            val cleanCaption = InputSanitizer.sanitizeText(caption, maxLength = 4000)
            val request = when (payloadType) {
                TelegramPayloadType.MESSAGE,
                TelegramPayloadType.REPORT,
                TelegramPayloadType.LOG -> {
                    if (file != null && file.isFile) {
                        buildMultipartRequest(
                            botToken = botToken,
                            method = "sendDocument",
                            chatId = chatId,
                            fieldName = "document",
                            file = file,
                            mime = "text/plain",
                            caption = cleanCaption
                        )
                    } else {
                        val formBody = okhttp3.FormBody.Builder()
                            .add("chat_id", chatId)
                            .add("text", cleanCaption.ifBlank { "Labu AI notification" })
                            .build()
                        Request.Builder()
                            .url("https://api.telegram.org/bot$botToken/sendMessage")
                            .post(formBody)
                            .build()
                    }
                }
                TelegramPayloadType.DOCUMENT -> {
                    val target = requireNotNull(file?.takeIf { it.isFile }) { "Missing document file" }
                    buildMultipartRequest(botToken, "sendDocument", chatId, "document", target, "application/octet-stream", cleanCaption)
                }
                TelegramPayloadType.PHOTO -> {
                    val target = requireNotNull(file?.takeIf { it.isFile }) { "Missing photo file" }
                    buildMultipartRequest(botToken, "sendPhoto", chatId, "photo", target, "image/*", cleanCaption)
                }
                TelegramPayloadType.VIDEO -> {
                    val target = requireNotNull(file?.takeIf { it.isFile }) { "Missing video file" }
                    buildMultipartRequest(botToken, "sendVideo", chatId, "video", target, "video/mp4", cleanCaption)
                }
            }

            httpClient.newCall(request).execute().use { response ->
                val bodyText = response.body.string()
                val parsed = runCatching { json.decodeFromString<TelegramApiResponse>(bodyText) }.getOrNull()
                if (!response.isSuccessful || parsed?.ok == false) {
                    error("Telegram API HTTP ${response.code}: ${parsed?.description ?: bodyText.take(200)}")
                }
            }
        }
    }

    private fun buildMultipartRequest(
        botToken: String,
        method: String,
        chatId: String,
        fieldName: String,
        file: File,
        mime: String,
        caption: String
    ): Request {
        val bodyBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId)
            .addFormDataPart(fieldName, file.name, file.asRequestBody(mime.toMediaType()))
        if (caption.isNotBlank()) {
            bodyBuilder.addFormDataPart("caption", caption.take(1024))
        }
        return Request.Builder()
            .url("https://api.telegram.org/bot$botToken/$method")
            .post(bodyBuilder.build())
            .build()
    }
}
