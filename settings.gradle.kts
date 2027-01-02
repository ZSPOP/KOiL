// GitHub-hosted runners share egress IPs, and Maven Central rate-limits them with HTTP 429 (seen on PR #18: every
// attempt to fetch org.robolectric:nativeruntime-dist-compat returned 429). Google publishes an official read-only
// mirror of Maven Central at maven-central.storage-download.googleapis.com; CI resolves through it first and keeps
// mavenCentral() as the fallback. Local builds stay on Maven Central directly (the mirror can be slow or unreachable
// on some networks, and CI is the only place the shared-egress throttle exists).
pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        if (System.getenv("CI") == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        if (System.getenv("CI") == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
    }
}

rootProject.name = "KOiL"
include(":app")
// Baseline Profile recording module (com.android.test, not an installable app):
// runs the startup and scroll paths under macrobenchmark and writes the hot methods into the app's baseline profile.
include(":baselineprofile")
