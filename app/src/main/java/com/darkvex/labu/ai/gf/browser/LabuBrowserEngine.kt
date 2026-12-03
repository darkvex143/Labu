package com.darkvex.labu.ai.gf.browser

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.webkit.WebView
import com.darkvex.labu.ai.gf.core.debug.DebugLogger
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import com.darkvex.labu.ai.gf.core.security.InputSanitizer
import com.darkvex.labu.ai.gf.data.storage.FileSystemManager
import com.darkvex.labu.ai.gf.workflow.ConnectorKind
import com.darkvex.labu.ai.gf.workflow.WorkflowEventBus
import com.darkvex.labu.ai.gf.workflow.WorkflowNodeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class BrowserPageResult(
    val ok: Boolean,
    val url: String,
    val title: String,
    val extractedText: String,
    val links: List<String> = emptyList(),
    val error: String = "",
    val durationMs: Long = 0L
)

data class BrowserHealthCheck(
    val webViewAvailable: Boolean,
    val networkConnected: Boolean,
    val transport: String,
    val detail: String
)

/**
 * Built-in Browser & Web Research engine:
 * - Verifies WebView + network availability
 * - Opens/reads web pages and extracts clean readable text & links
 * - Searches the internet
 * - Downloads files strictly into `/Labu_AI/Downloads/`
 */
class LabuBrowserEngine(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val fileSystem: FileSystemManager,
    private val workflowBus: WorkflowEventBus,
    private val logger: DebugLogger
) {
    fun checkAvailability(): BrowserHealthCheck {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val connected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val transport = when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "Cellular"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "Ethernet"
            else -> "Offline"
        }
        val webViewPkg = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                WebView.getCurrentWebViewPackage()?.packageName
            } else {
                "android.webkit"
            }
        }.getOrNull()
        val hasWebView = !webViewPkg.isNullOrBlank()
        val detail = "WebView=${webViewPkg ?: "unavailable"}, Network=$transport"
        logger.i(LogCategory.BROWSER, "BrowserHealth", detail)
        return BrowserHealthCheck(hasWebView, connected, transport, detail)
    }

    fun launchExternalBrowser(rawUrl: String): Boolean {
        val valid = InputSanitizer.validateUrl(rawUrl) ?: return false
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(valid)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            logger.i(LogCategory.BROWSER, "LaunchBrowser", "Launched external browser for $valid")
            true
        }.getOrElse { err ->
            logger.e(LogCategory.BROWSER, "LaunchBrowser", "Failed to launch external browser", throwable = err)
            false
        }
    }

    suspend fun openAndReadPage(rawUrl: String): BrowserPageResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val validUrl = InputSanitizer.validateUrl(rawUrl)
            ?: return@withContext BrowserPageResult(false, rawUrl, "", "", error = "Invalid or blocked URL")

        workflowBus.updateConnector(ConnectorKind.BROWSER_ENGINE, WorkflowNodeState.ACTIVE, "Loading $validUrl")
        runCatching {
            val req = Request.Builder()
                .url(validUrl)
                .header("User-Agent", "LabuAI-Browser/1.0 (Android)")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val rawBody = resp.body.string()
                val elapsed = System.currentTimeMillis() - start
                if (!resp.isSuccessful) {
                    val err = "HTTP ${resp.code} ${resp.message}"
                    logger.w(LogCategory.BROWSER, "OpenPage", err, durationMs = elapsed, payload = validUrl)
                    workflowBus.updateConnector(ConnectorKind.BROWSER_ENGINE, WorkflowNodeState.ERROR, err)
                    return@withContext BrowserPageResult(false, validUrl, "", "", error = err, durationMs = elapsed)
                }

                val title = extractTitle(rawBody)
                val cleanText = extractReadableText(rawBody)
                val links = extractLinks(rawBody).take(12)
                logger.i(
                    LogCategory.BROWSER,
                    "OpenPage",
                    "Read '${title.ifBlank { validUrl }}' (${cleanText.length} chars)",
                    durationMs = elapsed
                )
                workflowBus.recordTransfer("browser", "DOWN", rawBody.length.toLong(), WorkflowNodeState.COMPLETED)
                workflowBus.updateConnector(ConnectorKind.BROWSER_ENGINE, WorkflowNodeState.COMPLETED, title.ifBlank { "Loaded" })
                BrowserPageResult(true, validUrl, title, cleanText, links, durationMs = elapsed)
            }
        }.getOrElse { err ->
            val elapsed = System.currentTimeMillis() - start
            val msg = err.message ?: "Browser fetch error"
            logger.e(LogCategory.BROWSER, "OpenPage", msg, durationMs = elapsed, throwable = err)
            workflowBus.updateConnector(ConnectorKind.BROWSER_ENGINE, WorkflowNodeState.ERROR, msg.take(64))
            BrowserPageResult(false, validUrl, "", "", error = msg, durationMs = elapsed)
        }
    }

    suspend fun searchInternet(query: String): BrowserPageResult = withContext(Dispatchers.IO) {
        val cleanQuery = InputSanitizer.sanitizeText(query, 256).trim()
        if (cleanQuery.isBlank()) {
            return@withContext BrowserPageResult(false, "", "", "", error = "Empty search query")
        }
        val encoded = URLEncoder.encode(cleanQuery, StandardCharsets.UTF_8.name())
        val searchUrl = "https://html.duckduckgo.com/html/?q=$encoded"
        val result = openAndReadPage(searchUrl)
        if (!result.ok) return@withContext result
        return@withContext result.copy(
            title = "Search: $cleanQuery",
            extractedText = result.extractedText.take(6_000)
        )
    }

    suspend fun downloadFile(rawUrl: String, requestedName: String? = null): Result<File> =
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            val validUrl = InputSanitizer.validateUrl(rawUrl)
                ?: return@withContext Result.failure(IllegalArgumentException("Invalid or blocked URL"))
            workflowBus.updateConnector(ConnectorKind.BROWSER_ENGINE, WorkflowNodeState.ACTIVE, "Downloading")
            runCatching {
                val req = Request.Builder()
                    .url(validUrl)
                    .header("User-Agent", "LabuAI-Browser/1.0 (Android)")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val bytes = resp.body.bytes()
                    if (bytes.size > MAX_DOWNLOAD_BYTES) error("File exceeds 15MB download limit")
                    val fallbackName = Uri.parse(validUrl).lastPathSegment?.takeIf { it.isNotBlank() } ?: "download.bin"
                    val saved = fileSystem.writeGeneratedArtifact("Downloads", requestedName ?: fallbackName, bytes)
                    val elapsed = System.currentTimeMillis() - start
                    logger.i(
                        LogCategory.BROWSER,
                        "Download",
                        "Saved ${saved.name} (${bytes.size} bytes) into /Labu_AI/Downloads",
                        durationMs = elapsed
                    )
                    workflowBus.recordTransfer("browser_dl", "DOWN", bytes.size.toLong(), WorkflowNodeState.COMPLETED)
                    workflowBus.updateConnector(ConnectorKind.BROWSER_ENGINE, WorkflowNodeState.COMPLETED, "Downloaded ${saved.name}")
                    saved
                }
            }.onFailure { err ->
                logger.e(LogCategory.BROWSER, "Download", err.message ?: "Download failed", throwable = err)
                workflowBus.updateConnector(ConnectorKind.BROWSER_ENGINE, WorkflowNodeState.ERROR, err.message ?: "Error")
            }
        }

    private fun extractTitle(html: String): String {
        val match = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)
        return InputSanitizer.sanitizeText(match?.groupValues?.getOrNull(1).orEmpty(), 180)
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun extractReadableText(html: String): String {
        val noScripts = html
            .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("\\s+"), " ")
            .trim()
        return InputSanitizer.sanitizeText(noScripts, 12_000)
    }

    private fun extractLinks(html: String): List<String> {
        return Regex("href=[\"'](https?://[^\"'#>\\s]+)[\"']", RegexOption.IGNORE_CASE)
            .findAll(html)
            .map { it.groupValues[1] }
            .distinct()
            .toList()
    }

    companion object {
        private const val MAX_DOWNLOAD_BYTES = 15 * 1024 * 1024
    }
}
