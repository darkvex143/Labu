package com.darkvex.labu.ai.gf.core.debug

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

enum class LogCategory {
    STARTUP,
    VOICE,
    GEMINI,
    API,
    AUDIO,
    AGENT,
    MEMORY,
    TOOL,
    BROWSER,
    PERMISSION,
    JNI,
    CPP,
    CRASH,
    PERFORMANCE
}

enum class LogLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR
}

@Immutable
data class DebugLogEntry(
    val id: Long,
    val timestampMs: Long,
    val timeText: String,
    val category: LogCategory,
    val level: LogLevel,
    val source: String,
    val message: String,
    val durationMs: Long? = null,
    val payload: String = "",
    val stackTrace: String = ""
)

/**
 * Full-visibility Debug Console logger capturing all pipeline layers:
 * Startup, Voice, Gemini, API, Audio, Agent, Memory, Tool, Browser, Permission, JNI, C++, Crash, Performance.
 * Never swallows errors, warnings, exceptions, or raw request/response payloads (secrets masked).
 */
class DebugLogger {

    private val seq = AtomicLong(0L)
    private val lock = Any()
    private val buffer = ArrayDeque<DebugLogEntry>(MAX_IN_MEMORY_LOGS)
    private val _entries = MutableStateFlow<List<DebugLogEntry>>(emptyList())
    val entries: StateFlow<List<DebugLogEntry>> = _entries.asStateFlow()

    @Volatile
    private var persistentLogFile: File? = null

    fun attachLogDirectory(logsDir: File) {
        runCatching {
            logsDir.mkdirs()
            persistentLogFile = File(logsDir, "labu_debug.log")
        }
    }

    fun log(
        category: LogCategory,
        level: LogLevel,
        source: String,
        message: String,
        durationMs: Long? = null,
        payload: String = "",
        throwable: Throwable? = null
    ) {
        val now = System.currentTimeMillis()
        val timeText = formatTime(now)
        val stack = if (throwable != null) {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            sw.toString().take(4000)
        } else {
            ""
        }

        val entry = DebugLogEntry(
            id = seq.incrementAndGet(),
            timestampMs = now,
            timeText = timeText,
            category = category,
            level = level,
            source = source,
            message = message,
            durationMs = durationMs,
            payload = maskSecrets(payload).take(2048),
            stackTrace = stack
        )

        synchronized(lock) {
            if (buffer.size >= MAX_IN_MEMORY_LOGS) {
                buffer.removeFirst()
            }
            buffer.addLast(entry)
            _entries.value = buffer.toList()
        }

        persistLine(entry)
    }

    fun d(category: LogCategory, source: String, message: String, durationMs: Long? = null, payload: String = "") =
        log(category, LogLevel.DEBUG, source, message, durationMs, payload)

    fun i(category: LogCategory, source: String, message: String, durationMs: Long? = null, payload: String = "") =
        log(category, LogLevel.INFO, source, message, durationMs, payload)

    fun w(category: LogCategory, source: String, message: String, durationMs: Long? = null, payload: String = "", throwable: Throwable? = null) =
        log(category, LogLevel.WARN, source, message, durationMs, payload, throwable)

    fun e(category: LogCategory, source: String, message: String, durationMs: Long? = null, payload: String = "", throwable: Throwable? = null) =
        log(category, LogLevel.ERROR, source, message, durationMs, payload, throwable)

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _entries.value = emptyList()
        }
    }

    fun exportAsText(categoryFilter: LogCategory? = null): String {
        val items = if (categoryFilter == null) _entries.value else _entries.value.filter { it.category == categoryFilter }
        return buildString {
            items.forEach { e ->
                append("[${e.timeText}] [${e.level}] [${e.category}] (${e.source})")
                if (e.durationMs != null) append(" [${e.durationMs}ms]")
                append(" ${e.message}")
                if (e.payload.isNotBlank()) append("\n  payload: ${e.payload}")
                if (e.stackTrace.isNotBlank()) append("\n  stack:\n${e.stackTrace}")
                appendLine()
            }
        }
    }

    private fun persistLine(entry: DebugLogEntry) {
        val file = persistentLogFile ?: return
        runCatching {
            if (file.exists() && file.length() > MAX_LOG_FILE_BYTES) {
                val tail = file.readText().takeLast(MAX_LOG_FILE_BYTES / 2)
                file.writeText(tail)
            }
            val line = buildString {
                append("${entry.timeText} ${entry.level} ${entry.category}/${entry.source}")
                if (entry.durationMs != null) append(" (${entry.durationMs}ms)")
                append(": ${entry.message}")
                if (entry.payload.isNotBlank()) append(" | ${entry.payload.replace('\n', ' ')}")
                if (entry.stackTrace.isNotBlank()) append("\n${entry.stackTrace}")
                append('\n')
            }
            file.appendText(line)
        }
    }

    private fun formatTime(ms: Long): String {
        val sdf = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        return sdf.format(Date(ms))
    }

    private fun maskSecrets(raw: String): String {
        if (raw.isBlank()) return ""
        return raw
            .replace(Regex("(key=)([A-Za-z0-9_\\-]{8,})"), "$1****")
            .replace(Regex("(AIza[A-Za-z0-9_\\-]{8,})"), "AIza****")
            .replace(Regex("(bot[0-9]+:[A-Za-z0-9_\\-]{8,})"), "bot****")
    }

    companion object {
        private const val MAX_IN_MEMORY_LOGS = 400
        private const val MAX_LOG_FILE_BYTES = 512 * 1024
    }
}
