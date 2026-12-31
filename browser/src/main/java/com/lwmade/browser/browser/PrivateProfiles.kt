package com.lwmade.browser.browser

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Isolation for private tabs through AndroidX WebKit profiles (1.9.0+).
 *
 * Requires WebView MULTI_PROFILE support, which needs MULTI_PROCESS. When
 * either is missing, [bind] returns false and the caller must tell the user
 * that private tabs share cookies and storage with normal tabs.
 *
 * Profiles are bound before a WebView loads anything. Profile cookie managers
 * are used only for non-default profiles, so normal tabs keep the global
 * CookieManager.
 */
object PrivateProfiles {
    private const val PREFS = "private_profiles"
    private const val KEY_PENDING = "pending"

    @Volatile private var ledger: PrivateSessionLedger? = null
    @Volatile private var supported: Boolean? = null

    /** Loads the pending list. Call once from Application.onCreate. */
    fun init(context: Context) {
        if (ledger != null) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        ledger = PrivateSessionLedger(
            initialPending = prefs.getStringSet(KEY_PENDING, emptySet()).orEmpty().toSet(),
            persist = { names -> prefs.edit().putStringSet(KEY_PENDING, names).apply() },
        )
    }

    fun isSupported(): Boolean = supported ?: runCatching {
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) &&
            WebViewCompat.isMultiProcessEnabled()
    }.getOrDefault(false).also { supported = it }

    /**
     * Binds [webView] to the active private session profile. Call before the
     * WebView loads a page. Returns true only when the binding succeeded.
     */
    fun bind(webView: WebView): Boolean {
        if (!isSupported()) return false
        val l = ledger ?: return false
        return runCatching {
            val name = l.activeSession()
            val profile = ProfileStore.getInstance().getOrCreateProfile(name)
            WebViewCompat.setProfile(webView, profile.name)
        }.isSuccess
    }

    /** Cookie manager for the WebView's profile, or the global one for the default profile. */
    fun cookieManagerFor(webView: WebView): CookieManager {
        val global = CookieManager.getInstance()
        if (!isSupported()) return global
        return runCatching {
            val profile: Profile = WebViewCompat.getProfile(webView)
            if (profile.name == Profile.DEFAULT_PROFILE_NAME) global else profile.cookieManager
        }.getOrDefault(global)
    }

    /** Called after the last private tab closed. */
    fun endSession() {
        ledger?.endSession()
    }

    /**
     * Deletes profiles left over from earlier sessions. Runs on the main thread
     * a moment after startup, so it never delays the first frame. A profile
     * that is still in use is kept pending for the next start.
     */
    fun scheduleCleanupAtStart() {
        Handler(Looper.getMainLooper()).post { cleanupAtStart() }
    }

    internal fun cleanupAtStart() {
        if (!isSupported()) return
        val l = ledger ?: return
        val store = runCatching { ProfileStore.getInstance() }.getOrNull() ?: return
        for (name in l.pendingDeletions()) {
            // deleteProfile returns false when the profile does not exist; both
            // outcomes are finished. An exception means it is still loaded.
            if (runCatching { store.deleteProfile(name) }.isSuccess) l.markDeleted(name)
        }
    }
}
