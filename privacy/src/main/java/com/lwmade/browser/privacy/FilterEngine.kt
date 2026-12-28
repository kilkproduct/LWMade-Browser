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

data class EngineStats(
    val checked: Long,
    val blocked: Long,
    val exceptions: Long,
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

    /** Parses [text] (EasyList syntax) and adds its rules to the engine. */
    fun loadRules(text: String): LoadStats

    fun check(url: String, sourceUrl: String, requestType: ResourceType): Decision

    /** Removes all rules. Statistics are preserved until [resetStats]. */
    fun clear()

    fun ruleCount(): Int

    fun stats(): EngineStats

    fun resetStats()

    /** Releases native resources. The engine must not be used afterwards. */
    fun close()
}
