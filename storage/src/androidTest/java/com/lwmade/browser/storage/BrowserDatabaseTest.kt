package com.lwmade.browser.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented SQLite round-trips. Requires a device/emulator:
 *   ./gradlew :storage:connectedAndroidTest
 * (Not executed in toolchain-less environments — see docs/TESTING.md.)
 */
@RunWith(AndroidJUnit4::class)
class BrowserDatabaseTest {

    private lateinit var context: Context
    private lateinit var db: BrowserDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(BrowserDatabase.DATABASE_NAME)
        db = BrowserDatabase(context)
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteDatabase(BrowserDatabase.DATABASE_NAME)
    }

    @Test
    fun bookmarkRoundTrip() {
        val id = db.insertBookmark(
            Bookmark(url = "https://example.com/a", title = "A", createdAtEpochMs = 1000L),
        )
        assertTrue(id > 0)
        assertEquals("A", db.bookmarkByUrl("https://example.com/a")?.title)
        assertEquals(1, db.allBookmarks().size)
        // Replace-by-URL semantics:
        db.insertBookmark(Bookmark(url = "https://example.com/a", title = "A2", createdAtEpochMs = 2000L))
        assertEquals(1, db.allBookmarks().size)
        assertEquals("A2", db.bookmarkByUrl("https://example.com/a")?.title)
        db.deleteBookmarkByUrl("https://example.com/a")
        assertNull(db.bookmarkByUrl("https://example.com/a"))
    }

    @Test
    fun historyOrderingSearchAndTrim() {
        repeat(5) { i ->
            db.insertHistory(HistoryEntry(url = "https://e$i.example/", title = "Page $i", visitedAtEpochMs = 1000L + i))
        }
        assertEquals(5, db.historyCount())
        val recent = db.recentHistory(limit = 2)
        assertEquals(2, recent.size)
        assertEquals("Page 4", recent[0].title) // newest first
        assertEquals(1, db.searchHistory("Page 3").size)
        db.trimHistory(2)
        assertEquals(2, db.historyCount())
        db.clearHistory()
        assertEquals(0, db.historyCount())
    }

    @Test
    fun downloadRoundTripPreservesManagerId() {
        val id = db.insertDownload(
            DownloadRecord(
                managerId = 4242L,
                url = "https://files.example/big.zip",
                fileName = "big.zip",
                status = DownloadStatus.RUNNING,
                startedAtEpochMs = 1234L,
            ),
        )
        val loaded = db.allDownloads().single()
        assertEquals(id, loaded.id)
        assertEquals(4242L, loaded.managerId)
        assertEquals(DownloadStatus.RUNNING, loaded.status)
        db.updateDownload(loaded.copy(status = DownloadStatus.SUCCESSFUL, downloadedBytes = 10, totalBytes = 10))
        assertEquals(DownloadStatus.SUCCESSFUL, db.allDownloads().single().status)
        assertNotNull(db.allDownloads().single())
    }
}
