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

    // —— 3.108.1：原数据页开机对 aq_sources 的播种/校正/迁移与酸汤鱼
    // 脚本自动拉新，全套移植（页面已删，这些活归壳） ——

    private val ALL_PLATS = listOf("qq", "netease", "kugou", "kuwo", "migu")
    private const val STY_URL = "https://luoxue-jk.pages.dev/suantangyu.js"

    private fun styObj(): JSONObject = JSONObject()
        .put("id", "suantangyu").put("name", "酸汤鱼音源").put("platform", "qq")
        .put("platforms", JSONArray(ALL_PLATS)).put("type", "js")
        .put("jsUrl", STY_URL).put("url", "").put("script", "")
        .put("enabled", true).put("builtin", true)

    private fun isSty(s: JSONObject): Boolean =
        s.optString("id") == "suantangyu" ||
            Regex("luoxue-jk\\.pages\\.dev", RegexOption.IGNORE_CASE)
                .containsMatchIn(s.optString("jsUrl") + (s.optString("url"))) ||
            Regex("酸汤鱼").containsMatchIn(s.optString("name"))

    private fun isNx(s: JSONObject): Boolean =
        s.optString("id") == "nianxin" ||
            Regex("念心|松间听雨|nianxin", RegexOption.IGNORE_CASE)
                .containsMatchIn(s.optString("name"))

    private fun isYnx(s: JSONObject): Boolean =
        s.optString("id") == "ynx" ||
            Regex("玉宁熙|星河入梦|yuafeng", RegexOption.IGNORE_CASE)
                .containsMatchIn(s.optString("name") + (s.optString("url")))

    private fun readSrcArr(): JSONArray {
        val raw = NativeStorage.get("aq_sources") ?: return JSONArray()
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    private fun writeSrcArr(arr: JSONArray) {
        NativeStorage.set("aq_sources", arr.toString())
    }

    private fun arrToList(arr: JSONArray): ArrayList<JSONObject> {
        val out = ArrayList<JSONObject>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        return out
    }

    private fun listToArr(list: List<JSONObject>): JSONArray {
        val out = JSONArray()
        list.forEach { out.put(it) }
        return out
    }

    /** 播种＋校正＋三条一次性迁移＋清测试残留（照页面开机顺序） */
    fun ensureBootstrapped() {
        try {
            var list = arrToList(readSrcArr())
            if (list.isEmpty()) {
                list = arrayListOf(
                    styObj(),
                    JSONObject().put("id", "nianxin").put("name", "松间听雨")
                        .put("platform", "qq").put("platforms", JSONArray(ALL_PLATS))
                        .put("type", "api").put("url", "https://mcp.nianxinxz.com")
                        .put("enabled", true).put("builtin", true),
                    JSONObject().put("id", "ynx").put("name", "星河入梦")
                        .put("platform", "qq").put("platforms", JSONArray(ALL_PLATS))
                        .put("type", "api").put("url", "https://v.yuafeng.cn")
                        .put("enabled", false).put("builtin", true)
                )
                writeSrcArr(listToArr(list))
            } else {
                var changed = false
                // 退役源（屿溪/长青）直接删
                val before = list.size
                list = ArrayList(list.filter { s ->
                    val isYx = s.optString("id") == "yuxi" ||
                        Regex("屿溪|雾隐青山|yuxi|musicserver\\.haitangw\\.cc", RegexOption.IGNORE_CASE)
                            .containsMatchIn(s.optString("name") + (s.optString("url")))
                    val isCq = s.optString("id") == "changqing" ||
                        Regex("长青|淡月疏星|changqing|yinyue\\.haitangw\\.net", RegexOption.IGNORE_CASE)
                            .containsMatchIn(s.optString("name") + (s.optString("url")))
                    !isYx && !isCq
                })
                if (list.size != before) changed = true
                var hasSty = false
                for (s in list) {
                    if (isSty(s)) {
                        hasSty = true
                        if (s.optString("id") != "suantangyu") { s.put("id", "suantangyu"); changed = true }
                        if (s.optString("name") != "酸汤鱼音源") { s.put("name", "酸汤鱼音源"); changed = true }
                        if (s.optString("jsUrl").isEmpty()) { s.put("jsUrl", STY_URL); changed = true }
                        if (!s.optBoolean("builtin")) { s.put("builtin", true); changed = true }
                    }
                    val nx = isNx(s); val ynx = isYnx(s)
                    if (nx || ynx) {
                        val cur = ArrayList<String>()
                        val pa = s.optJSONArray("platforms")
                        if (pa != null) for (j in 0 until pa.length()) cur.add(pa.optString(j))
                        else if (s.optString("platform").isNotEmpty()) cur.add(s.optString("platform"))
                        for (p in ALL_PLATS) if (!cur.contains(p)) { cur.add(p); changed = true }
                        s.put("platforms", JSONArray(cur))
                        if (ynx && s.optString("url").isEmpty()) { s.put("url", "https://v.yuafeng.cn"); changed = true }
                        if (nx && s.optString("url").isEmpty()) { s.put("url", "https://mcp.nianxinxz.com"); changed = true }
                        if (ynx && s.optString("name") != "星河入梦") { s.put("name", "星河入梦"); changed = true }
                        if (nx && s.optString("name") != "松间听雨") { s.put("name", "松间听雨"); changed = true }
                    }
                }
                if (!hasSty) { list.add(styObj()); changed = true }
                if (changed) writeSrcArr(listToArr(list))
            }
            // 一次性迁移 v2：内置默认开关＋排前
            if (NativeStorage.get("aq_src_def_v2") == null) {
                val bins = ArrayList<Pair<Int, JSONObject>>()
                val oths = ArrayList<JSONObject>()
                for (s in arrToList(readSrcArr())) {
                    when {
                        isNx(s) -> { s.put("enabled", true); bins.add(0 to s) }
                        isYnx(s) -> { s.put("enabled", false); bins.add(1 to s) }
                        else -> oths.add(s)
                    }
                }
                bins.sortBy { it.first }
                writeSrcArr(listToArr(bins.map { it.second } + oths))
                NativeStorage.set("aq_src_def_v2", "1")
            }
            // 一次性迁移 v3：酸汤鱼升内置、排第一、默认开
            if (NativeStorage.get("aq_src_def_v3") == null) {
                var keep: JSONObject? = null
                val rest = ArrayList<JSONObject>()
                for (s in arrToList(readSrcArr())) {
                    if (isSty(s)) {
                        val k = keep
                        if (k == null || (k.optString("script").isEmpty() && s.optString("script").isNotEmpty())) keep = s
                    } else rest.add(s)
                }
                val k = keep ?: styObj()
                k.put("id", "suantangyu"); k.put("name", "酸汤鱼音源"); k.put("type", "js")
                if (k.optString("jsUrl").isEmpty()) k.put("jsUrl", STY_URL)
                k.put("builtin", true); k.put("enabled", true)
                val pa = k.optJSONArray("platforms")
                if (pa == null || pa.length() == 0) k.put("platforms", JSONArray(ALL_PLATS))
                writeSrcArr(listToArr(listOf(k) + rest))
                NativeStorage.set("aq_src_def_v3", "1")
            }
            // 一次性迁移 v4：酸汤鱼去重（只留内置那份、脚本搬运）
            if (NativeStorage.get("aq_src_def_v4") == null) {
                val cur = arrToList(readSrcArr())
                val stys = cur.filter { isSty(it) }
                if (stys.size > 1) {
                    var keep: JSONObject = stys.firstOrNull { it.optString("id") == "suantangyu" } ?: stys[0]
                    for (s in stys) {
                        if (s !== keep) {
                            if (s.optString("script").isNotEmpty() && keep.optString("script").isEmpty()) {
                                keep.put("script", s.optString("script"))
                            }
                            if (s.optString("lxScript").isNotEmpty() && keep.optString("lxScript").isEmpty()) {
                                keep.put("lxScript", s.optString("lxScript"))
                            }
                        }
                    }
                    keep.put("id", "suantangyu"); keep.put("name", "酸汤鱼音源"); keep.put("type", "js")
                    if (keep.optString("jsUrl").isEmpty()) keep.put("jsUrl", STY_URL)
                    keep.put("builtin", true)
                    val out = ArrayList<JSONObject>()
                    var placed = false
                    for (s in cur) {
                        if (isSty(s)) {
                            if (!placed) { out.add(keep); placed = true }
                        } else out.add(s)
                    }
                    writeSrcArr(listToArr(out))
                }
                NativeStorage.set("aq_src_def_v4", "1")
            }
            // 清残留的「测试中」运行态
            val cur2 = arrToList(readSrcArr())
            var dirty = false
            for (s in cur2) {
                if (s.has("_testing")) { s.remove("_testing"); dirty = true }
                if (s.has("_testToken")) { s.remove("_testToken"); dirty = true }
            }
            if (dirty) writeSrcArr(listToArr(cur2))
        } catch (_: Exception) {
        }
    }

    /** 拉脚本（照 fetchJsScript：直连→两代理，文本须 >20 字） */
    private fun fetchJsText(url: String): String? {
        val urls = listOf(
            url,
            "https://api.allorigins.win/raw?url=" + java.net.URLEncoder.encode(url, "UTF-8"),
            "https://api.codetabs.com/v1/proxy?quest=" + java.net.URLEncoder.encode(url, "UTF-8")
        )
        for (u in urls) {
            try {
                val raw = LxHttp.raw(u, "GET", emptyMap(), null, 30)
                val t = raw.bodyText
                if (raw.status in 200..299 && t != null && t.length > 20) return t
            } catch (_: Exception) {
            }
        }
        return null
    }

    /** 酸汤鱼脚本启动拉新（照 _styBoot：拉到新文本才回写＋刷配置） */
    fun refreshStyScript() {
        AqData.io.execute {
            try {
                val list = arrToList(readSrcArr())
                val sty = list.firstOrNull { it.optString("id") == "suantangyu" } ?: return@execute
                val jsUrl = sty.optString("jsUrl")
                if (jsUrl.isEmpty()) return@execute
                val t = fetchJsText(jsUrl) ?: return@execute
                if (t.length > 20 && t != sty.optString("script")) {
                    sty.put("script", if (t.length > 400000) t.substring(0, 400000) else t)
                    writeSrcArr(listToArr(list))
                    refresh()
                    try { NativeSetEngine.push() } catch (_: Exception) {}
                }
            } catch (_: Exception) {
            }
        }
    }

    /** 开机入口：播种/校正→刷配置→脚本拉新 */
    fun bootstrap() {
        ensureBootstrapped()
        refresh()
        refreshStyScript()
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
    fun platformsOf(s: JSONObject): JSONArray {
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
