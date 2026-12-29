package com.lwmade.browser.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * UI-facing state of one tab. The WebView itself is owned by [WebViewPool];
 * this is the serialisable, testable model. [blockedCount] counts requests
 * blocked in this tab during the current session.
 */
data class TabState(
    val id: String = UUID.randomUUID().toString(),
    val isPrivate: Boolean = false,
    val url: String = "",
    val title: String = "",
    val loading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val blockedCount: Int = 0,
    /** Main-frame load failure for this tab, or null when the last load succeeded. */
    val loadError: String? = null,
    /** Bumped when the tab's WebView must be recreated (renderer died). */
    val webViewGeneration: Int = 0,
    val desktopMode: Boolean = false,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
) {
    val displayTitle: String get() = title.ifBlank { url.ifBlank { "New Tab" } }
}

/**
 * In-memory tab list + active-tab selection. Pure Kotlin (no Android types)
 * so the lifecycle logic is JVM-unit-testable.
 *
 * Restoration: callers persist the URLs of non-private tabs and re-create
 * them with [restoreTab]; WebView back/forward stacks are not preserved
 * across process death (documented limitation).
 */
class TabManager {

    private val _tabs = MutableStateFlow<List<TabState>>(emptyList())
    val tabs: StateFlow<List<TabState>> = _tabs.asStateFlow()

    private val _activeTabId = MutableStateFlow<String?>(null)
    val activeTabId: StateFlow<String?> = _activeTabId.asStateFlow()

    val activeTab: TabState?
        get() = _tabs.value.firstOrNull { it.id == _activeTabId.value }

    fun createTab(isPrivate: Boolean = false, url: String = ""): TabState {
        val tab = TabState(isPrivate = isPrivate, url = url)
        _tabs.update { it + tab }
        _activeTabId.value = tab.id
        return tab
    }

    /** Re-creates a previously persisted non-private tab (URL only; no history stack). */
    fun restoreTab(url: String): TabState {
        require(url.isNotBlank()) { "restoreTab requires a URL" }
        return createTab(isPrivate = false, url = url)
    }

    fun selectTab(id: String) {
        if (_tabs.value.any { it.id == id }) _activeTabId.value = id
    }

    /**
     * Closes a tab. Returns the new active tab (right neighbour preferred,
     * then left), or null when no tabs remain.
     */
    fun closeTab(id: String): TabState? {
        val current = _tabs.value
        val index = current.indexOfFirst { it.id == id }
        if (index < 0) return activeTab
        val remaining = current.filterNot { it.id == id }
        _tabs.value = remaining
        if (_activeTabId.value == id) {
            val next = remaining.getOrNull(index) ?: remaining.lastOrNull()
            _activeTabId.value = next?.id
            return next
        }
        return activeTab
    }

    fun updateTab(id: String, transform: (TabState) -> TabState) {
        _tabs.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    fun recordBlocked(id: String) =
        updateTab(id) { it.copy(blockedCount = it.blockedCount + 1) }

    /** URLs worth persisting for restore on next launch (never private tabs). */
    fun restorableUrls(): List<String> =
        _tabs.value.filter { !it.isPrivate && it.url.isNotBlank() }.map { it.url }

    fun hasTab(id: String): Boolean = _tabs.value.any { it.id == id }
}
