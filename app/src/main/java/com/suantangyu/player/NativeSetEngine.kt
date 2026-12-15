package com.suantangyu.player

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/**
 * 3.107.0：设置本地化（删加载第十批）——快照组装与全部动作从数据页
 * __aqSetPush/__aqSetAction 搬进壳：分段表文案逐字抄网页 SEG_TABLE，
 * 值一律读 NativeStorage；AI 配置/选模型/编辑音源/在线导入/检查更新/
 * 后台日志六弹窗状态机原生持有（字段与网页 _setState 同构），数据源
 * 分别是 NativeAi、NativeStorage 的 aq_sources、壳版本端点与壳日志
 * 文件（经 BaoBridge.getEngineLog/getScriptLog 同源读法）。脚本日志
 * 显示清洗 cleanScriptLogLines 逐行移植——显示规矩以 cheng 同意的
 * 为准（段头＋段尾＋中间失败、重复收 ×N），原始文件一律不动。
 */
object NativeSetEngine {

    private val mainHandler = Handler(Looper.getMainLooper())

    fun owns(): Boolean = MainActivity.instance?.webDataMode == true

    // —— 弹窗状态（照网页 _setState） ——
    @Volatile private var overlay: String = ""

    private class AiState {
        var proto: String = "openai"
        var url: String = ""
        var key: String = ""
        var model: String = ""
        var urlPh: String = "API地址，如：https://api.deepseek.com/v1"
        var hint: String = ""
        var busy: Boolean = false
        var models: List<String> = emptyList()
    }

    private val aiState = AiState()

    @Volatile private var aiBlockKind: String = ""
    @Volatile private var aiBlockUntil: Long = 0L

    private class SrcEdState {
        var mode: String = "edit"
        var idx: Int = -1
        var name: String = ""
        var url: String = ""
        var plats: List<String> = emptyList()
    }

    @Volatile private var srcEd: SrcEdState? = null

    @Volatile private var updVer: String = ""
    @Volatile private var updUrl: String = ""
    @Volatile private var updTag: String = ""
    @Volatile private var updChecking: Boolean = false

    @Volatile private var bgSeg: String = "all"
    @Volatile private var bgLogText: String = ""

    @Volatile private var srcAddPending: Boolean = false

    private val PROTO_HINTS = mapOf(
        "openai" to "https://api.deepseek.com/v1",
        "anthropic" to "https://api.anthropic.com/v1",
        "gemini" to "https://generativelanguage.googleapis.com/v1beta"
    )

    private val PLATFORM_LABEL = mapOf(
        "qq" to "QQ", "netease" to "网易", "kugou" to "酷狗",
        "kuwo" to "酷我", "migu" to "咪咕"
    )

    private val Q_LEVELS = listOf("128k", "320k", "flac", "hires", "master")
    private val ALL_PLATS = listOf("qq", "netease", "kugou", "kuwo", "migu")

    private fun toast(msg: String) {
        val act = MainActivity.instance ?: return
        act.runOnUiThread {
            try {
                Toast.makeText(act, msg, Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
            }
        }
    }

    // —— 分段表（文案逐字抄网页 SEG_TABLE） ——
    private data class SegDef(
        val id: String, val label: String, val hint: String,
        val opts: List<Pair<String, String>>
    )

    private val SEG_TABLE = listOf(
        SegDef("segQ", "音质", "选母带需音源能出 AI00；仅启用可用源",
            listOf("128k" to "标准", "192k" to "较高", "320k" to "高品", "flac" to "无损", "hires" to "Hi-Res", "master" to "母带")),
        SegDef("segAutoQ", "音质自动降级", "取不到或播失败时自动降到下一档音质",
            listOf("1" to "开", "0" to "关")),
        SegDef("segTheme", "外观", "浅色 / 暗色 / 跟随系统 / 自动（18:00–06:00 暗色）",
            listOf("light" to "浅色", "dark" to "暗色", "system" to "系统", "auto" to "自动")),
        SegDef("segThemeColor", "主题颜色", "绯红 / 金橙 / 堇紫 / 翠绿 / 蔚蓝",
            listOf("red" to "绯红", "orange" to "金橙", "purple" to "堇紫", "green" to "翠绿", "blue" to "蔚蓝")),
        SegDef("segDockStyle", "Dock样式", "琉璃光 / 网易风 / 黑胶盘",
            listOf("liuli" to "琉璃光", "netease" to "网易风", "heijiao" to "黑胶盘")),
        SegDef("segNpStyle", "播放页样式", "经典卡片 / 沉浸海报（取色融合）",
            listOf("classic" to "经典", "immersive" to "沉浸")),
        SegDef("segNpSeek", "进度条样式", "普通 / 心率 / 星轨 / 波浪",
            listOf("bar" to "普通", "heart" to "心率", "orbit" to "星轨", "wave" to "波浪")),
        SegDef("segLikeFx", "红心动效", "点亮喜欢时播放的小动画",
            listOf("off" to "普通", "fish" to "金鱼", "duck" to "笨鸟", "blobs" to "彩团", "frog2" to "青蛙")),
        SegDef("segHomeFull", "首页全屏", "FongMi 融合模式：隐藏原生顶/底栏，用安全区避让（仅 edge/immersive）",
            listOf("1" to "开启", "0" to "关闭")),
        SegDef("segAutoPlay", "自动播放", "点「关闭」不自动播 · 点其他项即开启并播该板块",
            listOf("off" to "关闭", "guess" to "猜你喜欢", "rec" to "为你推荐", "playlist" to "随机歌单", "rank" to "随机榜单"))
    )

    private fun segValue(id: String): String {
        return try {
            when (id) {
                "segQ" -> NativeStorage.get("aq_q")?.ifEmpty { "flac" } ?: "flac"
                "segAutoQ" -> if ((NativeStorage.get("aq_auto_q") ?: "1") != "0") "1" else "0"
                "segTheme" -> NativeStorage.get("aq_theme") ?: "light"
                "segThemeColor" -> NativeStorage.get("aq_theme_color") ?: "red"
                "segDockStyle" -> NativeStorage.get("aq_dock_style") ?: "netease"
                "segNpStyle" -> NativeStorage.get("aq_np_style") ?: "classic"
                "segNpSeek" -> (NativeStorage.get("aq_np_seek") ?: "orbit").let { if (it == "glow") "wave" else it }
                "segLikeFx" -> {
                    val fx = NativeStorage.get("aq_like_fx") ?: "fish"
                    if (fx in listOf("off", "fish", "duck", "blobs", "frog2")) fx else "fish"
                }
                "segHomeFull" -> if (NativeStorage.get("aq_home_full") == "1") "1" else "0"
                "segAutoPlay" -> if (NativeStorage.get("aq_resume") == "1") {
                    NativeStorage.get("aq_auto_src") ?: "guess"
                } else "off"
                else -> ""
            }
        } catch (_: Exception) {
            ""
        }
    }

    // —— 音源名单（aq_sources 原始对象，含测试结果字段） ——
    private fun readSources(): ArrayList<JSONObject> {
        val out = ArrayList<JSONObject>()
        try {
            val raw = NativeStorage.get("aq_sources") ?: return out
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { out.add(it) }
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun saveSources(list: List<JSONObject>) {
        try {
            val arr = JSONArray()
            for (s in list) {
                s.remove("_testing")
                s.remove("_testToken")
                arr.put(s)
            }
            NativeStorage.set("aq_sources", arr.toString())
        } catch (_: Exception) {
        }
        try { NativeSources.refresh() } catch (_: Exception) {}
    }

    private fun platsList(src: JSONObject): List<String> {
        val out = ArrayList<String>()
        val arr = NativeSources.platformsOf(src)
        for (i in 0 until arr.length()) {
            val v = arr.optString(i)
            if (v.isNotEmpty()) out.add(v)
        }
        return out
    }

    // —— 快照（照 buildSet） ——
    fun buildSnapshot(): String {
        val st = JSONObject()
        st.put("v", 1)
        val segs = JSONArray()
        for (t in SEG_TABLE) {
            val g = JSONObject()
            g.put("id", t.id)
            g.put("label", t.label)
            g.put("hint", t.hint)
            val opts = JSONArray()
            for ((v, tx) in t.opts) {
                opts.put(JSONObject().put("v", v).put("t", tx))
            }
            g.put("opts", opts)
            g.put("val", segValue(t.id))
            segs.put(g)
        }
        st.put("segs", segs)
        val blk = if (System.currentTimeMillis() < aiBlockUntil) aiBlockKind else ""
        val ai = JSONObject()
        ai.put("config", if (NativeAi.configured()) "已配置" else "未配置")
        ai.put("rec", if (blk == "rec") "先配置" else if (NativeAi.isOn()) "开" else "关")
        ai.put("story", if (blk == "story") "先配置" else if (NativeAi.storyOn()) "开" else "关")
        ai.put("search", if (blk == "search") "先配置" else if (NativeAi.searchOn()) "开" else "关")
        st.put("ai", ai)
        val srcArr = JSONArray()
        for (src in readSources()) {
            val o = JSONObject()
            o.put("name", src.optString("name"))
            o.put("enabled", src.optBoolean("enabled", false))
            o.put("builtin", src.optBoolean("builtin", false))
            val testing = src.optBoolean("_testing", false)
            o.put("testing", testing)
            var plats = platsList(src)
            if (plats.isEmpty()) plats = listOf("qq")
            val platmap = src.optJSONObject("_platmap")
            val pchips = JSONArray()
            for (pl in plats) {
                val c = JSONObject()
                c.put("t", PLATFORM_LABEL[pl] ?: pl)
                val pst = platmap?.let { if (it.has(pl)) it.optBoolean(pl) else null }
                c.put("st", when {
                    pst == true -> "ok"
                    pst == false -> "fail"
                    testing -> "testing"
                    else -> ""
                })
                pchips.put(c)
            }
            o.put("plats", pchips)
            val qchips = JSONArray()
            var sideText = ""
            val qmap = src.optJSONObject("_qmap")
            if (qmap != null) {
                for (q in Q_LEVELS) {
                    val c = JSONObject()
                    c.put("t", q)
                    val qst = if (qmap.has(q)) qmap.optBoolean(q) else null
                    c.put("st", when {
                        qst == true -> "ok"
                        qst == false -> "fail"
                        testing -> "testing"
                        else -> ""
                    })
                    qchips.put(c)
                }
            } else if (testing) {
                qchips.put(JSONObject().put("t", "测试中…").put("st", "testing"))
            } else {
                sideText = "未测"
            }
            o.put("quals", qchips)
            o.put("sideText", sideText)
            srcArr.put(o)
        }
        st.put("sources", srcArr)
        st.put("addPlats", JSONArray())
        st.put("addName", "")
        st.put("addUrl", "")
        st.put("ver", BuildConfig.VERSION_NAME)
        st.put("disclaimer", "本项目基于宝宝巴士的Apple Music风格音乐聚合二开，同时参考众多大佬的各类播放器功能，仅限个人学习与技术研究使用，严禁用于商业目的。")
        st.put("bgLog", true)
        st.put("overlay", overlay)
        val pop: JSONObject? = when (overlay) {
            "aiConfig", "aiModel" -> {
                val p = JSONObject()
                p.put("proto", aiState.proto)
                p.put("url", aiState.url)
                p.put("key", aiState.key)
                p.put("model", aiState.model)
                p.put("urlPh", aiState.urlPh)
                p.put("hint", aiState.hint)
                p.put("busy", aiState.busy)
                if (overlay == "aiModel") {
                    val ma = JSONArray()
                    for (m in aiState.models) ma.put(m)
                    p.put("models", ma)
                }
                p
            }
            "srcEditor" -> {
                val se = srcEd
                if (se == null) null else {
                    val p = JSONObject()
                    p.put("mode", se.mode)
                    p.put("name", se.name)
                    p.put("url", se.url)
                    val pa = JSONArray()
                    for (x in se.plats) pa.put(x)
                    p.put("plats", pa)
                    p
                }
            }
            "update" -> JSONObject().put("ver", updVer)
            "bgLog" -> {
                val p = JSONObject()
                p.put("seg", bgSeg)
                val la = JSONArray()
                for (l in bgLines()) la.put(l)
                p.put("lines", la)
                p
            }
            else -> null
        }
        if (pop == null) st.put("pop", JSONObject.NULL) else st.put("pop", pop)
        return st.toString()
    }

    fun push() {
        if (!owns()) return
        val json = buildSnapshot()
        mainHandler.post {
            try {
                NativeSetStore.parse(json)
            } catch (_: Exception) {
            }
        }
    }

    fun onStorageChanged(key: String) {
        // aq_q：播放页音质卡改档后设置页立刻跟随显示
        if (key == "aq_sources" || key == "aq_q") push()
    }

    // —— AI 配置弹窗（照 __aqAiOps/flows） ——
    private fun fillAiState() {
        aiState.proto = NativeStorage.get("aq_ai_proto") ?: "openai"
        aiState.url = NativeStorage.get("aq_ai_url") ?: ""
        aiState.key = NativeStorage.get("aq_ai_key") ?: ""
        aiState.model = NativeStorage.get("aq_ai_model") ?: ""
        if (aiState.url.isEmpty()) {
            PROTO_HINTS[aiState.proto]?.let {
                aiState.urlPh = "API地址，如：$it"
            }
        }
    }

    private fun persistAiInputs() {
        NativeStorage.set("aq_ai_url", aiState.url.trim())
        NativeStorage.set("aq_ai_key", aiState.key.trim())
        NativeStorage.set("aq_ai_model", aiState.model.trim())
    }

    private fun hintOk(msg: String) {
        aiState.hint = msg
        push()
        mainHandler.postDelayed({
            if (aiState.hint == msg) {
                aiState.hint = ""
                push()
            }
        }, 3000)
    }

    private fun hintSet(msg: String) {
        aiState.hint = msg
        push()
    }

    private fun applyCfg(a: String) {
        try {
            val cfg = JSONObject(a)
            if (cfg.has("url") && !cfg.isNull("url")) aiState.url = cfg.optString("url")
            if (cfg.has("key") && !cfg.isNull("key")) aiState.key = cfg.optString("key")
            if (cfg.has("model") && !cfg.isNull("model")) aiState.model = cfg.optString("model")
        } catch (_: Exception) {
        }
    }

    private fun openAiConfig() {
        fillAiState()
        aiState.hint = ""
        overlay = "aiConfig"
        push()
    }

    private fun toggleAi(kind: String) {
        when (kind) {
            "config" -> {
                openAiConfig()
                return
            }
            "rec", "story", "search" -> {
                val cur = when (kind) {
                    "rec" -> NativeAi.isOn()
                    "story" -> NativeAi.storyOn()
                    else -> NativeAi.searchOn()
                }
                val on = !cur
                if (on && !NativeAi.configured()) {
                    aiBlockKind = kind
                    aiBlockUntil = System.currentTimeMillis() + 3000
                    push()
                    mainHandler.postDelayed({ push() }, 3100)
                    return
                }
                val key = when (kind) {
                    "rec" -> "aq_ai_on"
                    "story" -> "aq_story_on"
                    else -> "aq_ai_search"
                }
                NativeStorage.set(key, if (on) "1" else "0")
                if (kind == "rec") {
                    try { NativeHomeEngine.reloadAi() } catch (_: Exception) {}
                }
                if (kind == "story") {
                    NativePlayerStore.storyOn = on
                }
                if (kind == "search") {
                    try { NativeSearchEngine.refreshAiFlags() } catch (_: Exception) {}
                }
                push()
            }
        }
    }

    // —— 后台日志（照 bgLogLines；数据读壳日志文件同源） ——
    private val BG_KEY_WORDS = listOf(
        "播放出错", "出错跳过", "断播点", "按名找回档案", "报错回链",
        "回链成功", "回链无果", "无描述符", "批次完成"
    )

    private fun bgLines(): List<String> {
        if (bgSeg == "script") {
            val text = try {
                BaoBridge.instance?.getScriptLog() ?: ""
            } catch (_: Exception) {
                ""
            }
            val raw = if (text.isEmpty()) emptyList() else text.split("\n")
            if (raw.isEmpty()) {
                return listOf("暂无日志。播放音乐后，脚本解析会显示在这里。")
            }
            val out = cleanScriptLogLines(raw)
            if (out.isEmpty()) {
                return listOf("本段无可显示内容，原始日志未动，复制全部可取全量。")
            }
            return out
        }
        var lines: List<String> =
            if (bgLogText.isEmpty()) emptyList() else bgLogText.split("\n")
        if (bgSeg == "key") {
            lines = lines.filter { l -> BG_KEY_WORDS.any { l.contains(it) } }
        }
        if (lines.isEmpty()) {
            return listOf(if (bgSeg == "key") "暂无关键行。" else "暂无日志。")
        }
        return lines
    }

    /** 照网页 cleanScriptLogLines 逐行移植（显示规矩见文件头注释） */
    private fun cleanScriptLogLines(lines: List<String>): List<String> {
        fun stripTs(ln: String): String =
            ln.replace(Regex("^\\d{2}:\\d{2}:\\d{2}\\s*"), "")
        val head = Regex("▶\\s*播放[:：]")
        val tailRe = Regex("[▶✓✗]\\s*解析(成功|失败)")
        fun keepMiddle(ln: String): Boolean {
            val b = stripTs(ln)
            if (tailRe.containsMatchIn(b)) return true
            if (b.contains("解析报错")) return false
            if (b.contains("请求") && b.contains("http")) return false
            if (b.contains("使用接口")) return false
            if (b.startsWith("[")) return b.contains("失败")
            if (b.startsWith("引擎：")) return true
            return false
        }
        fun dedupeMid(list: List<String>): List<String> {
            val counts = LinkedHashMap<String, Int>()
            for (item in list) {
                val t = stripTs(item)
                counts[t] = (counts[t] ?: 0) + 1
            }
            return counts.entries.map { (t, n) -> if (n > 1) "$t ×$n" else t }
        }
        val segs = ArrayList<List<String>>()
        var cur: ArrayList<String>? = null
        for (ln in lines) {
            if (head.containsMatchIn(stripTs(ln))) {
                cur?.let { segs.add(it) }
                cur = arrayListOf(ln)
            } else {
                cur?.add(ln)
            }
        }
        cur?.let { segs.add(it) }
        val kept = ArrayList<List<String>>()
        for (j in segs.indices) {
            if (j + 1 < segs.size && stripTs(segs[j][0]) == stripTs(segs[j + 1][0])) continue
            kept.add(segs[j])
        }
        val out = ArrayList<String>()
        for (k in kept.size - 1 downTo 0) {
            val s = kept[k]
            if (s.isEmpty()) continue
            var tail: String? = null
            val mid = ArrayList<String>()
            for (m in 1 until s.size) {
                if (m == s.size - 1 && tailRe.containsMatchIn(stripTs(s[m]))) {
                    tail = stripTs(s[m])
                    continue
                }
                if (keepMiddle(s[m])) mid.add(s[m])
            }
            out.add(s[0])
            out.addAll(dedupeMid(mid))
            tail?.let { out.add(it) }
        }
        return out
    }

    // —— 检查更新（照 aqCheckUpdate/aqUpdGo） ——
    private fun cmpVer(a: String, b: String): Int {
        val pa = a.split(".")
        val pb = b.split(".")
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = (pa.getOrNull(i) ?: "0").toIntOrNull() ?: 0
            val y = (pb.getOrNull(i) ?: "0").toIntOrNull() ?: 0
            if (x != y) return if (x < y) -1 else 1
        }
        return 0
    }

    private fun checkUpdate() {
        if (updChecking) return
        updChecking = true
        AqData.io.execute {
            try {
                val raw = LxHttp.raw(
                    "https://m.858600.xyz/api/shell-release", "GET",
                    emptyMap(), null, 30
                )
                if (raw.status in 200..299) {
                    val j = JSONObject(raw.bodyText)
                    val tag = (j.optString("tag_name")).removePrefix("v")
                    val ver = tag.split("-")[0]
                    if (ver.isNotEmpty() && cmpVer(ver, BuildConfig.VERSION_NAME) > 0) {
                        updVer = ver
                        updUrl = j.optString("html_url")
                        updTag = j.optString("tag_name")
                        overlay = "update"
                        push()
                    }
                }
            } catch (_: Exception) {
            } finally {
                updChecking = false
            }
        }
    }

    // —— 音源导入（照 fetchJsScript/doOnlineImport/importLocalScriptText） ——
    private fun fetchJsScript(url: String): String {
        val u = url.trim()
        if (u.isEmpty()) throw Exception("empty url")
        try {
            val raw = LxHttp.raw(u, "GET", emptyMap(), null, 30)
            if (raw.status in 200..299 && raw.bodyText.length > 20) return raw.bodyText
        } catch (_: Exception) {
        }
        val enc = java.net.URLEncoder.encode(u, "UTF-8")
        val proxies = listOf(
            "https://api.allorigins.win/raw?url=$enc",
            "https://api.codetabs.com/v1/proxy?quest=$enc"
        )
        for (p in proxies) {
            try {
                val raw = LxHttp.raw(p, "GET", emptyMap(), null, 30)
                if (raw.status in 200..299 && raw.bodyText.length > 20) return raw.bodyText
            } catch (_: Exception) {
            }
        }
        throw Exception("fetch failed")
    }

    private fun extractApiUrl(script: String): String {
        val m1 = Regex(
            "https?://[a-zA-Z0-9._\\-:/]+(?:lxmusic|yuafeng|music|api)[a-zA-Z0-9._\\-:/]*",
            RegexOption.IGNORE_CASE
        ).find(script)
        val m = m1 ?: Regex("https?://[a-zA-Z0-9._\\-:/]+").find(script)
        return (m?.value ?: "").trimEnd('/')
    }

    private fun doOnlineImport(name: String, plats: List<String>, jsUrl: String) {
        if (srcAddPending) return
        srcAddPending = true
        AqData.io.execute {
            try {
                var script = fetchJsScript(jsUrl)
                if (script.length > 400000) script = script.substring(0, 400000)
                val list = readSources()
                val ex = list.firstOrNull {
                    it.optString("name") == name && it.optString("type") == "js"
                }
                if (ex != null) {
                    ex.put("jsUrl", jsUrl)
                    ex.put("script", script)
                    val pa = JSONArray()
                    for (p in plats) pa.put(p)
                    ex.put("platforms", pa)
                    ex.put("enabled", true)
                } else {
                    val item = JSONObject()
                    item.put("id", "custom_" + System.currentTimeMillis())
                    item.put("name", name)
                    item.put("platform", plats.firstOrNull() ?: "")
                    val pa = JSONArray()
                    for (p in plats) pa.put(p)
                    item.put("platforms", pa)
                    item.put("type", "js")
                    item.put("jsUrl", jsUrl)
                    item.put("url", extractApiUrl(script))
                    item.put("script", script)
                    item.put("enabled", true)
                    item.put("builtin", false)
                    list.add(item)
                }
                saveSources(list)
                srcEd = null
                overlay = ""
                push()
                toast("已导入：" + name + "（" + Math.round(script.length / 1024.0) + " KB）")
            } catch (_: Exception) {
                toast("导入失败，请检查地址或跨域")
            } finally {
                srcAddPending = false
            }
        }
    }

    /** 本地文件导入（BaoBridge.onScriptFilePicked 在数据模式转交） */
    fun importLocalScriptText(text: String, fileName: String) {
        if (!owns()) return
        try {
            var script = text
            if (script.length < 50) {
                toast("文件太短，不像音源脚本")
                return
            }
            if (script.length > 400000) {
                toast("文件过大，已截取前 400KB")
                script = script.substring(0, 400000)
            }
            val name = fileName.ifEmpty { "本地音源" }.replace(Regex("\\.js$", RegexOption.IGNORE_CASE), "")
            val plats = ALL_PLATS
            val list = readSources()
            val ex = list.firstOrNull {
                it.optString("name") == name && it.optString("type") == "js"
            }
            if (ex != null) {
                ex.put("script", script)
                ex.put("fromFile", fileName)
                val pa = JSONArray()
                for (p in plats) pa.put(p)
                ex.put("platforms", pa)
                ex.put("enabled", true)
            } else {
                val item = JSONObject()
                item.put("id", "src_" + System.currentTimeMillis())
                item.put("name", name)
                val pa = JSONArray()
                for (p in plats) pa.put(p)
                item.put("platforms", pa)
                item.put("type", "js")
                item.put("jsUrl", "")
                item.put("url", extractApiUrl(script))
                item.put("script", script)
                item.put("enabled", true)
                item.put("builtin", false)
                item.put("fromFile", fileName)
                list.add(item)
            }
            saveSources(list)
            push()
            toast("已导入本地音源：" + name)
        } catch (_: Exception) {
            toast("本地导入失败")
        }
    }

    // —— 分段动作（照 __aqSegSet） ——
    private fun segSet(id: String, v: String) {
        when (id) {
            "segQ" -> {
                NativeStorage.set("aq_q", v)
                try { NativeSources.refresh() } catch (_: Exception) {}
                toast("音质：" + NativeTheme.qLabel(v))
            }
            "segAutoQ" -> {
                NativeStorage.set("aq_auto_q", if (v == "1") "1" else "0")
                try { NativeSources.refresh() } catch (_: Exception) {}
                toast(if (v == "1") "已开启音质自动降级" else "已关闭音质自动降级")
            }
            "segTheme" -> {
                NativeStorage.set("aq_theme", v)
                try { NativeDockSync.apply() } catch (_: Exception) {}
            }
            "segThemeColor" -> {
                NativeStorage.set("aq_theme_color", v)
                try { NativeDockSync.apply() } catch (_: Exception) {}
            }
            "segDockStyle" -> {
                NativeStorage.set("aq_dock_style", v)
                try { NativeDockSync.apply() } catch (_: Exception) {}
            }
            "segNpStyle" -> {
                val s = if (v == "immersive") "immersive" else "classic"
                NativeStorage.set("aq_np_style", s)
                NativePlayerStore.npStyle = s
                toast(if (s == "immersive") "播放页：沉浸模式" else "播放页：经典模式")
            }
            "segNpSeek" -> {
                val s = if (v in listOf("bar", "heart", "orbit", "wave")) v else "orbit"
                NativeStorage.set("aq_np_seek", s)
                NativePlayerStore.seekStyle = s
                val lab = mapOf("bar" to "普通", "heart" to "心率", "orbit" to "星轨", "wave" to "波浪")
                toast("进度条：" + (lab[s] ?: s))
            }
            "segLikeFx" -> {
                NativeStorage.set("aq_like_fx", v.ifEmpty { "fish" })
            }
            "segHomeFull" -> {
                NativeStorage.set("aq_home_full", if (v == "1") "1" else "0")
                toast(if (v == "1") "首页全屏：开启（edge）" else "首页全屏：关闭（normal）")
            }
            "segAutoPlay" -> {
                if (v == "off") {
                    NativeStorage.set("aq_resume", "0")
                } else {
                    val s = if (v in listOf("guess", "rec", "playlist", "rank")) v else "guess"
                    NativeStorage.set("aq_resume", "1")
                    NativeStorage.set("aq_auto_src", s)
                }
            }
        }
        push()
    }

    // —— 动作总入口（照 __aqSetAction；返回 true 表示已接管） ——
    fun action(act: String, a: String, b: String): Boolean {
        if (!owns()) return false
        when (act) {
            "seg" -> {
                segSet(a, b)
                return true
            }
            "ai" -> {
                toggleAi(a)
                return true
            }
            "aiProto" -> {
                NativeStorage.set("aq_ai_proto", a)
                aiState.proto = a
                if (aiState.url.isEmpty()) {
                    PROTO_HINTS[a]?.let { aiState.urlPh = "API地址，如：$it" }
                }
                push()
                return true
            }
            "aiSave", "aiTest", "aiGen", "aiModels" -> {
                applyCfg(a)
                when (act) {
                    "aiSave" -> {
                        persistAiInputs()
                        overlay = ""
                        push()
                    }
                    "aiTest" -> {
                        persistAiInputs()
                        hintSet("测试中…")
                        NativeAi.io.execute {
                            try {
                                NativeAi.testConnection()
                                hintOk("连接成功 ✓")
                            } catch (e: Exception) {
                                hintOk("连接失败: " + (e.message ?: e.toString()))
                            }
                        }
                    }
                    "aiGen" -> {
                        persistAiInputs()
                        if (NativeAi.configured()) {
                            hintOk("AI服务已启用 ✓")
                        } else {
                            hintOk("请填写完整：API地址、API Key、模型")
                        }
                    }
                    "aiModels" -> {
                        persistAiInputs()
                        val url = NativeStorage.get("aq_ai_url") ?: ""
                        val key = NativeStorage.get("aq_ai_key") ?: ""
                        if (url.isEmpty() || key.isEmpty()) {
                            hintOk("请先填写 API 地址和 API Key")
                        } else {
                            aiState.busy = true
                            push()
                            NativeAi.io.execute {
                                try {
                                    val models = NativeAi.listModels()
                                    if (models.isEmpty()) {
                                        hintSet("未获取到模型，请检查地址/Key/协议")
                                    } else {
                                        aiState.models = models
                                        overlay = "aiModel"
                                    }
                                } catch (e: Exception) {
                                    hintSet("获取失败: " + (e.message ?: e.toString()))
                                } finally {
                                    aiState.busy = false
                                    push()
                                }
                            }
                        }
                    }
                }
                return true
            }
            "aiPick" -> {
                aiState.model = a
                persistAiInputs()
                overlay = "aiConfig"
                push()
                return true
            }
            "aiClose" -> {
                if (overlay == "aiConfig") overlay = ""
                push()
                return true
            }
            "aiModelClose" -> {
                if (overlay == "aiModel") overlay = "aiConfig"
                push()
                return true
            }
            "src" -> {
                val idx = a.toIntOrNull() ?: 0
                val list = readSources()
                val src = list.getOrNull(idx) ?: return true
                when (b) {
                    "switch" -> {
                        src.put("enabled", !src.optBoolean("enabled", false))
                        saveSources(list)
                        val n = list.count { it.optBoolean("enabled", false) }
                        toast(
                            if (src.optBoolean("enabled")) {
                                "已启用 " + src.optString("name") + " · 立即生效（当前 " + n + " 个源）"
                            } else {
                                "已禁用 " + src.optString("name") + " · 立即生效，播放不再使用"
                            }
                        )
                        push()
                    }
                    "edit" -> {
                        val se = SrcEdState()
                        se.mode = "edit"
                        se.idx = idx
                        se.name = src.optString("name")
                        se.url = src.optString("jsUrl").ifEmpty { src.optString("url") }
                        var plats = platsList(src)
                        se.plats = plats
                        srcEd = se
                        overlay = "srcEditor"
                        push()
                    }
                    "del" -> {
                        list.removeAt(idx)
                        saveSources(list)
                        push()
                    }
                    "up" -> {
                        if (idx > 0) {
                            val t = list[idx - 1]
                            list[idx - 1] = list[idx]
                            list[idx] = t
                            saveSources(list)
                            push()
                        }
                    }
                    // "test" 由 MainActivity 先行 NativeSrcTest 处理
                    else -> return false
                }
                return true
            }
            "srcImport" -> {
                val se = SrcEdState()
                se.mode = "import"
                se.idx = -1
                se.name = ""
                se.url = ""
                se.plats = ALL_PLATS
                srcEd = se
                overlay = "srcEditor"
                push()
                return true
            }
            "srcSave" -> {
                try {
                    val cfg = JSONObject(a)
                    val name = cfg.optString("name").trim()
                    val url = cfg.optString("url").trim()
                    val plats = ArrayList<String>()
                    val pa = cfg.optJSONArray("plats")
                    if (pa != null) for (i in 0 until pa.length()) plats.add(pa.optString(i))
                    val se = srcEd
                    if (se != null) {
                        se.name = name
                        se.url = url
                        se.plats = plats
                    }
                    if (name.isEmpty()) {
                        toast("请填写名称")
                        return true
                    }
                    if (plats.isEmpty()) {
                        toast("请至少选一个平台")
                        return true
                    }
                    val i = se?.idx ?: -1
                    if (i == -1) {
                        if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(url)) {
                            toast("请填写有效的地址（https://…）")
                            return true
                        }
                        doOnlineImport(name, plats, url)
                        return true
                    }
                    val list = readSources()
                    val item = list.getOrNull(i)
                    if (item == null) {
                        srcEd = null
                        overlay = ""
                        push()
                        return true
                    }
                    item.put("name", name)
                    val parr = JSONArray()
                    for (p in plats) parr.put(p)
                    item.put("platforms", parr)
                    item.put("platform", plats.firstOrNull() ?: "")
                    if (url.isNotEmpty()) {
                        if (Regex("\\.js(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(url) ||
                            url.contains("script", ignoreCase = true)
                        ) {
                            item.put("jsUrl", url)
                        } else {
                            item.put("url", url.trimEnd('/'))
                        }
                    }
                    saveSources(list)
                    srcEd = null
                    overlay = ""
                    push()
                    toast("已保存音源：" + name)
                } catch (_: Exception) {
                }
                return true
            }
            "srcCancel" -> {
                srcEd = null
                if (overlay == "srcEditor") overlay = ""
                push()
                return true
            }
            "log" -> {
                bgLogText = try {
                    BaoBridge.instance?.getEngineLog() ?: ""
                } catch (_: Exception) {
                    ""
                }
                bgSeg = "all"
                overlay = "bgLog"
                push()
                return true
            }
            "bgSeg" -> {
                bgSeg = a
                push()
                return true
            }
            "bgClose" -> {
                if (overlay == "bgLog") overlay = ""
                push()
                return true
            }
            "checkUpdate" -> {
                checkUpdate()
                return true
            }
            "updGo" -> {
                val u = updUrl
                val tag = updTag
                overlay = ""
                updVer = ""
                updUrl = ""
                updTag = ""
                push()
                try {
                    if (tag.isNotEmpty()) {
                        BaoBridge.instance?.downloadAndInstall(
                            "https://gh-proxy.com/https://github.com/suantangy/suantangyu-shell/releases/download/" + tag + "/app-debug.apk",
                            u
                        )
                    } else if (u.isNotEmpty()) {
                        BaoBridge.instance?.openExternalUrl(u)
                    }
                } catch (_: Exception) {
                }
                return true
            }
            "updCancel" -> {
                overlay = ""
                updVer = ""
                updUrl = ""
                updTag = ""
                push()
                return true
            }
        }
        return false
    }
}
