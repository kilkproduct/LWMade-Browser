package com.lwmade.browser.ui.viewmodel

import android.content.Context
import com.lwmade.browser.extensions.ContentScriptInjector
import com.lwmade.browser.extensions.ExtensionManager
import com.lwmade.browser.extensions.ExtensionRuntime
import com.lwmade.browser.privacy.FilterEngine
import com.lwmade.browser.storage.BookmarkRepository
import com.lwmade.browser.storage.DownloadRepository
import com.lwmade.browser.storage.FilterListStore
import com.lwmade.browser.storage.HistoryRepository
import com.lwmade.browser.storage.SettingsRepository

/**
 * Everything the UI layer needs, wired by the app module (`AppGraph`).
 * Manual construction keeps the dependency list free of a DI framework
 * (see ADR-0005); the graph is small enough to read at a glance.
 */
class AppDependencies(
    context: Context,
    val filterEngine: FilterEngine,
    val settingsRepository: SettingsRepository,
    val bookmarkRepository: BookmarkRepository,
    val historyRepository: HistoryRepository,
    val downloadRepository: DownloadRepository,
    val filterListStore: FilterListStore,
    val extensionManager: ExtensionManager,
    val contentScriptInjector: ContentScriptInjector,
    val extensionRuntime: ExtensionRuntime,
) {
    val appContext: Context = context.applicationContext
}
