package com.lwmade.browser.browser

/**
 * Pure classification of a download's file name. Used to decide whether the
 * user must explicitly confirm before a download starts. It never blocks a
 * download by itself: it only decides how much friction to show.
 */
object DownloadRisk {

    enum class Level { NORMAL, CONFIRM }

    /** Extensions that can run code or install software on Android or desktop. */
    private val EXECUTABLE_EXTENSIONS = setOf(
        "apk", "apks", "xapk", "apkm", "exe", "msi", "bat", "cmd", "com", "scr", "pif",
        "jar", "dex", "so", "sh", "bin", "run", "appimage", "deb", "rpm", "dmg", "pkg",
        "js", "jse", "vbs", "vbe", "ps1", "wsf", "hta", "lnk", "reg", "app",
    )

    /** Archives and office or macro-capable documents that often carry payloads. */
    private val ARCHIVE_OR_MACRO_EXTENSIONS = setOf(
        "zip", "rar", "7z", "gz", "tgz", "xz", "iso", "img", "docm", "xlsm", "pptm", "dotm", "xltm",
    )

    fun classify(fileName: String): Level {
        val ext = extensionOf(fileName) ?: return Level.NORMAL
        return if (ext in EXECUTABLE_EXTENSIONS || ext in ARCHIVE_OR_MACRO_EXTENSIONS) {
            Level.CONFIRM
        } else {
            Level.NORMAL
        }
    }

    /** Lower-cased final extension, or null. Handles a trailing "." and double-extensions like "a.pdf.exe". */
    fun extensionOf(fileName: String): String? {
        val name = fileName.trim().trimEnd('.')
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return null
        return name.substring(dot + 1).lowercase()
    }
}
