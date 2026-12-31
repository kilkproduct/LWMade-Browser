package com.lwmade.browser.extensions

/**
 * Pure (Android-free) lifecycle policy for the bundled uBlock Origin runtime.
 *
 * This is the single source of truth for two decisions that used to be
 * entangled inside [ExtensionRuntime]:
 *  - which [RuntimeState] is reported to the UI, and
 *  - what a request gets while the background engine is not yet ready.
 *
 * It holds no state of its own, so JVM tests exercise exactly the logic the
 * runtime calls. Readiness is an input produced by the runtime's independent
 * probe loop; nothing in this object requires a request to have been seen.
 */
object UboReadinessPolicy {

    enum class RuntimeState { DISABLED, STOPPED, STARTING, READY, DEGRADED }

    /**
     * Upper bound for uBO's first boot (filter-list compile + selfie). Past
     * this the runtime is DEGRADED with an error, never silently READY.
     */
    const val READY_TIMEOUT_MS = 120_000L

    /**
     * While uBO is not ready, mirror its own suspend behaviour: hold
     * subresources, let the main frame through, and fail open once the
     * startup window has elapsed so a dead background page cannot brick
     * browsing. Fail-open is a degraded state, surfaced via the status.
     */
    const val SUSPEND_WINDOW_MS = 20_000L

    fun stateFor(
        running: Boolean,
        enabled: Boolean,
        ready: Boolean,
        elapsedSinceStartMs: Long,
    ): RuntimeState = when {
        !enabled && !running -> RuntimeState.DISABLED
        !running -> RuntimeState.STOPPED
        ready -> RuntimeState.READY
        elapsedSinceStartMs > READY_TIMEOUT_MS -> RuntimeState.DEGRADED
        else -> RuntimeState.STARTING
    }

    /** Verdict used when the background engine is not ready to answer. */
    fun verdictWhileNotReady(isMainFrame: Boolean, elapsedSinceStartMs: Long): Boolean =
        elapsedSinceStartMs < SUSPEND_WINDOW_MS && !isMainFrame
}
