package com.lwmade.browser.storage

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray

// A corrupted preferences file must never crash startup: fall back to the
// privacy-protective defaults instead of throwing CorruptionException into
// every collector of [SettingsRepository.settings].
private val Context.settingsDataStore by preferencesDataStore(
    name = "settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * Search engines offered in Settings. Templates contain `%s` for the query.
 * DuckDuckGo HTML is the default because it does not track queries.
 * Choosing another engine is an explicit user decision (see docs/PRIVACY.md).
 */
enum class SearchEngine(val displayName: String, val queryTemplate: String) {
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q=%s"),
    BING("Bing", "https://www.bing.com/search?q=%s"),
    GOOGLE("Google", "https://www.google.com/search?q=%s"),
    BRAVE("Brave Search", "https://search.brave.com/search?q=%s"),
    STARTPAGE("Startpage", "https://www.startpage.com/sp/search?query=%s"),
    MOJEEK("Mojeek", "https://www.mojeek.com/search?q=%s"),
}

/**
 * All user-facing preferences. Privacy-protective values are the defaults:
 * blocking on, Safe Browsing on, fingerprinting defenses on, third-party
 * cookies blocked, tabs restored (non-private only).
 */
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val searchEngine: SearchEngine = SearchEngine.DUCKDUCKGO,
    val blockingEnabled: Boolean = true,
    val safeBrowsingEnabled: Boolean = true,
    val fingerprintProtectionEnabled: Boolean = true,
    val thirdPartyCookiesBlocked: Boolean = true,
    val javaScriptEnabled: Boolean = true,
    val desktopModeByDefault: Boolean = false,
    val restoreTabsOnStartup: Boolean = true,
    /** When true, downloads ask for confirmation before starting. */
    val confirmDownloads: Boolean = false,
)

/**
 * Persistent lifetime blocking counters (all-time totals shown in the
 * privacy dashboard). [checked] counts requests the engine examined;
 * [ads]/[trackers]/[other] split blocked requests by list category;
 * [extensionBlocked] counts requests blocked by enabled extensions
 * (e.g. the bundled uBlock Origin) rather than by the built-in engine.
 *
 * Session data lives in the engine/ViewModel; this type is the persisted
 * base that session deltas are added to. See `deltaSince`.
 */
data class BlockingTotals(
    val checked: Long = 0,
    val ads: Long = 0,
    val trackers: Long = 0,
    val other: Long = 0,
    val exceptions: Long = 0,
    val extensionBlocked: Long = 0,
) {
    /** This snapshot minus [since], saturated at zero per counter. */
    fun deltaSince(since: BlockingTotals): BlockingTotals = BlockingTotals(
        checked = (checked - since.checked).coerceAtLeast(0),
        ads = (ads - since.ads).coerceAtLeast(0),
        trackers = (trackers - since.trackers).coerceAtLeast(0),
        other = (other - since.other).coerceAtLeast(0),
        exceptions = (exceptions - since.exceptions).coerceAtLeast(0),
        extensionBlocked = (extensionBlocked - since.extensionBlocked).coerceAtLeast(0),
    )

    operator fun plus(other: BlockingTotals): BlockingTotals = BlockingTotals(
        checked = checked + other.checked,
        ads = ads + other.ads,
        trackers = trackers + other.trackers,
        other = this.other + other.other,
        exceptions = exceptions + other.exceptions,
        extensionBlocked = extensionBlocked + other.extensionBlocked,
    )

    companion object {
        val ZERO = BlockingTotals()
    }
}

/** DataStore-backed [AppSettings] persistence (local file only, no sync). */
class SettingsRepository(context: Context) {
    private val dataStore = context.applicationContext.settingsDataStore

    val settings: Flow<AppSettings> = dataStore.data.map { prefs ->
        AppSettings(
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[THEME_MODE] ?: ThemeMode.SYSTEM.name)
            }.getOrDefault(ThemeMode.SYSTEM),
            searchEngine = runCatching {
                SearchEngine.valueOf(prefs[SEARCH_ENGINE] ?: SearchEngine.DUCKDUCKGO.name)
            }.getOrDefault(SearchEngine.DUCKDUCKGO),
            blockingEnabled = prefs[BLOCKING_ENABLED] ?: true,
            safeBrowsingEnabled = prefs[SAFE_BROWSING_ENABLED] ?: true,
            fingerprintProtectionEnabled = prefs[FINGERPRINT_ENABLED] ?: true,
            thirdPartyCookiesBlocked = prefs[THIRD_PARTY_COOKIES_BLOCKED] ?: true,
            javaScriptEnabled = prefs[JAVASCRIPT_ENABLED] ?: true,
            desktopModeByDefault = prefs[DESKTOP_MODE] ?: false,
            restoreTabsOnStartup = prefs[RESTORE_TABS] ?: true,
            confirmDownloads = prefs[CONFIRM_DOWNLOADS] ?: false,
        )
    }

    /** Lifetime blocking totals (all-time dashboard counters). */
    val blockingTotals: Flow<BlockingTotals> = dataStore.data.map { prefs ->
        BlockingTotals(
            checked = prefs[STATS_CHECKED] ?: 0,
            ads = prefs[STATS_ADS] ?: 0,
            trackers = prefs[STATS_TRACKERS] ?: 0,
            other = prefs[STATS_OTHER] ?: 0,
            exceptions = prefs[STATS_EXCEPTIONS] ?: 0,
            extensionBlocked = prefs[STATS_EXTENSION] ?: 0,
        )
    }

    suspend fun saveBlockingTotals(totals: BlockingTotals) = edit {
        this[STATS_CHECKED] = totals.checked
        this[STATS_ADS] = totals.ads
        this[STATS_TRACKERS] = totals.trackers
        this[STATS_OTHER] = totals.other
        this[STATS_EXCEPTIONS] = totals.exceptions
        this[STATS_EXTENSION] = totals.extensionBlocked
    }

    /** URLs of non-private tabs, persisted for restore on next launch. */
    val tabRestoreUrls: Flow<List<String>> = dataStore.data.map { prefs ->
        val raw = prefs[RESTORE_TAB_URLS] ?: return@map emptyList()
        runCatching {
            val array = JSONArray(raw)
            List(array.length()) { array.optString(it) }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    suspend fun setTabRestoreUrls(urls: List<String>) = edit {
        this[RESTORE_TAB_URLS] = JSONArray(urls).toString()
    }

    private suspend fun edit(block: androidx.datastore.preferences.core.MutablePreferences.() -> Unit) {
        dataStore.edit { it.block() }
    }

    suspend fun setThemeMode(mode: ThemeMode) = edit { this[THEME_MODE] = mode.name }
    suspend fun setSearchEngine(engine: SearchEngine) = edit { this[SEARCH_ENGINE] = engine.name }
    suspend fun setBlockingEnabled(enabled: Boolean) = edit { this[BLOCKING_ENABLED] = enabled }
    suspend fun setSafeBrowsingEnabled(enabled: Boolean) = edit { this[SAFE_BROWSING_ENABLED] = enabled }
    suspend fun setFingerprintProtectionEnabled(enabled: Boolean) = edit { this[FINGERPRINT_ENABLED] = enabled }
    suspend fun setThirdPartyCookiesBlocked(blocked: Boolean) = edit { this[THIRD_PARTY_COOKIES_BLOCKED] = blocked }
    suspend fun setJavaScriptEnabled(enabled: Boolean) = edit { this[JAVASCRIPT_ENABLED] = enabled }
    suspend fun setDesktopModeByDefault(enabled: Boolean) = edit { this[DESKTOP_MODE] = enabled }
    suspend fun setRestoreTabsOnStartup(enabled: Boolean) = edit { this[RESTORE_TABS] = enabled }
    suspend fun setConfirmDownloads(confirm: Boolean) = edit { this[CONFIRM_DOWNLOADS] = confirm }

    private companion object {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val SEARCH_ENGINE = stringPreferencesKey("search_engine")
        val BLOCKING_ENABLED = booleanPreferencesKey("blocking_enabled")
        val SAFE_BROWSING_ENABLED = booleanPreferencesKey("safe_browsing_enabled")
        val FINGERPRINT_ENABLED = booleanPreferencesKey("fingerprint_protection_enabled")
        val THIRD_PARTY_COOKIES_BLOCKED = booleanPreferencesKey("third_party_cookies_blocked")
        val JAVASCRIPT_ENABLED = booleanPreferencesKey("javascript_enabled")
        val DESKTOP_MODE = booleanPreferencesKey("desktop_mode")
        val RESTORE_TABS = booleanPreferencesKey("restore_tabs")
        val CONFIRM_DOWNLOADS = booleanPreferencesKey("confirm_downloads")
        val RESTORE_TAB_URLS = stringPreferencesKey("restore_tab_urls_json")
        val STATS_CHECKED = longPreferencesKey("blocking_checked")
        val STATS_ADS = longPreferencesKey("blocking_ads")
        val STATS_TRACKERS = longPreferencesKey("blocking_trackers")
        val STATS_OTHER = longPreferencesKey("blocking_other")
        val STATS_EXCEPTIONS = longPreferencesKey("blocking_exceptions")
        val STATS_EXTENSION = longPreferencesKey("blocking_extension")
    }
}
