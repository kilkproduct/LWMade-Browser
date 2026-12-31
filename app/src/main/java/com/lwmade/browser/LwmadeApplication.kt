package com.lwmade.browser

import android.app.Application

/**
 * Application object holding the single [AppGraph].
 * No analytics/crash SDKs are initialised here — or anywhere (spec §2.1).
 */
class LwmadeApplication : Application() {
    val graph: AppGraph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        // Private-tab profiles from earlier sessions are deleted before any is loaded.
        com.lwmade.browser.browser.PrivateProfiles.init(this)
        com.lwmade.browser.browser.PrivateProfiles.scheduleCleanupAtStart()
    }
}
