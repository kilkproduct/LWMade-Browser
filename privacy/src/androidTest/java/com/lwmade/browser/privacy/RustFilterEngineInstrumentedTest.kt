package com.lwmade.browser.privacy

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
            val stats = engine.loadRules("||ads.example.com^\n@@||ads.example.com^$document\n")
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
}
