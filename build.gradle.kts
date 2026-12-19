plugins {
    alias(libs.plugins.android.application) apply false
    // com.android.test comes from AGP: declare the version once at the root so :baselineprofile can request it by alias,
    // otherwise it reports "already on the classpath with an unknown version"
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}
