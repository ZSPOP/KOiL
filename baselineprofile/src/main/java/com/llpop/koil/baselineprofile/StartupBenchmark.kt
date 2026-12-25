package com.llpop.koil.baselineprofile

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cold-start quantification: answering "is the baseline profile actually worth it".
 *
 * The three tests are the same measurement under three compilation modes, bracketing the gain:
 * - [CompilationMode.None]: no AOT compilation at all (interpreted + JIT), the worst case with no warm-up;
 * - [CompilationMode.Partial]: partial AOT from the on-device profile, the path the system actually takes once baseline.prof ships;
 * - [CompilationMode.Full]: full AOT, the theoretical ceiling with every method precompiled.
 *
 * The difference between the three is the available headroom; the difference between Partial and None is the actual baseline-profile gain.
 *
 * How to run (needs an API 33+ device or emulator; unattended runs use the CI macrobenchmark workflow):
 *   ./gradlew :baselineprofile:connectedNonMinifiedReleaseAndroidTest \
 *     -Pandroid.testInstrumentationRunnerArguments.class=com.llpop.koil.baselineprofile.StartupBenchmark
 *
 * Results land in baselineprofile/build/outputs/androidTest-results/ and the additional_test_output JSON.
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun coldStartupNoCompilation() = measureColdStartup(CompilationMode.None())

    @Test
    fun coldStartupPartialCompilation() = measureColdStartup(CompilationMode.Partial())

    @Test
    fun coldStartupFullCompilation() = measureColdStartup(CompilationMode.Full())

    /**
     * Cold start once and sample [StartupTimingMetric].
     *
     * Three iterations instead of the default five: every iteration force-stops and cold starts on an emulator,
     * three already show the magnitude and more would only double the CI duration.
     */
    private fun measureColdStartup(compilationMode: CompilationMode) {
        benchmarkRule.measureRepeated(
            packageName = PACKAGE,
            metrics = listOf(StartupTimingMetric()),
            iterations = 3,
            startupMode = StartupMode.COLD,
            compilationMode = compilationMode,
        ) {
            pressHome()
            startActivityAndWait()
        }
    }

    private companion object {
        const val PACKAGE = "com.llpop.koil"
    }
}
