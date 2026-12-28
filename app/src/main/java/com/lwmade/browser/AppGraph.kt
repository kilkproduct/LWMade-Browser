package com.lwmade.browser

import android.content.Context
import com.lwmade.browser.extensions.ContentScriptInjector
import com.lwmade.browser.extensions.ExtensionManager
import com.lwmade.browser.extensions.ExtensionRuntime
import com.lwmade.browser.privacy.RustFilterEngine
import com.lwmade.browser.storage.BrowserDatabase
import com.lwmade.browser.storage.FilterListStore
import com.lwmade.browser.storage.SettingsRepository
import com.lwmade.browser.storage.SqliteBookmarkRepository
import com.lwmade.browser.storage.SqliteDownloadRepository
import com.lwmade.browser.storage.SqliteHistoryRepository
import com.lwmade.browser.ui.viewmodel.AppDependencies
import java.io.File

/**
 * Manual dependency graph (ADR-0005: no DI framework at this size).
 * Constructed once by [LwmadeApplication]; everything is app-scoped.
 */
class AppGraph(context: Context) {

    private val appContext = context.applicationContext

    val database = BrowserDatabase(appContext)
    val settingsRepository = SettingsRepository(appContext)
    val bookmarkRepository = SqliteBookmarkRepository(database)
    val historyRepository = SqliteHistoryRepository(database)
    val downloadRepository = SqliteDownloadRepository(database)
    val filterListStore = FilterListStore(appContext)
    val filterEngine = RustFilterEngine()
    val extensionManager = ExtensionManager(File(appContext.filesDir, "extensions"))
    val contentScriptInjector = ContentScriptInjector(extensionManager)
    val extensionRuntime = ExtensionRuntime(appContext, extensionManager)

    fun toDependencies(): AppDependencies = AppDependencies(
        context = appContext,
        filterEngine = filterEngine,
        settingsRepository = settingsRepository,
        bookmarkRepository = bookmarkRepository,
        historyRepository = historyRepository,
        downloadRepository = downloadRepository,
        filterListStore = filterListStore,
        extensionManager = extensionManager,
        contentScriptInjector = contentScriptInjector,
        extensionRuntime = extensionRuntime,
    )
}
