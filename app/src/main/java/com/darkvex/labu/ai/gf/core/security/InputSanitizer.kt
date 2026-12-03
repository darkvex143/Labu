package com.darkvex.labu.ai.gf.core.security

import com.darkvex.labu.ai.gf.nativebridge.LabuNativeAudio
import java.io.File
import java.net.URI

/**
 * Sanitizes external and LLM-provided inputs (tool arguments, file paths, URLs, logs).
 */
object InputSanitizer {

    private val allowedUrlSchemes = setOf("https", "http", "wss")
    private val blockedHosts = setOf("169.254.169.254", "metadata.google.internal")

    fun sanitizeText(raw: String, maxLength: Int = 16_384): String {
        val cleaned = LabuNativeAudio.sanitizeText(raw)
        return if (cleaned.length > maxLength) cleaned.take(maxLength) else cleaned
    }

    fun sanitizeFileName(raw: String): String {
        val cleaned = sanitizeText(raw, maxLength = 128)
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .trim('.')
        return cleaned.ifBlank { "labu_artifact" }
    }

    /**
     * Resolves `relativePath` safely inside `rootDir`, preventing `..` traversal or symlink escapes.
     */
    fun resolveInsideJail(rootDir: File, relativePath: String): File? {
        val clean = sanitizeText(relativePath, maxLength = 512)
            .replace('\\', '/')
            .trimStart('/')
        if (clean.isBlank() || clean.contains("..")) return null

        val canonicalRoot = rootDir.canonicalFile
        val candidate = File(canonicalRoot, clean).canonicalFile
        val rootPath = canonicalRoot.path
        val candPath = candidate.path
        return if (candPath == rootPath || candPath.startsWith("$rootPath${File.separator}")) {
            candidate
        } else {
            null
        }
    }

    fun validateUrl(rawUrl: String): String? {
        val trimmed = sanitizeText(rawUrl, maxLength = 2048).trim()
        if (trimmed.isBlank()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (scheme !in allowedUrlSchemes) return null
        if (host in blockedHosts) return null
        return trimmed
    }

    fun maskSecret(secret: String): String {
        if (secret.length <= 8) return "****"
        return "${secret.take(4)}...${secret.takeLast(4)}"
    }
}
