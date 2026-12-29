package com.lwmade.browser.extensions

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.lwmade.browser.privacy.ResourceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URI
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Host runtime for the bundled MV2 extension (uBlock Origin).
 *
 * Architecture: the extension's background page runs in a hidden, dedicated
 * WebView served from `https://lwmade.ubo/` (files read from the installed
 * package directory). A JavaScript shim injected at document-start provides
 * the callback-style `chrome.*` surface; calls cross a single host bridge
 * (`__lwmadeHost`) and host events (tab/navigation changes, port messages,
 * alarms) are pushed back with evaluateJavascript. Content scripts are
 * registered as document-start scripts in each tab WebView (with a
 * page-started injection fallback on old WebViews).
 *
 * Request blocking: the browser layer asks [shouldBlock] from its
 * interception path. Decisions come from uBO's own registered
 * `webRequest.onBeforeRequest` listeners (evaluated in the background page),
 * memoized in a bounded verdict cache. While uBO is still starting, its own
 * suspend semantics are mirrored (subresources blocked, main frames
 * allowed); after a startup window the host fails open rather than breaking
 * the web if the background page never comes up.
 *
 * Honest limits (see docs/EXTENSIONS.md): main-frame script/CSS injection,
 * no `filterResponseData` (response-body filtering), no hosted
 * popup/dashboard pages, single window, keyboard commands not surfaced.
 */
class ExtensionRuntime(
    private val appContext: Context,
    private val manager: ExtensionManager,
) {

    /** Snapshot of a browser tab as the runtime registry sees it. */
    data class TabSnap(
        val key: String,
        val url: String,
        val title: String,
        val loading: Boolean,
    )

    // -- Browser-layer providers (set once by the ViewModel) ----------------

    @Volatile var tabWebViewProvider: ((String) -> WebView?)? = null
    @Volatile var tabCreator: ((url: String, active: Boolean) -> Unit)? = null
    @Volatile var tabUpdater: ((tabKey: String, url: String?, active: Boolean) -> Unit)? = null
    @Volatile var tabCloser: ((String) -> Unit)? = null
    @Volatile var tabReloader: ((String) -> Unit)? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val running = AtomicBoolean(false)
    private val installInFlight = AtomicBoolean(false)
    private val bgRestartCount = AtomicInteger(0)
    @Volatile private var startedAtMs = 0L
    @Volatile private var bgReady = false

    /** Bumped on every background page (re)load; tab events replay once per generation. */
    private val bgGeneration = AtomicInteger(0)
    private val replayedBgGeneration = AtomicInteger(-1)
    @Volatile private var installed: InstalledExtension? = null
    @Volatile private var extDir: File? = null
    @Volatile private var bgWebView: WebView? = null
    @Volatile private var engineDiag: String = "pending"
    @Volatile private var engineDiagAtMs: Long = 0L
    @Volatile private var manifestJson: JSONObject? = null
    @Volatile private var messagesJson: JSONObject? = null

    private var jsonStorage: ExtensionJsonStorage? = null

    /** True only while the background shim has a `storage.onChanged` listener. */
    @Volatile private var storageListenerActive = false

    /** Last background boot/resource error, surfaced in [debugStatus] and logs. */
    @Volatile private var lastBootError: String? = null

    // -- Tab registry ---------------------------------------------------------

    private data class TabInfo(
        val key: String,
        val intId: Int,
        var url: String,
        var title: String,
        var status: String,
        var index: Int,
    )

    private val tabsLock = Any()
    private val tabsByKey = LinkedHashMap<String, TabInfo>()
    private val nextTabId = AtomicInteger(1)
    @Volatile private var activeKey: String? = null
    private val lastUrlByTabKey = ConcurrentHashMap<String, String>()

    // -- Prepared tab WebViews ------------------------------------------------

    private class PreparedTab(
        val tabKey: String,
        val nonce: String,
        var docStartToken: Any?,
        var docStartOk: Boolean,
    )

    private val preparedTabs: MutableMap<WebView, PreparedTab> =
        Collections.synchronizedMap(java.util.WeakHashMap())

    /**
     * WebViews whose renderer died or that we destroyed. Evaluating JS on
     * such a WebView can SIGSEGV the app process in Chromium glue code, so
     * every evaluation path checks this set first (all checks run on the
     * main thread, where renderer-death delivery is serialized too).
     */
    private val retiredWebViews: MutableSet<WebView> =
        Collections.synchronizedSet(Collections.newSetFromMap(java.util.WeakHashMap()))
    private val nonceByTabKey = ConcurrentHashMap<String, String>()

    // -- Bridge pending replies ----------------------------------------------

    private val messageRequestSeq = AtomicLong(0)
    private val pendingRuntimeMessages = ConcurrentHashMap<Long, (Any?, String?) -> Unit>()
    private val pendingTabMessages = ConcurrentHashMap<Long, (Any?, String?) -> Unit>()

    // -- Ports -----------------------------------------------------------------

    private data class PortPair(val contentTabKey: String)
    private val portPairs = ConcurrentHashMap<String, PortPair>()

    // -- Alarms ----------------------------------------------------------------

    private data class AlarmDef(val name: String, var scheduledTime: Long, val periodInMinutes: Long)
    private val alarms = ConcurrentHashMap<String, AlarmDef>()
    private val alarmJobs = ConcurrentHashMap<String, Job>()

    // -- Privacy settings (advisory values uBO reads back) ---------------------

    private val privacyValues = ConcurrentHashMap<String, Pair<Boolean, Any>>()
    private val privacyDefaults = mapOf(
        "networkPredictionEnabled" to true,
        "webRTCIPHandlingPolicy" to "default",
        "hyperlinkAuditingEnabled" to true,
    )

    // -- browserAction/contextMenus (recorded, no UI surface in v1) ------------

    private val badgeByTab = ConcurrentHashMap<Int, String>()
    private val contextMenusStore = ConcurrentHashMap<String, JSONObject>()
    private val menuSeq = AtomicInteger(0)

    // -- Pending tabs.create completions ----------------------------------------

    private data class PendingCreate(val url: String, val reply: (Any?, String?) -> Unit)
    private val pendingCreates = Collections.synchronizedList(mutableListOf<PendingCreate>())

    // -- Verdict cache -----------------------------------------------------------

    private val verdictCache: MutableMap<String, Boolean> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Boolean>(512, 0.75f, false) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>): Boolean =
                size > MAX_CACHE_ENTRIES
        },
    )
    private val requestSeq = AtomicLong(0)
    private val lastReadyProbeMs = AtomicLong(0)

    val isRunning: Boolean get() = running.get()

    /**
     * True once uBO's background page has registered its request listener.
     * Polling this also drives the throttled readiness probe (see
     * [maybeProbeBackgroundReady]), so readiness can latch without the
     * blocking path having run first.
     */
    val isReady: Boolean
        get() {
            maybeProbeBackgroundReady()
            return bgReady
        }

    /** Compact boot-state summary for tests/diagnostics (no user data). */
    val debugStatus: String
        get() {
            val storeInfo = runCatching {
                val snap = jsonStorage?.snapshot() ?: JSONObject()
                val avail = snap.optJSONObject("availableFilterLists")
                val counts = if (avail == null) {
                    "absent"
                } else {
                    avail.keys().asSequence().take(8).joinToString(",") { k ->
                        "$k:${avail.optJSONObject(k)?.optInt("entryCount", -1) ?: -1}"
                    }.ifEmpty { "empty" }
                }
                val selfieLen = snap.opt("selfie")?.toString()?.length ?: -1
                // Probe results persist via the storage bridge and survive
                // bg reloads; retain the furthest progress host-side.
                val storedDiag = snap.optString("__lwmadeDiag", "")
                if (storedDiag.isNotEmpty()) {
                    val cur = engineDiag
                    val better = diagRank(storedDiag) > diagRank(cur) ||
                        (storedDiag.startsWith("script=") && cur.startsWith("script=") &&
                            storedDiag.length > cur.length)
                    if (better) engineDiag = storedDiag.take(700)
                }
                "storeN=${snap.length()} lists=$counts selfieLen=$selfieLen"
            }.getOrDefault("storeInfo=unavailable")
            refreshEngineDiag()
            return "running=${running.get()} ready=$bgReady extDir=${extDir != null} " +
                "storageListener=$storageListenerActive startedAtMs=$startedAtMs " +
                "lastError=${lastBootError ?: "none"} $storeInfo engDiag=${engineDiag}"
        }

    // =========================================================================
    // Lifecycle
    // =========================================================================

    fun startAsync() {
        if (!installInFlight.compareAndSet(false, true)) return
        ioScope.launch {
            try {
                startInternal()
            } finally {
                installInFlight.set(false)
            }
        }
    }

    private fun startInternal() {
            val ext = BundledExtension.ensureInstalled(appContext, manager) ?: return
            val dir = manager.extensionDir(BundledExtension.ID)
            installed = ext
            extDir = dir
            jsonStorage = ExtensionJsonStorage(dir)
            seedBootHiddenSettings(jsonStorage!!)
            manifestJson = runCatching { JSONObject(File(dir, "manifest.json").readText()) }.getOrNull()
            messagesJson = runCatching {
                JSONObject(File(dir, "_locales/en/messages.json").readText())
            }.getOrNull()
            restoreAlarms()
            if (ext.enabled) {
                mainHandler.post { startBackground() }
            }
    }

    /**
     * One-time host tuning (only fills keys the user has not set):
     * - `assetFetchTimeout` 120s: the 30s default can abort local list loads
     *   while the renderer main thread is busy compiling other lists.
     * - `cacheStorageMultithread` 0: forces in-thread s14e (de)serialization.
     *   The default (2) spawns module Workers; a worker that never answers
     *   would hang the awaited cache writes on the boot path forever.
     */
    private fun seedBootHiddenSettings(store: ExtensionJsonStorage) {
        runCatching {
            val current = store.get("hiddenSettings").optJSONObject("hiddenSettings")
                ?: JSONObject()
            var dirty = false
            if (!current.has("assetFetchTimeout")) {
                current.put("assetFetchTimeout", 120)
                dirty = true
            }
            if (!current.has("cacheStorageMultithread")) {
                current.put("cacheStorageMultithread", 0)
                dirty = true
            }
            if (dirty) {
                store.setAll(JSONObject().put("hiddenSettings", current))
            }
        }
    }

    fun setEnabled(enabled: Boolean) {
        if (enabled) {
            bgRestartCount.set(0)
            if (installed == null) {
                startAsync()
            } else if (!running.get()) {
                mainHandler.post { startBackground() }
            }
        } else {
            mainHandler.post { stopBackground() }
        }
    }

    fun shutdown() {
        mainHandler.post { stopBackground() }
        scope.coroutineContext.cancelChildren()
    }

    private fun startBackground() {
        if (running.get()) return
        val dir = extDir ?: return
        val manifest = manifestJson ?: return
        running.set(true)
        startedAtMs = System.currentTimeMillis()
        bgReady = false
        storageListenerActive = false
        lastBootError = null
        verdictCache.clear()

        val webView = WebView(appContext)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(false)
        }
        webView.addJavascriptInterface(Bridge(BridgeContext.BACKGROUND, null, webView), BRIDGE_NAME)
        webView.webViewClient = BackgroundClient()
        webView.webChromeClient = BackgroundChromeClient()

        val script = buildBackgroundScript()
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(
                    webView, script, setOf("$ORIGIN/*"),
                )
            }
        } catch (t: Throwable) {
            // The served background.html always carries the shim inline too
            // (see serveExtensionFile), so a failed registration is not fatal.
        }
        registerDocStartForPreparedTabs()
        bgWebView = webView
        webView.loadUrl("$ORIGIN/background.html")
    }

    private fun stopBackground() {
        if (!running.get()) return
        running.set(false)
        bgReady = false
        verdictCache.clear()
        alarmJobs.values.forEach { it.cancel() }
        alarmJobs.clear()
        portPairs.clear()
        // Ask content scripts to shut down their ports. Document-start
        // registrations stay in place (androidx.webkit 1.12 has no removal
        // API); the content bridge drops all messages while disabled, and
        // injections re-connect cleanly when the runtime restarts.
        val preparedSnapshot = synchronized(preparedTabs) { preparedTabs.values.toList() }
        preparedSnapshot.forEach { prepared ->
            val webView = tabWebViewProvider?.invoke(prepared.tabKey)
            if (webView != null) {
                webView.evaluateJavascript("try{window.vAPI&&vAPI.messaging&&vAPI.messaging.shutdown()}catch(e){}", null)
            }
        }
        val webView = bgWebView
        bgWebView = null
        if (webView != null) {
            retiredWebViews.add(webView)
            runCatching {
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.destroy()
            }
        }
    }

    // =========================================================================
    // Tab registry sync (driven by the ViewModel's tab flows)
    // =========================================================================

    fun syncTabs(tabs: List<TabSnap>) {
        val events = mutableListOf<Pair<String, JSONArray>>()
        val createdPending = mutableListOf<Pair<TabInfo, (Any?, String?) -> Unit>>()
        synchronized(tabsLock) {
            val incomingKeys = tabs.mapTo(HashSet()) { it.key }
            // Removals.
            val removed = tabsByKey.values.filter { it.key !in incomingKeys }
            removed.forEach { info ->
                tabsByKey.remove(info.key)
                nonceByTabKey.remove(info.key)
                lastUrlByTabKey.remove(info.key)
                events += "tabs.onRemoved" to JSONArray().put(info.intId).put(JSONObject().put("windowId", WINDOW_ID).put("isWindowClosing", false))
            }
            // Creates/updates, preserving list order as index.
            tabs.forEachIndexed { index, snap ->
                val existing = tabsByKey[snap.key]
                if (existing == null) {
                    val info = TabInfo(
                        key = snap.key,
                        intId = nextTabId.getAndIncrement(),
                        url = snap.url,
                        title = snap.title,
                        status = if (snap.loading) "loading" else "complete",
                        index = index,
                    )
                    tabsByKey[snap.key] = info
                    events += "tabs.onCreated" to JSONArray().put(tabToJson(info))
                    synchronized(pendingCreates) {
                        val matchIdx = pendingCreates.indexOfFirst {
                            it.url == info.url || it.url.isEmpty()
                        }
                        if (matchIdx >= 0) {
                            createdPending += info to pendingCreates.removeAt(matchIdx).reply
                        }
                    }
                } else {
                    val changeInfo = JSONObject()
                    if (existing.url != snap.url) {
                        existing.url = snap.url
                        changeInfo.put("url", snap.url)
                    }
                    if (existing.title != snap.title) {
                        existing.title = snap.title
                        changeInfo.put("title", snap.title)
                    }
                    val newStatus = if (snap.loading) "loading" else "complete"
                    if (existing.status != newStatus) {
                        existing.status = newStatus
                        changeInfo.put("status", newStatus)
                    }
                    existing.index = index
                    if (changeInfo.length() > 0) {
                        events += "tabs.onUpdated" to JSONArray()
                            .put(existing.intId).put(changeInfo).put(tabToJson(existing))
                    }
                }
            }
        }
        dispatchToBackground(events)
        createdPending.forEach { (info, reply) -> reply(tabToJson(info), null) }
    }

    fun syncActiveTab(key: String?) {
        val previous = activeKey
        activeKey = key
        if (key == null || key == previous) return
        val info = synchronized(tabsLock) { tabsByKey[key] } ?: return
        dispatchToBackground(
            listOf(
                "tabs.onActivated" to JSONArray()
                    .put(JSONObject().put("tabId", info.intId).put("windowId", WINDOW_ID)),
            ),
        )
    }

    fun onTabPageStarted(tabKey: String, url: String) {
        lastUrlByTabKey[tabKey] = url
        val info = synchronized(tabsLock) { tabsByKey[tabKey] }
        if (info != null) {
            dispatchToBackground(
                listOf(
                    "webNavigation.onCommitted" to JSONArray().put(
                        JSONObject()
                            .put("tabId", info.intId)
                            .put("frameId", 0)
                            .put("parentFrameId", -1)
                            .put("url", url)
                            .put("processId", 1)
                            .put("timeStamp", System.currentTimeMillis())
                            .put("transitionType", "link")
                            .put("transitionQualifiers", JSONArray()),
                    ),
                ),
            )
        }
        // Fallback injection for WebViews without document-start support.
        val webView = tabWebViewProvider?.invoke(tabKey) ?: return
        val prepared = preparedTabs[webView] ?: return
        if (running.get() && !prepared.docStartOk && webView !in retiredWebViews) {
            runCatching { webView.evaluateJavascript(buildContentScript(prepared), null) }
        }
    }

    fun onTabPageFinished(tabKey: String, url: String) {
        val info = synchronized(tabsLock) { tabsByKey[tabKey] } ?: return
        dispatchToBackground(
            listOf(
                "webNavigation.onCompleted" to JSONArray().put(
                    JSONObject()
                        .put("tabId", info.intId)
                        .put("frameId", 0)
                        .put("parentFrameId", -1)
                        .put("url", url)
                        .put("processId", 1)
                        .put("timeStamp", System.currentTimeMillis()),
                ),
                "webNavigation.onDOMContentLoaded" to JSONArray().put(
                    JSONObject()
                        .put("tabId", info.intId)
                        .put("frameId", 0)
                        .put("parentFrameId", -1)
                        .put("url", url)
                        .put("processId", 1)
                        .put("timeStamp", System.currentTimeMillis()),
                ),
            ),
        )
    }

    // =========================================================================
    // Content-script preparation
    // =========================================================================

    /**
     * Marks a WebView dead for evaluation purposes. The browser layer calls
     * this immediately before destroying a tab WebView (close, renderer
     * recreation, teardown) so already-queued evaluations skip it instead
     * of touching a destroyed WebView (which can SIGSEGV the process).
     */
    fun retireWebView(webView: WebView) {
        retiredWebViews.add(webView)
        synchronized(preparedTabs) { preparedTabs.remove(webView) }
    }

    fun prepareTabWebView(tabKey: String, webView: WebView) {
        // A replacement WebView for this tab (renderer recreation) retires
        // its predecessor: queued evaluations to the old one must not run.
        synchronized(preparedTabs) {
            val stale = preparedTabs.entries
                .filter { it.value.tabKey == tabKey && it.key !== webView }
                .map { it.key }
            stale.forEach { retiredWebViews.add(it) }
        }
        val nonce = randomNonce(24)
        nonceByTabKey[tabKey] = nonce
        val prepared = PreparedTab(tabKey, nonce, null, false)
        preparedTabs[webView] = prepared
        webView.addJavascriptInterface(Bridge(BridgeContext.CONTENT, tabKey, webView), BRIDGE_NAME)
        if (running.get()) {
            registerDocStartScript(webView, prepared)
        }
    }

    private fun registerDocStartForPreparedTabs() {
        synchronized(preparedTabs) {
            preparedTabs.entries.forEach { (webView, prepared) ->
                if (prepared.docStartToken == null) registerDocStartScript(webView, prepared)
            }
        }
    }

    private fun registerDocStartScript(webView: WebView, prepared: PreparedTab) {
        // Tabs prepared before the bundled install finished have no package
        // dir yet: leave the token null so registration (or the page-started
        // fallback) happens once the runtime is actually up.
        if (extDir == null) return
        try {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
            val script = buildContentScript(prepared)
            if (script.isEmpty()) return
            val token = WebViewCompat.addDocumentStartJavaScript(
                webView, script, CONTENT_ORIGIN_RULES,
            )
            prepared.docStartToken = token
            prepared.docStartOk = token != null
        } catch (t: Throwable) {
            prepared.docStartOk = false
        }
    }

    private fun buildContentScript(prepared: PreparedTab): String {
        val dir = extDir ?: return ""
        val shim = readAsset(SHIM_CONTENT_ASSET) ?: return ""
        val config = JSONObject()
            .put("origin", ORIGIN)
            .put("id", EXTENSION_ID)
            .put("nonce", prepared.nonce)
            .put("messages", messagesJson ?: JSONObject())
        val out = StringBuilder()
        out.append("window.__lwmadeConfig=").append(jsonForScript(config)).append(";\n")
        out.append(MATCHER_JS).append('\n')
        out.append(shim).append('\n')
        val manifest = manifestJson
        if (manifest != null) {
            val specs = manifest.optJSONArray("content_scripts") ?: JSONArray()
            for (i in 0 until specs.length()) {
                val spec = specs.optJSONObject(i) ?: continue
                val matches = spec.optJSONArray("matches") ?: JSONArray()
                val jsFiles = spec.optJSONArray("js") ?: JSONArray()
                val cssFiles = spec.optJSONArray("css") ?: JSONArray()
                if (jsFiles.length() == 0 && cssFiles.length() == 0) continue
                out.append("if(window.__lwmadeMatches(location.href,")
                    .append(matches.toString()).append(")){\n")
                for (j in 0 until jsFiles.length()) {
                    val rel = jsFiles.optString(j).removePrefix("/")
                    val code = safeReadExtensionFile(dir, rel) ?: continue
                    out.append(code).append('\n')
                }
                for (j in 0 until cssFiles.length()) {
                    val rel = cssFiles.optString(j).removePrefix("/")
                    val css = safeReadExtensionFile(dir, rel) ?: continue
                    out.append(cssInjectionJs(css))
                }
                out.append("}\n")
            }
        }
        return out.toString()
    }

    private fun buildBackgroundScript(): String {
        val shim = readAsset(SHIM_BACKGROUND_ASSET) ?: return ""
        val config = JSONObject()
            .put("origin", ORIGIN)
            .put("id", EXTENSION_ID)
            .put("manifest", manifestJson ?: JSONObject())
            .put("messages", messagesJson ?: JSONObject())
        return "window.__lwmadeConfig=" + jsonForScript(config) + ";\n" + shim
    }

    // =========================================================================
    // Request decisions (called from the browser interception binder thread)
    // =========================================================================

    fun shouldBlock(
        url: String,
        initiatorUrl: String,
        type: ResourceType,
        isMainFrame: Boolean,
        method: String,
        tabKey: String?,
    ): Boolean {
        if (!running.get()) return false
        val typeName = chromeTypeName(type, isMainFrame)
        val cacheKey = url + '\n' + initiatorUrl + '\n' + typeName
        verdictCache[cacheKey]?.let { return it }

        val webView = bgWebView
        if (webView == null || !bgReady) {
            // Mirror uBO's own suspend behavior until its listener registers:
            // hold subresources, let the main frame through. Fail open after
            // the startup window so a dead background page can't brick browsing.
            // Drive the readiness probe too: without it, bgReady could never
            // latch from this path (evaluation below requires bgReady), and
            // uBO verdicts would never be consulted during browsing.
            maybeProbeBackgroundReady()
            val withinWindow = System.currentTimeMillis() - startedAtMs < SUSPEND_WINDOW_MS
            return withinWindow && !isMainFrame
        }

        val tabId = tabKey?.let { key -> synchronized(tabsLock) { tabsByKey[key]?.intId } } ?: -1
        val details = JSONObject()
            .put("requestId", requestSeq.incrementAndGet().toString())
            .put("url", url)
            .put("method", method.ifBlank { "GET" }.uppercase())
            .put("frameId", 0)
            .put("parentFrameId", -1)
            .put("initiator", originOf(initiatorUrl))
            .put("documentUrl", initiatorUrl)
            .put("tabId", tabId)
            .put("type", typeName)
            .put("timeStamp", System.currentTimeMillis())

        val latch = CountDownLatch(1)
        // Written on the main thread, read after latch.await(): the latch
        // provides the happens-before edge, no volatile needed.
        var resultCancel: Boolean? = null
        val script = "window.__lwmadeWebRequest && window.__lwmadeWebRequest(" +
            JSONObject.quote(details.toString()) + ")"
        mainHandler.post {
            if (webView in retiredWebViews || bgWebView !== webView) {
                latch.countDown()
                return@post
            }
            try {
                webView.evaluateJavascript(script) { value ->
                    val cancel = parseWebRequestResult(value)
                    if (cancel != null) {
                        resultCancel = cancel
                        verdictCache[cacheKey] = cancel
                    }
                    latch.countDown()
                }
            } catch (t: Throwable) {
                latch.countDown()
            }
        }
        val completed = try {
            latch.await(DECISION_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        val verdict = if (completed) resultCancel == true else false
        if (verdict) verdictCache[cacheKey] = true
        Log.d(
            LOG_TAG,
            "verdict eval completed=$completed cancel=$resultCancel tabId=$tabId type=$typeName bgReady=$bgReady",
        )
        return verdict
    }

    private fun parseWebRequestResult(evaluateResult: String?): Boolean? {
        if (evaluateResult == null || evaluateResult == "null") return null
        return runCatching {
            val inner = JSONArray("[$evaluateResult]").optString(0)
            val obj = JSONObject(inner)
            if (!obj.optBoolean("ready")) {
                if (bgReady) Log.w(LOG_TAG, "background readiness lost (ready=false)")
                bgReady = false
                null
            } else {
                val wasReady = bgReady
                bgReady = true
                if (!wasReady) {
                    Log.w(LOG_TAG, "background ready")
                    onBackgroundReady()
                }
                obj.optBoolean("cancel")
            }
        }.getOrNull()
    }

    /**
     * A freshly loaded background page has no tab state: replay
     * onCreated + onCommitted for every known tab so uBO binds page
     * stores exactly as it would for live browsing. Without this,
     * events dispatched during a background reload gap (zero
     * listeners) are lost forever and every verdict takes uBO's
     * behind-the-scene allow path. Cached verdicts are dropped for
     * the same reason: allows answered while unbound must not
     * survive binding.
     */
    private fun onBackgroundReady() {
        val generation = bgGeneration.get()
        if (replayedBgGeneration.get() == generation) return
        replayedBgGeneration.set(generation)
        verdictCache.clear()
        val infos = synchronized(tabsLock) { tabsByKey.values.toList() }
        if (infos.isEmpty()) return
        val events = ArrayList<Pair<String, JSONArray>>(infos.size * 2)
        for (info in infos) {
            events.add("tabs.onCreated" to JSONArray().put(tabToJson(info)))
            events.add(
                "webNavigation.onCommitted" to JSONArray().put(
                    JSONObject()
                        .put("tabId", info.intId)
                        .put("frameId", 0)
                        .put("parentFrameId", -1)
                        .put("url", info.url)
                        .put("processId", 1)
                        .put("timeStamp", System.currentTimeMillis())
                        .put("transitionType", "link")
                        .put("transitionQualifiers", JSONArray()),
                ),
            )
        }
        dispatchToBackground(events)
    }

    /**
     * Establishes background readiness independently of [shouldBlock].
     *
     * `bgReady` is latched by [parseWebRequestResult] from a
     * `__lwmadeWebRequest` evaluation, but the blocking path only
     * evaluates while already ready — without this probe the flag could
     * never flip: the page would be fully booted yet verdicts would
     * never be consulted. Throttled to [READY_PROBE_INTERVAL_MS]; the
     * probe's own cancel verdict is ignored, only readiness latches.
     * Safe from any thread (including the binder thread): the actual
     * evaluation is posted to the main thread, like every other
     * host-to-page call.
     */
    private fun maybeProbeBackgroundReady() {
        if (bgReady || !running.get()) return
        val webView = bgWebView ?: return
        if (webView in retiredWebViews) return
        val now = System.currentTimeMillis()
        val last = lastReadyProbeMs.get()
        if (now - last < READY_PROBE_INTERVAL_MS) return
        if (!lastReadyProbeMs.compareAndSet(last, now)) return
        val details = JSONObject()
            .put("requestId", "probe")
            .put("url", "https://lwmade.probe/")
            .put("method", "GET")
            .put("frameId", 0)
            .put("parentFrameId", -1)
            .put("initiator", "")
            .put("documentUrl", "https://lwmade.probe/")
            .put("tabId", -1)
            .put("type", "other")
            .put("timeStamp", now)
        val script = "window.__lwmadeWebRequest && window.__lwmadeWebRequest(" +
            JSONObject.quote(details.toString()) + ")"
        mainHandler.post {
            if (webView in retiredWebViews || bgWebView !== webView) return@post
            runCatching {
                webView.evaluateJavascript(script) { value ->
                    parseWebRequestResult(value)
                }
            }
        }
    }

    /**
     * Diagnostic: ask the live uBO engine (via dynamic import of the same
     * module URL the bg page loaded, hence the same singleton) to match a
     * known-bad URL as several resource types. Separates engine-level
     * matching from the traffic/page-store path above it. Result is cached
     * and surfaced via [debugStatus]; refreshed at most every few seconds.
     */
    private fun diagRank(s: String): Int = when {
        s.startsWith("script=") -> 3
        s.startsWith("err=") -> 3
        s.startsWith("stage2") -> 2
        s.startsWith("stage1") -> 1
        s.startsWith("stage0") -> 0
        else -> -1
    }

    private fun refreshEngineDiag() {
        if (!running.get()) return
        val webView = bgWebView ?: return
        if (webView in retiredWebViews) return
        val now = System.currentTimeMillis()
        if (now - engineDiagAtMs < ENGINE_DIAG_INTERVAL_MS) return
        engineDiagAtMs = now
        // Fire-and-forget kick + independent read: the page-side probe is
        // self-guarding (probing flag + 30s-fresh terminal results), and
        // evaluateJavascript callbacks can be lost across bg reloads, so
        // nothing here may depend on a callback chain completing.
        mainHandler.post {
            if (webView in retiredWebViews || bgWebView !== webView) return@post
            runCatching {
                webView.evaluateJavascript(ENGINE_DIAG_KICK, null)
                webView.evaluateJavascript("(window.__lwmadeDiag || '')") { value ->
                    val decoded = runCatching {
                        JSONObject("{\"v\":" + (value ?: "null") + "}").optString("v", "")
                    }.getOrDefault("")
                    if (decoded.isNotEmpty()) {
                        // Keep the furthest progress ever observed: bg
                        // reloads wipe the page-side marker back to
                        // stage0, but host-side we remember how far a
                        // probe got (and longer script= lines are more
                        // complete).
                        val cur = engineDiag
                        val better = diagRank(decoded) > diagRank(cur) ||
                            (decoded.startsWith("script=") && cur.startsWith("script=") &&
                                decoded.length > cur.length)
                        if (better) {
                            engineDiag = decoded.take(700)
                            Log.d(LOG_TAG, "engDiag=" + engineDiag)
                        }
                    }
                }
            }
        }
    }

    private fun chromeTypeName(type: ResourceType, isMainFrame: Boolean): String = when (type) {
        ResourceType.DOCUMENT -> "main_frame"
        ResourceType.SUBDOCUMENT -> "sub_frame"
        ResourceType.STYLESHEET -> "stylesheet"
        ResourceType.SCRIPT -> "script"
        ResourceType.IMAGE -> "image"
        ResourceType.FONT -> "font"
        ResourceType.OBJECT -> "object"
        ResourceType.MEDIA -> "media"
        ResourceType.XML_HTTP_REQUEST -> "xmlhttprequest"
        ResourceType.PING -> "ping"
        ResourceType.WEBSOCKET -> "websocket"
        ResourceType.OTHER -> if (isMainFrame) "main_frame" else "other"
    }

    private fun originOf(url: String): String {
        if (url.isEmpty()) return ""
        return runCatching {
            val uri = URI(url)
            val scheme = uri.scheme ?: return ""
            val authority = uri.authority ?: return ""
            "$scheme://$authority"
        }.getOrDefault("")
    }

    // =========================================================================
    // Background page serving
    // =========================================================================

    private inner class BackgroundClient : WebViewClient() {
        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
            // Fresh page (boot or runtime.reload): no listener is
            // registered yet and bgReady must not be trusted until the
            // readiness probe re-latches it on this generation.
            bgGeneration.incrementAndGet()
            bgReady = false
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val uri = request.url ?: return null
            if (uri.host != HOST) return null
            return serveExtensionFile(uri.path ?: return null)
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            val message = "onReceivedError url=${request.url} code=${error.errorCode} " +
                "description=${error.description}"
            lastBootError = message.take(300)
            Log.e(LOG_TAG, message)
        }

        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            errorResponse: WebResourceResponse,
        ) {
            val message = "onReceivedHttpError url=${request.url} status=${errorResponse.statusCode}"
            lastBootError = message.take(300)
            Log.w(LOG_TAG, message)
        }

        /**
         * A dead renderer must never take the app process with it (the
         * default behavior kills the process). Mark not-ready, drop the dead
         * WebView, and restart a bounded number of times; beyond that the
         * runtime stays down and request decisions fail open.
         */
        override fun onRenderProcessGone(
            view: WebView,
            detail: android.webkit.RenderProcessGoneDetail,
        ): Boolean {
            retiredWebViews.add(view)
            lastBootError = "renderer gone (didCrash=${detail.didCrash()})"
            bgReady = false
            verdictCache.clear()
            if (bgWebView === view) bgWebView = null
            val restarts = bgRestartCount.incrementAndGet()
            mainHandler.post {
                runCatching { view.destroy() }
                if (running.get() && restarts <= MAX_BG_RESTARTS) {
                    scope.launch {
                        delay(1000)
                        if (running.get()) startBackground()
                    }
                } else {
                    running.set(false)
                }
            }
            return true
        }
    }

    private inner class BackgroundChromeClient : WebChromeClient() {
        override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
            val text = "${consoleMessage.message()} @ ${consoleMessage.sourceId()}:${consoleMessage.lineNumber()}"
            when (consoleMessage.messageLevel()) {
                ConsoleMessage.MessageLevel.ERROR -> {
                    lastBootError = text.take(300)
                    Log.e(LOG_TAG, text)
                }
                ConsoleMessage.MessageLevel.WARNING -> Log.w(LOG_TAG, text)
                else -> Log.i(LOG_TAG, text)
            }
            return true
        }
    }

    private fun serveExtensionFile(rawPath: String): WebResourceResponse? {
        val dir = extDir ?: return null
        val relative = Uri.decode(rawPath).removePrefix("/")
        if (relative == "__lwmade-shim.js") {
            val shim = readAsset(SHIM_BACKGROUND_ASSET) ?: return null
            val config = JSONObject()
                .put("origin", ORIGIN)
                .put("id", EXTENSION_ID)
                .put("manifest", manifestJson ?: JSONObject())
                .put("messages", messagesJson ?: JSONObject())
            val body = "window.__lwmadeConfig=" + jsonForScript(config) + ";\n" + shim
            return WebResourceResponse("text/javascript", "UTF-8", ByteArrayInputStream(body.toByteArray(Charsets.UTF_8)))
        }
        val file = safeResolve(dir, relative)
        if (file == null) {
            Log.w(LOG_TAG, "missing extension file: $relative")
            return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
        }
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        val mime = mimeFor(relative)
        // Always inject the shim into the served background page (in the page
        // world, ahead of vapi.js). Document-start registration above usually
        // installs it first and the shim's own guard makes this a no-op then;
        // when document-start runs in a separate world or is unavailable,
        // this injection is what actually boots uBO.
        val body = if (relative == "background.html") {
            withFallbackShim(String(bytes, Charsets.UTF_8)).toByteArray(Charsets.UTF_8)
        } else {
            bytes
        }
        return WebResourceResponse(mime, "UTF-8", ByteArrayInputStream(body))
    }

    private fun withFallbackShim(html: String): String {
        val injection = "<script>window.__lwmadeConfig={origin:\"$ORIGIN\",id:\"$EXTENSION_ID\"};</script>" +
            "<script src=\"__lwmade-shim.js\"></script>"
        // The shim file request handler rebuilds the full config; the inline
        // stub above only needs to keep the page from touching chrome early.
        val idx = html.indexOf("<script")
        return if (idx >= 0) html.substring(0, idx) + injection + html.substring(idx) else injection + html
    }

    private fun mimeFor(path: String): String {
        val ext = path.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "html", "htm" -> "text/html"
            "js", "mjs" -> "text/javascript"
            "css" -> "text/css"
            "json" -> "application/json"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "svg" -> "image/svg+xml"
            "ico" -> "image/x-icon"
            "webp" -> "image/webp"
            "wasm" -> "application/wasm"
            "txt" -> "text/plain"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "ttf" -> "font/ttf"
            "mp3" -> "audio/mpeg"
            "mp4" -> "video/mp4"
            else -> "application/octet-stream"
        }
    }

    // =========================================================================
    // Bridge
    // =========================================================================

    private enum class BridgeContext { BACKGROUND, CONTENT }

    private inner class Bridge(
        val context: BridgeContext,
        val tabKey: String?,
        val webView: WebView,
    ) {
        @JavascriptInterface
        fun postMessage(json: String) {
            handleBridgeMessage(this, json)
        }
    }

    private val contentKindAllowlist = setOf(
        "portConnect", "portMessage", "portDisconnect",
        "runtimeSendMessage", "tabMessageResponse",
    )

    private fun handleBridgeMessage(bridge: Bridge, json: String) {
        val request = runCatching { JSONObject(json) }.getOrNull() ?: return
        val kind = request.optString("kind")
        if (kind.isEmpty()) return
        if (json.length > LARGE_BRIDGE_MESSAGE_CHARS) {
            Log.w(LOG_TAG, "large bridge message kind=$kind chars=${json.length}")
        }
        val payload = request.optJSONObject("payload") ?: JSONObject()
        val requestId = if (request.has("id")) request.optInt("id") else null

        if (bridge.context == BridgeContext.CONTENT) {
            val expectedNonce = bridge.tabKey?.let { nonceByTabKey[it] }
            if (!running.get() || kind !in contentKindAllowlist || request.optString("nonce") != expectedNonce) {
                if (requestId != null) reply(bridge, requestId, null, "forbidden")
                return
            }
        }

        fun replyLater(value: Any?, error: String?) {
            if (requestId != null) reply(bridge, requestId, value, error)
        }

        try {
            when (kind) {
                // -- storage.local --
                "storage.local.get" -> {
                    val store = jsonStorage ?: return replyLater(JSONObject(), null)
                    val keysArg = payload.opt("keys")
                    val converted: Any? = when (keysArg) {
                        is JSONArray, is JSONObject, is String -> keysArg
                        else -> null
                    }
                    replyLater(store.get(converted), null)
                }
                "storage.local.set" -> {
                    val store = jsonStorage ?: return replyLater(null, null)
                    val items = payload.optJSONObject("items") ?: JSONObject()
                    // Defense in depth (the shim already drops these): never
                    // persist values whose serialization is huge — rewriting
                    // the whole store file around a multi-MB value per set
                    // stalls background boot. The set still reports success;
                    // the value lives on in the page-side cache only.
                    val kept = JSONObject()
                    items.keys().forEach { key ->
                        val value = items.opt(key)
                        val text = value?.toString()
                        if (text == null || text.length <= MAX_PERSIST_VALUE_CHARS) {
                            kept.put(key, value)
                        } else {
                            Log.w(
                                LOG_TAG,
                                "storage.local.set dropping oversized value key=$key chars=${text.length}",
                            )
                        }
                    }
                    val changes = store.setAll(kept)
                    fireStorageChanged(changes)
                    replyLater(null, null)
                }
                "storage.local.remove" -> {
                    val store = jsonStorage ?: return replyLater(null, null)
                    val keys = ChromeStorageArea.removeKeys(payload.opt("keys"))
                    val changes = store.removeKeys(keys)
                    fireStorageChanged(changes)
                    replyLater(null, null)
                }
                "storage.local.clear" -> {
                    val store = jsonStorage ?: return replyLater(null, null)
                    val changes = store.clearAll()
                    fireStorageChanged(changes)
                    replyLater(null, null)
                }
                "storage.local.getBytesInUse" -> {
                    val store = jsonStorage ?: return replyLater(0, null)
                    val keysArg = payload.opt("keys")
                    val keys: List<String>? = when (keysArg) {
                        is String -> listOf(keysArg)
                        is JSONArray -> (0 until keysArg.length()).map { keysArg.optString(it) }
                        else -> null
                    }
                    replyLater(store.getBytesInUse(keys), null)
                }

                "storage.onChangedListener" -> {
                    storageListenerActive = payload.optBoolean("active", false)
                }

                // -- alarms --
                "alarms.create" -> {
                    val name = payload.optString("name").ifEmpty { "lwmade-alarm" }
                    val info = payload.optJSONObject("alarmInfo") ?: JSONObject()
                    createAlarm(name, info)
                    replyLater(null, null)
                }
                "alarms.get" -> replyLater(alarmToJson(alarms[payload.optString("name")]), null)
                "alarms.getAll" -> replyLater(JSONArray().also { arr ->
                    alarms.values.forEach { arr.put(alarmToJson(it)) }
                }, null)
                "alarms.clear" -> {
                    val existed = clearAlarm(payload.optString("name"))
                    replyLater(existed, null)
                }
                "alarms.clearAll" -> {
                    alarms.keys.toList().forEach { clearAlarm(it) }
                    replyLater(true, null)
                }

                // -- runtime --
                "runtime.reload" -> mainHandler.post { bgWebView?.reload() }
                "runtimeSendMessage" -> {
                    val message = payload.opt("message")
                    val sender = when (bridge.context) {
                        BridgeContext.BACKGROUND -> JSONObject()
                            .put("id", EXTENSION_ID)
                            .put("url", "$ORIGIN/background.html")
                        BridgeContext.CONTENT -> senderForTabKey(bridge.tabKey)
                    }
                    val msgRequestId = messageRequestSeq.incrementAndGet()
                    val bg = bgWebView
                    if (bg == null || !running.get()) {
                        replyLater(null, "extension host unavailable")
                    } else {
                        pendingRuntimeMessages[msgRequestId] = { value, error -> replyLater(value, error) }
                        evalOnWebView(
                            bg,
                            "window.__lwmadeRuntimeMessage && window.__lwmadeRuntimeMessage(" +
                                JSONObject.quote(messageToJson(message)) + "," +
                                JSONObject.quote(sender.toString()) + "," + msgRequestId + ")",
                        )
                    }
                }
                "runtimeMessageResponse" -> {
                    val callback = pendingRuntimeMessages.remove(payload.optLong("requestId"))
                    callback?.invoke(payload.opt("value"), null)
                }

                // -- ports --
                "portConnect" -> {
                    // Content-initiated: open the background side.
                    val portId = payload.optString("portId")
                    val name = payload.optString("name")
                    val tabKey = bridge.tabKey ?: return
                    portPairs[portId] = PortPair(tabKey)
                    val bg = bgWebView ?: return
                    val sender = senderForTabKey(tabKey)
                    evalOnWebView(
                        bg,
                        "window.__lwmadePortConnect && window.__lwmadePortConnect(" + JSONObject.quote(portId) + "," +
                            JSONObject.quote(name) + "," + JSONObject.quote(sender.toString()) + ")",
                    )
                }
                "tabs.connect" -> {
                    // Background-initiated: open the content side in the target tab.
                    val portId = payload.optString("portId")
                    val name = payload.optString("name")
                    val tabId = payload.optInt("tabId", -1)
                    val tabKey = synchronized(tabsLock) {
                        tabsByKey.values.firstOrNull { it.intId == tabId }?.key
                    } ?: return replyLater(null, "no tab")
                    portPairs[portId] = PortPair(tabKey)
                    val tabWebView = tabWebViewProvider?.invoke(tabKey) ?: return replyLater(null, "no tab view")
                    val sender = senderForTabKey(tabKey)
                    evalOnWebView(
                        tabWebView,
                        "window.__lwmadePortConnect && window.__lwmadePortConnect(" + JSONObject.quote(portId) + "," +
                            JSONObject.quote(name) + "," + JSONObject.quote(sender.toString()) + ")",
                    )
                }
                "portMessage" -> {
                    val portId = payload.optString("portId")
                    val pair = portPairs[portId] ?: return
                    val message = messageToJson(payload.opt("message"))
                    if (bridge.context == BridgeContext.BACKGROUND) {
                        val tabWebView = tabWebViewProvider?.invoke(pair.contentTabKey) ?: return
                        evalOnWebView(
                            tabWebView,
                            "window.__lwmadePortMessage && window.__lwmadePortMessage(" + JSONObject.quote(portId) + "," +
                                JSONObject.quote(message) + ")",
                        )
                    } else {
                        val bg = bgWebView ?: return
                        evalOnWebView(
                            bg,
                            "window.__lwmadePortMessage && window.__lwmadePortMessage(" + JSONObject.quote(portId) + "," +
                                JSONObject.quote(message) + ")",
                        )
                    }
                }
                "portDisconnect" -> {
                    val portId = payload.optString("portId")
                    val pair = portPairs.remove(portId) ?: return
                    if (bridge.context == BridgeContext.BACKGROUND) {
                        val tabWebView = tabWebViewProvider?.invoke(pair.contentTabKey)
                        if (tabWebView != null) {
                            evalOnWebView(tabWebView, "window.__lwmadePortDisconnect && window.__lwmadePortDisconnect(" + JSONObject.quote(portId) + ")")
                        }
                    } else {
                        bgWebView?.let { bg ->
                            evalOnWebView(bg, "window.__lwmadePortDisconnect && window.__lwmadePortDisconnect(" + JSONObject.quote(portId) + ")")
                        }
                    }
                }
                "tabMessageResponse" -> {
                    val callback = pendingTabMessages.remove(payload.optLong("requestId"))
                    callback?.invoke(payload.opt("value"), null)
                }

                // -- tabs --
                "tabs.get" -> {
                    val info = tabByIntId(payload.optInt("tabId", -1))
                    replyLater(info?.let { tabToJson(it) }, if (info == null) "no tab with id" else null)
                }
                "tabs.query" -> replyLater(queryTabs(payload.optJSONObject("queryInfo") ?: JSONObject()), null)
                "tabs.create" -> handleTabsCreate(payload.optJSONObject("createProperties") ?: JSONObject()) { v, e -> replyLater(v, e) }
                "tabs.update" -> {
                    val info = tabByIntId(payload.optInt("tabId", -1))
                    if (info == null) {
                        replyLater(null, "no tab with id")
                    } else {
                        val props = payload.optJSONObject("updateProperties") ?: JSONObject()
                        val url = if (props.has("url")) props.optString("url") else null
                        val activate = props.optBoolean("active", false)
                        mainHandler.post { tabUpdater?.invoke(info.key, url, activate) }
                        replyLater(tabToJson(info), null)
                    }
                }
                "tabs.remove" -> {
                    val ids = payload.opt("tabIds")
                    val idList = when (ids) {
                        is JSONArray -> (0 until ids.length()).map { ids.optInt(it) }
                        is Number -> listOf(ids.toInt())
                        else -> emptyList()
                    }
                    idList.forEach { intId ->
                        tabByIntId(intId)?.let { info -> mainHandler.post { tabCloser?.invoke(info.key) } }
                    }
                    replyLater(null, null)
                }
                "tabs.reload" -> {
                    val info = tabByIntId(payload.optInt("tabId", -1))
                    if (info != null) mainHandler.post { tabReloader?.invoke(info.key) }
                    replyLater(null, null)
                }
                "tabs.move" -> replyLater(queryTabs(JSONObject()), null)
                "tabs.sendMessage" -> handleTabsSendMessage(bridge, payload) { v, e -> replyLater(v, e) }
                "tabs.executeScript" -> handleExecuteScript(payload) { v, e -> replyLater(v, e) }
                "tabs.insertCSS" -> handleInsertCss(payload, remove = false) { v, e -> replyLater(v, e) }
                "tabs.removeCSS" -> handleInsertCss(payload, remove = true) { v, e -> replyLater(v, e) }

                // -- windows (single-window host) --
                "windows.get", "windows.getCurrent" -> replyLater(windowToJson(), null)
                "windows.create" -> {
                    val createData = payload.optJSONObject("createData") ?: JSONObject()
                    val url = createData.optString("url")
                    if (url.isNotEmpty()) mainHandler.post { tabCreator?.invoke(url, true) }
                    replyLater(windowToJson(), null)
                }
                "windows.update" -> replyLater(windowToJson(), null)

                // -- webNavigation frame info --
                "webNavigation.getFrame" -> {
                    val details = payload.optJSONObject("details") ?: JSONObject()
                    val info = tabByIntId(details.optInt("tabId", -1))
                    val frameId = details.optInt("frameId", 0)
                    if (info == null || frameId != 0) {
                        replyLater(null, "no such frame")
                    } else {
                        replyLater(
                            JSONObject()
                                .put("tabId", info.intId)
                                .put("frameId", 0)
                                .put("parentFrameId", -1)
                                .put("url", info.url)
                                .put("errorOccurred", false),
                            null,
                        )
                    }
                }
                "webNavigation.getAllFrames" -> {
                    val info = tabByIntId(payload.optInt("tabId", -1))
                    if (info == null) {
                        replyLater(null, "no tab")
                    } else {
                        replyLater(
                            JSONArray().put(
                                JSONObject()
                                    .put("tabId", info.intId)
                                    .put("frameId", 0)
                                    .put("parentFrameId", -1)
                                    .put("url", info.url)
                                    .put("errorOccurred", false),
                            ),
                            null,
                        )
                    }
                }

                // -- browserAction (recorded only) --
                "browserAction.setBadgeText" -> {
                    val details = payload.optJSONObject("details") ?: JSONObject()
                    val tabId = details.optInt("tabId", -1)
                    if (tabId >= 0) badgeByTab[tabId] = details.optString("text")
                    replyLater(null, null)
                }
                "browserAction.setBadgeBackgroundColor",
                "browserAction.setBadgeTextColor",
                "browserAction.setIcon",
                "browserAction.setTitle" -> replyLater(null, null)

                // -- contextMenus (in-memory model) --
                "contextMenus.create" -> {
                    val props = payload.optJSONObject("properties") ?: JSONObject()
                    val id = props.optString("id").ifEmpty { "lwmade-menu-${menuSeq.incrementAndGet()}" }
                    contextMenusStore[id] = props
                    replyLater(id, null)
                }
                "contextMenus.update" -> {
                    val id = payload.optString("id")
                    payload.optJSONObject("properties")?.let { contextMenusStore[id] = it }
                    replyLater(null, null)
                }
                "contextMenus.remove" -> {
                    replyLater(contextMenusStore.remove(payload.optString("id")) != null, null)
                }
                "contextMenus.removeAll" -> {
                    contextMenusStore.clear()
                    replyLater(null, null)
                }

                // -- privacy (advisory stored values) --
                "privacy.get" -> {
                    val setting = payload.optString("setting")
                    val defaultValue = privacyDefaults[setting]
                    if (defaultValue == null) {
                        replyLater(null, "unsupported setting")
                    } else {
                        val stored = privacyValues[setting]
                        replyLater(
                            JSONObject()
                                .put("value", stored?.second ?: defaultValue)
                                .put(
                                    "levelOfControl",
                                    if (stored != null) "controlled_by_this_extension" else "controllable_by_this_extension",
                                ),
                            null,
                        )
                    }
                }
                "privacy.set" -> {
                    val setting = payload.optString("setting")
                    val details = payload.optJSONObject("details") ?: JSONObject()
                    if (details.has("value")) {
                        privacyValues[setting] = true to details.opt("value")
                    }
                    replyLater(null, null)
                }
                "privacy.clear" -> {
                    privacyValues.remove(payload.optString("setting"))
                    replyLater(null, null)
                }

                else -> {
                    if (requestId != null) reply(bridge, requestId, null, "unsupported API: $kind")
                }
            }
        } catch (t: Throwable) {
            if (requestId != null) reply(bridge, requestId, null, t.message ?: "host error")
        }
    }

    private fun reply(bridge: Bridge, id: Int, value: Any?, error: String?) {
        val envelope = JSONObject()
        if (error == null) {
            envelope.put("ok", true)
            envelope.put("value", value ?: JSONObject.NULL)
        } else {
            envelope.put("ok", false)
            envelope.put("error", error)
        }
        val envelopeText = envelope.toString()
        if (envelopeText.length > LARGE_BRIDGE_MESSAGE_CHARS) {
            Log.w(LOG_TAG, "large bridge reply id=$id chars=${envelopeText.length}")
        }
        val script = "window.__lwmadeReceive && window.__lwmadeReceive(" + id + "," + JSONObject.quote(envelopeText) + ")"
        evalOnWebView(bridge.webView, script)
    }

    // NOTE: WebView.post() queues forever on an unattached WebView (which is
    // exactly what the background page is), so everything goes through the
    // main handler instead.
    private fun evalOnWebView(webView: WebView, script: String) {
        mainHandler.post {
            if (webView in retiredWebViews) return@post
            runCatching { webView.evaluateJavascript(script, null) }
        }
    }

    private fun dispatchToBackground(events: List<Pair<String, JSONArray>>) {
        if (!running.get()) return
        val bg = bgWebView ?: return
        events.forEach { (name, args) ->
            val firstArg = if (args.length() > 0) args.opt(0) else null
            val dispatchTabId = when (firstArg) {
                is JSONObject -> firstArg.optInt("tabId", firstArg.optInt("id", -2))
                is Number -> firstArg.toInt()
                else -> -2
            }
            Log.d(LOG_TAG, "dispatch $name tabId=$dispatchTabId")
            evalOnWebView(bg, "window.__lwmadeDispatch && window.__lwmadeDispatch(" + JSONObject.quote(name) + "," + JSONObject.quote(args.toString()) + ")")
        }
    }

    // -- tabs operations -------------------------------------------------------

    private fun handleTabsCreate(props: JSONObject, reply: (Any?, String?) -> Unit) {
        val url = props.optString("url")
        val active = if (props.has("active")) props.optBoolean("active") else true
        val creator = tabCreator
        if (creator == null) {
            reply(null, "tab creation unavailable")
            return
        }
        val pending = PendingCreate(url) { value, error -> reply(value, error) }
        synchronized(pendingCreates) { pendingCreates.add(pending) }
        mainHandler.post { creator.invoke(url, active) }
        // Safety net: never leave chrome waiting forever.
        scope.launch {
            delay(5000)
            val removed = synchronized(pendingCreates) { pendingCreates.remove(pending) }
            if (removed) reply(null, "tab creation timed out")
        }
    }

    private fun handleTabsSendMessage(
        bridge: Bridge,
        payload: JSONObject,
        reply: (Any?, String?) -> Unit,
    ) {
        val tabId = payload.optInt("tabId", -1)
        val options = payload.optJSONObject("options") ?: JSONObject()
        if (options.has("frameId") && options.optInt("frameId") != 0) {
            reply(null, "cross-frame messaging is not supported by this host")
            return
        }
        val info = tabByIntId(tabId) ?: return reply(null, "no tab with id")
        val tabWebView = tabWebViewProvider?.invoke(info.key) ?: return reply(null, "no tab view")
        val message = messageToJson(payload.opt("message"))
        val sender = JSONObject()
            .put("id", EXTENSION_ID)
            .put("url", "$ORIGIN/background.html")
        val requestId = messageRequestSeq.incrementAndGet()
        pendingTabMessages[requestId] = { value, error -> reply(value, error) }
        evalOnWebView(
            tabWebView,
            "window.__lwmadeTabMessage && window.__lwmadeTabMessage(" + JSONObject.quote(message) + "," +
                JSONObject.quote(sender.toString()) + "," + requestId + ")",
        )
        scope.launch {
            delay(5000)
            val callback = pendingTabMessages.remove(requestId)
            callback?.invoke(null, null)
        }
    }

    private fun handleExecuteScript(payload: JSONObject, reply: (Any?, String?) -> Unit) {
        val tabId = payload.optInt("tabId", -1)
        val details = payload.optJSONObject("details") ?: JSONObject()
        val frameId = details.optInt("frameId", 0)
        val info = tabByIntId(tabId) ?: return reply(JSONArray(), null)
        if (frameId != 0) return reply(JSONArray(), null)
        val tabWebView = tabWebViewProvider?.invoke(info.key) ?: return reply(JSONArray(), null)
        val code: String = when {
            details.has("code") -> details.optString("code")
            details.has("file") -> {
                val dir = extDir ?: return reply(null, "extension unavailable")
                safeReadExtensionFile(dir, details.optString("file").removePrefix("/"))
                    ?: return reply(null, "script file not found")
            }
            else -> return reply(JSONArray(), null)
        }
        evalOnWebView(tabWebView, code) { value ->
            val parsed: Any = runCatching {
                if (value == null || value == "null") JSONObject.NULL else JSONArray("[$value]").opt(0)
            }.getOrDefault(JSONObject.NULL)
            reply(JSONArray().put(parsed), null)
        }
    }

    private fun handleInsertCss(payload: JSONObject, remove: Boolean, reply: (Any?, String?) -> Unit) {
        val tabId = payload.optInt("tabId", -1)
        val details = payload.optJSONObject("details") ?: JSONObject()
        val info = tabByIntId(tabId) ?: return reply(null, "no tab")
        val tabWebView = tabWebViewProvider?.invoke(info.key) ?: return reply(null, "no tab view")
        val css = details.optString("code").ifEmpty { details.optString("css") }
        val hash = css.hashCode().toString(16)
        val script = if (remove) {
            "(function(){var els=document.querySelectorAll('style[data-lwmade-css=\"" + hash +
                "\"]');for(var i=0;i<els.length;i++){els[i].remove();}})();"
        } else {
            "(function(){var s=document.createElement('style');s.setAttribute('data-lwmade-css','" +
                hash + "');s.textContent=" + JSONObject.quote(css) +
                ";(document.head||document.documentElement).appendChild(s);})();"
        }
        evalOnWebView(tabWebView, script)
        reply(null, null)
    }

    private fun evalOnWebView(webView: WebView, script: String, callback: (String?) -> Unit) {
        mainHandler.post {
            if (webView in retiredWebViews) {
                callback(null)
                return@post
            }
            runCatching { webView.evaluateJavascript(script) { value -> callback(value) } }
                .onFailure { callback(null) }
        }
    }

    private fun queryTabs(queryInfo: JSONObject): JSONArray {
        val out = JSONArray()
        val urlFilter = queryInfo.optString("url")
        val urlPattern = urlFilter.takeIf { it.isNotEmpty() }?.let { MatchPattern.create(it) }
        val wantActive = if (queryInfo.has("active")) queryInfo.optBoolean("active") else null
        val wantStatus = queryInfo.optString("status").ifEmpty { null }
        val wantTitle = queryInfo.optString("title").ifEmpty { null }
        val infos = synchronized(tabsLock) { tabsByKey.values.toList() }
        for (info in infos) {
            if (wantActive != null && (activeKey == info.key) != wantActive) continue
            if (urlPattern != null && !urlPattern.matches(info.url)) continue
            if (urlFilter.isNotEmpty() && urlPattern == null && info.url != urlFilter) continue
            if (wantStatus != null && info.status != wantStatus) continue
            if (wantTitle != null && info.title != wantTitle) continue
            out.put(tabToJson(info))
        }
        return out
    }

    private fun tabByIntId(intId: Int): TabInfo? =
        synchronized(tabsLock) { tabsByKey.values.firstOrNull { it.intId == intId } }

    // -- alarms ------------------------------------------------------------------

    private fun createAlarm(name: String, info: JSONObject) {
        val now = System.currentTimeMillis()
        val whenMs = info.optLong("when", 0)
        val delayMinutes = info.optDouble("delayInMinutes", 0.0)
        val periodMinutes = info.optDouble("periodInMinutes", 0.0)
        val scheduled = when {
            whenMs > 0 -> whenMs
            delayMinutes > 0 -> now + (delayMinutes * 60_000).toLong()
            periodMinutes > 0 -> now + (periodMinutes * 60_000).toLong()
            else -> now
        }
        val def = AlarmDef(name, scheduled, (periodMinutes * 60_000).toLong())
        alarms[name] = def
        scheduleAlarm(def)
        persistAlarms()
    }

    private fun scheduleAlarm(def: AlarmDef) {
        alarmJobs.remove(def.name)?.cancel()
        val waitMs = (def.scheduledTime - System.currentTimeMillis()).coerceAtLeast(0)
        alarmJobs[def.name] = scope.launch {
            delay(waitMs)
            val current = alarms[def.name] ?: return@launch
            dispatchToBackground(
                listOf(
                    "alarms.onAlarm" to JSONArray().put(
                        JSONObject().put("name", current.name).put("scheduledTime", current.scheduledTime),
                    ),
                ),
            )
            if (current.periodInMinutes > 0) {
                current.scheduledTime = System.currentTimeMillis() + current.periodInMinutes
                scheduleAlarm(current)
                persistAlarms()
            } else {
                alarms.remove(current.name)
                alarmJobs.remove(current.name)
                persistAlarms()
            }
        }
    }

    private fun clearAlarm(name: String): Boolean {
        alarmJobs.remove(name)?.cancel()
        val existed = alarms.remove(name) != null
        if (existed) persistAlarms()
        return existed
    }

    private fun alarmToJson(def: AlarmDef?): Any {
        if (def == null) return JSONObject.NULL
        return JSONObject()
            .put("name", def.name)
            .put("scheduledTime", def.scheduledTime)
            .put("periodInMinutes", if (def.periodInMinutes > 0) def.periodInMinutes / 60_000 else 0)
    }

    private fun alarmsFile(): File? {
        val dir = extDir ?: return null
        return File(dir, "storage/alarms.json").apply { parentFile?.mkdirs() }
    }

    private fun persistAlarms() {
        val file = alarmsFile() ?: return
        val arr = JSONArray()
        alarms.values.forEach { def ->
            arr.put(
                JSONObject()
                    .put("name", def.name)
                    .put("scheduledTime", def.scheduledTime)
                    .put("periodInMinutes", def.periodInMinutes),
            )
        }
        runCatching { file.writeText(arr.toString()) }
    }

    private fun restoreAlarms() {
        val file = alarmsFile() ?: return
        if (!file.isFile) return
        runCatching {
            val arr = JSONArray(file.readText())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val def = AlarmDef(
                    name = obj.optString("name"),
                    scheduledTime = obj.optLong("scheduledTime"),
                    periodInMinutes = obj.optLong("periodInMinutes"),
                )
                if (def.name.isNotEmpty()) alarms[def.name] = def
            }
        }
    }

    // -- storage change events -----------------------------------------------------

    private fun fireStorageChanged(changes: JSONObject) {
        // uBO's background page registers no storage.onChanged listener, and
        // change payloads for its cache keys carry multi-MB values. Pushing
        // those through evaluateJavascript on every boot-time write wastes
        // the renderer main thread; dispatch only when listened to.
        if (!storageListenerActive || changes.length() == 0) return
        val bg = bgWebView ?: return
        evalOnWebView(
            bg,
            "window.__lwmadeStorageChanged && window.__lwmadeStorageChanged(" +
                JSONObject.quote(changes.toString()) + ",'local')",
        )
    }

    // -- JSON model helpers ----------------------------------------------------------

    private fun tabToJson(info: TabInfo): JSONObject {
        val isActive = activeKey == info.key
        return JSONObject()
            .put("id", info.intId)
            .put("windowId", WINDOW_ID)
            .put("index", info.index)
            .put("active", isActive)
            .put("highlighted", isActive)
            .put("pinned", false)
            .put("discarded", false)
            .put("autoDiscardable", true)
            .put("incognito", false)
            .put("url", info.url)
            .put("title", info.title)
            .put("status", info.status)
            .put("favIconUrl", "")
    }

    private fun windowToJson(): JSONObject = JSONObject()
        .put("id", WINDOW_ID)
        .put("type", "normal")
        .put("focused", true)
        .put("incognito", false)
        .put("alwaysOnTop", false)
        .put("tabs", queryTabs(JSONObject()))

    private fun senderForTabKey(tabKey: String?): JSONObject {
        val info = tabKey?.let { key -> synchronized(tabsLock) { tabsByKey[key] } }
        val sender = JSONObject()
            .put("id", EXTENSION_ID)
            .put("frameId", 0)
        if (info != null) {
            sender.put("url", info.url)
        } else {
            sender.put("url", tabKey?.let { lastUrlByTabKey[it] } ?: "about:blank")
        }
        if (info != null) {
            sender.put(
                "tab",
                JSONObject()
                    .put("id", info.intId)
                    .put("windowId", WINDOW_ID)
                    .put("url", info.url)
                    .put("title", info.title)
                    .put("active", activeKey == info.key)
                    .put("discarded", false)
                    .put("incognito", false),
            )
        }
        return sender
    }

    /** Serializes a bridge payload value (may be any JSON type) to a JSON string. */
    private fun messageToJson(value: Any?): String = when (value) {
        null -> "null"
        is JSONObject, is JSONArray -> value.toString()
        is String -> JSONObject.quote(value)
        is Number, is Boolean -> value.toString()
        else -> JSONObject.quote(value.toString())
    }

    // -- file/asset helpers ------------------------------------------------------------

    private fun safeResolve(dir: File, relative: String): File? {
        if (relative.isEmpty() || relative.contains("..")) return null
        val target = File(dir, relative).canonicalFile
        val root = dir.canonicalFile
        if (!target.path.startsWith(root.path + File.separator)) return null
        return target.takeIf { it.isFile }
    }

    private fun safeReadExtensionFile(dir: File, relative: String): String? {
        val file = safeResolve(dir, relative) ?: return null
        return runCatching { file.readText() }.getOrNull()
    }

    private fun readAsset(path: String): String? =
        runCatching { appContext.assets.open(path).bufferedReader().use { it.readText() } }.getOrNull()

    /** JSON text safe to embed in a <script> block. */
    private fun jsonForScript(json: JSONObject): String =
        json.toString().replace("<", "\\u003c")

    private fun cssInjectionJs(css: String): String =
        "(function(){try{var s=document.createElement('style');" +
            "s.textContent=" + JSONObject.quote(css) +
            ";(document.head||document.documentElement).appendChild(s);}catch(e){}})();\n"

    private fun randomNonce(length: Int): String {
        val alphabet = "abcdefghijklmnopqrstuvwxyz0123456789"
        val random = java.util.Random()
        return (1..length).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
    }

    companion object {
        const val ORIGIN = "https://lwmade.ubo"
        const val HOST = "lwmade.ubo"
        const val BRIDGE_NAME = "__lwmadeHost"
        const val WINDOW_ID = 1
        private const val LOG_TAG = "LwmadeUbo"
        private const val LARGE_BRIDGE_MESSAGE_CHARS = 2_000_000
        private const val MAX_PERSIST_VALUE_CHARS = 4_000_000

        private const val SHIM_BACKGROUND_ASSET = "ubo-shim/background.js"
        private const val SHIM_CONTENT_ASSET = "ubo-shim/content.js"
        private const val MAX_CACHE_ENTRIES = 4096
        private const val MAX_BG_RESTARTS = 3
        // Blocking-webRequest semantics require waiting for the verdict;
        // 80ms proved far too tight against a busy renderer (most evals
        // timed out fail-open, silently discarding uBO's answers).
        // 500ms bounds the per-request stall while letting real verdicts
        // land; timeout still fails open.
        private const val DECISION_TIMEOUT_MS = 500L
        private const val SUSPEND_WINDOW_MS = 20_000L
        private const val READY_PROBE_INTERVAL_MS = 500L
        private const val ENGINE_DIAG_INTERVAL_MS = 2_500L

        // Kicks an async engine probe in the bg page; the result lands on
        // window.__lwmadeDiag and is read back by refreshEngineDiag().
        private val ENGINE_DIAG_KICK = """
            (function(){
              if ( window.__lwmadeProbing ) { return 'probing'; }
              var prev = window.__lwmadeDiag || '';
              var fresh = (prev.indexOf('script=') === 0 || prev.indexOf('err=') === 0) &&
                (Date.now() - (window.__lwmadeDiagAt || 0) < 30000);
              if ( fresh ) { return 'fresh'; }
              window.__lwmadeProbing = true;
              var stamp = function(s) {
                window.__lwmadeDiag = s;
                window.__lwmadeDiagAt = Date.now();
                try {
                  if ( window.browser && browser.storage && browser.storage.local ) {
                    var r = browser.storage.local.set({ __lwmadeDiag: s }, function() {});
                    if ( r && r.catch ) { r.catch(function() {}); }
                  }
                } catch (e) {}
              };
              stamp('stage0 origin='+location.origin+' href='+location.href);
              var run=function(){
                return import(location.origin + '/js/static-net-filtering.js').then(function(m){
                  var snfe=m.default;
                  var res=''; try { res = performance.getEntriesByType('resource').map(function(e){return e.name;}).filter(function(n){return n.indexOf('static-net')!== -1;}).join(',').slice(0,90); } catch(e) {}
                  stamp('stage1 buckets='+(snfe.bitsToBucket?snfe.bitsToBucket.size:'?')+' notReady='+snfe.notReady+' res='+res);
                  return import(location.origin + '/js/filtering-context.js').then(function(fm){
                    if ( !(snfe.bitsToBucket && snfe.bitsToBucket.size > 0) ) {
                      // Not frozen yet (or a duplicate empty instance):
                      // never stamp terminal results from this state.
                      stamp('stage1 buckets=0 warmup');
                      return;
                    }
                    stamp('stage2 fc-imported');
                    var FC=fm.FilteringContext;
                    var U='https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js';
                    function probe(type,mods){
                      try{
                        var f=new FC();
                        f.setDocOriginFromURL('https://example.com/');
                        f.setType(type);
                        f.setURL(U);
                        var r=(mods===undefined)?snfe.matchRequest(f):snfe.matchRequest(f,mods);
                        var ld='';
                        if(r!==0){ try{ ld=snfe.toLogData().raw||''; }catch(e){} }
                        return r+(ld?':'+ld.slice(0,50):'');
                      }catch(e){ return 'ERR:'+String(e&&e.message||e).slice(0,40); }
                    }
                    var out='script='+probe('script');
                    stamp(out);
                    out+=' other='+probe('other'); stamp(out);
                    out+=' docExact='+probe('main_frame',3); stamp(out);
                    out+=' noType3='+probe('no_type',3); stamp(out);
                    out+=' notReady='+snfe.notReady+' buckets='+(snfe.bitsToBucket?snfe.bitsToBucket.size:'?')+' canWASM='+(window.vAPI?String(window.vAPI.canWASM):'?')+' uaChrome='+(/Chrome\//.test(navigator.userAgent)?'1':'0')+' href='+location.href;
                    stamp(out);
                    return import(location.origin + '/js/background.js').then(function(bm){
                      var ub = bm.default;
                      try {
                        var tids = Array.from(ub.pageStores.keys());
                        var tid = 4;
                        for ( var ti = 0; ti < tids.length; ti++ ) {
                          if ( tids[ti] > 0 ) { tid = tids[ti]; break; }
                        }
                        out += ' tids=' + tids.join(',').slice(0,30);
                        stamp(out);
                        var tc = ub.tabContextManager.mustLookup(tid);
                        out += ' adv=' + ub.userSettings.advancedUserEnabled;
                        out += ' urlSw=' + ub.getNetFilteringSwitch('https://example.com/');
                        out += ' tabSw=' + tc.getNetFilteringSwitch();
                        out += ' nwl=' + ub.netWhitelist.size;
                        stamp(out);
                        var ps = ub.pageStores.get(tid);
                        out += ' ps=' + (ps ? 'y' : 'n');
                        if ( ps ) {
                          out += ' psSw=' + ps.getNetFilteringSwitch();
                          var f2 = new FC();
                          f2.tabId = tid;
                          f2.frameId = 0;
                          f2.setDocOriginFromURL('https://example.com/');
                          f2.setType('script');
                          f2.setURL(U + '?probe=1');
                          out += ' fr=' + ps.filterRequest(f2);
                          out += ' frFilter=' + String(f2.filter && f2.filter.raw || '').slice(0,40);
                        }
                        stamp(out);
                      } catch(e) {
                        out += ' bgErr=' + String(e && e.message || e).slice(0,60);
                        stamp(out);
                      }
                      return import(location.origin + '/js/filtering-engines.js').then(function(em){
                        try {
                          out += ' fwZ=' + em.sessionFirewall.evaluateCellZY('example.com', 'pagead2.googlesyndication.com', 'script');
                          out += ' ufZ=' + em.sessionURLFiltering.evaluateZ('example.com', U, 'script');
                        } catch(e) { out += ' engErr=' + String(e && e.message || e).slice(0,60); }
                        stamp(out);
                      });
                    });
                  });
                });
              };
              run().then(
                function(){ window.__lwmadeProbing = false; },
                function(e) {
                  window.__lwmadeDiag = 'err=' + String(e && e.message || e).slice(0, 240);
                  window.__lwmadeDiagAt = Date.now();
                  window.__lwmadeProbing = false;
                }
              );
              return 'kicked';
            })()
        """.trimIndent()

        private val CONTENT_ORIGIN_RULES = setOf("http://*/*", "https://*/*")

        /** Stable fake Chrome-style extension id (a-p alphabet, 32 chars). */
        val EXTENSION_ID: String = run {
            val md5 = java.security.MessageDigest.getInstance("MD5")
                .digest("lwmade-browser-ublock-origin".toByteArray(Charsets.UTF_8))
            buildString {
                for (byte in md5) {
                    val unsigned = byte.toInt() and 0xFF
                    append('a' + (unsigned shr 4))
                    append('a' + (unsigned and 0xF))
                }
            }
        }

        // Minimal match-pattern evaluator injected ahead of content scripts,
        // mirroring the host-side MatchPattern for the declared patterns.
        private const val MATCHER_JS =
            "window.__lwmadeMatches=function(url,patterns){" +
                "for(var i=0;i<patterns.length;i++){var p=patterns[i];" +
                "if(p==='<all_urls>'){if(url.indexOf('http://')===0||url.indexOf('https://')===0)return true;continue;}" +
                "var pi=p.indexOf('://');if(pi===-1)continue;" +
                "var ps=p.slice(0,pi),rest=p.slice(pi+3),sl=rest.indexOf('/');" +
                "var ph=sl===-1?rest:rest.slice(0,sl),pp=sl===-1?'/*':rest.slice(sl);" +
                "var ui=url.indexOf('://');if(ui===-1)continue;" +
                "var us=url.slice(0,ui);if(ps!=='*'&&ps!==us)continue;" +
                "var ur=url.slice(ui+3),us2=ur.indexOf('/');" +
                "var uh=us2===-1?ur:ur.slice(0,us2),up=us2===-1?'/':ur.slice(us2);" +
                "if(ph==='*'){}else if(ph.indexOf('*.')===0){var sfx=ph.slice(2);" +
                "if(uh!==sfx&&uh.slice(-(sfx.length+1))!=='.'+sfx)continue;}" +
                "else if(ph!==uh)continue;" +
                "if(pp.charAt(pp.length-1)==='*'){if(up.indexOf(pp.slice(0,-1))===0)return true;}" +
                "else if(up===pp)return true;}" +
                "return false;};"
    }
}
