plugins {
    id("com.android.application") version "9.4.1" apply false
    // AGP 9.0 起 Kotlin 支持内置，kotlin.android 插件已删除（见 app 侧注释）
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.0" apply false
}
