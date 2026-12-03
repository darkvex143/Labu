package com.darkvex.labu.ai.gf.data.config

import com.darkvex.labu.ai.gf.core.security.InputSanitizer
import com.darkvex.labu.ai.gf.data.storage.FileSystemManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Serializable
data class PromptDocument(
    val version: Int = 1,
    val role: String = "SuperAdminCoreAgent",
    val updatedAtIso: String = "",
    val systemPrompt: String = "",
    val rules: List<String> = listOf(
        "Respond naturally in spoken conversation ONLY; keep answers crisp and conversational.",
        "Never leak internal planning or tool schemas verbatim unless inspected in debug mode.",
        "Use Core Brain and Sub-Agents when delegating multi-step work."
    )
)

/**
 * Reads, writes, edits, validates, backs up, and restores Super Admin JSON/YAML prompt files
 * inside `filesDir/core/prompts/`.
 */
class PromptFileManager(
    private val fileSystem: FileSystemManager
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun promptsDir(): File = fileSystem.corePromptsDir()
    private fun backupsDir(): File = File(promptsDir(), "backups").apply { mkdirs() }

    fun promptFile(format: String): File {
        val ext = if (format.equals("YAML", ignoreCase = true)) "yaml" else "json"
        return File(promptsDir(), "core_system_prompt.$ext")
    }

    suspend fun ensureInitialized(defaultPrompt: String) = withContext(Dispatchers.IO) {
        val jsonFile = promptFile("JSON")
        if (!jsonFile.exists()) {
            val doc = PromptDocument(
                version = 1,
                updatedAtIso = nowIso(),
                systemPrompt = defaultPrompt
            )
            jsonFile.writeText(json.encodeToString(doc))
        }
        val yamlFile = promptFile("YAML")
        if (!yamlFile.exists()) {
            yamlFile.writeText(toYaml(PromptDocument(version = 1, updatedAtIso = nowIso(), systemPrompt = defaultPrompt)))
        }
    }

    suspend fun readPromptRaw(format: String): String = withContext(Dispatchers.IO) {
        val file = promptFile(format)
        if (!file.exists()) return@withContext ""
        file.readText()
    }

    suspend fun writePromptRaw(
        format: String,
        rawContent: String,
        createBackupFirst: Boolean = true
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val upper = if (format.equals("YAML", ignoreCase = true)) "YAML" else "JSON"
            val sanitized = InputSanitizer.sanitizeText(rawContent, 24_000)
            if (sanitized.isBlank()) error("Prompt content cannot be blank")
            if (upper == "JSON") {
                json.parseToJsonElement(sanitized)
            }
            val target = promptFile(upper)
            if (createBackupFirst && target.exists()) {
                createBackupLocked(upper, target.readText())
            }
            target.writeText(sanitized)
            target
        }
    }

    suspend fun updateSystemPromptText(
        newPrompt: String,
        format: String
    ): Result<PromptDocument> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanPrompt = InputSanitizer.sanitizeText(newPrompt, 16_000).trim()
            if (cleanPrompt.isBlank()) error("System prompt text cannot be empty")
            val jsonFile = promptFile("JSON")
            val prevVersion = runCatching {
                json.decodeFromString<PromptDocument>(jsonFile.readText()).version
            }.getOrDefault(0)
            if (jsonFile.exists()) {
                createBackupLocked("JSON", jsonFile.readText())
            }
            val doc = PromptDocument(
                version = prevVersion + 1,
                updatedAtIso = nowIso(),
                systemPrompt = cleanPrompt
            )
            jsonFile.writeText(json.encodeToString(doc))
            promptFile("YAML").writeText(toYaml(doc))
            doc
        }
    }

    suspend fun createBackupSnapshot(format: String): File = withContext(Dispatchers.IO) {
        val upper = if (format.equals("YAML", ignoreCase = true)) "YAML" else "JSON"
        val current = promptFile(upper).takeIf { it.exists() }?.readText().orEmpty()
        createBackupLocked(upper, current)
    }

    suspend fun listBackups(): List<File> = withContext(Dispatchers.IO) {
        backupsDir().listFiles()
            ?.filter { it.isFile }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
    }

    suspend fun restoreBackup(filename: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = InputSanitizer.sanitizeFileName(filename)
            val src = File(backupsDir(), cleanName)
            if (!src.isFile) error("Backup '$cleanName' not found")
            val content = src.readText()
            val format = if (cleanName.endsWith(".yaml")) "YAML" else "JSON"
            val target = promptFile(format)
            if (target.exists()) {
                createBackupLocked(format, target.readText())
            }
            target.writeText(content)
            content
        }
    }

    private fun createBackupLocked(format: String, content: String): File {
        val ext = if (format == "YAML") "yaml" else "json"
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val backup = File(backupsDir(), "prompt_${stamp}.$ext")
        backup.writeText(content)
        // Retain latest 25 backups
        backupsDir().listFiles()
            ?.filter { it.isFile }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(25)
            ?.forEach { it.delete() }
        return backup
    }

    private fun toYaml(doc: PromptDocument): String = buildString {
        appendLine("version: ${doc.version}")
        appendLine("role: ${doc.role}")
        appendLine("updatedAtIso: \"${doc.updatedAtIso}\"")
        appendLine("systemPrompt: |")
        doc.systemPrompt.lines().forEach { line ->
            appendLine("  $line")
        }
        appendLine("rules:")
        doc.rules.forEach { rule ->
            appendLine("  - \"${rule.replace("\"", "'")}\"")
        }
    }

    private fun nowIso(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(Date())
}
