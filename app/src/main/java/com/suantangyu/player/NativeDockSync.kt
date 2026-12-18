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

    // 十五期：主题「自动」前台跨 18 点/6 点自己翻明暗（cheng 定）。
    // 30 秒查一次，只在自动档且算出的明暗跟当前不一致时才 apply，
    // 其余档位零动作；apply 里启动、只起一条循环
    private var autoWatchStarted = false
    private val autoWatch = object : Runnable {
        override fun run() {
            try {
                if ((NativeStorage.get("aq_theme") ?: "light") == "auto" &&
                    NativeTheme.dark() != NativeDockStore.dark
                ) apply()
            } catch (_: Exception) {
            }
            android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(this, 30_000L)
        }
    }

    fun apply() {
        if (!autoWatchStarted) {
            autoWatchStarted = true
            android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(autoWatch, 30_000L)
        }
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
