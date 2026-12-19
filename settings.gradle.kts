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

rootProject.name = "KOiL"
include(":app")
// Baseline Profile recording module (com.android.test, not an installable app):
// runs the startup and scroll paths under macrobenchmark and writes the hot methods into the app's baseline profile.
include(":baselineprofile")
