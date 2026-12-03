package com.darkvex.labu.ai.gf.data.storage

import android.content.Context
import com.darkvex.labu.ai.gf.core.security.InputSanitizer
import com.darkvex.labu.ai.gf.nativebridge.LabuNativeAudio
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * Enforces Labu AI storage & workspace rules:
 * - Core files (`labu_core.db`, `labu_config.json`) stay isolated & protected inside `filesDir/core/`.
 * - Automatically creates `/Labu_AI/` workspace inside app storage with:
 *   Projects/, Downloads/, Images/, Documents/, Reports/, Memory/, Cache/, Logs/, Exports/, Workspace/
 * - Core Agent & Tools have file permission strictly inside `/Labu_AI/` (no unrestricted device access).
 */
class FileSystemManager(context: Context) {

    private val filesRoot: File = context.filesDir.canonicalFile
    private val coreDir: File = File(filesRoot, CORE_DIR_NAME).apply { mkdirs() }
    private val workspaceRoot: File = File(filesRoot, LABU_AI_DIR_NAME).apply { mkdirs() }

    init {
        ensureWorkspaceDirectories()
    }

    fun ensureWorkspaceDirectories() {
        WORKSPACE_FOLDERS.forEach { folder ->
            File(workspaceRoot, folder).mkdirs()
        }
    }

    fun mainDatabaseFile(): File = File(coreDir, MAIN_DB_NAME)

    fun mainConfigFile(): File = File(coreDir, MAIN_CONFIG_NAME)

    fun corePromptsDir(): File = File(coreDir, "prompts").apply { mkdirs() }

    fun pluginsDir(): File = File(workspaceRoot, "Plugins").apply { mkdirs() }

    fun workspaceRootDir(): File = workspaceRoot

    fun workspaceFolder(name: String): File {
        val clean = WORKSPACE_FOLDERS.firstOrNull { it.equals(name, ignoreCase = true) } ?: "Workspace"
        return File(workspaceRoot, clean).apply { mkdirs() }
    }

    fun logsDir(): File = workspaceFolder("Logs")
    fun reportsDir(): File = workspaceFolder("Reports")
    fun exportsDir(): File = workspaceFolder("Exports")
    fun downloadsDir(): File = workspaceFolder("Downloads")
    fun imagesDir(): File = workspaceFolder("Images")

    fun isProtectedCorePath(target: File): Boolean {
        val canonicalTarget = runCatching { target.canonicalFile }.getOrNull() ?: return true
        val corePath = coreDir.canonicalPath
        val candPath = canonicalTarget.path
        return candPath == corePath || candPath.startsWith("$corePath${File.separator}")
    }

    fun resolveWorkspacePath(relativePath: String): File? {
        val resolved = InputSanitizer.resolveInsideJail(workspaceRoot, relativePath) ?: return null
        if (isProtectedCorePath(resolved)) return null
        return resolved
    }

    fun createOrEditWorkspaceFile(relativePath: String, content: String, append: Boolean = false): File? {
        val target = resolveWorkspacePath(relativePath) ?: return null
        target.parentFile?.mkdirs()
        if (append && target.exists()) {
            target.appendText(content, StandardCharsets.UTF_8)
        } else {
            target.writeText(content, StandardCharsets.UTF_8)
        }
        return target
    }

    fun readWorkspaceFile(relativePath: String, maxChars: Int = 32_000): String? {
        val target = resolveWorkspacePath(relativePath)?.takeIf { it.isFile } ?: return null
        return InputSanitizer.sanitizeText(target.readText(StandardCharsets.UTF_8), maxChars)
    }

    fun renameOrMoveWorkspaceFile(sourceRelativePath: String, destRelativePath: String): File? {
        val src = resolveWorkspacePath(sourceRelativePath)?.takeIf { it.exists() } ?: return null
        val dst = resolveWorkspacePath(destRelativePath) ?: return null
        dst.parentFile?.mkdirs()
        return if (src.renameTo(dst)) dst else null
    }

    fun deleteWorkspaceFile(relativePath: String): Boolean {
        val target = resolveWorkspacePath(relativePath)?.takeIf { it.isFile } ?: return false
        return target.delete()
    }

    fun searchWorkspaceFiles(query: String, limit: Int = 30): List<File> {
        val q = query.trim().lowercase()
        return workspaceRoot.walkTopDown()
            .filter { it.isFile }
            .filter { f ->
                q.isBlank() || f.name.lowercase().contains(q) ||
                    f.relativeTo(workspaceRoot).path.lowercase().contains(q)
            }
            .sortedByDescending { it.lastModified() }
            .take(limit)
            .toList()
    }

    /**
     * Writes a deduplicated generated artifact inside `/Labu_AI/<subFolder>/`.
     */
    fun writeGeneratedArtifact(
        subFolder: String,
        requestedName: String,
        bytes: ByteArray
    ): File {
        val folder = workspaceFolder(subFolder)
        val safeName = InputSanitizer.sanitizeFileName(requestedName)
        val contentHash = LabuNativeAudio.computeHash64(bytes).toULong().toString(16)

        folder.listFiles()?.firstOrNull { existing ->
            existing.isFile && existing.name.contains("_$contentHash.")
        }?.let { return it }

        val dotIdx = safeName.lastIndexOf('.')
        val finalName = if (dotIdx > 0) {
            val base = safeName.substring(0, dotIdx)
            val ext = safeName.substring(dotIdx)
            "${base}_$contentHash$ext"
        } else {
            "${safeName}_$contentHash.dat"
        }

        val dest = File(folder, finalName)
        if (!dest.exists()) {
            dest.writeBytes(bytes)
        }
        return dest
    }

    fun writeGeneratedText(subFolder: String, requestedName: String, content: String): File =
        writeGeneratedArtifact(subFolder, requestedName, content.toByteArray(StandardCharsets.UTF_8))

    fun listGeneratedFiles(limit: Int = 50): List<File> = searchWorkspaceFiles("", limit)

    fun autoCleanup(maxAgeHours: Int, maxTotalMb: Int): Int {
        val now = System.currentTimeMillis()
        val maxAgeMs = maxAgeHours.coerceAtLeast(1) * 3_600_000L
        var removed = 0

        val cacheAndLogs = listOf(workspaceFolder("Cache"), workspaceFolder("Downloads"))
        val files = cacheAndLogs.flatMap { dir ->
            dir.walkTopDown().filter { it.isFile }.toList()
        }.sortedBy { it.lastModified() }.toMutableList()

        val it = files.iterator()
        while (it.hasNext()) {
            val f = it.next()
            if (now - f.lastModified() > maxAgeMs && f.delete()) {
                removed++
                it.remove()
            }
        }

        val maxBytes = maxTotalMb.coerceAtLeast(4) * 1024L * 1024L
        var totalBytes = workspaceRoot.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        for (f in files) {
            if (totalBytes <= maxBytes) break
            val len = f.length()
            if (f.delete()) {
                totalBytes -= len
                removed++
            }
        }
        return removed
    }

    companion object {
        private const val CORE_DIR_NAME = "core"
        private const val LABU_AI_DIR_NAME = "Labu_AI"
        private const val MAIN_DB_NAME = "labu_core.db"
        private const val MAIN_CONFIG_NAME = "labu_config.json"

        val WORKSPACE_FOLDERS = listOf(
            "Projects",
            "Downloads",
            "Images",
            "Documents",
            "Reports",
            "Memory",
            "Cache",
            "Logs",
            "Exports",
            "Workspace",
            "Plugins"
        )
    }
}
