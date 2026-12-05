package com.suantangyu.player

import android.content.res.Configuration
import java.util.Calendar

/**
 * 3.105.0：主题自给——主题色表、深色判定、音质标签原本都由数据页
 * 推送（dock 快照的 accent/npAccent/dark、播放器推送的 quality），
 * 本批起改从 NativeStorage 的设置自算（逐条照网页 _themeColors /
 * resolveThemeDark / qLabel / detectQualityFromUrl）。
 */
object NativeTheme {

    // 网页 _themeColors：pink=主强调（dock accent），accent=歌词色（npAccent）
    private val colors = mapOf(
        "red" to Pair("#fa2d48", "#b83a4e"),
        "blue" to Pair("#0a84ff", "#0a6cd6"),
        "purple" to Pair("#a855f7", "#7e22ce"),
        "green" to Pair("#30d158", "#1d9e40"),
        "orange" to Pair("#ff9500", "#c77400")
    )

    fun colorName(): String {
        val n = NativeStorage.get("aq_theme_color") ?: "red"
        return if (colors.containsKey(n)) n else "red"
    }

    fun accentHex(): String = colors[colorName()]!!.first
    fun npAccentHex(): String = colors[colorName()]!!.second

    /** 照网页 resolveThemeDark：dark/light/auto（18 点后算夜）/system */
    fun dark(): Boolean {
        return when (NativeStorage.get("aq_theme") ?: "light") {
            "dark" -> true
            "light" -> false
            "auto" -> {
                val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                h >= 18 || h < 6
            }
            "system" -> {
                val act = MainActivity.instance ?: return false
                (act.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
            }
            else -> false
        }
    }

    fun qLabel(q: String?): String {
        return when (q) {
            "64k" -> "流畅"
            "128k" -> "标准"
            "192k" -> "较高"
            "320k" -> "高品"
            "flac" -> "无损"
            "hires" -> "Hi-Res"
            "master" -> "母带"
            "flac24bit" -> "Hi-Res"
            else -> q?.ifEmpty { "—" } ?: "—"
        }
    }

    /** 照网页 detectQualityFromUrl：从播放地址推实际档位，推不出返回 null */
    fun detectQualityFromUrl(url: String?): String? {
        if (url.isNullOrEmpty()) return null
        val u = url.lowercase()
        val mTag = Regex("[?&#](?:aq_q|lx_q)=([a-z0-9_]+)").find(u)
        if (mTag != null) {
            when (mTag.groupValues[1]) {
                "master", "jymaster" -> return "master"
                "hires", "flac24bit" -> return "hires"
                "flac", "lossless" -> return "flac"
                "320k", "exhigh" -> return "320k"
                "192k" -> return "192k"
                "128k", "standard" -> return "128k"
                "64k" -> return "64k"
            }
        }
        val mLevel = Regex("[?&]level=([a-z0-9_]+)").find(u)
        if (mLevel != null) {
            when (mLevel.groupValues[1]) {
                "lossless", "flac" -> return "flac"
                "exhigh", "320", "320k" -> return "320k"
                "standard", "128", "128k" -> return "128k"
                "higher" -> return "192k"
                "hires", "master", "jymaster" -> return "flac"
            }
        }
        if (Regex("ai0[0-9]|aim0|jymaster|dolby|atmos").containsMatchIn(u)) return "master"
        if (Regex("[/_-]master|master\\.|quality=master").containsMatchIn(u)) return "master"
        if (Regex("hires|flac24|24bit|\\.mflac|rs01|r000").containsMatchIn(u)) return "hires"
        if (Regex("f000|f0m0|\\.flac(\\?|$)|lossless|/sq").containsMatchIn(u)) return "flac"
        if (Regex("m800|320k|exhigh|/hq").containsMatchIn(u)) return "320k"
        if (Regex("m6[0-9]{2}|192k").containsMatchIn(u)) return "192k"
        if (Regex("m500|m400|128k|standard").containsMatchIn(u)) return "128k"
        if (Regex("m200|64k").containsMatchIn(u)) return "64k"
        if (Regex("\\.flac(\\?|$)").containsMatchIn(u)) return "flac"
        if (Regex("\\.mp3(\\?|$)").containsMatchIn(u)) return "128k"
        return null
    }

    /** 播放器音质标签（照网页：detectQualityFromUrl || 设置档 → qLabel） */
    fun playQualityLabel(currentUrl: String?, settingQ: String?): String {
        val det = detectQualityFromUrl(currentUrl)
        val q = det ?: settingQ?.ifEmpty { null }
        return if (q == null) "—" else qLabel(q)
    }
}
