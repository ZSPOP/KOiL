plugins {
    alias(libs.plugins.android.test)
    // AGP 9 has built-in Kotlin support, so org.jetbrains.kotlin.android can no longer be applied here
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "com.llpop.koil.baselineprofile"

    // The same compilation basis as :app (the miuix AAR requires compileSdk 37 with minorApiLevel = 2)
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        minSdk = 33
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // A com.android.test module: produces no installable app, only instrumented tests against :app
    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true

    buildTypes {
        // Recording and benchmarking require the target to be a non-debuggable release package,
        // while the test module itself must be debuggable for instrumentation to launch it
        create("benchmark") {
            isDebuggable = true
            signingConfig = getByName("debug").signingConfig
            matchingFallbacks += listOf("release")
        }
    }
}

dependencies {
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.uiautomator)
    implementation(libs.androidx.benchmark.macro.junit4)
}

// The baselineProfile plugin writes recordings back into :app's generated directory by default,
// and AGP merges them into assets/dexopt/baseline.prof, so nothing extra is needed here.
