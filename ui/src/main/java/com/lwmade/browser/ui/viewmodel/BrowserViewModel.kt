package com.lwmade.browser.ui.viewmodel

import android.app.DownloadManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lwmade.browser.browser.DownloadHandler
import com.lwmade.browser.browser.DownloadRisk
import com.lwmade.browser.browser.FileChooserRequest
import com.lwmade.browser.browser.UploadStager
import com.lwmade.browser.browser.LwmadeWebChromeClient
import com.lwmade.browser.browser.LwmadeWebViewClient
import com.lwmade.browser.browser.TabManager
import com.lwmade.browser.browser.TabState
import com.lwmade.browser.browser.UrlResolver
import com.lwmade.browser.browser.WebChromeClientCallbacks
import com.lwmade.browser.browser.WebViewClientCallbacks
import com.lwmade.browser.browser.WebViewConfigurator
import com.lwmade.browser.browser.WebViewPool
import com.lwmade.browser.browser.PrivateProfiles
import com.lwmade.browser.browser.WebPermissions
import com.lwmade.browser.privacy.PermissionPolicy
import com.lwmade.browser.privacy.SitePermissionStore
import com.lwmade.browser.browser.RendererWatchdog
import com.lwmade.browser.browser.WebStorageCleaner
import com.lwmade.browser.extensions.BundledExtension
import com.lwmade.browser.extensions.ExtensionManager
import com.lwmade.browser.extensions.ExtensionRuntime
import com.lwmade.browser.extensions.InstallError
import com.lwmade.browser.extensions.InstallResult
import com.lwmade.browser.extensions.InstalledExtension
import com.lwmade.browser.privacy.EngineStats
import com.lwmade.browser.privacy.ListClassifier
import com.lwmade.browser.privacy.PrivacyConfig
import com.lwmade.browser.storage.AppSettings
import com.lwmade.browser.storage.BlockingTotals
import com.lwmade.browser.storage.Bookmark
import com.lwmade.browser.storage.DownloadRecord
import com.lwmade.browser.storage.FilterListStore
import com.lwmade.browser.storage.HistoryEntry
import com.lwmade.browser.storage.StoredFilterList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import java.net.HttpURLConnection
import java.net.URL

/** A download waiting for the user's confirmation (Settings → confirm downloads). */
data class PendingDownload(
    val url: String,
    val userAgent: String?,
    val contentDisposition: String?,
    val mimeType: String?,
    val contentLength: Long,
)

/**
 * Blocking counters for the privacy dashboard: this session's engine
 * activity plus all-time totals (persisted base + unflushed session delta).
 * Ads/trackers come from classified filter lists; requests blocked by
 * extensions (the bundled uBlock Origin) are reported separately and are
 * never relabeled as ads or trackers.
 */
data class BlockingUiStats(
    val sessionChecked: Long = 0,
    val sessionAds: Long = 0,
    val sessionTrackers: Long = 0,
    val sessionOther: Long = 0,
    val sessionExceptions: Long = 0,
    val sessionExtensionBlocked: Long = 0,
    val lifetimeChecked: Long = 0,
    val lifetimeAds: Long = 0,
    val lifetimeTrackers: Long = 0,
)

/** Fullscreen custom view currently shown over the browser (e.g. video). */
data class FullscreenState(
    val view: View,
    val callback: WebChromeClient.CustomViewCallback,
)

/**
 * Single owner of browser UI state: tabs, privacy stats, libraries
 * (bookmarks/history/downloads), filter lists, and extensions.
 *
 * The WebViews themselves live in [WebViewPool]; this class never holds a
 * View except the transient fullscreen custom view handed to us by WebView.
 */
class BrowserViewModel(
    private val deps: AppDependencies,
) : ViewModel() {

    val tabManager = TabManager()

    val tabs: StateFlow<List<TabState>> = tabManager.tabs
    val activeTabId: StateFlow<String?> = tabManager.activeTabId

    private val pool = WebViewPool(deps.appContext) { privacyConfig() }

    val settings: StateFlow<AppSettings> =
        deps.settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private val _engineStats = MutableStateFlow(EngineStats(0, 0, 0))
    val engineStats: StateFlow<EngineStats> = _engineStats.asStateFlow()

    private val _ruleCount = MutableStateFlow(0)
    val ruleCount: StateFlow<Int> = _ruleCount.asStateFlow()

    private val _blockingUi = MutableStateFlow(BlockingUiStats())
    val blockingUi: StateFlow<BlockingUiStats> = _blockingUi.asStateFlow()

    /** Requests blocked by extensions (e.g. bundled uBlock Origin), this session. */
    internal val extensionBlockedCount = AtomicLong(0)

    // Lifetime blocking totals = persisted base + (session counters - last flushed snapshot).
    // Guarded by statsLock: refreshes arrive from WebView binder threads.
    private val statsLock = Any()

    /**
     * Per-site permission choices. Kept in memory: no prompt writes to it yet,
     * so every request is denied (see docs/REQUIREMENTS.md, REQ-PERM-01).
     */
    private val sitePermissions = SitePermissionStore()
    private var lifetimeBase = BlockingTotals.ZERO
    private var lastFlushed = BlockingTotals.ZERO
    @Volatile private var lastFlushAtMs = 0L

    val engineAvailable: Boolean get() = deps.filterEngine.isAvailable

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _filterLists = MutableStateFlow<List<StoredFilterList>>(emptyList())
    val filterLists: StateFlow<List<StoredFilterList>> = _filterLists.asStateFlow()

    private val _bookmarks = MutableStateFlow<List<Bookmark>>(emptyList())
    val bookmarks: StateFlow<List<Bookmark>> = _bookmarks.asStateFlow()

    private val _historyEntries = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val historyEntries: StateFlow<List<HistoryEntry>> = _historyEntries.asStateFlow()

    private val _downloads = MutableStateFlow<List<DownloadRecord>>(emptyList())
    val downloads: StateFlow<List<DownloadRecord>> = _downloads.asStateFlow()

    private val _extensions = MutableStateFlow<List<InstalledExtension>>(emptyList())
    val extensions: StateFlow<List<InstalledExtension>> = _extensions.asStateFlow()

    private val _isCurrentBookmarked = MutableStateFlow(false)
    val isCurrentBookmarked: StateFlow<Boolean> = _isCurrentBookmarked.asStateFlow()

    private val _pendingDownload = MutableStateFlow<PendingDownload?>(null)
    val pendingDownload: StateFlow<PendingDownload?> = _pendingDownload.asStateFlow()

    private val _fullscreen = MutableStateFlow<FullscreenState?>(null)
    val fullscreen: StateFlow<FullscreenState?> = _fullscreen.asStateFlow()

    /**
     * Last captured preview per tab id, for the tab switcher. Held in memory
     * only: never written to disk, and dropped when the tab closes.
     */
    private val _thumbnails = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    val thumbnails: StateFlow<Map<String, Bitmap>> = _thumbnails.asStateFlow()

    private val downloadHandler = DownloadHandler(deps.appContext, deps.downloadRepository)
    private val pendingNavigations = mutableMapOf<String, String>()
    private val defaultUserAgents = mutableMapOf<String, String?>()

    val activeTab: TabState? get() = tabManager.activeTab

    fun privacyConfig(): PrivacyConfig {
        val s = settings.value
        return PrivacyConfig(
            blockingEnabled = s.blockingEnabled,
            safeBrowsingEnabled = s.safeBrowsingEnabled,
            fingerprintProtectionEnabled = s.fingerprintProtectionEnabled,
            thirdPartyCookiesBlocked = s.thirdPartyCookiesBlocked,
            javaScriptEnabled = s.javaScriptEnabled,
        )
    }

    init {
        viewModelScope.launch {
            // Restore non-private tabs from the previous session, if enabled.
            // A storage failure here must not crash startup or abort the
            // fallback below: surface it and continue with a fresh tab.
            try {
                val restoreEnabled = deps.settingsRepository.settings.first().restoreTabsOnStartup
                if (restoreEnabled) {
                    deps.settingsRepository.tabRestoreUrls.first().forEach { url ->
                        if (url.isNotBlank()) {
                            val tab = tabManager.restoreTab(url)
                            // Queue the load: without this the restored tab's
                            // WebView is created blank and never navigates.
                            pendingNavigations[tab.id] = url
                        }
                    }
                }
            } catch (e: Exception) {
                showMessage("Couldn't restore your previous tabs")
            }
            if (tabManager.tabs.value.isEmpty()) {
                tabManager.createTab(isPrivate = false)
            }
            // Persist restorable URLs whenever the tab set changes.
            launch {
                tabManager.tabs
                    .map { tabs -> tabs.filter { !it.isPrivate && it.url.isNotBlank() }.map { it.url } }
                    .distinctUntilChanged()
                    .collect { urls ->
                        if (settings.value.restoreTabsOnStartup) {
                            runCatching { deps.settingsRepository.setTabRestoreUrls(urls) }
                        }
                    }
            }
            // Keep the bookmark star in sync with the active tab.
            launch {
                tabManager.activeTabId.collect { syncBookmarkState() }
            }
            // Mirror tab state into the bundled-extension runtime (uBO sees
            // created/updated/removed/activated events from flow diffs).
            launch {
                tabManager.tabs.collect { list ->
                    deps.extensionRuntime.syncTabs(
                        list.map { ExtensionRuntime.TabSnap(it.id, it.url, it.title, it.loading) },
                    )
                }
            }
            launch {
                tabManager.activeTabId.collect { deps.extensionRuntime.syncActiveTab(it) }
            }
            poolReconfigureOnSettingsChange()
        }
        wireExtensionRuntime()

        viewModelScope.launch {
            runCatching {
                val persisted = deps.settingsRepository.blockingTotals.first()
                synchronized(statsLock) { lifetimeBase = persisted }
            }
            refreshFilterLists()
            reloadEnabledFilterListsIntoEngine()
            refreshEngineStats()
            refreshBookmarks()
            refreshHistory()
            refreshDownloads()
            refreshExtensions()
        }
    }

    private fun poolReconfigureOnSettingsChange() {
        viewModelScope.launch {
            settings.collect { pool.reconfigureAll() }
        }
    }

    // -- WebView wiring -------------------------------------------------------

    fun webViewFor(tabId: String): WebView {
        val newlyCreated = pool.peek(tabId) == null
        val isPrivate = tabs.value.firstOrNull { it.id == tabId }?.isPrivate == true
        val webView = pool.getOrCreate(tabId, isPrivate) { clientsFor(tabId) }
        if (newlyCreated && isPrivate && !pool.isIsolated(tabId)) {
            showMessage("Private tabs share cookies and storage with normal tabs on this WebView version")
        }
        if (newlyCreated) {
            deps.extensionRuntime.prepareTabWebView(tabId, webView)
            attachRendererWatchdog(tabId, webView)
        }
        if (tabId !in defaultUserAgents) {
            defaultUserAgents[tabId] = webView.settings.userAgentString
        }
        if (newlyCreated) {
            val tab = tabs.value.firstOrNull { it.id == tabId }
            if (tab?.desktopMode == true) {
                WebViewConfigurator.applyDesktopMode(webView, true, defaultUserAgents[tabId])
            }
        }
        return webView
    }

    fun consumePendingNavigation(tabId: String): String? = pendingNavigations.remove(tabId)

    /**
     * Terminates a tab's renderer when the page stays unresponsive for
     * [RendererWatchdog.DEFAULT_TERMINATE_AFTER_MS]. The renderer-gone path then
     * reloads the tab. API 29+ only (WebViewRenderProcess.terminate); on older
     * releases unresponsive pages are left to the user, as before.
     */
    @android.annotation.TargetApi(android.os.Build.VERSION_CODES.Q)
    private fun attachRendererWatchdog(tabId: String, webView: WebView) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return
        val watchdog = RendererWatchdog()
        webView.setWebViewRenderProcessClient(object : android.webkit.WebViewRenderProcessClient() {
            override fun onRenderProcessUnresponsive(
                view: WebView,
                renderer: android.webkit.WebViewRenderProcess?,
            ) {
                if (watchdog.onUnresponsive() && renderer != null) {
                    if (tabId == activeTabId.value) {
                        showMessage("This page stopped responding and was reloaded")
                    }
                    renderer.terminate()
                }
            }

            override fun onRenderProcessResponsive(
                view: WebView,
                renderer: android.webkit.WebViewRenderProcess?,
            ) {
                watchdog.onResponsive()
            }
        })
    }

    private fun clientsFor(tabId: String): Pair<LwmadeWebViewClient, LwmadeWebChromeClient> {
        val viewCallbacks = object : WebViewClientCallbacks {
            override fun onPageStarted(url: String) {
                deps.extensionRuntime.onTabPageStarted(tabId, url)
                tabManager.updateTab(tabId) { it.copy(url = url, loading = true, progress = 0, loadError = null) }
                pool.peek(tabId)?.let { webView ->
                    runCatching {
                        deps.contentScriptInjector.injectMatching(webView, url, com.lwmade.browser.extensions.ContentScriptInjector.Phase.START)
                    }
                }
            }

            override fun onPageFinished(url: String, title: String) {
                deps.extensionRuntime.onTabPageFinished(tabId, url)
                val webView = pool.peek(tabId)
                captureThumbnail(tabId)
                tabManager.updateTab(tabId) {
                    it.copy(
                        url = url,
                        title = title,
                        loading = false,
                        progress = 100,
                        canGoBack = webView?.canGoBack() ?: false,
                        canGoForward = webView?.canGoForward() ?: false,
                    )
                }
                val tab = tabs.value.firstOrNull { it.id == tabId }
                if (tab != null && !tab.isPrivate) {
                    viewModelScope.launch {
                        deps.historyRepository.add(
                            HistoryEntry(url = url, title = title.ifBlank { url }, visitedAtEpochMs = System.currentTimeMillis()),
                        )
                    }
                }
                webView?.let { wv ->
                    runCatching {
                        deps.contentScriptInjector.injectMatching(wv, url, com.lwmade.browser.extensions.ContentScriptInjector.Phase.END)
                    }
                }
                // Checked counts also move on allowed requests; refresh here
                // so the dashboard totals track the session without polling.
                refreshEngineStats()
            }

            override fun onVisitedHistory(url: String, isReload: Boolean) {
                if (!isReload) tabManager.updateTab(tabId) { it.copy(url = url) }
            }

            override fun onBlockedRequest(url: String) {
                tabManager.recordBlocked(tabId)
                refreshEngineStats()
            }

            override fun onExtensionBlockedRequest(url: String) {
                tabManager.recordBlocked(tabId)
                recordExtensionBlock()
            }

            override fun onExceptionRequest(url: String) {
                refreshEngineStats()
            }

            override fun onReceivedError(url: String, description: String, isMainFrame: Boolean) {
                if (isMainFrame) {
                    val message = description.ifBlank { "Failed to load page" }
                    // Shown as an in-page error surface for the active tab (see
                    // BrowserScreen). onPageFinished deliberately does not clear
                    // this: WebView reports the error first, then finishes with
                    // its own blank error page. onPageStarted clears it on retry.
                    tabManager.updateTab(tabId) { it.copy(loading = false, loadError = message) }
                    if (tabId != activeTabId.value) {
                        showMessage("A background tab failed to load")
                    }
                }
            }

            override fun onRenderProcessGone() {
                handleRenderProcessGone(tabId)
            }

            override fun onExternalScheme(uri: Uri): Boolean {
                return try {
                    val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    deps.appContext.startActivity(intent)
                    true
                } catch (e: Exception) {
                    showMessage("No app can open this link")
                    true
                }
            }
        }

        val chromeCallbacks = object : WebChromeClientCallbacks {
            override fun onProgressChanged(progress: Int) {
                tabManager.updateTab(tabId) { it.copy(progress = progress, loading = progress in 1..99) }
            }

            override fun onReceivedTitle(title: String) {
                tabManager.updateTab(tabId) { it.copy(title = title) }
            }

            override fun onReceivedFavicon(icon: Bitmap?) {
                // Favicons are not persisted in milestone 1 (no bitmap storage);
                // the tab switcher falls back to title/initials. Documented in docs/PRIVACY.md.
            }

            override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
                // Never orphan a previous custom view's callback.
                if (_fullscreen.value?.view !== view) hideFullscreen()
                _fullscreen.value = FullscreenState(view, callback)
            }

            override fun onHideCustomView() {
                hideFullscreen()
            }

            override fun onFileChooserRequested(request: FileChooserRequest) {
                // Only one picker at a time: resolve any earlier request as cancelled.
                _fileChooser.value?.callback?.onReceiveValue(null)
                uploadStager.clearStaged()
                _fileChooser.value = request
            }

            override fun onUploadRefused(message: String) {
                showMessage(message)
            }
        }

        return LwmadeWebViewClient(
            deps.filterEngine,
            { privacyConfig() },
            viewCallbacks,
            extensionBlocker = { url, initiatorUrl, type, isMainFrame, method ->
                deps.extensionRuntime.shouldBlock(url, initiatorUrl, type, isMainFrame, method, tabId)
            },
            isPrivateTab = tabs.value.firstOrNull { it.id == tabId }?.isPrivate == true,
        ) to
            LwmadeWebChromeClient(chromeCallbacks) { permission, origin ->
                PermissionPolicy.decide(
                    permission,
                    origin,
                    stored = sitePermissions.choiceFor(permission, origin),
                    runtimeGranted = WebPermissions.isRuntimeGranted(deps.appContext, permission),
                )
            }
    }

    /**
     * The tab's renderer process died (OOM/crash on a heavy page). Destroy
     * the dead WebView and bump the web-view generation so the host creates
     * a fresh one and reloads the current URL, instead of the process
     * being killed with the renderer.
     */
    private fun handleRenderProcessGone(tabId: String) {
        val url = tabs.value.firstOrNull { it.id == tabId }?.url.orEmpty()
        pool.peek(tabId)?.let { deps.extensionRuntime.retireWebView(it) }
        pool.destroy(tabId)
        defaultUserAgents.remove(tabId)
        if (url.isNotBlank()) pendingNavigations[tabId] = url
        tabManager.updateTab(tabId) {
            it.copy(webViewGeneration = it.webViewGeneration + 1, loading = false)
        }
    }

    fun hideFullscreen() {
        val state = _fullscreen.value ?: return
        // Clear state before invoking the callback: onCustomViewHidden()
        // re-enters via WebChromeClient.onHideCustomView, and clearing first
        // makes that re-entry a no-op instead of a second callback invocation.
        _fullscreen.value = null
        state.callback.onCustomViewHidden()
    }

    // -- Navigation -----------------------------------------------------------

    fun navigateTo(input: String) {
        val tab = activeTab ?: tabManager.createTab()
        val resolved = UrlResolver.resolve(input, settings.value.searchEngine)
        if (resolved == null) {
            showMessage("That address can't be opened")
            return
        }
        tabManager.updateTab(tab.id) { it.copy(url = resolved, title = "", loadError = null) }
        val webView = pool.peek(tab.id)
        if (webView != null) webView.loadUrl(resolved) else pendingNavigations[tab.id] = resolved
    }

    fun loadUrlInTab(tabId: String, url: String) {
        tabManager.updateTab(tabId) { it.copy(url = url, title = "", loadError = null) }
        val webView = pool.peek(tabId)
        if (webView != null) webView.loadUrl(url) else pendingNavigations[tabId] = url
    }

    fun goBack() {
        pool.peek(activeTabId.value ?: return)?.let { if (it.canGoBack()) it.goBack() }
    }

    fun goForward() {
        pool.peek(activeTabId.value ?: return)?.let { if (it.canGoForward()) it.goForward() }
    }

    fun reloadOrStop() {
        val webView = pool.peek(activeTabId.value ?: return) ?: return
        if (webView.progress in 1..99) webView.stopLoading() else webView.reload()
    }

    /**
     * Snapshots a tab's WebView at quarter scale for the tab switcher. Must run
     * on the main thread. Does nothing if the WebView has no size yet (for
     * example, it has never been shown).
     */
    /** Refreshes previews for every tab whose WebView is live and laid out. */
    fun captureAllThumbnails() {
        tabs.value.forEach { captureThumbnail(it.id) }
    }

    fun captureThumbnail(tabId: String) {
        val webView = pool.peek(tabId) ?: return
        val width = webView.width
        val height = webView.height
        if (width <= 0 || height <= 0) return
        val scale = 0.25f
        val bitmap = Bitmap.createBitmap(
            (width * scale).toInt().coerceAtLeast(1),
            (height * scale).toInt().coerceAtLeast(1),
            Bitmap.Config.RGB_565,
        )
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        webView.draw(canvas)
        _thumbnails.update { it + (tabId to bitmap) }
    }

    fun newTab(isPrivate: Boolean = false, url: String = ""): TabState {
        val tab = tabManager.createTab(isPrivate = isPrivate, url = url)
        if (url.isNotBlank()) pendingNavigations[tab.id] = url
        return tab
    }

    fun selectTab(id: String) {
        // Keep a fresh preview of the tab being left, so the switcher shows what the user last saw.
        activeTabId.value?.takeIf { it != id }?.let { captureThumbnail(it) }
        tabManager.selectTab(id)
        syncBookmarkState()
    }

    fun closeTab(id: String) {
        val wasPrivate = tabs.value.firstOrNull { it.id == id }?.isPrivate == true
        pool.peek(id)?.let { deps.extensionRuntime.retireWebView(it) }
        pool.destroy(id)
        defaultUserAgents.remove(id)
        _thumbnails.update { it - id }
        pendingNavigations.remove(id)
        tabManager.closeTab(id)
        // Last private tab gone: the next private tab starts a fresh profile.
        if (wasPrivate && tabs.value.none { it.isPrivate }) PrivateProfiles.endSession()
        syncBookmarkState()
    }

    fun toggleDesktopMode(tabId: String) {
        val tab = tabs.value.firstOrNull { it.id == tabId } ?: return
        val nowDesktop = !tab.desktopMode
        tabManager.updateTab(tabId) { it.copy(desktopMode = nowDesktop) }
        pool.peek(tabId)?.let { webView ->
            WebViewConfigurator.applyDesktopMode(webView, nowDesktop, defaultUserAgents[tabId])
            webView.reload()
        }
    }

    // -- Bookmarks ------------------------------------------------------------

    private fun syncBookmarkState() {
        val url = activeTab?.url.orEmpty()
        if (url.isBlank()) {
            _isCurrentBookmarked.value = false
            return
        }
        viewModelScope.launch {
            _isCurrentBookmarked.value = deps.bookmarkRepository.isBookmarked(url)
        }
    }

    fun toggleBookmark() {
        val tab = activeTab ?: return
        if (tab.url.isBlank()) return
        viewModelScope.launch {
            if (deps.bookmarkRepository.isBookmarked(tab.url)) {
                deps.bookmarkRepository.deleteByUrl(tab.url)
                showMessage("Bookmark removed")
            } else {
                deps.bookmarkRepository.upsert(
                    Bookmark(
                        url = tab.url,
                        title = tab.title.ifBlank { tab.url },
                        createdAtEpochMs = System.currentTimeMillis(),
                        lastVisitedAtEpochMs = System.currentTimeMillis(),
                    ),
                )
                showMessage("Bookmarked")
            }
            refreshBookmarks()
            syncBookmarkState()
        }
    }

    fun refreshBookmarks() {
        viewModelScope.launch { _bookmarks.value = deps.bookmarkRepository.all() }
    }

    fun openBookmark(bookmark: Bookmark) {
        loadUrlInTab(activeTab?.id ?: newTab().id, bookmark.url)
    }

    /** Saves a renamed bookmark. Only web addresses are accepted. */
    fun updateBookmark(bookmark: Bookmark, title: String, url: String) {
        val trimmedUrl = url.trim()
        if (!com.lwmade.browser.privacy.UrlUtils.isHttpOrHttps(trimmedUrl)) {
            showMessage("Enter a web address that starts with https://")
            return
        }
        viewModelScope.launch {
            val saved = try {
                deps.bookmarkRepository.update(bookmark.copy(title = title.trim(), url = trimmedUrl))
            } catch (e: android.database.sqlite.SQLiteConstraintException) {
                showMessage("That address is already bookmarked")
                return@launch
            }
            showMessage(if (saved) "Bookmark saved" else "That bookmark no longer exists")
            refreshBookmarks()
            syncBookmarkState()
        }
    }

    fun deleteBookmark(bookmark: Bookmark) {
        viewModelScope.launch {
            deps.bookmarkRepository.delete(bookmark.id)
            refreshBookmarks()
            syncBookmarkState()
        }
    }

    // -- History ---------------------------------------------------------------

    fun refreshHistory(query: String = "") {
        viewModelScope.launch {
            _historyEntries.value = if (query.isBlank()) {
                deps.historyRepository.recent(limit = 200)
            } else {
                deps.historyRepository.search(query)
            }
        }
    }

    fun deleteHistoryEntry(entry: HistoryEntry) {
        viewModelScope.launch {
            deps.historyRepository.delete(entry.id)
            refreshHistory()
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            deps.historyRepository.clearAll()
            refreshHistory()
            showMessage("History cleared")
        }
    }

    // -- Downloads --------------------------------------------------------------

    fun onDownloadRequested(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        contentLength: Long,
    ) {
        val pending = PendingDownload(url, userAgent, contentDisposition, mimeType, contentLength)
        val risky = DownloadRisk.classify(
            DownloadHandler.sanitizeFileName(
                android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType),
            ),
        ) == DownloadRisk.Level.CONFIRM
        // Risky file types always ask first, even when "ask before downloading" is off.
        if (settings.value.confirmDownloads || risky) {
            _pendingDownload.value = pending
        } else {
            startDownload(pending)
        }
    }

    fun confirmPendingDownload() {
        val pending = _pendingDownload.value ?: return
        _pendingDownload.value = null
        startDownload(pending)
    }

    fun cancelPendingDownload() {
        _pendingDownload.value = null
    }

    private fun startDownload(pending: PendingDownload) {
        viewModelScope.launch {
            when (val result = downloadHandler.handleDownload(
                pending.url, pending.userAgent, pending.contentDisposition, pending.mimeType, pending.contentLength,
            )) {
                is DownloadHandler.Result.Started -> {
                    showMessage("Download started")
                    refreshDownloads()
                }
                is DownloadHandler.Result.Rejected -> showMessage(
                    if (result.error == DownloadHandler.DownloadError.INVALID_URL) {
                        "This download link can't be opened"
                    } else {
                        "Download couldn't start"
                    },
                )
            }
        }
    }

    fun refreshDownloads() {
        viewModelScope.launch {
            val updated = downloadHandler.refreshStatuses(deps.downloadRepository.all())
            _downloads.value = updated
        }
    }

    fun openDownload(record: DownloadRecord) {
        val uri = record.localUri?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: run {
            showMessage("File location unavailable")
            return
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, record.mimeType ?: "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            deps.appContext.startActivity(intent)
        } catch (e: Exception) {
            showMessage("No app can open this file")
        }
    }

    fun deleteDownload(record: DownloadRecord) {
        viewModelScope.launch {
            runCatching {
                val manager = deps.appContext.getSystemService(DownloadManager::class.java)
                if (record.managerId >= 0) manager?.remove(record.managerId)
            }
            deps.downloadRepository.delete(record.id)
            refreshDownloads()
        }
    }

    // -- Privacy data ------------------------------------------------------------

    fun clearBrowsingData(history: Boolean, cookiesAndCache: Boolean, downloads: Boolean) {
        viewModelScope.launch {
            if (history) {
                deps.historyRepository.clearAll()
                pool.peek(activeTabId.value ?: "")?.clearHistory()
            }
            if (cookiesAndCache) {
                // Cookies are process-wide in WebView; flush so the removal is persisted.
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                // localStorage, WebSQL, IndexedDB and service workers are process-wide too.
                WebStorageCleaner.deleteAll { }
                // The HTTP cache is shared, but clearCache is an instance call. Use a live
                // WebView when one exists, otherwise a short-lived one, so the cache is
                // cleared even when no tab is open.
                val live = tabs.value.firstNotNullOfOrNull { tab -> pool.peek(tab.id) }
                if (live != null) {
                    live.clearCache(true)
                } else {
                    WebView(deps.appContext).apply {
                        clearCache(true)
                        destroy()
                    }
                }
            }
            if (downloads) {
                val manager = deps.appContext.getSystemService(DownloadManager::class.java)
                deps.downloadRepository.all().forEach { record ->
                    if (record.managerId >= 0) runCatching { manager?.remove(record.managerId) }
                }
                deps.downloadRepository.clearAll()
            }
            refreshHistory()
            refreshDownloads()
            showMessage("Selected data cleared")
        }
    }

    // -- Filter lists --------------------------------------------------------------

    /**
     * Called once per blocked request. Reads the engine stats exactly once and
     * derives the blocking snapshot from that read, so a block does not cost a
     * second native stats call.
     */
    private fun refreshEngineStats() {
        val stats = deps.filterEngine.stats()
        _engineStats.value = stats
        _ruleCount.value = deps.filterEngine.ruleCount()
        publishBlockingUi(snapshotOf(stats))
    }

    /** Point-in-time counters: Rust engine totals plus extension blocks. */
    private fun counterSnapshot(): BlockingTotals = snapshotOf(deps.filterEngine.stats())

    private fun snapshotOf(s: EngineStats): BlockingTotals =
        BlockingTotals(
            checked = s.checked,
            ads = s.blockedAds,
            trackers = s.blockedTrackers,
            other = s.blockedOther,
            exceptions = s.exceptions,
            extensionBlocked = extensionBlockedCount.get(),
        )

    /** Called by the extension runtime when an extension blocks a request. */
    fun recordExtensionBlock() {
        extensionBlockedCount.incrementAndGet()
        refreshEngineStats()
    }

    private fun publishBlockingUi(snapshot: BlockingTotals) {
        val ui: BlockingUiStats
        var toPersist: BlockingTotals? = null
        synchronized(statsLock) {
            val delta = snapshot.deltaSince(lastFlushed)
            ui = BlockingUiStats(
                sessionChecked = snapshot.checked,
                sessionAds = snapshot.ads,
                sessionTrackers = snapshot.trackers,
                sessionOther = snapshot.other,
                sessionExceptions = snapshot.exceptions,
                sessionExtensionBlocked = snapshot.extensionBlocked,
                lifetimeChecked = lifetimeBase.checked + delta.checked,
                lifetimeAds = lifetimeBase.ads + delta.ads,
                lifetimeTrackers = lifetimeBase.trackers + delta.trackers,
            )
            val now = System.currentTimeMillis()
            if (delta != BlockingTotals.ZERO && now - lastFlushAtMs >= FLUSH_INTERVAL_MS) {
                lastFlushed = snapshot
                lifetimeBase += delta
                lastFlushAtMs = now
                toPersist = lifetimeBase
            }
        }
        _blockingUi.value = ui
        toPersist?.let { totals -> persistBlockingTotals(totals) }
    }

    /** Persists session blocking deltas into the lifetime totals. Safe to call often. */
    fun flushBlockingStats() {
        var toPersist: BlockingTotals? = null
        synchronized(statsLock) {
            val snapshot = counterSnapshot()
            val delta = snapshot.deltaSince(lastFlushed)
            if (delta != BlockingTotals.ZERO) {
                lastFlushed = snapshot
                lifetimeBase += delta
                lastFlushAtMs = System.currentTimeMillis()
                toPersist = lifetimeBase
            }
        }
        toPersist?.let { totals -> persistBlockingTotals(totals) }
        publishBlockingUi(counterSnapshot())
    }

    private fun persistBlockingTotals(totals: BlockingTotals) {
        // NonCancellable: flushes triggered from onCleared must still land.
        viewModelScope.launch(NonCancellable) {
            runCatching { deps.settingsRepository.saveBlockingTotals(totals) }
        }
    }

    fun refreshFilterLists() {
        viewModelScope.launch { _filterLists.value = deps.filterListStore.lists() }
    }

    /** (Re)loads every enabled stored list into the engine. Called on start and after edits. */
    fun reloadEnabledFilterListsIntoEngine() {
        viewModelScope.launch {
            if (!deps.filterEngine.isAvailable) {
                _engineStats.value = EngineStats(0, 0, 0)
                return@launch
            }
            withContext(Dispatchers.Default) {
                deps.filterEngine.clear()
                for (enabled in deps.filterListStore.enabledListsWithText()) {
                    val category = ListClassifier.categorize(enabled.title, enabled.sourceUrl)
                    deps.filterEngine.loadRules(enabled.text, category)
                }
            }
            refreshEngineStats()
        }
    }

    /** Fetches [url] (user-confirmed in UI), stores it, and reloads the engine. */
    fun addFilterListFromUrl(title: String, url: String) {
        viewModelScope.launch {
            runCatching {
                val text = withContext(Dispatchers.IO) { fetchText(url) }
                val resolvedTitle = title.ifBlank { parseListTitle(text) ?: url }
                val summary = summarize(text)
                deps.filterListStore.saveList(resolvedTitle, url, text, parseSummary = summary)
            }.onSuccess {
                refreshFilterLists()
                reloadEnabledFilterListsIntoEngine()
                showMessage("Filter list added")
            }.onFailure {
                showMessage("Couldn't fetch that list: ${it.message?.take(120) ?: "network error"}")
            }
        }
    }

    fun updateFilterList(list: StoredFilterList) {
        if (list.sourceUrl.isBlank()) {
            showMessage("This list was imported from a file and has no update URL")
            return
        }
        viewModelScope.launch {
            runCatching {
                val text = withContext(Dispatchers.IO) { fetchText(list.sourceUrl) }
                deps.filterListStore.saveList(
                    title = list.title,
                    sourceUrl = list.sourceUrl,
                    text = text,
                    existingId = list.id,
                    parseSummary = summarize(text),
                )
            }.onSuccess {
                refreshFilterLists()
                reloadEnabledFilterListsIntoEngine()
                showMessage("Filter list updated")
            }.onFailure {
                showMessage("Update failed: ${it.message?.take(120) ?: "network error"}")
            }
        }
    }

    fun importFilterListText(title: String, text: String) {
        viewModelScope.launch {
            runCatching {
                deps.filterListStore.saveList(
                    title = title.ifBlank { parseListTitle(text) ?: "Imported list" },
                    sourceUrl = "",
                    text = text,
                    parseSummary = summarize(text),
                )
            }.onSuccess {
                refreshFilterLists()
                reloadEnabledFilterListsIntoEngine()
                showMessage("Filter list imported")
            }.onFailure { showMessage("Import failed") }
        }
    }

    fun setFilterListEnabled(list: StoredFilterList, enabled: Boolean) {
        viewModelScope.launch {
            deps.filterListStore.setEnabled(list.id, enabled)
            refreshFilterLists()
            reloadEnabledFilterListsIntoEngine()
        }
    }

    fun removeFilterList(list: StoredFilterList) {
        viewModelScope.launch {
            deps.filterListStore.remove(list.id)
            refreshFilterLists()
            reloadEnabledFilterListsIntoEngine()
            showMessage("Filter list removed")
        }
    }

    private fun summarize(text: String): String {
        if (!deps.filterEngine.isAvailable) return "engine unavailable"
        // Parse into a throwaway count by loading is destructive; count lines
        // cheaply instead and let the dashboard show engine totals separately.
        val lines = text.lineSequence().count { it.isNotBlank() }
        return "$lines lines"
    }

    // -- Extensions ---------------------------------------------------------------

    fun refreshExtensions() {
        viewModelScope.launch { _extensions.value = deps.extensionManager.list() }
    }

    fun installExtensionFromDirectory(sourceDir: File) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { deps.extensionManager.install(sourceDir) }
            when (result) {
                is InstallResult.Success -> showMessage("Installed ${result.extension.manifest.name}")
                is InstallResult.Failure -> showMessage("Install failed: ${describeInstallError(result.error)}")
            }
            refreshExtensions()
        }
    }

    fun setExtensionEnabled(extension: InstalledExtension, enabled: Boolean) {
        viewModelScope.launch {
            deps.extensionManager.setEnabled(extension.id, enabled)
            if (extension.id == BundledExtension.ID) {
                deps.extensionRuntime.setEnabled(enabled)
            }
            refreshExtensions()
        }
    }

    fun removeExtension(extension: InstalledExtension) {
        viewModelScope.launch {
            if (extension.id == BundledExtension.ID) deps.extensionRuntime.setEnabled(false)
            deps.extensionManager.remove(extension.id)
            refreshExtensions()
            showMessage("Extension removed")
        }
    }

    private fun describeInstallError(error: InstallError): String = when (error) {
        InstallError.SourceMissing -> "selected folder not found"
        InstallError.ManifestMissing -> "no manifest.json in folder"
        is InstallError.BadManifest -> "invalid manifest (${error.error})"
        InstallError.PackageTooLarge -> "package exceeds 25 MB limit"
        is InstallError.UnsafePath -> "unsafe file path in package"
        InstallError.BackgroundUnsupported -> "background scripts are not supported (see Extensions docs)"
    }

    // -- Settings -------------------------------------------------------------------

    fun setThemeMode(mode: com.lwmade.browser.storage.ThemeMode) =
        viewModelScope.launch { deps.settingsRepository.setThemeMode(mode) }

    fun setSearchEngine(engine: com.lwmade.browser.storage.SearchEngine) =
        viewModelScope.launch { deps.settingsRepository.setSearchEngine(engine) }

    fun setBlockingEnabled(enabled: Boolean) =
        viewModelScope.launch { deps.settingsRepository.setBlockingEnabled(enabled) }

    fun setSafeBrowsingEnabled(enabled: Boolean) =
        viewModelScope.launch { deps.settingsRepository.setSafeBrowsingEnabled(enabled) }

    fun setFingerprintEnabled(enabled: Boolean) =
        viewModelScope.launch { deps.settingsRepository.setFingerprintProtectionEnabled(enabled) }

    fun setThirdPartyCookiesBlocked(blocked: Boolean) =
        viewModelScope.launch { deps.settingsRepository.setThirdPartyCookiesBlocked(blocked) }

    fun setJavaScriptEnabled(enabled: Boolean) =
        viewModelScope.launch { deps.settingsRepository.setJavaScriptEnabled(enabled) }

    fun setDesktopModeByDefault(enabled: Boolean) =
        viewModelScope.launch { deps.settingsRepository.setDesktopModeByDefault(enabled) }

    fun setRestoreTabsOnStartup(enabled: Boolean) =
        viewModelScope.launch { deps.settingsRepository.setRestoreTabsOnStartup(enabled) }

    fun setConfirmDownloads(confirm: Boolean) =
        viewModelScope.launch { deps.settingsRepository.setConfirmDownloads(confirm) }

    // -- Misc -------------------------------------------------------------------------

    // -- Uploads -------------------------------------------------------------------

    private val uploadStager = UploadStager(deps.appContext)
    private val _fileChooser = MutableStateFlow<FileChooserRequest?>(null)

    /** Set while a page waits for a file. The UI opens the picker and calls [onUploadPicked]. */
    val fileChooser: StateFlow<FileChooserRequest?> = _fileChooser.asStateFlow()

    /**
     * The user picked files (or cancelled with an empty list). Each file is checked and
     * stripped of metadata on a background thread. Originals are never modified. Refused
     * files are reported and not uploaded.
     */
    fun onUploadPicked(uris: List<Uri>) {
        val request = _fileChooser.value ?: return
        _fileChooser.value = null
        if (uris.isEmpty()) {
            request.callback.onReceiveValue(null)
            return
        }
        viewModelScope.launch {
            val outcomes = withContext(Dispatchers.IO) { uris.map { uploadStager.stage(it) } }
            val ok = outcomes.filterIsInstance<UploadStager.Outcome.Ok>()
            val refused = outcomes.filterIsInstance<UploadStager.Outcome.Refused>()
            val removed = ok.flatMap { it.removed }.distinct()
            when {
                refused.isNotEmpty() -> showMessage(refused.first().reason)
                removed.isNotEmpty() -> showMessage("Metadata removed from the upload: ${removed.joinToString(", ")}")
            }
            request.callback.onReceiveValue(
                if (ok.isEmpty()) null else ok.map { it.uri }.toTypedArray(),
            )
        }
    }

    /** Removes sanitized copies left by earlier sessions. Called once at startup. */
    fun clearStagedUploads() {
        viewModelScope.launch(Dispatchers.IO) { uploadStager.clearStaged() }
    }

    fun showMessage(text: String) {
        _message.update { text }
    }

    fun clearMessage() {
        _message.value = null
    }

    fun pauseWebViews() {
        pool.pauseAll()
    }

    fun resumeWebViews() {
        pool.resumeAll()
    }

    override fun onCleared() {
        deps.extensionRuntime.shutdown()
        flushBlockingStats()
        tabs.value.forEach { tab ->
            pool.peek(tab.id)?.let { deps.extensionRuntime.retireWebView(it) }
        }
        pool.destroyAll()
    }

    private fun wireExtensionRuntime() {
        val runtime = deps.extensionRuntime
        runtime.tabWebViewProvider = { pool.peek(it) }
        runtime.tabCreator = { url, active ->
            val tab = newTab(isPrivate = false, url = url)
            if (active) selectTab(tab.id)
        }
        runtime.tabUpdater = { tabKey, url, active ->
            if (url != null) loadUrlInTab(tabKey, url)
            if (active) selectTab(tabKey)
        }
        runtime.tabCloser = { closeTab(it) }
        runtime.tabReloader = { pool.peek(it)?.reload() }
        runtime.startAsync()
    }

    companion object {
        /** Downloads a filter list over HTTPS with a hard size cap. Runs on IO. */
        internal fun fetchText(url: String): String {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "text/plain")
                setRequestProperty("User-Agent", "LWMadeBrowser/0.1 (filter-list fetch)")
            }
            try {
                val code = connection.responseCode
                require(code in 200..299) { "HTTP $code" }
                val bytes = connection.inputStream.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    val out = java.io.ByteArrayOutputStream()
                    var total = 0
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        require(total <= MAX_LIST_BYTES) { "list exceeds 12 MB cap" }
                        out.write(buffer, 0, read)
                    }
                    out.toByteArray()
                }
                return bytes.toString(Charsets.UTF_8)
            } finally {
                connection.disconnect()
            }
        }

        internal fun parseListTitle(text: String): String? {
            for (line in text.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.startsWith("! Title:")) {
                    return trimmed.removePrefix("! Title:").trim().ifBlank { null }
                }
                if (trimmed.isNotEmpty() && !trimmed.startsWith('!') && !trimmed.startsWith('[')) break
            }
            return null
        }

        private const val MAX_LIST_BYTES = 12 * 1024 * 1024

        /** Minimum spacing between automatic lifetime-stats writes. */
        private const val FLUSH_INTERVAL_MS = 30_000L
    }
}
