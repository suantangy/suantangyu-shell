plugins {
    id("com.android.application")
    // 3.108.52：AGP 9.0 起 Kotlin 支持内置，kotlin.android 插件已删除
    //（留着会在配置期硬失败，CI 523 实锤）；只留 Compose 编译器插件。
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.suantangyu.player"
    // 3.108.52：Haze 2.0.1 与 Compose 1.12.1 要求 compileSdk 37（CI 524 的
    // checkDebugAarMetadata 23 项全是 compileSdk，无 AGP 项）；targetSdk 仍
    // 保持 34（不引入新运行时行为），buildToolsVersion 照 myMusic 显式定死。
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.suantangyu.player"
        minSdk = 26
        targetSdk = 34
        versionCode = 401
        versionName = "3.108.52"
    }

    // 固定签名：工作流把 Secrets 里的固定 keystore 还原成 app/debug.keystore 时，debug 构建就用它签，
    // 不再每台机器现生成临时 debug key；本地没有该文件时回落 AGP 默认 debug 签名，不影响本地构建。
    signingConfigs {
        getByName("debug") {
            val fixed = file("debug.keystore")
            if (fixed.exists()) {
                storeFile = fixed
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    // BaoBridge.getShellVersion() 用 BuildConfig.VERSION_NAME，AGP 8 默认不生成 BuildConfig，必须显式打开
    buildFeatures {
        buildConfig = true
        // 3.80.0：原生队列试点引入 Compose
        compose = true
    }

    buildTypes {
        // 3.108.52-release：debug/release A/B 帧率对照专用。R8 开 + 资源压缩，
        // 签名仍用 debug keystore（与现有 debug 安装同签名，可直接覆盖安装），
        // 但这仍是真 release 构建：debuggable=false。minify 关着的旧 release
        // 块已作废（今晚所有探针数都是 debug 数，须用此版同口径对照）。
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // 3.108.52：Kotlin 2.4 起 kotlinOptions.jvmTarget 已删除，改走
    // compilerOptions DSL（旧写法在 2.4 下是硬错误，CI 首建实锤）
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    // 3.59.0 本地音乐授权文件夹：DocumentFile 走 SAF 树
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.media:media:1.7.0")
    implementation("androidx.webkit:webkit:1.10.0")
    // phase-2 原生播放：ExoPlayer 在前台服务里解码，音频脱离 WebView
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-common:1.4.1")
    // 3.33.0：Chromium 网络栈（Cronet 内嵌版）作播放通道（同 3.28.0）
    implementation("androidx.media3:media3-datasource-cronet:1.4.1")
    implementation("org.chromium.net:cronet-embedded:119.6045.31")
    // 3.3.0 原生解析：QuickJS 引擎（LX 音源脚本在服务内运行，不依赖 WebView）
    implementation("wang.harlon.quickjs:wrapper-android:3.2.3")
    // 3.108.52：Compose BOM 2026.09.00（照 myMusic）：Haze 2.0.1 的依赖树
    // 本来就会把 ui/runtime/animation 顶到 1.12.1，只剩 foundation 1.10.0 /
    // material3 1.3.0 混着跑（CI 524 的解析结果）；BOM 一步对齐到
    // 1.12.1 / material3 1.4.0，本地 kcheck 已按这套版本验过 EXIT 0。
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.material3:material3:1.5.0") // 正式版(2026-11-18),波浪组件
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.runtime:runtime")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // 3.108.52 单树＋Haze 2.0.1（路线一最后一轮）：Kotlin 升 2.4.0
    // 才能读 2.0.1 的元数据（AGP 8.5.2 / Gradle 8.7 均在 Kotlin 官方
    // 2.4.0 兼容表内，无需升 AGP/Gradle）。2.0.1 的 HazeBlurStyle 有
    // colorEffects 口子，饱和 1.85 经 ColorMatrix 滤镜恢复。
    implementation("dev.chrisbanes.haze:haze:2.0.1")
    implementation("dev.chrisbanes.haze:haze-blur:2.0.1")
}
