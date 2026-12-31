package com.lwmade.browser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadRiskTest {

    @Test
    fun documentsAndMediaAreNormal() {
        assertEquals(DownloadRisk.Level.NORMAL, DownloadRisk.classify("report.pdf"))
        assertEquals(DownloadRisk.Level.NORMAL, DownloadRisk.classify("photo.JPG"))
        assertEquals(DownloadRisk.Level.NORMAL, DownloadRisk.classify("song.mp3"))
    }

    @Test
    fun executablesAreFlaggedCaseInsensitively() {
        assertEquals(DownloadRisk.Level.CONFIRM, DownloadRisk.classify("tool.APK"))
        assertEquals(DownloadRisk.Level.CONFIRM, DownloadRisk.classify("setup.exe"))
        assertEquals(DownloadRisk.Level.CONFIRM, DownloadRisk.classify("run.sh"))
    }

    @Test
    fun doubleExtensionUsesFinalExtension() {
        assertEquals(DownloadRisk.Level.CONFIRM, DownloadRisk.classify("invoice.pdf.exe"))
        assertEquals(DownloadRisk.Level.NORMAL, DownloadRisk.classify("setup.exe.pdf"))
    }

    @Test
    fun archivesAndMacroDocumentsAreFlagged() {
        assertEquals(DownloadRisk.Level.CONFIRM, DownloadRisk.classify("bundle.zip"))
        assertEquals(DownloadRisk.Level.CONFIRM, DownloadRisk.classify("budget.xlsm"))
    }

    @Test
    fun noExtensionOrTrailingDotIsNormal() {
        assertEquals(DownloadRisk.Level.NORMAL, DownloadRisk.classify("download"))
        assertEquals(DownloadRisk.Level.NORMAL, DownloadRisk.classify(".hidden"))
        assertEquals(DownloadRisk.Level.NORMAL, DownloadRisk.classify("name."))
        assertNull(DownloadRisk.extensionOf("name."))
    }
}
