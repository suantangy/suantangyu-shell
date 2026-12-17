package com.suantangyu.player

import androidx.compose.ui.graphics.Color

/**
 * 3.105.0：Dock 外观自给——原本 Dock 快照（style/dark/accent/npAccent）
 * 由数据页 __aqDockPush 供数，本批起改从 NativeStorage 设置自算
 * （NativeTheme），存储里相关键变化即刷新。当前页/收起/详情在场
 * 等状态本来就归原生（主页滚动、详情 store、Dock 自己）。
 */
object NativeDockSync {

    private val WATCH_KEYS = setOf("aq_dock_style", "aq_theme", "aq_theme_color")

    fun onStorageChanged(key: String) {
        if (WATCH_KEYS.contains(key)) apply()
    }

    fun apply() {
        val act = MainActivity.instance ?: return
        act.runOnUiThread {
            try {
                NativeDockStore.style = NativeStorage.get("aq_dock_style") ?: "netease"
                NativeDockStore.dark = NativeTheme.dark()
                val acc = NativeTheme.accentHex()
                NativeDockStore.accentHex = acc
                try {
                    NativeDockStore.accent = Color(android.graphics.Color.parseColor(acc))
                } catch (_: Exception) {
                }
                try {
                    NativeDockStore.npAccent =
                        Color(android.graphics.Color.parseColor(NativeTheme.npAccentHex()))
                } catch (_: Exception) {
                }
                act.onNativeDockSync()
                // 主页暗色同源自算，切主题时推一版快照让主页跟着变
                try { NativeHomeEngine.push() } catch (_: Exception) {}
            } catch (_: Exception) {
            }
        }
    }
}
