pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "LWMadeBrowser"

// Module layout (see docs/ARCHITECTURE.md and ADR-0001):
// :app         Android application entry point and dependency wiring.
// :ui          Jetpack Compose interface (depends on the modules below).
// :browser     WebView lifecycle, tabs, navigation, downloads.
// :privacy     Filter-engine contract, privacy configuration, URL utilities.
// :extensions  Manifest V2 compatibility layer.
// :storage     SQLite + DataStore + file storage for browsing data.
include(":app", ":ui", ":browser", ":privacy", ":extensions", ":storage")
