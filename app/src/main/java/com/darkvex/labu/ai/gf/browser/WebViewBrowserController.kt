package com.darkvex.labu.ai.gf.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.runtime.Immutable
import com.darkvex.labu.ai.gf.core.debug.DebugLogger
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import com.darkvex.labu.ai.gf.core.security.InputSanitizer
import com.darkvex.labu.ai.gf.data.storage.FileSystemManager
import com.darkvex.labu.ai.gf.workflow.ConnectorKind
import com.darkvex.labu.ai.gf.workflow.WorkflowEventBus
import com.darkvex.labu.ai.gf.workflow.WorkflowNodeState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Immutable
data class BrowserTabInfo(
    val id: String,
    val title: String,
    val url: String,
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false
)

@Immutable
data class BrowserConsoleRecord(
    val timestampMs: Long,
    val level: String,
    val sourceId: String,
    val lineNumber: Int,
    val message: String
)

@Immutable
data class BrowserNetworkRecord(
    val timestampMs: Long,
    val method: String,
    val url: String,
    val resourceType: String
)

@Immutable
data class WebViewBrowserSnapshot(
    val tabs: List<BrowserTabInfo> = emptyList(),
    val activeTabId: String = "",
    val consoleLogs: List<BrowserConsoleRecord> = emptyList(),
    val networkLogs: List<BrowserNetworkRecord> = emptyList(),
    val lastScreenshotPath: String = ""
)

/**
 * Full multi-tab Android WebView Browser Controller mirroring AntiGem Browser MCP:
 * open/switch/close tabs, navigate, click, scroll, type/form-fill, execute JS,
 * DOM read, screenshot to /Labu_AI/Images, console logs, network logs,
 * HTML5 media control, cookie manager, and localStorage read/write.
 */
class WebViewBrowserController(
    private val context: Context,
    private val fileSystem: FileSystemManager,
    private val workflowBus: WorkflowEventBus,
    private val logger: DebugLogger
) {
    private val tabWebViews = ConcurrentHashMap<String, WebView>()
    private val tabMeta = ConcurrentHashMap<String, BrowserTabInfo>()
    private val consoleQueue = ArrayDeque<BrowserConsoleRecord>(120)
    private val networkQueue = ArrayDeque<BrowserNetworkRecord>(160)
    private val logLock = Any()

    private var hostContainer: FrameLayout? = null

    private val _snapshot = MutableStateFlow(WebViewBrowserSnapshot())
    val snapshot: StateFlow<WebViewBrowserSnapshot> = _snapshot.asStateFlow()

    suspend fun attachHost(container: FrameLayout) = withContext(Dispatchers.Main) {
        hostContainer = container
        if (tabWebViews.isEmpty()) {
            openNewTabInternal("https://duckduckgo.com", switchTo = true)
        } else {
            mountActiveWebViewOnMain()
        }
    }

    suspend fun detachHost() = withContext(Dispatchers.Main) {
        hostContainer?.removeAllViews()
        hostContainer = null
    }

    suspend fun openTab(rawUrl: String = "https://duckduckgo.com", switchTo: Boolean = true): BrowserTabInfo =
        withContext(Dispatchers.Main) {
            val validUrl = normalizeUrl(rawUrl)
            openNewTabInternal(validUrl, switchTo)
        }

    suspend fun switchTab(tabId: String): Boolean = withContext(Dispatchers.Main) {
        if (!tabWebViews.containsKey(tabId)) return@withContext false
        _snapshot.value = _snapshot.value.copy(activeTabId = tabId)
        mountActiveWebViewOnMain()
        publishState()
        logger.i(LogCategory.BROWSER, "WebViewTab", "Switched to tab $tabId")
        true
    }

    suspend fun closeTab(tabId: String): Boolean = withContext(Dispatchers.Main) {
        val wv = tabWebViews.remove(tabId) ?: return@withContext false
        tabMeta.remove(tabId)
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.destroy()

        if (tabWebViews.isEmpty()) {
            openNewTabInternal("https://duckduckgo.com", switchTo = true)
        } else if (_snapshot.value.activeTabId == tabId) {
            val nextId = tabMeta.keys.first()
            _snapshot.value = _snapshot.value.copy(activeTabId = nextId)
            mountActiveWebViewOnMain()
        }
        publishState()
        true
    }

    suspend fun navigate(rawUrl: String): BrowserTabInfo = withContext(Dispatchers.Main) {
        val wv = ensureActiveWebViewOnMain()
        val url = normalizeUrl(rawUrl)
        workflowBus.updateConnector(ConnectorKind.BROWSER_ENGINE, WorkflowNodeState.ACTIVE, "Navigating $url")
        wv.loadUrl(url)
        val activeId = _snapshot.value.activeTabId
        val next = (tabMeta[activeId] ?: BrowserTabInfo(activeId, "Loading...", url))
            .copy(url = url, isLoading = true)
        tabMeta[activeId] = next
        publishState()
        logger.i(LogCategory.BROWSER, "WebViewNav", "Navigating to $url")
        next
    }

    suspend fun goBack(): Boolean = withContext(Dispatchers.Main) {
        val wv = currentWebView() ?: return@withContext false
        if (wv.canGoBack()) {
            wv.goBack()
            true
        } else {
            false
        }
    }

    suspend fun reload() = withContext(Dispatchers.Main) {
        currentWebView()?.reload()
    }

    suspend fun evalJs(script: String, timeoutMs: Long = 5_000L): String = withContext(Dispatchers.Main) {
        val wv = ensureActiveWebViewOnMain()
        val deferred = CompletableDeferred<String>()
        wv.evaluateJavascript(script, ValueCallback { result ->
            deferred.complete(unquoteJsResult(result ?: "null"))
        })
        withTimeoutOrNull(timeoutMs) { deferred.await() } ?: """{"error":"js_eval_timeout"}"""
    }

    suspend fun readDom(maxChars: Int = 8_000): String {
        val script = """
            (function(){
              var title = document.title || '';
              var url = location.href || '';
              var text = (document.body ? (document.body.innerText || '') : '').replace(/\s+/g,' ').trim().slice(0, $maxChars);
              var links = Array.from(document.querySelectorAll('a[href]')).slice(0, 20).map(function(a){
                return {text:(a.innerText||'').trim().slice(0,60), href:a.href};
              });
              var inputs = Array.from(document.querySelectorAll('input,textarea,select,button')).slice(0, 25).map(function(el){
                return {tag:el.tagName, id:el.id||'', name:el.name||'', type:el.type||'', placeholder:el.placeholder||'', text:(el.innerText||el.value||'').slice(0,40)};
              });
              return JSON.stringify({title:title, url:url, text:text, links:links, interactive:inputs});
            })()
        """.trimIndent()
        return evalJs(script)
    }

    suspend fun clickElement(selector: String): String {
        val escaped = JSONObject.quote(selector)
        val script = """
            (function(){
              var el = document.querySelector($escaped);
              if(!el) return JSON.stringify({ok:false, error:'Selector not found: ' + $escaped});
              el.scrollIntoView({block:'center', inline:'center'});
              el.click();
              return JSON.stringify({ok:true, tag:el.tagName, text:(el.innerText||el.value||'').slice(0,80)});
            })()
        """.trimIndent()
        return evalJs(script)
    }

    suspend fun scrollBy(dx: Int, dy: Int): String =
        evalJs("(function(){ window.scrollBy($dx, $dy); return JSON.stringify({ok:true, scrollX:window.scrollX, scrollY:window.scrollY}); })()")

    suspend fun typeIntoElement(selector: String, text: String, submit: Boolean = false): String {
        val escSel = JSONObject.quote(selector)
        val escText = JSONObject.quote(text)
        val script = """
            (function(){
              var el = document.querySelector($escSel);
              if(!el) return JSON.stringify({ok:false, error:'Input not found'});
              el.focus();
              el.value = $escText;
              el.dispatchEvent(new Event('input', {bubbles:true}));
              el.dispatchEvent(new Event('change', {bubbles:true}));
              ${if (submit) "if(el.form){ el.form.submit(); } else { el.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true})); }" else ""}
              return JSON.stringify({ok:true, name:el.name||el.id||$escSel});
            })()
        """.trimIndent()
        return evalJs(script)
    }

    suspend fun fillFormFields(fields: Map<String, String>): String {
        val pairsJson = JSONObject(fields).toString()
        val script = """
            (function(){
              var data = $pairsJson;
              var updated = [];
              Object.keys(data).forEach(function(sel){
                var el = document.querySelector(sel) || document.querySelector('[name="'+sel+'"]');
                if(el){
                  el.focus();
                  el.value = data[sel];
                  el.dispatchEvent(new Event('input',{bubbles:true}));
                  el.dispatchEvent(new Event('change',{bubbles:true}));
                  updated.push(sel);
                }
              });
              return JSON.stringify({ok:updated.length>0, filled:updated});
            })()
        """.trimIndent()
        return evalJs(script)
    }

    suspend fun controlMedia(action: String): String {
        val jsAction = when (action.lowercase()) {
            "play" -> "m.play();"
            "pause" -> "m.pause();"
            "mute" -> "m.muted = true;"
            "unmute" -> "m.muted = false;"
            "toggle" -> "if(m.paused) m.play(); else m.pause();"
            else -> "if(m.paused) m.play(); else m.pause();"
        }
        return evalJs(
            """
            (function(){
              var list = Array.from(document.querySelectorAll('video,audio'));
              list.forEach(function(m){ $jsAction });
              return JSON.stringify({ok:true, count:list.length, action:'$action'});
            })()
            """.trimIndent()
        )
    }

    suspend fun manageLocalStorage(action: String, key: String = "", value: String = ""): String {
        val k = JSONObject.quote(key)
        val v = JSONObject.quote(value)
        val script = when (action.lowercase()) {
            "set" -> "(function(){ localStorage.setItem($k, $v); return JSON.stringify({ok:true, action:'set', key:$k}); })()"
            "remove" -> "(function(){ localStorage.removeItem($k); return JSON.stringify({ok:true, action:'remove', key:$k}); })()"
            "clear" -> "(function(){ localStorage.clear(); return JSON.stringify({ok:true, action:'clear'}); })()"
            "get" -> "(function(){ return JSON.stringify({ok:true, key:$k, value:localStorage.getItem($k)}); })()"
            else -> "(function(){ var o={}; for(var i=0;i<localStorage.length;i++){ var key=localStorage.key(i); o[key]=localStorage.getItem(key); } return JSON.stringify({ok:true, entries:o}); })()"
        }
        return evalJs(script)
    }

    fun manageCookies(action: String, url: String, cookieHeader: String = ""): String {
        val cm = CookieManager.getInstance()
        val validUrl = normalizeUrl(url)
        return when (action.lowercase()) {
            "set" -> {
                cm.setAcceptCookie(true)
                cm.setCookie(validUrl, cookieHeader)
                cm.flush()
                """{"ok":true,"action":"set","url":${JSONObject.quote(validUrl)}}"""
            }
            "clear" -> {
                cm.removeAllCookies(null)
                cm.flush()
                """{"ok":true,"action":"clear"}"""
            }
            else -> {
                val cookies = cm.getCookie(validUrl).orEmpty()
                JSONObject(mapOf("ok" to true, "url" to validUrl, "cookies" to cookies)).toString()
            }
        }
    }

    suspend fun captureScreenshot(): Result<File> = withContext(Dispatchers.Main) {
        runCatching {
            val wv = ensureActiveWebViewOnMain()
            val width = wv.width.takeIf { it > 0 } ?: 1080
            val height = wv.height.takeIf { it > 0 } ?: 1600
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            wv.draw(canvas)
            val bytes = withContext(Dispatchers.IO) {
                ByteArrayOutputStream().use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 92, out)
                    bmp.recycle()
                    out.toByteArray()
                }
            }
            val saved = withContext(Dispatchers.IO) {
                fileSystem.writeGeneratedArtifact("Images", "browser_capture.png", bytes)
            }
            _snapshot.value = _snapshot.value.copy(lastScreenshotPath = saved.absolutePath)
            logger.i(LogCategory.BROWSER, "WebViewShot", "Captured screenshot /Labu_AI/Images/${saved.name}")
            saved
        }
    }

    fun getConsoleLogs(): List<BrowserConsoleRecord> = synchronized(logLock) { consoleQueue.toList() }
    fun getNetworkLogs(): List<BrowserNetworkRecord> = synchronized(logLock) { networkQueue.toList() }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openNewTabInternal(url: String, switchTo: Boolean): BrowserTabInfo {
        val tabId = "tab_${UUID.randomUUID().toString().take(6)}"
        val wv = WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, urlStr: String?, favicon: android.graphics.Bitmap?) {
                    val u = urlStr.orEmpty()
                    tabMeta[tabId] = (tabMeta[tabId] ?: BrowserTabInfo(tabId, "Loading...", u)).copy(
                        url = u,
                        isLoading = true,
                        canGoBack = view?.canGoBack() == true,
                        canGoForward = view?.canGoForward() == true
                    )
                    publishState()
                }

                override fun onPageFinished(view: WebView?, urlStr: String?) {
                    val u = urlStr.orEmpty()
                    val t = view?.title?.takeIf { it.isNotBlank() } ?: u
                    tabMeta[tabId] = (tabMeta[tabId] ?: BrowserTabInfo(tabId, t, u)).copy(
                        title = t,
                        url = u,
                        isLoading = false,
                        progress = 100,
                        canGoBack = view?.canGoBack() == true,
                        canGoForward = view?.canGoForward() == true
                    )
                    workflowBus.updateConnector(ConnectorKind.BROWSER_ENGINE, WorkflowNodeState.COMPLETED, t.take(48))
                    publishState()
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    if (request != null) {
                        recordNetwork(
                            BrowserNetworkRecord(
                                timestampMs = System.currentTimeMillis(),
                                method = request.method ?: "GET",
                                url = request.url.toString().take(320),
                                resourceType = if (request.isForMainFrame) "document" else "subresource"
                            )
                        )
                    }
                    return super.shouldInterceptRequest(view, request)
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    tabMeta[tabId]?.let { prev ->
                        tabMeta[tabId] = prev.copy(progress = newProgress)
                        publishState()
                    }
                }

                override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                    if (cm != null) {
                        recordConsole(
                            BrowserConsoleRecord(
                                timestampMs = System.currentTimeMillis(),
                                level = cm.messageLevel().name,
                                sourceId = cm.sourceId().orEmpty().takeLast(60),
                                lineNumber = cm.lineNumber(),
                                message = InputSanitizer.sanitizeText(cm.message(), 512)
                            )
                        )
                    }
                    return super.onConsoleMessage(cm)
                }
            }
        }

        val info = BrowserTabInfo(id = tabId, title = "New Tab", url = url, isLoading = true)
        tabWebViews[tabId] = wv
        tabMeta[tabId] = info
        if (switchTo || _snapshot.value.activeTabId.isBlank()) {
            _snapshot.value = _snapshot.value.copy(activeTabId = tabId)
            mountActiveWebViewOnMain()
        }
        wv.loadUrl(url)
        publishState()
        return info
    }

    private fun ensureActiveWebViewOnMain(): WebView {
        val activeId = _snapshot.value.activeTabId
        return tabWebViews[activeId] ?: run {
            val info = openNewTabInternal("https://duckduckgo.com", switchTo = true)
            tabWebViews.getValue(info.id)
        }
    }

    private fun currentWebView(): WebView? = tabWebViews[_snapshot.value.activeTabId]

    private fun mountActiveWebViewOnMain() {
        val host = hostContainer ?: return
        val wv = currentWebView() ?: return
        host.removeAllViews()
        (wv.parent as? ViewGroup)?.removeView(wv)
        host.addView(wv)
    }

    private fun recordConsole(rec: BrowserConsoleRecord) {
        synchronized(logLock) {
            if (consoleQueue.size >= 120) consoleQueue.removeFirst()
            consoleQueue.addLast(rec)
        }
        publishState()
    }

    private fun recordNetwork(rec: BrowserNetworkRecord) {
        synchronized(logLock) {
            if (networkQueue.size >= 160) networkQueue.removeFirst()
            networkQueue.addLast(rec)
        }
        publishState()
    }

    private fun publishState() {
        val consoles: List<BrowserConsoleRecord>
        val nets: List<BrowserNetworkRecord>
        synchronized(logLock) {
            consoles = consoleQueue.toList()
            nets = networkQueue.toList()
        }
        _snapshot.value = _snapshot.value.copy(
            tabs = tabMeta.values.toList(),
            consoleLogs = consoles,
            networkLogs = nets
        )
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return "https://duckduckgo.com"
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") ->
                InputSanitizer.validateUrl(trimmed) ?: "https://duckduckgo.com"
            trimmed.contains(".") && !trimmed.contains(" ") ->
                InputSanitizer.validateUrl("https://$trimmed") ?: "https://duckduckgo.com"
            else -> "https://duckduckgo.com/?q=${java.net.URLEncoder.encode(trimmed, "UTF-8")}"
        }
    }

    private fun unquoteJsResult(raw: String): String {
        if (raw.length >= 2 && raw.startsWith("\"") && raw.endsWith("\"")) {
            return runCatching { JSONObject("{\"v\":$raw}").getString("v") }.getOrDefault(raw)
        }
        return raw
    }
}
