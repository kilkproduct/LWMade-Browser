package com.lwmade.browser.privacy

/** Outcome of a filter-engine lookup for one request. */
enum class Decision(val code: Int) {
    /** Proceed with the request. */
    ALLOW(0),
    /** Block the request (the WebView layer substitutes an empty response). */
    BLOCK(1),
    /**
     * An exception (`@@`) rule matched: the request proceeds, but the fact
     * is counted so the privacy dashboard can report it honestly.
     */
    EXCEPTION(2);

    companion object {
        fun fromCode(code: Int): Decision = entries.firstOrNull { it.code == code } ?: ALLOW
    }
}

/** Returned by [FilterEngine.loadRules]. All counts exclude cosmetic rules. */
data class LoadStats(
    val blockingRules: Int,
    val exceptionRules: Int,
    val cosmeticRules: Int,
    val unsupportedRules: Int,
    val invalidLines: Int,
)

/**
 * Category of a filter list, used to attribute blocked requests honestly:
 * dedicated ads lists count as [ADS], dedicated privacy/tracker lists as
 * [TRACKERS], and everything else (mixed or user-added lists) as [OTHER]
 * rather than guessing. Codes mirror `RuleCategory` in rust-core.
 */
enum class ListCategory(val code: Int) {
    ADS(0),
    TRACKERS(1),
    OTHER(2),
}

data class EngineStats(
    val checked: Long,
    /** Total blocked requests; always blockedAds + blockedTrackers + blockedOther. */
    val blocked: Long,
    val exceptions: Long,
    val blockedAds: Long = 0,
    val blockedTrackers: Long = 0,
    val blockedOther: Long = 0,
)

/**
 * The contract between the browser and the (Rust) filter engine.
 *
 * It mirrors Brave `adblock-rust`'s surface (`FilterSet` +
 * `Engine::check_network_request` + `RequestType` + `BlockerResult`) closely
 * enough that swapping implementations touches only [RustFilterEngine]:
 * see `docs/adr/0002-adblock-rust-evaluation.md`.
 *
 * Implementations must be thread-safe; WebView may call [check] from
 * binder threads while the UI thread loads lists.
 */
interface FilterEngine {
    /** False when the native library could not be loaded (blocking unavailable). */
    val isAvailable: Boolean

    /**
     * Parses [text] (EasyList syntax) and adds its rules to the engine,
     * stamping them with [category] for ads/trackers/other statistics.
     */
    fun loadRules(text: String, category: ListCategory = ListCategory.OTHER): LoadStats

    fun check(url: String, sourceUrl: String, requestType: ResourceType): Decision

    /** Removes all rules. Statistics are preserved until [resetStats]. */
    fun clear()

    fun ruleCount(): Int

    fun stats(): EngineStats

    fun resetStats()

    /** Releases native resources. The engine must not be used afterwards. */
    fun close()
}
