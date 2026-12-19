import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties
import java.io.FileInputStream

// Reads the release signing config (keystore.properties is not committed; falls back to debug signing when absent so an unsigned environment can still build)
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) FileInputStream(f).use { load(it) }
}
val hasReleaseSigning = keystoreProps.getProperty("storePassword")?.isNotBlank() == true

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
    // Baseline Profile: consumes the profile recorded by the :baselineprofile module and merges it into the release package
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "com.llpop.koil"
    // The miuix 0.9.5 AAR requires consumers to compileSdk >= 37.2 (minor API level),
    // so AGP 9's release + minorApiLevel spelling pins the minor version; targetSdk stays 37.
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile", "keystore/koil-release.keystore"))
                storePassword = keystoreProps.getProperty("storePassword", "")
                keyAlias = keystoreProps.getProperty("keyAlias", "koil")
                keyPassword = keystoreProps.getProperty("keyPassword", "")
            }
        }
    }

    defaultConfig {
        applicationId = "com.llpop.koil"
        minSdk = 33
        targetSdk = 37
        // The single versionCode rule: it only ever increases within one repo, and no two artefacts may share a number.
        // CI computes the number before building and injects KOIL_CI_VERSION_CODE; both pipelines share "the published version count N" as the offset:
        // - Build (merged to main): github.run_number + N
        // - Release (V tag): the largest Build run_number + N + 1
        // The two alternate strictly and never collide: the first release package carries the published count + 1, and every later one
        // grows with run_number + the published count.
        // Local builds pass KOIL_CI_VERSION_CODE explicitly; without the variable it falls back to 1.
        versionCode = System.getenv("KOIL_CI_VERSION_CODE")?.toIntOrNull()
            ?: System.getenv("KOIL_CI_RUN_NUMBER")?.toIntOrNull() ?: 1
        // versionName is strictly aligned with the tag (CI already asserts that the tag without its V equals versionName and fails otherwise)
        // The advance rule is "base 20": each of the three segments takes 0..20 and carries at 20.
        //   1.1.19 → 1.1.20 → 1.2.0 → … → 1.20.20 → 2.0.0
        // Do not compute by hand; use scripts/bump_version.py (it only previews by default, --apply writes,
        // updating the versionName here, the release date below and the CHANGELOG section heading in one go).
        versionName = "1.0.0"

        // The about page's "release date" row: a compile-time constant changed together with versionName on every release.
        // It does not read git commit time or build time -- that would carry the build machine's clock and zone differences into the package,
        // while this row means "the day this release shipped", regardless of when CI ran.
        buildConfigField("String", "KOIL_RELEASE_DATE", "\"2026-12-20\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    buildTypes {
        debug {
            // Separate package name: the debug build no longer overwrites the release build on a real device (different signatures would not install over it anyway).
            // On-device instrumented tests (androidTest) install the debug variant, so the separate package keeps them apart.
            applicationIdSuffix = ".debug"
        }
        release {
            // Release signing (when keystore.properties exists); otherwise debug signing
            signingConfig = if (hasReleaseSigning) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
            // Test package switch (-PkoilTestApk): separate `.test` package name plus the -test version name suffix, coexisting with the release build
            if (project.hasProperty("koilTestApk")) {
                applicationIdSuffix = ".test"
                versionNameSuffix = "-test"
            }
            // Enables R8 code and resource shrinking: miuix icons and debug symbols are large,
            // and not shrinking them inflates the artefact noticeably. Obfuscation is turned off with -dontobfuscate in proguard-rules.pro (shrink/optimize only):
            // (1) CrashReporter writes stack traces into a file for users to read, so readable class names matter;
            // (2) enum name() values (ThemeMode/Language) are persisted in DataStore, and not obfuscating removes the rename risk entirely.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    // In-app runtime language switching (MainScreen overrides Configuration). With per-language AAB splits,
    // the language pack the user switches to might not be on the device at all, so the switch would do nothing -- language splits are off and every language ships in the package.
    bundle {
        language {
            enableSplit = false
        }
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // android.util.Log is called from the update pipeline's sequencing logic (stall / fallback diagnostics);
            // without this JVM tests throw "Method w in android.util.Log not mocked" instead of exercising the rule.
            isReturnDefaultValues = true
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

// Room schema export: every build writes schemas/<version>/xxx.json as the baseline snapshot of the current database structure
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // The recording module's artefact source: without this line the plugin sees no profile provider,
    // and generateReleaseBaselineProfile only creates an empty directory and reports SUCCESSFUL
    baselineProfile(project(":baselineprofile"))
    implementation(libs.androidx.core.ktx)
    // Declared explicitly: the APK must carry assets/dexopt/baseline.prof, which is how the profile reaches the system dexopt
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    // Compose
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    // tooling.preview only holds IDE preview annotations such as @Preview, referenced nowhere in main sources,
    // so it moves to debugImplementation and no longer ships in release
    debugImplementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.runtime)
    // material-icons-extended was removed: every icon goes through KOiLIcons (official symbols plus in-house business icons)
    // The material3 dependency was removed: zero references to androidx.compose.material3 in the whole project
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Miuix (including the soft glass blur library)
    // miuix-icons-symbol: the old miuix-icons / miuix-glass-icons stopped shipping from 0.9.5-rc03,
    // and both the built-in component icons and MiuixIcons.Symbol.* now come from this module. miuix-ui's POM declares it only in
    // runtime scope (the Gradle variant only reaches androidRuntimeElements), so it is not on compileClasspath,
    // which is why it must be declared explicitly here, or importing Symbol in source would fail to compile.
    implementation(libs.miuix.ui)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.blur)
    implementation(libs.miuix.icons.symbol)
    // material: from 0.9.5 shaders and OS3 highlights merged into this module (RuntimeShader / EdgeStroke / GlassMaterial)
    implementation(libs.miuix.material)
    // glass: the official OS4 glass components (the floating capsule navigation, GlassNavigationBar)
    implementation(libs.miuix.glass)
    implementation(libs.miuix.nav)
    // navigationevent: the miuix Dropdown popup's back gesture depends on LocalNavigationEventDispatcherOwner;
    // it must be 1.2.0: 1.1.2 throws IllegalStateException and crashes when there is no external dispatcher
    implementation(libs.androidx.navigationevent.compose)

    // Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Ktor
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)

    // Koin
    implementation(libs.koin.core)
    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)

    // Coroutines & Serialization
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // DataStore (settings storage, replacing Room for the settings key-value pairs)
    implementation(libs.androidx.datastore.preferences)

    // WorkManager (the price database is checked every 8 hours)
    implementation(libs.androidx.work.runtime.ktx)

    // Android 12+ system SplashScreen
    implementation(libs.androidx.core.splashscreen)

    // Home screen widget (Glance: this month's fuel cost + the 92# price + record one)
    implementation(libs.androidx.glance.appwidget)

    // Tests
    testImplementation(libs.junit)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.robolectric)
    // Compose UI test: runs composition and interaction under Robolectric, no emulator needed
    testImplementation(libs.androidx.compose.ui.test.junit4)
    // Supplies ComponentActivity and other host declarations for unit tests
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    // Instrumented tests (on-device performance baselines and so on)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
