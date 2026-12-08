import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties
import java.io.FileInputStream

// 读取正式签名配置（keystore.properties 不入库；缺失时回退 debug 签名，便于无签名环境构建）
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
    // Baseline Profile：消费 :baselineprofile 模块录制出的 profile，合并进 release 包
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "com.llpop.koil"
    // miuix 0.9.5 的 AAR 要求依赖方 compileSdk ≥ 37.2（minor API level），
    // 用 AGP 9 的 release + minorApiLevel 写法精确到小版本；targetSdk 仍为 37。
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
        // versionCode 唯一规则：同一仓内只增不减，且任意两个产物不得同号。
        // 号由 CI 在构建前算好后注入 KOIL_CI_VERSION_CODE，两条流水线共用「已发布版本数 N」作偏移：
        // - Build（合 main）：github.run_number + N
        // - Release（打 V 标签）：Build 最大 run_number + N + 1
        // 两者严格交替、永不同号。本仓自 1.0.0 起号段，首个正式包 versionCode = 1，
        // 之后按 run_number + 已发布数 自然递增。
        // 本地构建用 KOIL_CI_VERSION_CODE 显式指定号；无环境变量时回落到 1。
        versionCode = System.getenv("KOIL_CI_VERSION_CODE")?.toIntOrNull()
            ?: System.getenv("KOIL_CI_RUN_NUMBER")?.toIntOrNull() ?: 1
        // versionName 与 tag 严格对齐（CI 已有「tag 去 V == versionName」断言，不一致直接 fail）
        // 推进规则是「二十进制」：三段各自取值 0..20，满 20 进位。
        //   1.1.19 → 1.1.20 → 1.2.0 → … → 1.20.20 → 2.0.0
        // 不要手算，用 scripts/bump_version.py（默认只打印预览，--apply 才写文件，
        // 会一并改这里的 versionName、下面的发布日期与 CHANGELOG 段标题）。
        versionName = "1.0.5"

        // 关于页「发布日期」信息行：编译期常量，每次发版随 versionName 一起改。
        // 不读 git 提交时间/构建时间 —— 那会把构建机时钟与时区差异带进包里，
        // 而这一行要表达的是「这个正式版发布的日子」，与 CI 何时跑无关。
        buildConfigField("String", "KOIL_RELEASE_DATE", "\"2026-12-08\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    buildTypes {
        debug {
            // 独立包名：debug 构建不再覆盖真机上的正式版（签名不同本来也装不上）。
            // 真机 instrumented 测试（androidTest）装的是 debug 变体，走独立包名互不干扰。
            applicationIdSuffix = ".debug"
        }
        release {
            // 正式签名（keystore.properties 存在时）；否则回退 debug 签名
            signingConfig = if (hasReleaseSigning) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
            // 测试包开关（-PkoilTestApk）：独立包名 .test + 版本名 -test，与正式版并存
            if (project.hasProperty("koilTestApk")) {
                applicationIdSuffix = ".test"
                versionNameSuffix = "-test"
            }
            // 开启 R8 代码压缩 + 资源压缩：miuix 图标与调试符号体量大，
            // 不压缩会显著放大产物体积。混淆在 proguard-rules.pro 里用 -dontobfuscate 关闭（只做 shrink/optimize）：
            // ① CrashReporter 会把堆栈写进文件给用户看，保留原类名才看得懂；
            // ② 枚举名（ThemeMode/Language 的 name()）已持久化进 DataStore，不做混淆规避改名风险。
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
    // App 内置运行时语言切换（MainScreen 覆盖 Configuration）。若按语言拆分 AAB，
    // 用户切到的语言包可能根本不在设备上，切了等于没切 —— 关掉语言拆分，全部语言随包下发。
    bundle {
        language {
            enableSplit = false
        }
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

// Room schema 导出：每次构建生成 schemas/<version>/xxx.json，作为当前库结构的基准快照
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // 录制模块的产物来源：缺这一行插件会认为没有 profile 提供者，
    // generateReleaseBaselineProfile 只会建个空目录然后显示 SUCCESSFUL
    baselineProfile(project(":baselineprofile"))
    implementation(libs.androidx.core.ktx)
    // 显式声明：APK 里要装 assets/dexopt/baseline.prof，靠它把 profile 交给系统 dexopt
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    // Compose
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    // tooling.preview 只含 @Preview 等 IDE 预览注解，主源码零引用，
    // 移到 debugImplementation，release 不再打进包
    debugImplementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.runtime)
    // material-icons-extended 已移除：图标全部走 KOiLIcons（官方 symbol + 自建业务图标）
    // material3 依赖已移除：全工程 0 处 androidx.compose.material3 引用
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Miuix（含柔光玻璃模糊库）
    // miuix-icons-symbol：0.9.5-rc03 起旧的 miuix-icons / miuix-glass-icons 停发，
    // 内置组件图标与 MiuixIcons.Symbol.* 全部由该模块提供。miuix-ui 的 POM 只在
    // runtime scope 声明它（Gradle 变体仅在 androidRuntimeElements），不进 compileClasspath，
    // 所以必须在这里显式声明，否则源码里 import Symbol 会编译失败。
    implementation(libs.miuix.ui)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.blur)
    implementation(libs.miuix.icons.symbol)
    // material：0.9.5 起 shader 与 OS3 高光统一并入此模块（RuntimeShader / EdgeStroke / GlassMaterial）
    implementation(libs.miuix.material)
    // glass：官方 OS4 玻璃组件（悬浮胶囊导航 GlassNavigationBar）
    implementation(libs.miuix.glass)
    implementation(libs.miuix.nav)
    // navigationevent：miuix Dropdown 弹窗的返回手势依赖 LocalNavigationEventDispatcherOwner；
    // 必须用 1.2.0：1.1.2 无外部 dispatcher 时抛 IllegalStateException 闪退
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

    // DataStore（设置存储，替代 Room 保存设置键值）
    implementation(libs.androidx.datastore.preferences)

    // WorkManager（油价库每 8 小时自动检测）
    implementation(libs.androidx.work.runtime.ktx)

    // Android 12+ 系统 SplashScreen
    implementation(libs.androidx.core.splashscreen)

    // 桌面小组件（Glance：本月油费 + 92# 价格 + 记一笔）
    implementation(libs.androidx.glance.appwidget)

    // Tests
    testImplementation(libs.junit)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.robolectric)
    // Compose UI test：Robolectric 下跑组合/交互，不需要模拟器
    testImplementation(libs.androidx.compose.ui.test.junit4)
    // 给 unit test 提供 ComponentActivity 等宿主声明
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    // Instrumented tests（真机性能基线等）
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
