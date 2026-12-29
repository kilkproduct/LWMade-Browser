package com.lwmade.browser.privacy

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device check of the JNI contract. When liblwmade_core.so is built into
 * the APK (rust-core/build-android.sh), the engine must load and block.
 * When it is absent, the test asserts the honest unavailable behaviour
 * instead of failing — the two builds are distinguished explicitly in output.
 *
 * Run: ./gradlew :privacy:connectedAndroidTest
 */
@RunWith(AndroidJUnit4::class)
class RustFilterEngineInstrumentedTest {

    @Test
    fun engineBlocksWhenNativeLibraryPresent() {
        val engine = RustFilterEngine()
        try {
            if (!engine.isAvailable) {
                // No native lib in this APK: must allow, and say why.
                assertEquals(Decision.ALLOW, engine.check("https://ads.example.com/x.js", "https://a/", ResourceType.SCRIPT))
                assertFalse(engine.isAvailable)
                return
            }
            val stats = engine.loadRules("||ads.example.com^\n@@||ads.example.com^${'$'}document\n")
            assertEquals(1, stats.blockingRules)
            assertEquals(1, stats.exceptionRules)
            assertEquals(2, engine.ruleCount())
            assertEquals(
                Decision.BLOCK,
                engine.check("https://ads.example.com/banner.js", "https://news.example/", ResourceType.SCRIPT),
            )
            assertEquals(
                Decision.EXCEPTION,
                engine.check("https://ads.example.com/", "https://news.example/", ResourceType.DOCUMENT),
            )
            assertEquals(
                Decision.ALLOW,
                engine.check("https://cdn.news.example/app.js", "https://news.example/", ResourceType.SCRIPT),
            )
            val snapshot = engine.stats()
            assertTrue(snapshot.checked >= 3)
            assertEquals(1L, snapshot.blocked)
            assertEquals(1L, snapshot.exceptions)
        } finally {
            engine.close()
        }
    }

    /**
     * Ads/trackers/other split must come from actual engine activity:
     * rules loaded under a category count there, unclassified rules count
     * as other, and nothing is guessed into ads/trackers.
     */
    @Test
    fun classifiedStats_countAdsTrackersAndOtherSeparately() {
        val engine = RustFilterEngine()
        try {
            if (!engine.isAvailable) return // covered by engineBlocksWhenNativeLibraryPresent
            engine.loadRules("||ads.example.com^\n", ListCategory.ADS)
            engine.loadRules("||tracker.example.net^\n", ListCategory.TRACKERS)
            engine.loadRules("||misc.example.org^\n") // unclassified -> other
            assertEquals(
                Decision.BLOCK,
                engine.check("https://ads.example.com/banner.js", "https://news.example/", ResourceType.SCRIPT),
            )
            assertEquals(
                Decision.BLOCK,
                engine.check("https://tracker.example.net/pixel.gif", "https://news.example/", ResourceType.IMAGE),
            )
            assertEquals(
                Decision.BLOCK,
                engine.check("https://misc.example.org/x.js", "https://news.example/", ResourceType.SCRIPT),
            )
            assertEquals(
                Decision.ALLOW,
                engine.check("https://clean.example.org/app.js", "https://news.example/", ResourceType.SCRIPT),
            )
            val snapshot = engine.stats()
            assertEquals(4L, snapshot.checked)
            assertEquals(3L, snapshot.blocked)
            assertEquals(1L, snapshot.blockedAds)
            assertEquals(1L, snapshot.blockedTrackers)
            assertEquals(1L, snapshot.blockedOther)
            assertEquals(0L, snapshot.exceptions)
        } finally {
            engine.close()
        }
    }

    /**
     * Adversarial inputs through the real JNI boundary: malformed, unicode,
     * overlong and option-heavy cases must never crash the process. A Rust
     * panic is contained by the bridge (returns ALLOW); a native fault here
     * kills the instrumentation process and fails the emulator CI run.
     */
    @Test
    fun adversarialInputs_neverCrashProcess() {
        val engine = RustFilterEngine()
        try {
            if (!engine.isAvailable) return // covered by engineBlocksWhenNativeLibraryPresent
            val stats = engine.loadRules(
                """
                ||ads.example.com^
                ||tracker.example.net^${'$'}third-party
                ||case.example.com^${'$'}match-case
                /track\d+\.js/${'$'}script
                ||dom.example.com^${'$'}domain=news.example|~bad.example
                @@||ads.example.com^${'$'}document
                0.0.0.0 hosts.example.com
                ||red.example.com^${'$'}redirect=noop.js
                /look(?=ahead)/
                """.trimIndent(),
            )
            assertTrue(stats.blockingRules >= 5)

            assertEquals(
                Decision.BLOCK,
                engine.check("https://tracker.example.net/p.js", "https://news.example/", ResourceType.SCRIPT),
            )
            assertEquals(
                Decision.ALLOW,
                engine.check("https://tracker.example.net/p.js", "https://tracker.example.net/", ResourceType.SCRIPT),
            )
            // match-case: path case must match exactly for this rule.
            assertEquals(
                Decision.BLOCK,
                engine.check("https://case.example.com/Path", "https://n.example/", ResourceType.OTHER),
            )

            val nastyUrls = listOf(
                "",
                "about:blank",
                "data:text/plain,hello",
                "https://[bad",
                "https://user:pa%40ss@sub.example.com:8443/a?b=c#d",
                "https://[2001:db8::1]:443/x",
                "HTTPS://EXAMPLE.COM./UPPER",
                "https://xn--nxasmq6b.example/\u0130stanbul-\u6587\u672c\u8a9e-\ud83d\ude00.js",
                "https://example.com/" + "a".repeat(10_000),
                "https://example.com/%0A%0D%00",
                "https://\u0130.example.com/x.js",
                "ws://socket.example/chat",
                "https://example.com:999999999999999999999/x",
            )
            for (url in nastyUrls) {
                for (type in ResourceType.entries) {
                    assertNotNull(engine.check(url, "https://source.example/page", type))
                    assertNotNull(engine.check(url, "", type))
                }
            }

            engine.clear()
            assertEquals(0, engine.ruleCount())
            assertEquals(Decision.ALLOW, engine.check("https://ads.example.com/x.js", "https://a/", ResourceType.SCRIPT))
        } finally {
            engine.close()
        }
        // Post-close calls must degrade to ALLOW, never touch freed memory.
        assertEquals(Decision.ALLOW, engine.check("https://ads.example.com/x.js", "https://a/", ResourceType.SCRIPT))
        assertEquals(0, engine.ruleCount())
        assertEquals(EngineStats(0, 0, 0), engine.stats())
    }
}
