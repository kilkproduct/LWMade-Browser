package com.lwmade.browser.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * JVM-side behaviour. The native library cannot load here, so the engine
 * must report itself unavailable and allow everything (never fake blocking).
 * On a device/emulator with liblwmade_core.so present, see the instrumented
 * test in privacy/src/androidTest.
 */
class RustFilterEngineTest {

    @Test
    fun unavailableEngineIsExplicitAndPermissive() {
        val engine = RustFilterEngine()
        assertFalse(engine.isAvailable)
        assertEquals(Decision.ALLOW, engine.check("https://ads.example.com/x.js", "https://a/", ResourceType.SCRIPT))
        assertEquals(LoadStats(0, 0, 0, 0, 0), engine.loadRules("||ads.example.com^"))
        assertEquals(0, engine.ruleCount())
        assertEquals(EngineStats(0, 0, 0), engine.stats())
        engine.close() // must be a safe no-op
    }

    @Test
    fun loadSummaryParsing() {
        val parsed = RustFilterEngine.parseLoadSummary("loaded=12;exceptions=3;cosmetic=40;unsupported=2;invalid=1")
        assertEquals(LoadStats(blockingRules = 12, exceptionRules = 3, cosmeticRules = 40, unsupportedRules = 2, invalidLines = 1), parsed)
        assertEquals(LoadStats(0, 0, 0, 0, 0), RustFilterEngine.parseLoadSummary(null))
        assertEquals(LoadStats(0, 0, 0, 0, 0), RustFilterEngine.parseLoadSummary(""))
        assertEquals(LoadStats(0, 0, 0, 0, 0), RustFilterEngine.parseLoadSummary("garbage"))
    }
}
