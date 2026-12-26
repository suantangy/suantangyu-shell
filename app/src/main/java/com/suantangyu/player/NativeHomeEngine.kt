package com.suantangyu.player

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * 3.99.0：原生主页引擎——数据本地化第二批（主页数据）。
 * 逐函数移植网页 1_222 的主页数据层（榜单总表/新歌首发/热门每日/
 * 为你推荐/猜你喜欢/听歌雷达/频道/主页歌单），快照形状与网页
 * __aqHomePush 一字不差，仍喂 NativeHomeStore.parse，UI 零改动。
 *
 * 接管条件：数据页在场（webDataMode）。AI 推荐卡（duo.ai）仍归网页
 * ——网页推送被拦截时只收割 duo.ai 与 plat/dark，其余字段由本引擎
 * 推送。热门每日的持久化改存壳内 SharedPreferences（键与网页
 * aq_hot_daily_<平台> 同名同义，网页版保留自己的一份）。
 * 榜单/歌单点开详情在本批仍回交网页（1_223 的无下标入口），详情
 * 数据本地化是下一批。频道续播上下文（_channelPlayCtx）未移植：
 * 频道队列 80 首播完不自动续页。
 */
object NativeHomeEngine {

    private val io = Executors.newCachedThreadPool()
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    @Volatile var appCtx: Context? = null
    @Volatile var booted = false
    @Volatile var loadGen = 0

    // 网页推送收割（拦截时保留这三样）
    @Volatile var webDark = false
    @Volatile var webAiDuo: JSONObject? = null

    // 3.104.0：AI 智能推荐卡原生状态（生成归 NativeAiRec）
    @Volatile var aiList: List<JSONObject> = emptyList()
    @Volatile var aiSlides: List<JSONObject> = emptyList()
    @Volatile var aiIdx = 0
    @Volatile var aiSong: JSONObject? = null
    @Volatile var aiPainted = false
    @Volatile var aiGen = 0

    // 状态（对应网页 S_guessSong/S_radarPool/homeRankPool 等）
    @Volatile var guessList: List<JSONObject> = emptyList()
    @Volatile var radarList: List<JSONObject> = emptyList()
    @Volatile var guessPool: List<JSONObject> = emptyList()
    @Volatile var radarPool: List<JSONObject> = emptyList()
    @Volatile var guessSlides: List<JSONObject> = emptyList()
    @Volatile var radarSlides: List<JSONObject> = emptyList()
    @Volatile var guessIdx = 0
    @Volatile var radarIdx = 0
    @Volatile var guessPainted = false
    @Volatile var radarPainted = false
    @Volatile var guessSong: JSONObject? = null
    @Volatile var radarSong: JSONObject? = null
    @Volatile var recList: List<JSONObject> = emptyList()
    @Volatile var nsList: List<JSONObject> = emptyList()
    @Volatile var nsMsg = "新歌首发暂不可用"
    @Volatile var hotSongs: List<JSONObject> = emptyList()
    @Volatile var aiMusicList: List<JSONObject> = emptyList()
    @Volatile var singerList: List<JSONObject> = emptyList()
    @Volatile var hotWin: List<JSONObject> = emptyList()
    @Volatile var rankPool: List<JSONObject> = emptyList()
    @Volatile var rankShown: List<JSONObject> = emptyList()
    @Volatile var rankMsg = "加载榜单…"
    @Volatile var chView = "channel"
    @Volatile var channels: List<JSONObject> = themeChannelsAll().take(9)
    @Volatile var homePlaylists: List<JSONObject>? = null
    @Volatile var plMsg = ""

    fun owns(): Boolean {
        val act = MainActivity.instance ?: return false
        return act.webDataMode
    }

    fun themeChannelsAll(): List<JSONObject> {
        val raw = listOf(
            arrayOf("热歌", "热歌", "热歌榜", "#FF5C8A", "#E8356A"),
            arrayOf("网络流行", "流行", "网络流行", "#7B5CFF", "#B14DFF"),
            arrayOf("情歌", "情歌", "情歌", "#FF6B9D", "#E8457A"),
            arrayOf("KTV必点", "KTV", "KTV必点", "#5B7CFF", "#3D5BDB"),
            arrayOf("经典", "经典", "经典老歌", "#2C3E6B", "#1A1F3A"),
            arrayOf("摇滚", "摇滚", "摇滚", "#E85A4A", "#B83020"),
            arrayOf("古风", "古风", "古风", "#C4A46A", "#8A7040"),
            arrayOf("官方", "官方", "官方歌单", "#31C27C", "#1A9E5C"),
            arrayOf("民谣", "民谣", "民谣", "#E8A838", "#C47A18"),
            arrayOf("电子", "电子", "电子音乐", "#00C2C7", "#008A9A"),
            arrayOf("说唱", "说唱", "华语说唱", "#FF8A3D", "#E05A10"),
            arrayOf("轻音乐", "轻音", "轻音乐", "#6BCB77", "#3A9B5A"),
            arrayOf("粤语", "粤语", "粤语金曲", "#F7B731", "#D4920A"),
            arrayOf("日语", "日语", "日语流行", "#FF6B81", "#D63A55"),
            arrayOf("韩语", "韩语", "韩语流行", "#A55EEA", "#7B2CBF"),
            arrayOf("欧美", "欧美", "欧美流行", "#4B7BEC", "#2F5AD0"),
            arrayOf("爵士", "爵士", "爵士", "#778CA3", "#4B6584"),
            arrayOf("ACG", "ACG", "动漫歌曲", "#FD79A8", "#E84393"),
            arrayOf("影视", "影视", "影视原声", "#636E72", "#2D3436"),
            arrayOf("儿歌", "儿歌", "儿歌", "#55EFC4", "#00B894"),
            arrayOf("蓝调", "蓝调", "蓝调", "#0984E3", "#0652DD"),
            arrayOf("乡村", "乡村", "乡村音乐", "#E17055", "#D63031"),
            arrayOf("拉丁", "拉丁", "拉丁音乐", "#E84393", "#C0392B"),
            arrayOf("金属", "金属", "金属", "#2D3436", "#000000")
        )
        return raw.map {
            val o = JSONObject()
            o.put("name", it[0]); o.put("mark", it[1]); o.put("kw", it[2]); o.put("g1", it[3]); o.put("g2", it[4])
            o
        }
    }

    private fun pickChannelBatch(n: Int = 9): List<JSONObject> =
        AqData.shuffleAny(themeChannelsAll()).take(minOf(n, 24))

    private fun pickRankBatch(pool: List<JSONObject>, n: Int = 12): List<JSONObject> =
        AqData.shuffleL(pool).take(minOf(n, pool.size))

    // ---------------- 快照组装（网页 __aqHomePush 的移植） ----------------

    private fun homePlatKey(p: String?): String = when ((p ?: "qq").lowercase()) {
        "wy" -> "netease"; "kw" -> "kuwo"; "kg" -> "kugou"; "mg" -> "migu"; "tx" -> "qq"
        else -> (p ?: "qq").lowercase()
    }

    private fun duoDataOf(song: JSONObject?, painted: Boolean): JSONObject {
        val o = JSONObject()
        if (song == null) {
            o.put("show", true)
            o.put("title", if (painted) "暂无推荐" else "—")
            o.put("sub", ""); o.put("cover", "")
            return o
        }
        var ar = song.optString("artist", "").ifEmpty { song.optString("singername", "") }.ifEmpty { song.optString("singer", "") }
        if (ar == "未知" || ar.isEmpty()) ar = song.optString("album", "")
        o.put("show", true)
        o.put("title", song.optString("name", "").ifEmpty { "—" })
        o.put("sub", ar)
        o.put("cover", AqData.songCoverHi(song).ifEmpty { AqData.songCover(song) })
        return o
    }

    /** AI 卡快照（照网页 aiDuoOf）：关→不显示；开着没歌→占位；有歌→当前轮播首 */
    private fun aiDuoNative(): JSONObject {
        val o = JSONObject()
        if (!NativeAi.isOn()) {
            o.put("show", false); o.put("title", "—"); o.put("sub", ""); o.put("cover", "")
            return o
        }
        val song = aiSong
        if (song == null) {
            o.put("show", true); o.put("title", "—"); o.put("sub", ""); o.put("cover", "")
            return o
        }
        o.put("show", true)
        o.put("title", song.optString("name", "").ifEmpty { "—" })
        o.put("sub", song.optString("artist", "").ifEmpty { song.optString("singername", "") }.ifEmpty { song.optString("singer", "") })
        o.put("cover", AqData.songCoverHi(song).ifEmpty { AqData.songCover(song) })
        return o
    }

    private fun paintAi(songs: List<JSONObject>) {
        aiList = songs
        aiSlides = songs.take(5)
        val cur = aiSong
        val keep = cur != null && aiSlides.any { AqData.keyOf(it) == AqData.keyOf(cur) }
        if (!keep) {
            aiSong = aiSlides.firstOrNull()
            aiIdx = 0
        } else {
            aiIdx = aiSlides.indexOfFirst { AqData.keyOf(it) == AqData.keyOf(cur!!) }
        }
        aiPainted = true
        startAiCarousel()
        push()
    }

    private var aiCarouselRun = 0

    private fun startAiCarousel() {
        val my = ++aiCarouselRun
        if (aiSlides.size < 2) return
        mainHandler.postDelayed(object : Runnable {
            override fun run() {
                if (my != aiCarouselRun) return
                if (aiSlides.size >= 2) {
                    aiIdx = (aiIdx + 1) % aiSlides.size
                    aiSong = aiSlides[aiIdx]
                    push()
                }
                mainHandler.postDelayed(this, 4500)
            }
        }, 4500)
    }

    /** AI 卡装载：缓存先行；无缓存后台生成（头部 5 首先到先画） */
    /** 3.107.0：设置页 AI 开关变化后主页 AI 卡重供数 */
    fun reloadAi() {
        try { loadAi() } catch (_: Exception) {}
    }

    private fun loadAi() {
        val gen = ++aiGen
        if (!NativeAi.isOn()) {
            aiList = emptyList(); aiSlides = emptyList(); aiSong = null; aiPainted = false
            push()
            return
        }
        if (!NativeAi.configured()) {
            aiList = emptyList(); aiSlides = emptyList(); aiSong = null; aiPainted = true
            push()
            return
        }
        val plat = AqData.plat()
        val cached = try { NativeAiRec.cacheGet(plat) } catch (_: Exception) { null }
        if (cached != null) {
            paintAi(cached)
            NativeAiRec.pregenKick(plat)
            return
        }
        NativeAi.io.execute {
            try {
                val full = NativeAiRec.generateDaily(false, plat) { _, prov ->
                    if (gen == aiGen && AqData.plat() == plat) {
                        MainActivity.instance?.runOnUiThread { paintAi(prov) }
                    }
                }
                if (gen != aiGen || AqData.plat() != plat) return@execute
                MainActivity.instance?.runOnUiThread { paintAi(full) }
            } catch (e: Exception) {
                if (gen != aiGen || AqData.plat() != plat) return@execute
                val prev = try { NativeAiRec.prevGet(plat) } catch (_: Exception) { null }
                MainActivity.instance?.runOnUiThread {
                    if (prev != null) paintAi(prev) else {
                        aiPainted = true
                        push()
                    }
                }
            }
            NativeAiRec.pregenKick(plat)
        }
    }

    private fun homePlSrcOf(pl: JSONObject): String {
        val name = when (pl.optString("source", "")) {
            "qq" -> "QQ音乐"; "netease" -> "网易云"; "kuwo" -> "酷我"; "kugou" -> "酷狗"; "migu" -> "咪咕"
            else -> pl.optString("source", "").ifEmpty { "QQ" }
        }
        val listen = pl.optLong("listen", 0)
        return name + if (listen > 0) " · " + (if (listen > 10000) (listen / 10000).toString() + "万" else listen.toString()) else ""
    }

    private fun homeHotOf(s: JSONObject): JSONObject {
        val o = JSONObject()
        val sec = AqData.songDurationSec(s)
        o.put("cover", AqData.songCover(s))
        o.put("name", s.optString("aiName", "").ifEmpty { s.optString("name", "") })
        val artist = s.optString("aiArtist", "").ifEmpty { s.optString("artist", "") }
            .ifEmpty { s.optString("singer", "") }.ifEmpty { s.optString("singername", "") }.ifEmpty { "未知" }
        o.put("sub", artist + if (s.optString("album", "").isNotEmpty()) " · " + s.optString("album") else "")
        o.put("dur", if (sec > 0) AqData.fmtDur(sec) else "")
        o.put("src", AqData.srcLabelOf(s))
        o.put("srcPlat", homePlatKey(if (s.optString("source", "").isNotEmpty()) s.optString("source") else AqData.plat()))
        o.put("fav", AqData.isLiked(s))
        return o
    }

    fun buildSnapshot(): JSONObject {
        val o = JSONObject()
        o.put("rect", JSONArray().put(0).put(0).put(0).put(0))
        o.put("plat", AqData.plat())
        // 十五期修主页不变暗：dark 原等数据页推送（webDark），数据页
        // 3.108.1 起不加载，恒 false。改壳自算，同 Dock/搜索页
        o.put("dark", NativeTheme.dark())
        o.put("platMenu", false)
        o.put("duoPlat", homePlatKey(AqData.plat()))
        val plats = JSONArray()
        val srcCfg = NativeSrcCfg.byPlatform()
        for ((id, name) in listOf("qq" to "QQ", "netease" to "网易", "kuwo" to "酷我", "kugou" to "酷狗", "migu" to "咪咕")) {
            val chain = srcCfg[id] ?: 0
            val po = JSONObject()
            po.put("id", id); po.put("name", name)
            po.put("tail", if (chain > 0) chain.toString() + "源" else "备用")
            po.put("on", AqData.plat() == id)
            plats.put(po)
        }
        o.put("plats", plats)
        o.put("platRect", JSONArray().put(0).put(0).put(0).put(0))
        o.put("titleRect", JSONArray().put(0).put(0).put(0).put(0))
        o.put("titleText", "现在就听")
        o.put("hdrNative", true)
        o.put("safeB", 0)
        val duo = JSONObject()
        duo.put("guess", duoDataOf(guessSong, guessPainted))
        duo.put("radar", duoDataOf(radarSong, radarPainted))
        duo.put("ai", aiDuoNative())
        o.put("duo", duo)
        val rec = JSONArray()
        for (s in recList) {
            val ro = JSONObject()
            ro.put("cover", AqData.songCoverHi(s).ifEmpty { AqData.songCover(s) })
            ro.put("name", s.optString("name", ""))
            ro.put("artist", s.optString("artist", ""))
            rec.put(ro)
        }
        o.put("rec", rec)
        o.put("chView", chView)
        val chs = JSONArray()
        for (t in channels) {
            val co = JSONObject()
            co.put("name", t.optString("name", "")); co.put("mark", t.optString("mark", ""))
            co.put("g1", t.optString("g1", "")); co.put("g2", t.optString("g2", ""))
            chs.put(co)
        }
        o.put("channels", chs)
        val pls = JSONArray()
        for (pl in homePlaylists ?: emptyList()) {
            val po = JSONObject()
            po.put("cover", pl.optString("cover", ""))
            po.put("name", pl.optString("name", ""))
            po.put("src", homePlSrcOf(pl))
            pls.put(po)
        }
        o.put("playlists", pls)
        o.put("plMsg", plMsg)
        o.put("plRefresh", plMsg.startsWith("换一批"))
        o.put("nsMsg", nsMsg)
        val nsCards = JSONArray()
        var c = 0
        while (c < 2) {
            val group = nsList.subList(c * 3, minOf(c * 3 + 3, nsList.size))
            if (group.isEmpty()) break
            val rows = JSONArray()
            for (s in group) {
                val ro = JSONObject()
                ro.put("cover", AqData.songCover(s))
                ro.put("name", s.optString("name", ""))
                ro.put("sub", s.optString("artist", "").ifEmpty { s.optString("singer", "") }.ifEmpty { "未知" })
                // -564：新歌首发长按操作卡要知道喜欢状态（cheng 令）
                ro.put("fav", AqData.favKeys.contains(AqData.keyOf(s)))
                rows.put(ro)
            }
            if (rows.length() > 0) nsCards.put(rows)
            c++
        }
        o.put("nsCards", nsCards)
        val hot = JSONArray()
        for (s in hotWin) hot.put(homeHotOf(s))
        o.put("hot", hot)
        val aiMusic = JSONArray()
        for (s in aiMusicList) {
            val ro = JSONObject()
            ro.put("cover", AqData.songCover(s))
            ro.put("name", s.optString("name", ""))
            ro.put("sub", s.optString("artist", "").ifEmpty { s.optString("singer", "") }.ifEmpty { "未知" })
            ro.put("src", AqData.srcLabelOf(s)); ro.put("srcPlat", s.optString("source", AqData.plat()))
            ro.put("fav", AqData.favKeys.contains(AqData.keyOf(s)))
            aiMusic.put(ro)
        }
        o.put("aiMusic", aiMusic)
        val singers = JSONArray()
        for (sg in singerList) singers.put(JSONObject().put("name", sg.optString("name")).put("cover", sg.optString("cover")))
        o.put("singers", singers)
        val aiRec = JSONArray()
        for (sg in aiList) {
            val ro = JSONObject()
            ro.put("cover", AqData.songCoverHi(sg).ifEmpty { AqData.songCover(sg) })
            ro.put("name", sg.optString("name", ""))
            ro.put("sub", sg.optString("artist", "").ifEmpty { sg.optString("singer", "") })
            aiRec.put(ro)
        }
        o.put("aiRec", aiRec)
        o.put("hotRefresh", hotSongs.size > 8)
        o.put("rankMsg", rankMsg)
        val ranks = JSONArray()
        for (b in rankShown) {
            val ro = JSONObject()
            ro.put("cover", b.optString("cover", ""))
            ro.put("name", b.optString("name", "").ifEmpty { b.optString("title", "") }.ifEmpty { "榜单" })
            ranks.put(ro)
        }
        o.put("ranks", ranks)
        return o
    }

    private var lastSig = ""

    fun push() {
        mainHandler.post {
            if (!owns()) return@post
            try {
                val snap = buildSnapshot()
                val sig = snap.toString()
                if (sig == lastSig) return@post
                lastSig = sig
                NativeHomeStore.parse(sig)
                try { MainActivity.instance?.onNativeHomePush() } catch (_: Exception) {}
            } catch (_: Exception) {
            }
        }
    }

    // ---------------- 热门每日（壳内持久化） ----------------

    private fun hotKey(plat: String) = "aq_hot_daily_" + plat

    private fun hotTodayStr(): String {
        val c = java.util.Calendar.getInstance()
        return c.get(java.util.Calendar.YEAR).toString() + "-" + (c.get(java.util.Calendar.MONTH) + 1) + "-" + c.get(java.util.Calendar.DAY_OF_MONTH)
    }

    private fun prefs() = appCtx?.getSharedPreferences("aq_home_data", Context.MODE_PRIVATE)

    private fun loadHotSaved(plat: String): JSONObject? {
        val raw = prefs()?.getString(hotKey(plat), null) ?: return null
        return try { JSONObject(raw) } catch (_: Exception) { null }
    }

    private fun saveHot(plat: String, date: String, songs: List<JSONObject>, off: Int) {
        try {
            val o = JSONObject()
            o.put("date", date)
            val a = JSONArray()
            songs.forEach { a.put(it) }
            o.put("songs", a)
            o.put("off", off)
            prefs()?.edit()?.putString(hotKey(plat), o.toString())?.apply()
        } catch (_: Exception) {
        }
    }

    private fun fetchHotDaily() {
        val p = AqData.plat()
        val today = hotTodayStr()
        val saved = loadHotSaved(p)
        var songs: List<JSONObject> = emptyList()
        var off = 0
        var effDate = today
        if (saved != null) {
            val a = saved.optJSONArray("songs")
            if (a != null) {
                val l = ArrayList<JSONObject>()
                for (i in 0 until a.length()) a.optJSONObject(i)?.let { l.add(it) }
                songs = l
            }
            off = saved.optInt("off", 0)
            effDate = saved.optString("date", "").ifEmpty { today }
        }
        if (saved == null || saved.optString("date", "") != today || songs.isEmpty()) {
            val fresh = try { AqData.fetchPool(AqData.HOT_KW, 30, emptySet(), 8) } catch (_: Exception) { emptyList() }
            if (fresh.size >= 8) {
                songs = fresh; off = 0; effDate = today
            } else if (songs.isEmpty()) {
                songs = fresh; off = 0; effDate = today
            }
        }
        hotSongs = songs
        hotWin = AqData.hotWindow(songs, off, 8)
        if (songs.isNotEmpty()) {
            saveHot(p, effDate, songs, if (songs.isEmpty()) 0 else (off + 8) % songs.size)
        }
    }

    private fun refreshHotWindow() {
        val p = AqData.plat()
        val saved = loadHotSaved(p) ?: return
        val a = saved.optJSONArray("songs") ?: return
        val songs = ArrayList<JSONObject>()
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { songs.add(it) }
        if (songs.size <= 8) return
        val off = saved.optInt("off", 0)
        hotSongs = songs
        hotWin = AqData.hotWindow(songs, off, 8)
        saveHot(p, saved.optString("date", "").ifEmpty { hotTodayStr() }, songs, (off + 8) % songs.size)
        push()
    }

    // ---------------- 双卡池与轮播（网页 renderTopDuo/startDuoCarousel） ----------------

    private fun pickDuoSlides(pool: List<JSONObject>, n: Int, excludeKeys: Set<String>): List<JSONObject> {
        val arr = AqData.shuffleL(pool.filter { it != null })
        val out = ArrayList<JSONObject>()
        val seenK = HashSet(excludeKeys)
        val seenA = HashSet<String>()
        fun tryPush(s: JSONObject, strictA: Boolean): Boolean {
            val k = AqData.keyOf(s)
            if (k.isEmpty() || seenK.contains(k)) return false
            val a = s.optString("artist", "").ifEmpty { s.optString("singer", "") }
                .split(Regex("""[/、,&|｜]"""))[0].trim().lowercase()
            if (strictA && a.isNotEmpty() && seenA.contains(a)) return false
            seenK.add(k)
            if (a.isNotEmpty()) seenA.add(a)
            out.add(s)
            return true
        }
        for (s in arr) {
            if (out.size >= n) break
            tryPush(s, true)
        }
        if (out.size < n) {
            for (s in arr) {
                if (out.size >= n) break
                tryPush(s, false)
            }
        }
        return out
    }

    private fun renderTopDuo() {
        var gSlides = pickDuoSlides(guessPool, 5, emptySet())
        val gKeys = HashSet(gSlides.map { AqData.keyOf(it) })
        var rSlides = pickDuoSlides(radarPool, 5, gKeys)
        if (rSlides.size < 2) rSlides = pickDuoSlides(radarPool, 5, emptySet())
        if (guessPool.isNotEmpty() || gSlides.isNotEmpty()) {
            guessSlides = gSlides
            guessIdx = 0
            guessSong = gSlides.firstOrNull()
            guessPainted = true
        }
        if (radarPool.isNotEmpty() || rSlides.isNotEmpty()) {
            radarSlides = rSlides
            radarIdx = 0
            radarSong = rSlides.firstOrNull()
            radarPainted = true
        }
        try {
            val gKey = guessSong?.let { AqData.keyOf(it) } ?: ""
            val gCover = guessSong?.optString("cover", "")?.ifEmpty { guessSong?.optString("albummid", "") ?: "" } ?: ""
            if (guessSong != null && radarSong != null && rSlides.size > 1) {
                for (ri in rSlides.indices) {
                    val rs = rSlides[ri]
                    val same = AqData.keyOf(rs) == gKey ||
                        ((rs.optString("cover", "").ifEmpty { rs.optString("albummid", "") } == gCover) && gCover.isNotEmpty())
                    if (!same) {
                        radarSong = rs
                        radarIdx = ri
                        break
                    }
                }
            }
        } catch (_: Exception) {
        }
        startCarousel()
        push()
    }

    private var carouselRun = 0

    private fun startCarousel() {
        val my = ++carouselRun
        if (guessSlides.size < 2 && radarSlides.size < 2) return
        if (guessSlides.size >= 2) {
            mainHandler.postDelayed(object : Runnable {
                override fun run() {
                    if (my != carouselRun) return
                    if (guessSlides.size >= 2) {
                        guessIdx = (guessIdx + 1) % guessSlides.size
                        guessSong = guessSlides[guessIdx]
                        push()
                    }
                    mainHandler.postDelayed(this, 4500)
                }
            }, 4500)
        }
        if (radarSlides.size >= 2) {
            mainHandler.postDelayed(object : Runnable {
                override fun run() {
                    if (my != carouselRun) return
                    if (radarSlides.size >= 2) {
                        radarIdx = (radarIdx + 1) % radarSlides.size
                        radarSong = radarSlides[radarIdx]
                        push()
                    }
                    mainHandler.postDelayed(this, 4500)
                }
            }, 2200)
        }
    }

    private fun buildDuoQueue(seed: JSONObject?, primary: List<JSONObject>, fallback: List<JSONObject>): List<JSONObject> {
        val pool = ArrayList<JSONObject>()
        fun pushAll(arr: List<JSONObject>) {
            for (s in arr) {
                if (pool.any { AqData.keyOf(it) == AqData.keyOf(s) }) continue
                pool.add(s)
            }
        }
        pushAll(primary)
        if (pool.size < 2) pushAll(fallback)
        if (seed != null) {
            val sk = AqData.keyOf(seed)
            val filtered = pool.filter { AqData.keyOf(it) != sk }
            val out = ArrayList<JSONObject>()
            out.add(seed)
            out.addAll(filtered)
            return out
        }
        if (pool.isEmpty() && seed != null) return listOf(seed)
        return pool
    }

    // ---------------- 播放（走脑子的既有通道） ----------------

    private fun playQueue(queue: List<JSONObject>, target: JSONObject) {
        val act = MainActivity.instance ?: return
        try {
            var mode = "list"
            try {
                val snap = KeepAliveService.instance?.queueUiSnapshot()
                if (snap != null) mode = snap.optString("mode", "list").ifEmpty { "list" }
            } catch (_: Exception) {
            }
            val arr = JSONArray()
            queue.forEach { arr.put(it) }
            val payload = JSONObject()
            payload.put("v", 3)
            payload.put("mode", mode)
            payload.put("curKey", AqData.keyOf(target))
            payload.put("queue", arr)
            val i1 = Intent(act, KeepAliveService::class.java).apply {
                action = KeepAliveService.ACTION_QUEUE_SNAPSHOT
                putExtra("json", payload.toString())
            }
            act.startService(i1)
            val i2 = Intent(act, KeepAliveService::class.java).apply {
                action = KeepAliveService.ACTION_BRAIN_CMD
                putExtra("cmd", "playkey")
                putExtra("key", AqData.keyOf(target))
            }
            act.startService(i2)
        } catch (_: Exception) {
        }
    }

    // ---------------- 装载（网页 loadHome 的移植） ----------------

    fun boot(ctx: Context) {
        appCtx = ctx.applicationContext
        if (booted) return
        booted = true
        loadAll()
    }

    // —— 3.108.0：开机自动播放（原数据页 maybeResumeLastPlay 移植） ——
    @Volatile
    private var resumeTried = false

    private fun maybeResumeLastPlay() {
        if (resumeTried) return
        if (NativeStorage.get("aq_resume") != "1") return
        io.execute {
            try {
                val snap = KeepAliveService.instance?.queueUiSnapshot()
                val q = snap?.optJSONArray("queue")
                if (q != null && q.length() > 0) return@execute
                if (snap?.optBoolean("playing") == true) return@execute
                resumeTried = true
                val src = NativeStorage.get("aq_auto_src") ?: "guess"
                var list: List<JSONObject> = when (src) {
                    "rec" -> recList.ifEmpty {
                        try { AqData.fetchRecommendFromCharts(24, false) } catch (_: Exception) { emptyList() }
                    }
                    "playlist" -> {
                        var songs: List<JSONObject> = emptyList()
                        val pls = homePlaylists?.ifEmpty { null }
                            ?: try { AqData.loadRandomHomePlaylists() } catch (_: Exception) { emptyList() }
                        if (pls.isNotEmpty()) {
                            val pl = pls[(Math.random() * pls.size).toInt()]
                            val id = pl.optString("id").ifEmpty { pl.optString("dissid") }
                                .ifEmpty { pl.optString("tid") }.ifEmpty { pl.optString("pid") }
                            val psrc = pl.optString("source").ifEmpty { AqData.plat() }
                            try {
                                songs = when {
                                    psrc == "netease" && id.isNotEmpty() -> AqData.neteasePlaylistSongs(id)
                                    psrc == "kuwo" && id.isNotEmpty() -> AqData.kuwoPlaylistSongs(id)
                                    psrc == "kugou" && id.isNotEmpty() -> AqData.kugouPlaylistSongs(id)
                                    id.isNotEmpty() -> AqData.playlistSongsQQ(id)
                                    else -> emptyList()
                                }
                            } catch (_: Exception) {
                                songs = emptyList()
                            }
                            if (songs.isEmpty() && pl.optString("name").isNotEmpty()) {
                                songs = try { AqData.searchSongs(pl.optString("name"), 1) } catch (_: Exception) { emptyList() }
                            }
                        }
                        songs
                    }
                    "rank" -> {
                        var songs: List<JSONObject> = emptyList()
                        val boards = rankPool.ifEmpty {
                            try { AqData.toplistOverview() } catch (_: Exception) { emptyList() }
                        }
                        if (boards.isNotEmpty()) {
                            val b = boards[(Math.random() * boards.size).toInt()]
                            val pack = try {
                                AqData.toplistDetail(
                                    b.optString("topId").ifEmpty { b.optString("id") },
                                    b.optString("source").ifEmpty { AqData.plat() }, b
                                )
                            } catch (_: Exception) { null }
                            val arr = pack?.optJSONArray("songs")
                            if (arr != null) {
                                val out = ArrayList<JSONObject>()
                                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
                                songs = out
                            }
                        }
                        songs
                    }
                    else -> guessList.ifEmpty {
                        try { AqData.fetchGuessLike(40) } catch (_: Exception) { emptyList() }
                    }
                }
                list = list.filter {
                    it.optString("songmid").isNotEmpty() || it.optString("id").isNotEmpty() ||
                        it.optString("name").isNotEmpty()
                }
                if (list.isEmpty() && src != "guess") {
                    list = guessList.ifEmpty {
                        try { AqData.fetchGuessLike(40) } catch (_: Exception) { emptyList() }
                    }.filter { it.optString("name").isNotEmpty() }
                }
                if (list.isEmpty()) {
                    resumeTried = false
                    return@execute
                }
                val startIdx = (Math.random() * minOf(list.size, 8)).toInt()
                playQueue(list, list[startIdx])
            } catch (_: Exception) {
                resumeTried = false
            }
        }
    }

    fun onPlatformChanged() {
        if (!booted) return
        loadAll()
    }

    private fun escJs(s: String): String =
        s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "")

    private fun runJs(js: String) {
        MainActivity.instance?.runJsOnPage(js)
    }

    private fun loadAll() {
        val gen = ++loadGen
        push()
        // 歌单（后台慢拉）
        io.execute {
            val list = try { AqData.loadRandomHomePlaylists() } catch (_: Exception) { emptyList() }
            if (gen != loadGen) return@execute
            homePlaylists = list
            plMsg = if (list.isNotEmpty()) "" else "暂无歌单"
            push()
        }
        // 榜单
        io.execute {
            rankMsg = "加载" + AqData.platName() + "榜单…"
            push()
            val list = try { AqData.toplistOverview() } catch (_: Exception) { emptyList() }
            if (gen != loadGen) return@execute
            rankPool = list
            if (list.isEmpty()) {
                rankShown = emptyList()
                rankMsg = AqData.platName() + "榜单暂时拉不到（网络/跨域）· 可点「换一批」重试"
            } else {
                rankShown = pickRankBatch(list, 12)
                rankMsg = ""
            }
            push()
        }
        // AI 智能推荐（3.104.0 原生生成）
        loadAi()
        // AI音乐板块：本平台搜 AI翻唱+AI歌曲（cheng 2026-12-23 定）
        io.execute {
            val plat = AqData.plat()
            val pool = ArrayList<JSONObject>(); val seen = HashSet<String>()
            for (kw in listOf("AI翻唱", "AI歌曲")) for (page in 1..2) {
                val r = try { AqData.searchSongs(kw, page, plat) } catch (_: Exception) { emptyList() }
                for (s in r) if (seen.add(AqData.keyOf(s))) pool.add(s)
            }
            if (gen != loadGen) return@execute
            // 每天按日期种子从池子抽24首（cheng 2026-12-23 定，不加换一批）
            val day = java.time.LocalDate.now().toEpochDay()
            aiMusicList = pool.shuffled(java.util.Random(day)).take(24)
            push()
        }
        // 热门歌手：QQ歌手榜（cheng 2026-12-25 定，滑动无换一批）
        io.execute {
            if (singerList.isEmpty()) {
                try {
                    val data = "{\"singerList\":{\"module\":\"Music.SingerListServer\",\"method\":\"get_singer_list\",\"param\":{\"area\":-100,\"sex\":-100,\"genre\":-100,\"index\":-100,\"sin\":0,\"cur_page\":1}}}"
                    val url = "https://u.y.qq.com/cgi-bin/musicu.fcg?data=" + java.net.URLEncoder.encode(data, "UTF-8")
                    val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0"); conn.connectTimeout = 8000; conn.readTimeout = 8000
                    val txt = conn.inputStream.bufferedReader().readText()
                    val arr = JSONObject(txt).optJSONObject("singerList")?.optJSONObject("data")?.optJSONArray("singerlist")
                    val list = ArrayList<JSONObject>()
                    if (arr != null) for (i in 0 until minOf(30, arr.length())) {
                        val c = arr.optJSONObject(i) ?: continue
                        list.add(JSONObject().put("name", c.optString("singer_name")).put("cover", c.optString("singer_pic").replace("http://", "https://").replace("R150x150", "R800x800")))
                    }
                    if (list.isNotEmpty()) { singerList = list; push() }
                } catch (_: Exception) { }
            }
        }
        // 猜你喜欢
        io.execute {
            val list = try { AqData.fetchGuessLike(40) } catch (_: Exception) { emptyList() }
            if (gen != loadGen) return@execute
            if (list.isNotEmpty()) {
                guessList = list
                guessPool = list
                renderTopDuo()
            }
        }
        // 听歌雷达
        io.execute {
            var list = try { AqData.fetchRadarSongs(24, guessList, guessPool) } catch (_: Exception) { emptyList() }
            if (gen != loadGen) return@execute
            if (list.isEmpty()) {
                val a = try { AqData.searchSongs("流行") } catch (_: Exception) { emptyList() }
                val b = try { AqData.searchSongs("华语热歌") } catch (_: Exception) { emptyList() }
                list = a + b
            }
            if (list.isNotEmpty()) {
                val gKeys = HashSet(guessList.map { AqData.keyOf(it) })
                var r = list.filter { !gKeys.contains(AqData.keyOf(it)) }
                if (r.size < 4) r = list
                radarList = r
                radarPool = r
                renderTopDuo()
            }
        }
        // 为你推荐
        io.execute {
            var list = try { AqData.fetchRecommendFromCharts(24, false) } catch (_: Exception) { emptyList() }
            if (list.size < 8) {
                list = try { AqData.fetchRecommendFromCharts(24, true) } catch (_: Exception) { emptyList() }
            }
            if (gen != loadGen) return@execute
            recList = list.take(24)
            push()
        }
        // 热门
        io.execute {
            try { fetchHotDaily() } catch (_: Exception) { }
            if (gen != loadGen) return@execute
            push()
        }
        // 新歌首发
        io.execute {
            val list = try { AqData.newSongs() } catch (_: Exception) { emptyList() }
            if (gen != loadGen) return@execute
            nsList = list
            nsMsg = if (list.isNotEmpty()) "" else "新歌首发暂不可用"
            push()
        }
    }

    private fun refreshRecommend() {
        io.execute {
            var list = try { AqData.fetchRecommendFromCharts(24, false) } catch (_: Exception) { emptyList() }
            if (list.size < 8) {
                list = try { AqData.fetchRecommendFromCharts(24, true) } catch (_: Exception) { emptyList() }
            }
            recList = list.take(24)
            push()
        }
        // 3.108.0：主页数据到位后试一次开机自动播放（内部有闩与守卫）
        mainHandler.postDelayed({ maybeResumeLastPlay() }, 2500)
    }

    private fun refreshHomePlaylists() {
        if (chView == "channel") {
            channels = pickChannelBatch(9)
            push()
            return
        }
        plMsg = "换一批…"
        push()
        io.execute {
            val list = try { AqData.loadRandomHomePlaylists() } catch (_: Exception) { emptyList() }
            homePlaylists = list
            plMsg = if (list.isNotEmpty()) "" else "暂无歌单"
            push()
        }
    }

    // ---------------- 动作入口（MainActivity.homeAction 先问这里） ----------------

    fun action(act: String, a: String): Boolean {
        if (!owns()) return false
        val idx = a.toIntOrNull() ?: 0
        when (act) {
            "duo" -> {
                when (a) {
                    "radar" -> radarSong?.let { playQueue(buildDuoQueue(it, radarPool, radarList), it) }
                    "ai" -> {
                        val cur = aiSong
                        if (cur != null && aiList.isNotEmpty()) {
                            playQueue(aiList, cur)
                        } else {
                            return false
                        }
                    }
                    else -> guessSong?.let { playQueue(buildDuoQueue(it, guessPool, guessList), it) }
                }
            }
            "recRefresh" -> refreshRecommend()
            "rec" -> recList.getOrNull(idx)?.let { playQueue(recList, it) }
            "chRefresh" -> refreshHomePlaylists()
            "chTab" -> {
                chView = if (a == "playlist") "playlist" else "channel"
                if (chView == "playlist" && homePlaylists == null) {
                    plMsg = "加载歌单…"
                    io.execute {
                        val list = try { AqData.loadRandomHomePlaylists() } catch (_: Exception) { emptyList() }
                        homePlaylists = list
                        plMsg = if (list.isNotEmpty()) "" else "暂无歌单"
                        push()
                    }
                }
                push()
            }
            // -564：频道瓷砖也进详情页（cheng 令），不再点下直接随机播
            "channel" -> channels.getOrNull(idx)?.let { NativeDetailEngine.openChannel(it) }
            "playlist" -> (homePlaylists ?: emptyList()).getOrNull(idx)?.let {
                // 3.108.4：详情打开归原生引擎（原经网页入口转交，页面已删）
                NativeDetailEngine.openFromJson(it.toString())
            }
            "ns" -> nsList.getOrNull(idx)?.let { playQueue(nsList, it) }
            // -564：新歌首发长按操作卡的喜欢/下载（cheng 令），同热门路子
            "nsLike" -> nsList.getOrNull(idx)?.let {
                if (NativeFavs.owns()) {
                    NativeFavs.toggleSong(it)
                } else {
                    runJs("window.__aqToggleFavSong&&window.__aqToggleFavSong('" + escJs(it.toString()) + "')")
                }
            }
            "nsDownload" -> nsList.getOrNull(idx)?.let {
                if (!NativeDownloads.download(it.toString())) {
                    runJs("window.__aqDownloadSong&&window.__aqDownloadSong('" + escJs(it.toString()) + "')")
                }
            }
            "hot" -> hotWin.getOrNull(idx)?.let { playQueue(hotSongs, it) }
            "hotLike" -> hotWin.getOrNull(idx)?.let {
                if (NativeFavs.owns()) {
                    NativeFavs.toggleSong(it)
                } else {
                    runJs("window.__aqToggleFavSong&&window.__aqToggleFavSong('" + escJs(it.toString()) + "')")
                }
            }
            "hotDownload" -> hotWin.getOrNull(idx)?.let {
                if (!NativeDownloads.download(it.toString())) {
                    runJs("window.__aqDownloadSong&&window.__aqDownloadSong('" + escJs(it.toString()) + "')")
                }
            }
            "aiMusic" -> aiMusicList.getOrNull(idx)?.let { playQueue(aiMusicList, it) }
            "mood" -> {
                val moods = listOf(
                    "开心" to "欢快", "emo" to "伤感", "深夜" to "深夜", "运动" to "燃",
                    "专注" to "纯音乐", "怀旧" to "经典老歌", "恋爱" to "甜歌", "治愈" to "治愈",
                    "孤独" to "孤独", "热血" to "热血", "清晨" to "清晨", "雨天" to "雨天",
                    "派对" to "派对", "失眠" to "失眠", "旅行" to "旅行", "工作" to "轻音乐",
                    "委屈" to "委屈", "失恋" to "失恋", "心动" to "心动", "疲惫" to "疲惫"
                )
                moods.getOrNull(idx)?.let { (label, kw) ->
                    NativeDetailEngine.openChannel(JSONObject().put("name", label).put("kw", kw))
                }
            }
            "aiRec" -> aiList.getOrNull(idx)?.let { playQueue(aiList, it) }
            "singer" -> singerList.getOrNull(idx)?.let { sg ->
                val nm = sg.optString("name")
                NativeDetailEngine.openChannel(JSONObject().put("name", nm).put("kw", nm))
            }
            "aiMusicLike" -> aiMusicList.getOrNull(idx)?.let {
                if (NativeFavs.owns()) NativeFavs.toggleSong(it)
                push()
            }
            "hotRefresh" -> refreshHotWindow()
            "rankRefresh" -> {
                if (rankPool.isEmpty()) {
                    io.execute {
                        val list = try { AqData.toplistOverview() } catch (_: Exception) { emptyList() }
                        rankPool = list
                        rankShown = if (list.isEmpty()) emptyList() else pickRankBatch(list, 12)
                        rankMsg = if (list.isEmpty()) AqData.platName() + "榜单暂时拉不到（网络/跨域）· 可点「换一批」重试" else ""
                        push()
                    }
                } else {
                    rankShown = pickRankBatch(rankPool, 12)
                    rankMsg = ""
                    push()
                }
            }
            "rank" -> rankShown.getOrNull(idx)?.let {
                // 3.108.4：同上，榜单带 kind=toplist 直开原生详情
                val b = JSONObject(it.toString())
                b.put("kind", "toplist")
                NativeDetailEngine.openFromJson(b.toString())
            }
            else -> return false
        }
        return true
    }
}

/** 3.99.0：音源配置缓存——postSourcesConfig 同步存一份，供主页 plat 菜单算每站源数。 */
object NativeSrcCfg {
    @Volatile private var byPlat: Map<String, Int> = emptyMap()

    fun update(json: String) {
        try {
            val o = JSONObject(json)
            val arr = o.optJSONArray("sources") ?: return
            val counts = HashMap<String, Int>()
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val plats = s.optJSONArray("platforms") ?: continue
                for (j in 0 until plats.length()) {
                    val p = plats.optString(j, "")
                    if (p.isNotEmpty()) counts[p] = (counts[p] ?: 0) + 1
                }
            }
            byPlat = counts
        } catch (_: Exception) {
        }
    }

    fun byPlatform(): Map<String, Int> = byPlat
}
