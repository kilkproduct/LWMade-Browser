package com.lwmade.browser.privacy

/**
 * JNI implementation of [FilterEngine] backed by `rust-core` (`liblwmade_core.so`).
 *
 * The complete native contract is the eleven `native*` functions below; their
 * names must match `rust-core/src/jni_bridge.rs` exactly
 * (`Java_com_lwmade_browser_privacy_RustFilterEngine_native*`).
 * See `docs/adr/0003-jni-boundary.md`.
 *
 * If the native library is missing (e.g. the developer built the APK without
 * running the Rust Android build), [isAvailable] is false and every check
 * allows the request. The UI surfaces this state explicitly — blocking is
 * never silently faked. All native calls are serialised on [lock] because
 * the Rust handle is a raw pointer.
 */
class RustFilterEngine : FilterEngine {

    private val lock = Any()

    @Volatile
    override var isAvailable: Boolean = false
        private set

    private var handle: Long = 0L

    @Volatile
    private var loadError: String? = null

    init {
        try {
            System.loadLibrary(LIBRARY_NAME)
            handle = nativeCreate()
            isAvailable = handle != 0L
        } catch (t: Throwable) {
            // UnsatisfiedLinkError (library absent / wrong ABI) or class-init
            // failure. Recorded, not swallowed silently: isAvailable=false
            // is shown in the privacy dashboard.
            handle = 0L
            isAvailable = false
            loadError = t.message
        }
    }

    /** Why loading failed, when [isAvailable] is false. Shown in the UI. */
    val unavailableReason: String?
        get() = loadError ?: if (isAvailable) null else "native_filter_unavailable"

    override fun loadRules(text: String, category: ListCategory): LoadStats {
        if (!isAvailable) return LoadStats(0, 0, 0, 0, 0)
        val summary = synchronized(lock) { nativeLoadRules(handle, text, category.code) }
        return parseLoadSummary(summary)
    }

    override fun check(url: String, sourceUrl: String, requestType: ResourceType): Decision {
        if (!isAvailable) return Decision.ALLOW
        val code = synchronized(lock) {
            nativeCheck(handle, url, sourceUrl, requestType.code)
        }
        return Decision.fromCode(code)
    }

    override fun clear() {
        if (!isAvailable) return
        synchronized(lock) { nativeClear(handle) }
    }

    override fun ruleCount(): Int {
        if (!isAvailable) return 0
        return synchronized(lock) { nativeRuleCount(handle) }
    }

    override fun stats(): EngineStats {
        if (!isAvailable) return EngineStats(0, 0, 0)
        return synchronized(lock) {
            EngineStats(
                checked = nativeCheckedCount(handle),
                blocked = nativeBlockedCount(handle),
                exceptions = nativeExceptionCount(handle),
                blockedAds = nativeBlockedAdsCount(handle),
                blockedTrackers = nativeBlockedTrackersCount(handle),
                blockedOther = nativeBlockedOtherCount(handle),
            )
        }
    }

    override fun resetStats() {
        if (!isAvailable) return
        synchronized(lock) { nativeResetStats(handle) }
    }

    override fun close() {
        if (!isAvailable) return
        synchronized(lock) {
            nativeDestroy(handle)
            handle = 0L
            isAvailable = false
        }
    }

    // -- JNI -----------------------------------------------------------------

    private external fun nativeCreate(): Long
    private external fun nativeDestroy(handle: Long)
    private external fun nativeLoadRules(handle: Long, text: String, category: Int): String
    private external fun nativeCheck(handle: Long, url: String, sourceUrl: String, requestType: Int): Int
    private external fun nativeRuleCount(handle: Long): Int
    private external fun nativeCheckedCount(handle: Long): Long
    private external fun nativeBlockedCount(handle: Long): Long
    private external fun nativeBlockedAdsCount(handle: Long): Long
    private external fun nativeBlockedTrackersCount(handle: Long): Long
    private external fun nativeBlockedOtherCount(handle: Long): Long
    private external fun nativeExceptionCount(handle: Long): Long
    private external fun nativeResetStats(handle: Long)
    private external fun nativeClear(handle: Long)

    companion object {
        const val LIBRARY_NAME = "lwmade_core"

        /** Format produced by `jni_bridge.rs`: `loaded=n;exceptions=n;cosmetic=n;unsupported=n;invalid=n`. */
        internal fun parseLoadSummary(summary: String?): LoadStats {
            if (summary.isNullOrEmpty()) return LoadStats(0, 0, 0, 0, 0)
            val values = summary.split(';').mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null else part.substring(0, idx) to (part.substring(idx + 1).toIntOrNull() ?: 0)
            }.toMap()
            return LoadStats(
                blockingRules = values["loaded"] ?: 0,
                exceptionRules = values["exceptions"] ?: 0,
                cosmeticRules = values["cosmetic"] ?: 0,
                unsupportedRules = values["unsupported"] ?: 0,
                invalidLines = values["invalid"] ?: 0,
            )
        }
    }
}
