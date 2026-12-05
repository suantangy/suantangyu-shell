package com.suantangyu.player

import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

/**
 * 3.105.0：音源配置自给——原本由数据页 postSourcesConfig 把 aq_sources
 * 解析成脑子配置推送过来，本批起壳直接读 NativeStorage 自组装
 * （逐条照网页 postSourcesConfig：只收 enabled 源、脚本回退链、
 * srcPlatforms 规则、quality/autoDowngrade 取法）。页面在场时它也
 * 照旧推送同一份配置，两边同源同值、互不冲突；数据页删除后只剩
 * 这条路。存储里 aq_sources/aq_lx_script/aq_q/aq_auto_q 变化即刷新。
 */
object NativeSources {

    private val WATCH_KEYS = setOf("aq_sources", "aq_lx_script", "aq_q", "aq_auto_q")

    fun onStorageChanged(key: String) {
        if (WATCH_KEYS.contains(key)) refresh()
    }

    fun buildConfigJson(): String {
        val root = JSONObject()
        val q = NativeStorage.get("aq_q")
        root.put("quality", if (q.isNullOrEmpty()) "flac" else q)
        root.put("autoDowngrade", (NativeStorage.get("aq_auto_q") ?: "1") != "0")
        val lxScript = NativeStorage.get("aq_lx_script") ?: ""
        val list = JSONArray()
        try {
            val raw = NativeStorage.get("aq_sources")
            val arr = if (raw != null) JSONArray(raw) else JSONArray()
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                if (!s.optBoolean("enabled", false)) continue
                var sc = s.optString("script")
                if (sc.isEmpty()) sc = s.optString("lxScript")
                if (sc.isEmpty() && lxScript.isNotEmpty()) {
                    val nm = s.optString("name")
                    if (s.optString("id") == "lx" ||
                        Regex("墨澜|聚合").containsMatchIn(nm)
                    ) sc = lxScript
                }
                val o = JSONObject()
                o.put("id", s.optString("id"))
                o.put("name", s.optString("name"))
                o.put("type", s.optString("type"))
                o.put("url", s.optString("url"))
                o.put("script", sc)
                o.put("platforms", platformsOf(s))
                o.put("jsUrl", s.optString("jsUrl"))
                o.put("fromFile", s.optString("fromFile"))
                list.put(o)
            }
        } catch (_: Exception) {
        }
        root.put("sources", list)
        return root.toString()
    }

    /** 照网页 srcPlatforms：platforms 数组优先，其次 platform 字段 */
    private fun platformsOf(s: JSONObject): JSONArray {
        val out = JSONArray()
        val arr = s.optJSONArray("platforms")
        if (arr != null && arr.length() > 0) return arr
        val p = s.optString("platform")
        if (p == "all") {
            for (x in listOf("qq", "netease", "kugou", "kuwo", "migu")) out.put(x)
        } else if (p.isNotEmpty()) {
            out.put(p)
        }
        return out
    }

    /** 把自组装配置喂给脑子（与 BaoBridge.postSourcesConfig 同路） */
    fun refresh() {
        val act = MainActivity.instance ?: return
        try {
            val json = buildConfigJson()
            try {
                NativeSrcCfg.update(json)
            } catch (_: Exception) {
            }
            val intent = Intent(act, KeepAliveService::class.java).apply {
                action = KeepAliveService.ACTION_SOURCES_CONFIG
                putExtra("json", json)
            }
            act.startService(intent)
        } catch (_: Exception) {
        }
    }
}
