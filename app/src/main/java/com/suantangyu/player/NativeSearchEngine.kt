package com.suantangyu.player

import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * 3.98.0：原生搜索引擎——搜索数据本地化第一批（数据本地化①）。
 * 取数/解析/状态/快照全部在壳内完成，逐函数移植网页 1_222 的搜索
 * 数据层（searchQQ/Netease/Kuwo/Kugou/Migu、smartbox、歌手/专辑/
 * 歌单搜索、歌手内页、专辑展开），快照形状与网页 buildSearch 一字
 * 不差，仍喂 NativeSearchStore.parse，UI 零改动。
 *
 * 接管条件：数据页在场（webDataMode）。3.104.0 起 AI 搜索也原生化
 * （触发判定/提示词/挑版逐函数移植网页 runAiSearch 一系），不再转发。
 * 播放走脑子的既有通道（队列快照＋cmdPlayKey，与网页点播同路）；
 * 收藏/下载/歌单打开按完整歌曲对象回交网页的无下标入口执行——
 * 收藏存储仍由网页单写（存储本地化是下一批），liked 由网页推的
 * postFavKeys 键集计算。
 */
object NativeSearchEngine {

    private val io = Executors.newCachedThreadPool()
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    // ---------------- 接管判定 ----------------

    @Volatile
    var favKeys: Set<String> = emptySet()

    fun owns(): Boolean {
        val act = MainActivity.instance ?: return false
        return act.webDataMode
    }

    /** AI 搜索模式（设置开关＋已配置）——快照 aiActive 的原生口径 */
    fun aiActiveNow(): Boolean = NativeAi.searchOn() && NativeAi.configured()

    fun setFavKeys(json: String) {
        try {
            val arr = JSONArray(json)
            val s = HashSet<String>()
            for (i in 0 until arr.length()) s.add(arr.optString(i, ""))
            val changed = s != favKeys
            favKeys = s
            if (changed && started) push()
        } catch (_: Exception) {
        }
    }

    // ---------------- 状态（对应网页 searchCache/searchTab/_singerPage） ----------------

    @Volatile private var started = false
    @Volatile private var kw = ""
    @Volatile private var tab = "song"
    @Volatile private var seq = 0
    @Volatile private var busy = false
    @Volatile private var busyText = ""
    // 3.104.0：AI 搜索结果态（照网页 searchCache.aiMode/aiMs/verMs）
    @Volatile private var aiMode = false
    @Volatile private var aiMs: Long? = null
    @Volatile private var verMs: Long? = null
    @Volatile private var aiNoHit = false
    @Volatile private var aiPending = false
    private var cacheSong = listOf<JSONObject>()
    private var cacheSinger = listOf<JSONObject>()
    private var cacheAlbum = listOf<JSONObject>()
    private var cachePlaylist = listOf<JSONObject>()
    private var chips = listOf<String>()
    private var inputDebounce: Runnable? = null
    private var chipTimerOn = false

    // 歌手内页
    private class SingerPageState(
        val sg: JSONObject,
        val name: String,
        val cover: String,
        val isQQMid: Boolean,
        val src: String
    ) {
        val songs = ArrayList<JSONObject>()
        var begin = 0
        var total = 0
        var loading = false
        var moreText = "加载更多"
        var sub = "加载中…"
    }

    @Volatile private var singerPage: SingerPageState? = null

    // 专辑展开（对应 _albumExByAlb）
    private class AlbumEx(val alb: JSONObject) {
        var open = false
        var phase = "" // "" 未加载 / loading / loaded / failed
        var songs: List<JSONObject>? = null
    }

    private val albumEx = HashMap<Int, AlbumEx>()

    private fun plat(): String = NativeHomeStore.plat.ifEmpty { "qq" }

    private fun platName(p: String = plat()): String = when (p) {
        "netease" -> "网易"; "kuwo" -> "酷我"; "kugou" -> "酷狗"; "migu" -> "咪咕"
        else -> "QQ"
    }

    // ---------------- HTTP 与解析 ----------------

    private fun enc(s: String): String =
        URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun getText(url: String, headers: Map<String, String> = emptyMap(), timeoutSec: Int = 8): String? {
        return try {
            val r = LxHttp.raw(url, "GET", headers, null, timeoutSec)
            if (r.status in 200..299) r.bodyText else null
        } catch (_: Exception) {
            null
        }
    }

    /** 网页 parseSearchBody 的移植：JSONP 外壳/宽松引号/切片兜底 */
    private fun parseBody(txt: String?): JSONObject? {
        if (txt == null) return null
        val s = txt.trim()
        if (s.isEmpty()) return null
        fun tryParse(t: String): JSONObject? = try {
            JSONObject(t)
        } catch (_: Exception) {
            null
        }
        tryParse(s)?.let { return it }
        tryParse(s.replace("'", "\""))?.let { return it }
        val m = Regex("""\(([\s\S]*)\)\s*;?\s*$""").find(s)
        if (m != null) {
            val inner = m.groupValues[1]
            tryParse(inner)?.let { return it }
            tryParse(inner.replace("'", "\""))?.let { return it }
        }
        val i = s.indexOf('{')
        val j = s.lastIndexOf('}')
        if (i >= 0 && j > i) {
            val slice = s.substring(i, j + 1)
            tryParse(slice)?.let { return it }
            tryParse(slice.replace("'", "\""))?.let { return it }
        }
        return null
    }

    private fun jsonp(url: String, timeoutSec: Int = 10): JSONObject? =
        parseBody(getText(url, emptyMap(), timeoutSec))

    // ---------------- 网页小工具移植 ----------------

    private val PLACEHOLDER: String = "data:image/svg+xml," + try {
        URLEncoder.encode(
            "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"400\" height=\"400\"><rect fill=\"#f2f2f7\" width=\"400\" height=\"400\"/><text x=\"50%\" y=\"54%\" fill=\"#c7c7cc\" font-size=\"72\" text-anchor=\"middle\" font-family=\"system-ui,sans-serif\">♪</text></svg>",
            "UTF-8"
        ).replace("+", "%20")
    } catch (_: Exception) {
        ""
    }

    fun stripEm(s: String?): String {
        if (s == null) return ""
        return s.replace(Regex("(?i)</?em>"), "")
            .replace(Regex("(?i)</?b>"), "")
            .replace(Regex("(?i)</?span[^>]*>"), "")
            .replace("&lt;", "<").replace("&gt;", ">")
            .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
            .trim()
    }

    private fun fixCover(url: String?): String {
        if (url.isNullOrEmpty()) return ""
        var u = url.trim()
        if (u.startsWith("//")) u = "https:$u"
        return u.replace(Regex("^http:"), "https:")
    }

    private fun upgradeCoverUrl(url: String?, preferSize: Int): String {
        if (url.isNullOrEmpty()) return ""
        var u = fixCover(url)
        if (u.isEmpty() || u.startsWith("data:")) return u
        try {
            u = u.replace(Regex("(?i)T00([12])R\\d+x\\d+M")) { mr ->
                val dim = if (preferSize >= 800) "800x800" else if (preferSize >= 500) "500x500" else "300x300"
                "T00" + mr.groupValues[1] + "R" + dim + "M"
            }
            if (Regex("(?i)music\\.126\\.net|music\\.163\\.com").containsMatchIn(u)) {
                u = if (Regex("(?i)[?&]param=").containsMatchIn(u)) {
                    u.replace(Regex("(?i)([?&]param=)[^&]*"), "$1" + preferSize + "y" + preferSize)
                } else {
                    u + (if (u.contains("?")) "&" else "?") + "param=" + preferSize + "y" + preferSize
                }
            }
            u = u.replace("{size}", (if (preferSize >= 480) 480 else preferSize).toString())
            u = u.replace(Regex("(?i)([?&](?:size|w|h|width|height)=)\\d+"), "$1$preferSize")
            u = u.replace(Regex("/(1[25]0|240|300|400)(/|$)")) { mr ->
                "/" + preferSize + mr.groupValues[2]
            }
            u = u.replace(Regex("(?i)_(\\d{2,4})(\\.jpg|\\.png|\\.webp)")) { mr ->
                val num = mr.groupValues[1].toIntOrNull() ?: 0
                if (num > 0 && num < preferSize) "_" + preferSize + mr.groupValues[2] else mr.value
            }
        } catch (_: Exception) {
        }
        return u
    }

    private fun coverUrl(mid: String?, type: String? = null, size: Int = 300): String {
        if (mid.isNullOrEmpty()) return ""
        val m = mid.trim()
        if (m.startsWith("http")) return upgradeCoverUrl(m.replace(Regex("^http:"), "https:"), size)
        if (Regex("(?i)^T00[12]R").containsMatchIn(m)) {
            val full = "https://y.gtimg.cn/music/photo_new/" + m + (if (m.contains(".jpg")) "" else ".jpg")
            return upgradeCoverUrl(full, size)
        }
        val dim = if (size >= 800) "800x800" else if (size >= 500) "500x500" else "300x300"
        return if (type == "singer") {
            "https://y.gtimg.cn/music/photo_new/T001R" + dim + "M000" + m + ".jpg"
        } else {
            "https://y.gtimg.cn/music/photo_new/T002R" + dim + "M000" + m + ".jpg"
        }
    }

    private fun fmt(t: Double): String {
        if (!t.isFinite() || t < 0) return "0:00"
        val m = (t / 60).toInt()
        val sec = (t % 60).toInt()
        return m.toString() + ":" + sec.toString().padStart(2, '0')
    }

    private fun keyOf(s: JSONObject?): String {
        if (s == null) return ""
        val mid = s.optString("songmid", "").ifEmpty { s.optString("id", "") }
        return mid + "|" + s.optString("name", "")
    }

    private fun isLiked(s: JSONObject?): Boolean = s != null && favKeys.contains(keyOf(s))

    /** 网页 songDurationSec 的移植 */
    private fun songDurationSec(s: JSONObject?): Int {
        if (s == null) return 0
        val keys = arrayOf(
            "interval", "duration", "dt", "timeLength", "Duration", "DURATION",
            "songTimeMinutes", "time_public", "playTime", "timelength", "song_play_time"
        )
        var raw: Any? = null
        for (k in keys) {
            if (s.has(k) && !s.isNull(k)) {
                raw = s.opt(k); break
            }
        }
        if (raw == null) return 0
        var num: Double
        if (raw is String) {
            val str = raw.trim()
            if (str.isEmpty()) return 0
            if (Regex("""^\d+:\d{1,2}(:\d{1,2})?$""").matches(str)) {
                val parts = str.split(":").map { it.toIntOrNull() ?: 0 }
                return if (parts.size == 3) parts[0] * 3600 + parts[1] * 60 + parts[2]
                else parts[0] * 60 + parts[1]
            }
            num = str.toDoubleOrNull() ?: return 0
        } else if (raw is Number) {
            num = raw.toDouble()
        } else return 0
        if (!num.isFinite() || num <= 0) return 0
        return if (num > 10000) (num / 1000).roundToInt() else num.roundToInt()
    }

    private fun extractArtistName(s: JSONObject): String {
        s.optString("artist", "").takeIf { it.isNotEmpty() }?.let { return stripEm(it) }
        for (k in arrayOf("singername", "singer_name", "singerName")) {
            val v = s.optString(k, "")
            if (v.isNotEmpty()) return stripEm(v)
        }
        val singerStr = s.opt("singer")
        if (singerStr is String && singerStr.isNotEmpty()) return stripEm(singerStr)
        val singers = s.optJSONArray("singer") ?: s.optJSONArray("singers") ?: s.optJSONArray("singer_list")
        if (singers != null && singers.length() > 0) {
            val parts = ArrayList<String>()
            for (i in 0 until singers.length()) {
                val x = singers.opt(i)
                val n = when (x) {
                    is String -> stripEm(x)
                    is JSONObject -> stripEm(
                        x.optString("name", "").ifEmpty { x.optString("singername", "") }
                            .ifEmpty { x.optString("singer_name", "") }
                            .ifEmpty { x.optString("singerName", "") }
                            .ifEmpty { x.optString("title", "") }
                    )
                    else -> ""
                }
                if (n.isNotEmpty()) parts.add(n)
            }
            if (parts.isNotEmpty()) return parts.joinToString(" / ")
        }
        s.optJSONObject("songInfo")?.let { val a = extractArtistName(it); if (a.isNotEmpty()) return a }
        s.optJSONObject("track")?.let { val a = extractArtistName(it); if (a.isNotEmpty()) return a }
        val alb = s.optJSONObject("album")
        if (alb != null) {
            val v = alb.optString("singername", "").ifEmpty { alb.optString("singer_name", "") }
            if (v.isNotEmpty()) return stripEm(v)
        }
        return ""
    }

    /** 网页 normSong 的移植（QQ 歌曲归一化） */
    private fun normSong(raw: JSONObject?): JSONObject? {
        if (raw == null) return null
        var s: JSONObject = raw
        s.optJSONObject("songInfo")?.let { inner ->
            val merged = JSONObject(inner.toString())
            val keys = s.keys()
            while (keys.hasNext()) {
                val k = keys.next(); merged.put(k, s.opt(k))
            }
            s = merged
        }
        s.optJSONObject("track")?.let { inner ->
            val merged = JSONObject(inner.toString())
            val keys = s.keys()
            while (keys.hasNext()) {
                val k = keys.next(); merged.put(k, s.opt(k))
            }
            s = merged
        }
        val albObj = s.optJSONObject("album")
        var amid = s.optString("albummid", "")
            .ifEmpty { s.optString("albumMid", "") }
            .ifEmpty { s.optString("album_mid", "") }
            .ifEmpty { s.optString("albumPmid", "") }
        if (amid.isEmpty() && albObj != null) {
            amid = albObj.optString("mid", "")
                .ifEmpty { albObj.optString("pmid", "") }
                .ifEmpty { albObj.optString("albumMid", "") }
                .ifEmpty { albObj.optString("albummid", "") }
        }
        val artist = extractArtistName(s)
        val name = stripEm(
            s.optString("title", "").ifEmpty { s.optString("name", "") }
                .ifEmpty { s.optString("songname", "") }
                .ifEmpty { s.optString("songName", "") }
                .ifEmpty { s.optString("song_name", "") }
                .ifEmpty { s.optString("song_title", "") }
        )
        var mid = s.optString("mid", "").ifEmpty { s.optString("songmid", "") }
            .ifEmpty { s.optString("songMid", "") }.ifEmpty { s.optString("media_mid", "") }
            .ifEmpty { s.optString("song_mid", "") }.ifEmpty { s.optString("song_id", "") }
        if (name.isEmpty() || mid.isEmpty()) return null
        var cover = s.optString("cover", "").ifEmpty { s.optString("pic", "") }
            .ifEmpty { s.optString("albumPic", "") }.ifEmpty { s.optString("album_pic", "") }
            .ifEmpty { s.optString("picurl", "") }
        if (cover.isEmpty() && amid.isNotEmpty()) cover = coverUrl(amid)
        val iv = songDurationSec(s)
        var qqId = s.optString("id", "").ifEmpty { s.optString("songid", "") }
            .ifEmpty { s.optString("songId", "") }.ifEmpty { s.optString("song_id", "") }
        if (qqId.isNotEmpty() && !Regex("""^\d+$""").matches(qqId)) qqId = ""
        val out = JSONObject()
        out.put("name", name)
        out.put("artist", artist.ifEmpty { "未知" })
        out.put("songmid", mid)
        out.put("songid", qqId)
        out.put("albummid", amid)
        out.put("albumMid", amid)
        out.put(
            "album",
            (albObj?.optString("name", "")?.ifEmpty { albObj.optString("title", "") } ?: "")
                .ifEmpty { s.optString("albumname", "") }
                .ifEmpty { s.optString("albumName", "") }
                .ifEmpty { s.optString("album_name", "") }
        )
        out.put("cover", if (cover.isNotEmpty()) fixCover(cover) else if (amid.isNotEmpty()) coverUrl(amid) else "")
        out.put("interval", iv)
        out.put("source", s.optString("source", "").ifEmpty { "qq" })
        return out
    }

    private fun kuwoResolvePic(raw: String?, baseHint: String? = null): String {
        if (raw.isNullOrEmpty()) return ""
        var pic = raw.trim().replace(Regex("""^["']|["']$"""), "")
        if (pic.isEmpty() || pic == "null" || pic == "undefined") return ""
        if (pic.startsWith("//")) pic = "https:$pic"
        if (Regex("(?i)^https?://").containsMatchIn(pic)) return pic.replace(Regex("(?i)^http:"), "https:")
        pic = pic.replace(Regex("^/+"), "")
        var base = "https://img1.kuwo.cn/star/albumcover/"
        if (!baseHint.isNullOrEmpty() && baseHint.startsWith("http")) {
            base = baseHint.replace(Regex("/?$"), "/")
        } else {
            val kind = (baseHint ?: "album").lowercase()
            if (kind == "artist" || kind.contains("starheads")) base = "https://img1.kuwo.cn/star/starheads/"
            else if (kind == "playlist" || kind.contains("userpl")) base = "https://img1.kuwo.cn/star/userpl2015/"
        }
        return (base + pic).replace(Regex("(?i)^http:"), "https:")
    }

    // ---------------- 五站歌曲搜索（网页 searchSongs 一套） ----------------

    private fun arrToList(arr: JSONArray?): List<JSONObject> {
        if (arr == null) return emptyList()
        val out = ArrayList<JSONObject>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        return out
    }

    private fun searchQQ(kw: String, page: Int = 1): List<JSONObject> {
        if (kw.isEmpty()) return emptyList()
        // 1) JSONP
        try {
            val url = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=" + enc(kw) +
                "&format=jsonp&p=" + page + "&n=30&new_json=1&cr=1&g_tk=5381&aggr=1&catZhida=1&t=0"
            val data = jsonp(url, 12)
            val raw = arrToList(
                data?.optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list")
                    ?: data?.optJSONObject("data")?.optJSONObject("song")?.optJSONArray("itemlist")
            )
            val list = raw.mapNotNull { normSong(it) }
            if (list.isNotEmpty()) return list
        } catch (_: Exception) {
        }
        // 2) 直连 JSON
        try {
            val u2 = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=" + enc(kw) +
                "&format=json&p=" + page + "&n=30&new_json=1&cr=1&t=0"
            val d2 = parseBody(getText(u2, mapOf("Referer" to "https://y.qq.com/"), 5))
            val raw2 = arrToList(d2?.optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list"))
            return raw2.mapNotNull { normSong(it) }
        } catch (_: Exception) {
        }
        return emptyList()
    }

    private fun searchNetease(kw: String, page: Int = 1): List<JSONObject> {
        if (kw.isEmpty()) return emptyList()
        val offset = (page - 1) * 20
        val hdr = mapOf("Referer" to "https://music.163.com/")
        val songUrl = "https://music.163.com/api/cloudsearch/pc?s=" + enc(kw) +
            "&type=1&limit=20&offset=" + offset
        try {
            val d = parseBody(getText(songUrl, hdr, 5))
            val songs = arrToList(d?.optJSONObject("result")?.optJSONArray("songs"))
            val list = ArrayList<JSONObject>()
            for (s in songs) {
                val artists = arrToList(s.optJSONArray("artists") ?: s.optJSONArray("ar"))
                    .map { it.optString("name", "") }.filter { it.isNotEmpty() }.joinToString(" / ")
                val alb = s.optJSONObject("album") ?: s.optJSONObject("al")
                val album = alb?.optString("name", "") ?: ""
                var pic = alb?.optString("picUrl", "")?.ifEmpty { alb.optString("blurPicUrl", "") } ?: ""
                val id = s.optString("id", "")
                if (id.isEmpty() || s.optString("name", "").isEmpty()) continue
                val o = JSONObject()
                o.put("name", stripEm(s.optString("name", "")))
                o.put("artist", artists.ifEmpty { "未知" })
                o.put("songmid", id); o.put("id", id)
                o.put("albummid", alb?.optString("id", "") ?: "")
                o.put("album", album)
                o.put("cover", if (pic.isNotEmpty()) fixCover(pic.replace(Regex("^http:"), "https:")) else "")
                val durMs = if (s.has("duration")) s.optDouble("duration", 0.0) else s.optDouble("dt", 0.0)
                o.put("interval", (durMs / 1000).roundToInt())
                o.put("source", "netease"); o.put("neteaseId", id)
                list.add(o)
            }
            // 补封面（song/detail）
            val need = list.filter { it.optString("cover", "").isEmpty() }
            if (need.isNotEmpty()) {
                try {
                    val ids = list.joinToString(",") { it.optString("neteaseId", "") }
                    val d2 = parseBody(getText("https://music.163.com/api/song/detail/?ids=[$ids]", hdr, 5))
                    val details = arrToList(d2?.optJSONArray("songs"))
                    val map = HashMap<String, String>()
                    for (ds in details) {
                        val dalb = ds.optJSONObject("album") ?: ds.optJSONObject("al")
                        var pic2 = dalb?.optString("picUrl", "")?.ifEmpty { dalb.optString("blurPicUrl", "") } ?: ""
                        if (pic2.isNotEmpty()) map[ds.optString("id", "")] = fixCover(pic2.replace(Regex("^http:"), "https:"))
                        val al = dalb?.optString("name", "") ?: ""
                        if (al.isNotEmpty()) map[ds.optString("id", "") + "_al"] = al
                        if (pic2.isEmpty() && dalb != null) {
                            val picId = dalb.optString("pic", "")
                            if (Regex("""^\d+$""").matches(picId) && picId != "0") {
                                map[ds.optString("id", "")] = "https://p1.music.126.net/$picId.jpg"
                            }
                        }
                    }
                    for (s in list) {
                        map[s.optString("neteaseId", "")]?.let { s.put("cover", it) }
                        if (s.optString("album", "").isEmpty()) {
                            map[s.optString("neteaseId", "") + "_al"]?.let { s.put("album", it) }
                        }
                    }
                } catch (_: Exception) {
                }
            }
            return list
        } catch (_: Exception) {
        }
        return emptyList()
    }

    private fun mapKuwoList(list: List<JSONObject>): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        for (it in list) {
            val rid = it.optString("MUSICRID", "").ifEmpty { it.optString("musicrid", "") }
                .ifEmpty { it.optString("rid", "") }.ifEmpty { it.optString("DC_TARGETID", "") }
                .ifEmpty { it.optString("id", "") }
                .replace(Regex("(?i)^MUSIC_"), "").trim()
            val name = it.optString("SONGNAME", "").ifEmpty { it.optString("NAME", "") }
                .ifEmpty { it.optString("name", "") }.ifEmpty { it.optString("songname", "") }
                .ifEmpty { it.optString("N", "") }.replace("&nbsp;", " ").trim()
            val artist = it.optString("ARTIST", "").ifEmpty { it.optString("artist", "") }
                .ifEmpty { it.optString("ARTISTNAME", "") }.ifEmpty { it.optString("artistname", "") }
                .replace("&nbsp;", " ").trim()
            val album = it.optString("ALBUM", "").ifEmpty { it.optString("album", "") }
                .replace("&nbsp;", " ").trim()
            val dur = it.optString("DURATION", "").ifEmpty { it.optString("duration", "") }
                .ifEmpty { it.optString("songTimeMinutes", "") }.toIntOrNull() ?: 0
            var pic = it.optString("albumpic", "").ifEmpty { it.optString("hts_albumpic", "") }
                .ifEmpty { it.optString("web_albumpic_short", "") }.ifEmpty { it.optString("pic", "") }
                .ifEmpty { it.optString("pic120", "") }.ifEmpty { it.optString("img", "") }
                .ifEmpty { it.optString("hts_MVPIC", "") }.ifEmpty { it.optString("MVPIC", "") }
                .ifEmpty { it.optString("web_artistpic_short", "") }.ifEmpty { it.optString("artistpic", "") }
            pic = kuwoResolvePic(pic)
            if (pic.isNotEmpty()) pic = pic.replace("/120/", "/500/").replace("_150.", "_500.")
            if (rid.isEmpty() || name.isEmpty()) continue
            val o = JSONObject()
            o.put("name", stripEm(name))
            o.put("artist", stripEm(artist).ifEmpty { "未知" })
            o.put("songmid", rid); o.put("id", rid); o.put("rid", rid)
            o.put("albummid", it.optString("ALBUMID", "").ifEmpty { it.optString("albumid", "") }.ifEmpty { it.optString("albumId", "") })
            o.put("album", stripEm(album))
            o.put("cover", if (pic.isNotEmpty()) fixCover(pic) else "")
            o.put("interval", dur)
            o.put("source", "kuwo")
            out.add(o)
        }
        return out
    }

    private fun searchKuwo(kw: String, page: Int = 1): List<JSONObject> {
        if (kw.isEmpty()) return emptyList()
        val pn = maxOf(0, page - 1)
        val hdr = mapOf("Referer" to "https://www.kuwo.cn/", "Accept" to "application/json, text/plain, */*")
        val urls = listOf(
            "https://search.kuwo.cn/r.s?all=" + enc(kw) + "&ft=music&rn=30&pn=" + pn + "&rformat=json&encoding=utf8&mobi=1&vipver=1",
            "https://search.kuwo.cn/r.s?all=" + enc(kw) + "&ft=music&itemset=web_2013&client=kt&pn=" + pn + "&rn=30&rformat=json&encoding=utf8"
        )
        for (u in urls) {
            try {
                val d = parseBody(getText(u, hdr, 5))
                val list = arrToList(
                    d?.optJSONArray("abslist") ?: d?.optJSONObject("data")?.optJSONArray("list")
                    ?: d?.optJSONObject("data")?.optJSONArray("abslist")
                )
                val mapped = mapKuwoList(list)
                if (mapped.isNotEmpty()) return mapped
            } catch (_: Exception) {
            }
        }
        return emptyList()
    }

    private fun searchKugou(kw: String, page: Int = 1): List<JSONObject> {
        if (kw.isEmpty()) return emptyList()
        val hdr = mapOf("Referer" to "https://www.kugou.com/", "Accept" to "application/json, text/plain, */*")
        val urls = listOf(
            "https://songsearch.kugou.com/song_search_v2?keyword=" + enc(kw) + "&page=" + page + "&pagesize=30&userid=-1&clientver=&platform=WebFilter&filter=2&iscorrection=1&privilege_filter=0&format=jsonp",
            "https://mobilecdn.kugou.com/api/v3/search/song?format=json&keyword=" + enc(kw) + "&page=" + page + "&pagesize=30&showtype=1",
            "https://mobilecdnbj.kugou.com/api/v3/search/song?format=json&keyword=" + enc(kw) + "&page=" + page + "&pagesize=30&showtype=1"
        )
        fun pickList(d: JSONObject?): List<JSONObject> {
            if (d == null) return emptyList()
            val data = d.optJSONObject("data")
            val arr = data?.optJSONArray("info") ?: data?.optJSONArray("lists") ?: data?.optJSONArray("list")
                ?: d.optJSONArray("lists") ?: d.optJSONArray("info") ?: d.optJSONArray("list")
            return arrToList(arr)
        }
        fun mapOne(it: JSONObject): JSONObject? {
            val hash = it.optString("FileHash", "").ifEmpty { it.optString("filehash", "") }
                .ifEmpty { it.optString("HQFileHash", "") }.ifEmpty { it.optString("hash", "") }
                .ifEmpty { it.optString("Hash", "") }.lowercase()
            val name = stripEm(
                it.optString("SongName", "").ifEmpty { it.optString("songname", "") }
                    .ifEmpty { it.optString("songName", "") }.ifEmpty { it.optString("name", "") }
                    .replace(Regex("<[^>]+>"), "")
            )
            val singer = stripEm(
                it.optString("SingerName", "").ifEmpty { it.optString("singername", "") }
                    .ifEmpty { it.optString("singerName", "") }.ifEmpty { it.optString("choricSinger", "") }
                    .ifEmpty { it.optString("singer", "") }.replace(Regex("<[^>]+>"), "")
            )
            val album = stripEm(
                it.optString("AlbumName", "").ifEmpty { it.optString("album_name", "") }
                    .ifEmpty { it.optString("albumName", "") }.replace(Regex("<[^>]+>"), "")
            )
            var dur = it.optDouble("Duration", -1.0)
            if (dur < 0) dur = it.optDouble("duration", -1.0)
            if (dur < 0) dur = it.optDouble("timeLength", 0.0)
            if (dur > 10000) dur = (dur / 1000).roundToInt().toDouble()
            var img = it.optString("img", "").ifEmpty { it.optString("Image", "") }
                .ifEmpty { it.optString("album_img", "") }
                .ifEmpty { it.optJSONObject("trans_param")?.optString("union_cover", "") ?: "" }
            if (img.isNotEmpty()) img = img.replace("{size}", "240").replace(Regex("^http:"), "https:")
            if (hash.isEmpty() || name.isEmpty()) return null
            val o = JSONObject()
            o.put("name", name)
            o.put("artist", singer.ifEmpty { "未知" })
            o.put("songmid", hash); o.put("id", hash); o.put("hash", hash)
            o.put("albummid", "")
            o.put("album", album)
            o.put("cover", if (img.isNotEmpty()) fixCover(img) else "")
            o.put("interval", dur.toInt())
            o.put("source", "kugou")
            return o
        }
        for (u in urls) {
            try {
                val d = parseBody(getText(u, hdr, 5))
                val mapped = pickList(d).mapNotNull { mapOne(it) }
                if (mapped.isNotEmpty()) return mapped
            } catch (_: Exception) {
            }
        }
        return emptyList()
    }

    private fun searchMigu(kw: String, page: Int = 1): List<JSONObject> {
        if (kw.isEmpty()) return emptyList()
        val hdr = mapOf("Referer" to "https://music.migu.cn/", "Accept" to "application/json, text/plain, */*")
        val url = "https://pd.musicapp.migu.cn/MIGUM3.0/v1.0/content/search_all.do?text=" + enc(kw) +
            "&pageNo=" + page + "&pageSize=30&searchSwitch=" +
            enc("{\"song\":1,\"album\":0,\"singer\":0,\"tagSong\":0,\"mvSong\":0,\"songlist\":0,\"bestShow\":0}")
        try {
            val d = parseBody(getText(url, hdr, 5))
            val result = arrToList(
                d?.optJSONObject("songResultData")?.optJSONArray("result")
                    ?: d?.optJSONObject("data")?.optJSONObject("songResultData")?.optJSONArray("result")
            )
            val out = ArrayList<JSONObject>()
            for (s in result) {
                val mid = s.optString("copyrightId", "").ifEmpty { s.optString("songId", "") }
                    .ifEmpty { s.optString("contentId", "") }.ifEmpty { s.optString("id", "") }
                val name = stripEm(s.optString("songName", "").ifEmpty { s.optString("name", "") }.ifEmpty { s.optString("title", "") })
                val artistsArr = s.optJSONArray("singerList") ?: s.optJSONArray("singers")
                var artist = ""
                if (artistsArr != null) {
                    val parts = ArrayList<String>()
                    for (i in 0 until artistsArr.length()) {
                        val a = artistsArr.opt(i)
                        val n = when (a) {
                            is JSONObject -> a.optString("name", "").ifEmpty { a.optString("singerName", "") }
                            is String -> a
                            else -> ""
                        }
                        if (n.isNotEmpty()) parts.add(n)
                    }
                    artist = parts.joinToString(" / ")
                } else {
                    artist = s.optString("singerName", "")
                }
                val album = stripEm(s.optString("albumName", "").ifEmpty { s.optString("album", "") })
                var pic = ""
                val imgs = s.optJSONArray("imgItems") ?: s.optJSONArray("imgs") ?: s.optJSONArray("albumImgItems")
                if (imgs != null && imgs.length() > 0) {
                    val f = imgs.optJSONObject(0)
                    pic = f?.optString("img", "")?.ifEmpty { f.optString("url", "") }?.ifEmpty { f.optString("pic", "") } ?: ""
                }
                if (pic.isEmpty()) {
                    pic = s.optString("cover", "").ifEmpty { s.optString("pic", "") }
                        .ifEmpty { s.optString("imgUrl", "") }.ifEmpty { s.optString("albumPic", "") }
                }
                if (pic.isNotEmpty()) pic = pic.replace(Regex("^http:"), "https:")
                if (mid.isEmpty() || name.isEmpty()) continue
                val o = JSONObject()
                o.put("name", name)
                o.put("artist", stripEm(artist).ifEmpty { "未知" })
                o.put("songmid", mid); o.put("id", mid)
                o.put("copyrightId", s.optString("copyrightId", ""))
                o.put("contentId", s.optString("contentId", ""))
                o.put("miguSongId", s.optString("songId", "").ifEmpty { s.optString("id", "") })
                o.put("albummid", "")
                o.put("album", album)
                o.put("cover", if (pic.isNotEmpty()) fixCover(pic) else "")
                o.put("interval", 0)
                o.put("source", "migu")
                out.add(o)
            }
            return out
        } catch (_: Exception) {
        }
        return emptyList()
    }

    private fun searchSongs(kw: String, page: Int = 1, platOverride: String? = null): List<JSONObject> {
        val p = platOverride ?: plat()
        var list: List<JSONObject> = try {
            when (p) {
                "netease" -> searchNetease(kw, page)
                "kuwo" -> searchKuwo(kw, page)
                "kugou" -> searchKugou(kw, page)
                "migu" -> searchMigu(kw, page)
                else -> searchQQ(kw, page)
            }
        } catch (_: Exception) {
            emptyList()
        }
        if (list.isEmpty() && p != "qq") {
            try {
                list = searchQQ(kw, page)
            } catch (_: Exception) {
            }
        }
        return list
    }

    // ---------------- 歌手搜索（网页 searchSingers 一套） ----------------

    private fun normSinger(s: JSONObject): JSONObject? {
        val mid = s.optString("singerMID", "").ifEmpty { s.optString("singer_mid", "") }
            .ifEmpty { s.optString("mid", "") }.ifEmpty { s.optString("singerMid", "") }
            .ifEmpty { s.optString("id", "") }
        val name = s.optString("singerName", "").ifEmpty { s.optString("singer_name", "") }
            .ifEmpty { s.optString("name", "") }.ifEmpty { s.optString("singer", "") }
        if (name.isEmpty()) return null
        var pic = s.optString("singerPic", "").ifEmpty { s.optString("singer_pic", "") }
            .ifEmpty { s.optString("pic", "") }
        if (pic.isEmpty() && mid.isNotEmpty()) pic = coverUrl(mid, "singer")
        if (pic.isNotEmpty()) pic = fixCover(pic)
        val o = JSONObject()
        o.put("mid", mid); o.put("name", name); o.put("cover", pic)
        o.put("songnum", s.optInt("songNum", s.optInt("song_num", s.optInt("musicNum", s.optInt("songnum", 0)))))
        o.put("albumnum", s.optInt("albumNum", s.optInt("album_num", s.optInt("albumnum", 0))))
        o.put("type", "singer")
        return o
    }

    private fun smartbox(kw: String): Triple<List<JSONObject>, List<JSONObject>, List<JSONObject>> {
        if (kw.isEmpty()) return Triple(emptyList(), emptyList(), emptyList())
        try {
            val url = "https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg?key=" + enc(kw) +
                "&format=jsonp&inCharset=utf8&outCharset=utf-8"
            val data = jsonp(url, 10)
            val d = data?.optJSONObject("data") ?: return Triple(emptyList(), emptyList(), emptyList())
            val singers = arrToList(d.optJSONObject("singer")?.optJSONArray("itemlist")).mapNotNull { normSinger(it) }
            val albums = arrToList(d.optJSONObject("album")?.optJSONArray("itemlist")).map { a ->
                val o = JSONObject()
                o.put("mid", a.optString("mid", ""))
                o.put("name", a.optString("name", ""))
                val pic = a.optString("pic", "")
                o.put("cover", if (pic.isNotEmpty()) fixCover(pic) else if (a.optString("mid", "").isNotEmpty()) coverUrl(a.optString("mid", "")) else "")
                o.put("artist", a.optString("singer", ""))
                o.put("type", "album")
                o
            }
            val songs = arrToList(d.optJSONObject("song")?.optJSONArray("itemlist"))
            return Triple(singers, albums, songs)
        } catch (_: Exception) {
        }
        return Triple(emptyList(), emptyList(), emptyList())
    }

    private fun searchSingersFromSongs(kw: String): List<JSONObject> {
        val songs = try {
            searchSongs(kw)
        } catch (_: Exception) {
            emptyList()
        }
        val seen = HashSet<String>()
        val out = ArrayList<JSONObject>()
        for (s in songs) {
            val raw = (s.optString("artist", "").ifEmpty { s.optString("singer", "") }).replace(Regex("<[^>]+>"), "")
            for (part in raw.split(Regex("[/、,&｜|]"))) {
                val name = part.trim()
                if (name.isEmpty() || name == "未知" || seen.contains(name)) continue
                seen.add(name)
                val o = JSONObject()
                o.put("mid", "sg_" + s.optString("source", "x") + "_" + name)
                o.put("name", name)
                o.put("cover", s.optString("cover", ""))
                o.put("songnum", 0); o.put("albumnum", 0)
                o.put("type", "singer")
                o.put("source", s.optString("source", "").ifEmpty { plat() })
                out.add(o)
            }
        }
        return out
    }

    private fun searchSingersQQ(kw: String): List<JSONObject> {
        val seen = HashSet<String>()
        val out = ArrayList<JSONObject>()
        fun push(sg: JSONObject?) {
            if (sg == null || sg.optString("name", "").isEmpty()) return
            val k = sg.optString("mid", "") + "|" + sg.optString("name", "")
            if (seen.contains(k)) return
            seen.add(k)
            if (sg.optString("source", "").isEmpty()) sg.put("source", "qq")
            out.add(sg)
        }
        try {
            smartbox(kw).first.forEach { push(it) }
        } catch (_: Exception) {
        }
        try {
            val url = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=" + enc(kw) +
                "&format=jsonp&p=1&n=20&new_json=1&cr=1&t=0"
            val data = jsonp(url, 10)
            val zh = data?.optJSONObject("data")?.optJSONObject("zhida")?.optJSONObject("zhida_singer")
            if (zh != null) {
                val z = JSONObject()
                z.put("singerMID", zh.optString("singerMID", ""))
                z.put("singerName", zh.optString("singerName", ""))
                z.put("singerPic", zh.optString("singerPic", ""))
                z.put("songNum", zh.optInt("songNum", 0))
                z.put("albumNum", zh.optInt("albumNum", 0))
                push(normSinger(z))
            }
            val songs = arrToList(data?.optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list"))
            for (s in songs) {
                for (sg in arrToList(s.optJSONArray("singer"))) {
                    val z = JSONObject()
                    z.put("mid", sg.optString("mid", "").ifEmpty { sg.optString("singerMID", "") })
                    z.put("name", sg.optString("name", "").ifEmpty { sg.optString("singerName", "") })
                    z.put("singerPic", sg.optString("pic", ""))
                    push(normSinger(z))
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun searchSingersNetease(kw: String): List<JSONObject> {
        val hdr = mapOf("Referer" to "https://music.163.com/")
        val url = "https://music.163.com/api/search/get?s=" + enc(kw) + "&type=100&limit=20&offset=0"
        try {
            val d = parseBody(getText(url, hdr, 5))
            val arts = arrToList(d?.optJSONObject("result")?.optJSONArray("artists"))
            val list = ArrayList<JSONObject>()
            for (a in arts) {
                var pic = a.optString("picUrl", "").ifEmpty { a.optString("img1v1Url", "") }
                if (a.optString("name", "").isEmpty()) continue
                val o = JSONObject()
                o.put("mid", "ne_ar_" + a.optString("id", ""))
                o.put("name", a.optString("name", ""))
                o.put("cover", if (pic.isNotEmpty()) fixCover(pic.replace(Regex("^http:"), "https:")) else "")
                o.put("songnum", a.optInt("musicSize", 0))
                o.put("albumnum", a.optInt("albumSize", 0))
                o.put("type", "singer"); o.put("source", "netease")
                o.put("neteaseId", a.optString("id", ""))
                list.add(o)
            }
            if (list.isNotEmpty()) return list
        } catch (_: Exception) {
        }
        return searchSingersFromSongs(kw)
    }

    private fun searchSingersKuwo(kw: String): List<JSONObject> {
        val hdr = mapOf("Referer" to "https://www.kuwo.cn/", "Accept" to "application/json, text/plain, */*")
        val url = "https://search.kuwo.cn/r.s?all=" + enc(kw) + "&ft=artist&rn=20&pn=0&rformat=json&encoding=utf8&mobi=1"
        try {
            val d = parseBody(getText(url, hdr, 5))
            val list = arrToList(
                d?.optJSONArray("abslist") ?: d?.optJSONArray("artistlist")
                ?: d?.optJSONObject("data")?.optJSONArray("list")
            )
            val basePic = d?.optString("BASEPICPATH", "")?.ifEmpty { d.optString("basepicpath", "") }
                ?.ifEmpty { d.optString("ARTISTPIC", "") }?.ifEmpty { "https://img1.kuwo.cn/star/starheads/" }
                ?: "https://img1.kuwo.cn/star/starheads/"
            val mapped = ArrayList<JSONObject>()
            for (it in list) {
                val name = it.optString("ARTIST", "").ifEmpty { it.optString("artist", "") }
                    .ifEmpty { it.optString("name", "") }.ifEmpty { it.optString("NAME", "") }
                    .replace("&nbsp;", " ").trim()
                val id = it.optString("ARTISTID", "").ifEmpty { it.optString("artistid", "") }
                    .ifEmpty { it.optString("id", "") }.ifEmpty { it.optString("DC_TARGETID", "") }
                    .ifEmpty { name }
                var pic = it.optString("hts_PIC", "").ifEmpty { it.optString("hts_pic", "") }
                    .ifEmpty { it.optString("PIC", "") }.ifEmpty { it.optString("pic", "") }
                    .ifEmpty { it.optString("img", "") }.ifEmpty { it.optString("image", "") }
                    .ifEmpty { it.optString("PICPATH", "") }.ifEmpty { it.optString("picpath", "") }
                    .ifEmpty { it.optString("artistpic", "") }.ifEmpty { it.optString("artistPic", "") }
                pic = kuwoResolvePic(pic, basePic)
                if (name.isEmpty()) continue
                val o = JSONObject()
                o.put("mid", "kw_ar_$id"); o.put("name", name)
                o.put("cover", if (pic.isNotEmpty()) fixCover(pic) else "")
                o.put("songnum", it.optString("SONGNUM", "").ifEmpty { it.optString("songnum", "") }.toIntOrNull() ?: 0)
                o.put("albumnum", 0)
                o.put("type", "singer"); o.put("source", "kuwo"); o.put("rid", id)
                mapped.add(o)
            }
            if (mapped.isNotEmpty()) return mapped
        } catch (_: Exception) {
        }
        return searchSingersFromSongs(kw)
    }

    private fun searchSingersKugou(kw: String): List<JSONObject> {
        val hdr = mapOf("Referer" to "https://www.kugou.com/", "Accept" to "application/json")
        val q = enc(kw)
        val urls = listOf(
            "https://msearch.kugou.com/api/v3/search/singer?format=json&keyword=$q&page=1&pagesize=20",
            "https://mobileservice.kugou.com/api/v3/search/singer?format=json&keyword=$q&page=1&pagesize=20",
            "https://mobilecdn.kugou.com/api/v3/search/singer?format=json&keyword=$q&page=1&pagesize=12"
        )
        for (u in urls) {
            try {
                val d = parseBody(getText(u, hdr, 5))
                val data = d?.optJSONObject("data")
                val list = arrToList(
                    data?.optJSONArray("info") ?: data?.optJSONArray("lists") ?: data?.optJSONArray("list")
                    ?: d?.optJSONArray("lists") ?: d?.optJSONArray("info")
                )
                val mapped = ArrayList<JSONObject>()
                for (it in list) {
                    val name = it.optString("singername", "").ifEmpty { it.optString("SingerName", "") }
                        .ifEmpty { it.optString("name", "") }.replace(Regex("<[^>]+>"), "").trim()
                    if (name.isEmpty()) continue
                    val id = it.optString("singerid", "").ifEmpty { it.optString("SingerId", "") }
                        .ifEmpty { it.optString("id", "") }.ifEmpty { name }
                    var pic = it.optString("imgurl", "").ifEmpty { it.optString("image", "") }
                        .ifEmpty { it.optString("img", "") }
                    if (pic.isNotEmpty()) pic = pic.replace("{size}", "240").replace(Regex("^http:"), "https:")
                    val o = JSONObject()
                    o.put("mid", "kg_ar_$id"); o.put("name", name)
                    o.put("cover", pic)
                    o.put("songnum", 0); o.put("albumnum", 0)
                    o.put("type", "singer"); o.put("source", "kugou")
                    mapped.add(o)
                }
                if (mapped.isNotEmpty()) return mapped
            } catch (_: Exception) {
            }
        }
        return searchSingersFromSongs(kw)
    }

    private fun searchSingersMigu(kw: String): List<JSONObject> {
        val hdr = mapOf("Referer" to "https://music.migu.cn/", "Accept" to "application/json")
        val url = "https://pd.musicapp.migu.cn/MIGUM3.0/v1.0/content/search_all.do?text=" + enc(kw) +
            "&pageNo=1&pageSize=20&searchSwitch=" +
            enc("{\"song\":0,\"album\":0,\"singer\":1,\"tagSong\":0,\"mvSong\":0,\"songlist\":0,\"bestShow\":0}")
        try {
            val d = parseBody(getText(url, hdr, 5))
            val arts = arrToList(
                d?.optJSONObject("singerResultData")?.optJSONArray("result")
                    ?: d?.optJSONObject("data")?.optJSONObject("singerResultData")?.optJSONArray("result")
            )
            val mapped = ArrayList<JSONObject>()
            for (a in arts) {
                val id = a.optString("id", "").ifEmpty { a.optString("singerId", "") }
                val name = a.optString("name", "").ifEmpty { a.optString("singerName", "") }
                if (name.isEmpty()) continue
                var pic = ""
                val imgs = a.optJSONArray("imgItems") ?: a.optJSONArray("imgs")
                if (imgs != null && imgs.length() > 0) {
                    val f = imgs.optJSONObject(0)
                    pic = f?.optString("img", "")?.ifEmpty { f.optString("url", "") } ?: ""
                }
                if (pic.isEmpty()) {
                    pic = a.optString("singerPic", "").ifEmpty { a.optString("picUrl", "") }
                        .ifEmpty { a.optString("imgUrl", "") }
                }
                val o = JSONObject()
                o.put("mid", "mg_ar_" + id.ifEmpty { name })
                o.put("name", name)
                o.put("cover", if (pic.isNotEmpty()) fixCover(pic.replace(Regex("^http:"), "https:")) else "")
                o.put("songnum", 0); o.put("albumnum", 0)
                o.put("type", "singer"); o.put("source", "migu")
                mapped.add(o)
            }
            if (mapped.isNotEmpty()) return mapped
        } catch (_: Exception) {
        }
        return searchSingersFromSongs(kw)
    }

    private fun searchSingers(kw: String): List<JSONObject> {
        if (kw.isEmpty()) return emptyList()
        val p = plat()
        var list: List<JSONObject> = try {
            when (p) {
                "netease" -> searchSingersNetease(kw)
                "kuwo" -> searchSingersKuwo(kw)
                "kugou" -> searchSingersKugou(kw)
                "migu" -> searchSingersMigu(kw)
                else -> searchSingersQQ(kw)
            }
        } catch (_: Exception) {
            emptyList()
        }
        if (list.isEmpty()) {
            try {
                list = searchSingersFromSongs(kw)
            } catch (_: Exception) {
            }
        }
        return list
    }

    // ---------------- 歌单搜索（网页 searchPlaylists 一套） ----------------

    private fun normPlaylist(raw: JSONObject?): JSONObject? {
        if (raw == null) return null
        var p: JSONObject = raw
        p.optJSONObject("basic")?.let { b ->
            val merged = JSONObject(p.toString())
            val keys = b.keys()
            while (keys.hasNext()) {
                val k = keys.next(); merged.put(k, b.opt(k))
            }
            p = merged
        }
        p.optJSONObject("doc")?.let { dc ->
            val merged = JSONObject(p.toString())
            val keys = dc.keys()
            while (keys.hasNext()) {
                val k = keys.next(); merged.put(k, dc.opt(k))
            }
            p = merged
        }
        val rawId = p.optString("dissid", "").ifEmpty { p.optString("disstid", "") }
            .ifEmpty { p.optString("diss_id", "") }.ifEmpty { p.optString("tid", "") }
            .ifEmpty { p.optString("content_id", "") }.ifEmpty { p.optString("docid", "") }
            .ifEmpty { p.optString("id", "") }
        val id = rawId.replace(Regex("^0+(?=\\d)"), "")
        val title = stripEm(
            p.optString("dissname", "").ifEmpty { p.optString("title", "") }
                .ifEmpty { p.optString("name", "") }.ifEmpty { p.optString("diss_name", "") }
                .ifEmpty { p.optString("songlist_name", "") }
        )
        var cover = p.optString("imgurl", "").ifEmpty { p.optString("logo", "") }
            .ifEmpty { p.optString("cover", "") }.ifEmpty { p.optString("pic", "") }
            .ifEmpty { p.optString("picurl", "") }.ifEmpty { p.optString("pic_url", "") }
            .ifEmpty { p.optString("cover_url", "") }
        if (cover.isNotEmpty()) cover = fixCover(cover)
        if (id.isEmpty() || title.isEmpty()) return null
        val o = JSONObject()
        o.put("id", id); o.put("name", title); o.put("cover", cover)
        o.put("listen", p.optLong("listennum", p.optLong("listen_num", p.optLong("listen_count", 0))))
        o.put("type", "playlist")
        // 保留打开详情要用的原始字段
        for (k in arrayOf("source", "creator", "kind", "topId", "dirid")) {
            if (p.has(k)) o.put(k, p.opt(k))
        }
        return o
    }

    private fun digPlaylistRaw(d: JSONObject?): List<JSONObject> {
        if (d == null) return emptyList()
        var node: JSONObject? = d.optJSONObject("req") ?: d.optJSONObject("req_1") ?: d.optJSONObject("req_0")
            ?: d.optJSONObject("music.search.SearchCgiService") ?: d
        var data: JSONObject? = node?.optJSONObject("data") ?: node
        if (data?.has("data") == true && data.optJSONObject("data") != null) data = data.optJSONObject("data")
        var body: JSONObject? = data?.optJSONObject("body") ?: data
        if (d.optJSONObject("data")?.let { it.has("diss") || it.has("songlist") } == true) body = d.optJSONObject("data")
        if (body == null) return emptyList()
        var raw: JSONArray? = body.optJSONArray("item_songlist") ?: body.optJSONArray("songlist")
            ?: body.optJSONArray("diss") ?: body.optJSONArray("playlist") ?: body.optJSONArray("list")
        var items = listOf<JSONObject>()
        if (raw != null) items = arrToList(raw)
        else {
            val rawObj = body.optJSONObject("item_songlist") ?: body.optJSONObject("songlist")
                ?: body.optJSONObject("diss") ?: body.optJSONObject("playlist") ?: body.optJSONObject("list")
            if (rawObj != null) {
                val inner = rawObj.optJSONArray("list") ?: rawObj.optJSONArray("item_list")
                    ?: rawObj.optJSONArray("songlist") ?: rawObj.optJSONArray("disslist")
                    ?: rawObj.optJSONArray("itemlist")
                items = arrToList(inner)
            }
        }
        if (items.isEmpty() && body.optJSONArray("list") != null) items = arrToList(body.optJSONArray("list"))
        val out = ArrayList<JSONObject>()
        for (it in items) {
            var x = it.optJSONObject("doc") ?: it.optJSONObject("playlist") ?: it.optJSONObject("diss") ?: it
            x.optJSONObject("basic")?.let { b ->
                val merged = JSONObject(x.toString())
                val keys = b.keys()
                while (keys.hasNext()) {
                    val k = keys.next(); merged.put(k, b.opt(k))
                }
                x = merged
            }
            out.add(x)
        }
        return out
    }

    private fun searchPlaylistsQQ(kw: String): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        val seen = HashSet<String>()
        fun pushAll(arr: List<JSONObject>) {
            for (p in arr) {
                val n = normPlaylist(p) ?: continue
                val id = n.optString("id", "")
                if (id.isEmpty() || seen.contains(id)) continue
                n.put("source", "qq")
                seen.add(id)
                out.add(n)
            }
        }
        fun harvest(d: JSONObject?) {
            if (d == null) return
            pushAll(digPlaylistRaw(d))
            val data = d.optJSONObject("data") ?: d
            pushAll(arrToList(data.optJSONObject("diss")?.optJSONArray("list") ?: data.optJSONObject("diss")?.optJSONArray("itemlist")))
            pushAll(arrToList(data.optJSONObject("songlist")?.optJSONArray("list") ?: data.optJSONObject("songlist")?.optJSONArray("itemlist")))
            pushAll(arrToList(data.optJSONObject("playlist")?.optJSONArray("list") ?: data.optJSONObject("playlist")?.optJSONArray("itemlist")))
        }
        fun musicuSearch(methodName: String, mobile: Boolean): Future<*> = io.submit {
            val comm = if (mobile) {
                "{\"ct\":11,\"cv\":10030020,\"g_tk\":5381,\"uin\":\"0\",\"format\":\"json\",\"platform\":\"h5\",\"needNewCode\":1}"
            } else {
                "{\"ct\":24,\"cv\":0,\"g_tk\":5381,\"uin\":\"0\",\"format\":\"json\",\"platform\":\"yqq.json\"}"
            }
            val payload = "{\"comm\":" + comm + ",\"req_1\":{\"method\":\"" + methodName +
                "\",\"module\":\"music.search.SearchCgiService\",\"param\":{\"grp\":1,\"num_per_page\":30,\"page_num\":1,\"query\":" +
                JSONObject.quote(kw) + ",\"search_type\":3,\"highlight\":0,\"nqc_flag\":0,\"searchid\":\"" +
                System.currentTimeMillis() + (Math.random() * 1e6).toInt() + "\"}}}"
            val url = "https://u.y.qq.com/cgi-bin/musicu.fcg?data=" + enc(payload)
            harvest(jsonp(url, 10))
        }
        // 三路并行、整体 2.8 秒封顶（网页 Promise.race 同款）
        val f1 = io.submit {
            harvest(
                jsonp(
                    "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=" + enc(kw) +
                        "&format=jsonp&p=1&n=30&new_json=1&cr=1&aggr=1&catZhida=1&t=3&g_tk=5381", 8
                )
            )
        }
        val f2 = musicuSearch("DoSearchForQQMusicMobile", true)
        val f3 = musicuSearch("DoSearchForQQMusicDesktop", false)
        try {
            val deadline = System.currentTimeMillis() + 2800
            for (f in listOf(f1, f2, f3)) {
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) break
                try {
                    f.get(left, TimeUnit.MILLISECONDS)
                } catch (_: Exception) {
                    break
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun searchPlaylistsNetease(kw: String): List<JSONObject> {
        val hdr = mapOf("Referer" to "https://music.163.com/")
        val url = "https://music.163.com/api/search/get?s=" + enc(kw) + "&type=1000&limit=30&offset=0"
        try {
            val d = parseBody(getText(url, hdr, 5))
            val list = arrToList(d?.optJSONObject("result")?.optJSONArray("playlists"))
            val out = ArrayList<JSONObject>()
            for (p in list) {
                val id = p.optString("id", "")
                val cover = p.optString("coverImgUrl", "").ifEmpty { p.optString("picUrl", "") }
                if (id.isEmpty() || p.optString("name", "").isEmpty()) continue
                val o = JSONObject()
                o.put("id", id); o.put("name", p.optString("name", ""))
                o.put("cover", if (cover.isNotEmpty()) fixCover(cover.replace(Regex("^http:"), "https:")) else "")
                o.put("source", "netease")
                o.put("listen", p.optLong("playCount", 0))
                o.put("creator", p.optJSONObject("creator")?.optString("nickname", "") ?: "")
                o.put("type", "playlist")
                out.add(o)
            }
            return out
        } catch (_: Exception) {
        }
        return emptyList()
    }

    private fun searchPlaylistsKuwo(kw: String): List<JSONObject> {
        val hdr = mapOf("Referer" to "https://www.kuwo.cn/", "Accept" to "application/json, text/plain, */*")
        val q = enc(kw)
        val urls = listOf(
            "https://wapi.kuwo.cn/api/www/search/searchPlayListBykeyWord?key=$q&pn=0&rn=30&httpsStatus=1",
            "https://search.kuwo.cn/r.s?all=$q&ft=playlist&rn=30&pn=0&rformat=json&encoding=utf8&mobi=1",
            "https://search.kuwo.cn/r.s?all=$q&ft=playlist&rn=30&pn=0&rformat=json&encoding=utf8",
            "https://m.kuwo.cn/newh5app/api/www/search/searchPlayListBykeyWord?key=$q&pn=0&rn=30&httpsStatus=1"
        )
        fun mapList(list: List<JSONObject>, basePic: String): List<JSONObject> {
            val out = ArrayList<JSONObject>()
            for (it in list) {
                val id = it.optString("PLAYLISTID", "").ifEmpty { it.optString("playlistid", "") }
                    .ifEmpty { it.optString("pid", "") }.ifEmpty { it.optString("id", "") }
                    .ifEmpty { it.optString("DC_TARGETID", "") }.trim()
                val name = it.optString("NAME", "").ifEmpty { it.optString("name", "") }
                    .ifEmpty { it.optString("PLAYLIST", "") }.ifEmpty { it.optString("title", "") }
                    .replace("&nbsp;", " ").trim()
                var pic = it.optString("hts_pic", "").ifEmpty { it.optString("hts_PIC", "") }
                    .ifEmpty { it.optString("pic", "") }.ifEmpty { it.optString("PIC", "") }
                    .ifEmpty { it.optString("img", "") }.ifEmpty { it.optString("image", "") }
                    .ifEmpty { it.optString("PICPATH", "") }.ifEmpty { it.optString("picpath", "") }
                    .ifEmpty { it.optString("logo", "") }
                pic = kuwoResolvePic(pic, basePic.ifEmpty { "playlist" })
                if (id.isEmpty() || name.isEmpty()) continue
                val o = JSONObject()
                o.put("id", id); o.put("name", name)
                o.put("cover", if (pic.isNotEmpty()) fixCover(pic) else "")
                o.put("source", "kuwo")
                o.put("creator", it.optString("uname", "").ifEmpty { it.optString("USERNAME", "") }
                    .ifEmpty { it.optString("nickname", "") }.ifEmpty { it.optString("userName", "") })
                val listen = it.optString("playcnt", "").ifEmpty { it.optString("listencnt", "") }
                    .ifEmpty { it.optString("listenCnt", "") }.toLongOrNull() ?: 0
                o.put("listen", listen)
                o.put("type", "playlist")
                out.add(o)
            }
            return out
        }
        for (u in urls) {
            try {
                val d = parseBody(getText(u, hdr, 10)) ?: continue
                val list = arrToList(
                    d.optJSONArray("abslist") ?: d.optJSONObject("data")?.optJSONArray("list")
                    ?: d.optJSONObject("data")?.optJSONArray("abslist") ?: d.optJSONArray("list")
                )
                val basePic = d.optString("BASEPICPATH", "").ifEmpty { d.optString("basepicpath", "") }
                val mapped = mapList(list, basePic)
                if (mapped.isNotEmpty()) return mapped
            } catch (_: Exception) {
            }
        }
        return emptyList()
    }

    private fun searchPlaylistsKugou(kw: String): List<JSONObject> {
        val hdr = mapOf("Referer" to "https://www.kugou.com/", "Accept" to "application/json")
        val q = enc(kw)
        val urls = listOf(
            "https://msearch.kugou.com/api/v3/search/special?format=json&keyword=$q&page=1&pagesize=30&version=9108",
            "https://mobileservice.kugou.com/api/v3/search/special?format=json&keyword=$q&page=1&pagesize=30&version=9108",
            "https://msearch.kugou.com/api/v3/search/special?keyword=$q&page=1&pagesize=30&version=9108&sver=2"
        )
        for (u in urls) {
            try {
                val d = parseBody(getText(u, hdr, 5))
                val data = d?.optJSONObject("data")
                val list = arrToList(
                    data?.optJSONArray("info") ?: data?.optJSONArray("lists") ?: data?.optJSONArray("list")
                    ?: d?.optJSONArray("lists") ?: d?.optJSONArray("info")
                )
                val mapped = ArrayList<JSONObject>()
                for (it in list) {
                    val id = it.optString("specialid", "").ifEmpty { it.optString("specialId", "") }
                        .ifEmpty { it.optString("id", "") }.ifEmpty { it.optString("gid", "") }
                        .ifEmpty { it.optString("global_collection_id", "") }.trim()
                    if (id.isEmpty() || id == "0") continue
                    var pic = it.optString("imgurl", "").ifEmpty { it.optString("imgUrl", "") }
                        .ifEmpty { it.optString("sizable_cover", "") }.ifEmpty { it.optString("cover", "") }
                    if (pic.isNotEmpty()) pic = pic.replace("{size}", "240").replace(Regex("^http:"), "https:")
                    val title = it.optString("specialname", "").ifEmpty { it.optString("specialName", "") }
                        .ifEmpty { it.optString("name", "") }.ifEmpty { it.optString("special_name", "") }
                    if (title.isEmpty()) continue
                    val o = JSONObject()
                    o.put("id", id); o.put("name", title)
                    o.put("cover", if (pic.isNotEmpty()) fixCover(pic) else "")
                    o.put("source", "kugou")
                    o.put("creator", it.optString("nickname", "").ifEmpty { it.optString("username", "") })
                    o.put("listen", it.optLong("playcount", it.optLong("playCount", 0)))
                    o.put("type", "playlist")
                    mapped.add(o)
                }
                if (mapped.isNotEmpty()) return mapped
            } catch (_: Exception) {
            }
        }
        return emptyList()
    }

    private fun searchPlaylistsMigu(kw: String): List<JSONObject> {
        val hdr = mapOf("Referer" to "https://music.migu.cn/", "Accept" to "application/json")
        val url = "https://pd.musicapp.migu.cn/MIGUM3.0/v1.0/content/search_all.do?text=" + enc(kw) +
            "&pageNo=1&pageSize=30&searchSwitch=" +
            enc("{\"song\":0,\"album\":0,\"singer\":0,\"tagSong\":0,\"mvSong\":0,\"songlist\":1,\"bestShow\":0}")
        try {
            val d = parseBody(getText(url, hdr, 5))
            val pl = arrToList(
                d?.optJSONObject("songListResultData")?.optJSONArray("result")
                    ?: d?.optJSONObject("songlistResultData")?.optJSONArray("result")
                    ?: d?.optJSONObject("data")?.optJSONObject("songListResultData")?.optJSONArray("result")
            )
            val out = ArrayList<JSONObject>()
            for (p in pl) {
                val id = p.optString("id", "").ifEmpty { p.optString("musicListId", "") }
                if (id.isEmpty()) continue
                var cover = ""
                val imgs = p.optJSONArray("imgItems") ?: p.optJSONArray("imgs")
                if (imgs != null && imgs.length() > 0) {
                    val f = imgs.optJSONObject(0)
                    cover = f?.optString("img", "")?.ifEmpty { f.optString("url", "") } ?: ""
                }
                if (cover.isEmpty()) {
                    cover = p.optString("musicListPicUrl", "").ifEmpty { p.optString("picUrl", "") }
                        .ifEmpty { p.optString("cover", "") }.ifEmpty { p.optString("image", "") }
                }
                val title = p.optString("name", "").ifEmpty { p.optString("title", "") }
                if (title.isEmpty()) continue
                val o = JSONObject()
                o.put("id", id); o.put("name", title)
                o.put("cover", if (cover.isNotEmpty()) fixCover(cover.replace(Regex("^http:"), "https:")) else "")
                o.put("source", "migu")
                o.put("creator", p.optString("userName", "").ifEmpty { p.optString("nickname", "") })
                o.put("type", "playlist")
                out.add(o)
            }
            return out
        } catch (_: Exception) {
        }
        return emptyList()
    }

    private fun searchPlaylists(kw: String): List<JSONObject> {
        if (kw.isEmpty()) return emptyList()
        val p = plat()
        var list: List<JSONObject> = try {
            when (p) {
                "netease" -> searchPlaylistsNetease(kw)
                "kuwo" -> searchPlaylistsKuwo(kw)
                "kugou" -> searchPlaylistsKugou(kw)
                "migu" -> searchPlaylistsMigu(kw)
                else -> searchPlaylistsQQ(kw)
            }
        } catch (_: Exception) {
            emptyList()
        }
        if (list.isEmpty() && p != "qq") {
            try {
                Thread.sleep(280)
                list = when (p) {
                    "netease" -> searchPlaylistsNetease(kw)
                    "kuwo" -> searchPlaylistsKuwo(kw)
                    "kugou" -> searchPlaylistsKugou(kw)
                    "migu" -> searchPlaylistsMigu(kw)
                    else -> list
                }
            } catch (_: Exception) {
            }
        }
        if (list.isEmpty() && p != "qq") {
            try {
                list = searchPlaylistsQQ(kw)
            } catch (_: Exception) {
            }
        }
        return list
    }

    // ---------------- 专辑搜索与曲目（网页 searchAlbums/fetchAlbumSongs） ----------------

    private fun searchAlbumsFromSongs(kw: String): List<JSONObject> {
        val songs = try {
            searchSongs(kw)
        } catch (_: Exception) {
            emptyList()
        }
        val seen = HashSet<String>()
        val out = ArrayList<JSONObject>()
        for (s in songs) {
            val name = (s.optString("album", "")).replace(Regex("<[^>]+>"), "").trim()
            if (name.isEmpty() || name == "未知" || seen.contains(name)) continue
            seen.add(name)
            val o = JSONObject()
            val amid = s.optString("albummid", "")
            o.put("mid", amid.ifEmpty { "alb_" + s.optString("source", "x") + "_" + name })
            o.put("name", name)
            o.put("cover", s.optString("cover", "").ifEmpty { if (amid.isNotEmpty()) coverUrl(amid) else "" })
            o.put("artist", s.optString("artist", "").ifEmpty { s.optString("singer", "") })
            o.put("type", "album")
            o.put("source", s.optString("source", "").ifEmpty { plat() })
            o.put("albummid", amid)
            out.add(o)
        }
        return out
    }

    private fun searchAlbumsQQ(kw: String): List<JSONObject> {
        val seen = HashSet<String>()
        val out = ArrayList<JSONObject>()
        fun push(a: JSONObject?) {
            if (a == null || a.optString("name", "").isEmpty()) return
            val k = a.optString("mid", "") + "|" + a.optString("name", "")
            if (seen.contains(k)) return
            seen.add(k)
            if (a.optString("source", "").isEmpty()) a.put("source", "qq")
            a.put("type", "album")
            out.add(a)
        }
        try {
            smartbox(kw).second.forEach { push(it) }
        } catch (_: Exception) {
        }
        try {
            val url = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=" + enc(kw) +
                "&format=jsonp&p=1&n=20&new_json=1&cr=1&t=8"
            val data = jsonp(url, 10)
            val list = arrToList(
                data?.optJSONObject("data")?.optJSONObject("album")?.optJSONArray("list")
                    ?: data?.optJSONObject("data")?.optJSONObject("album")?.optJSONArray("itemlist")
            )
            for (a in list) {
                val mid = a.optString("albumMID", "").ifEmpty { a.optString("albumMid", "") }
                    .ifEmpty { a.optString("mid", "") }.ifEmpty { a.optString("album_mid", "") }
                val name = stripEm(a.optString("albumName", "").ifEmpty { a.optString("name", "") })
                var singer = ""
                val sl = a.optJSONArray("singer_list") ?: a.optJSONArray("singer")
                if (sl != null) {
                    val parts = ArrayList<String>()
                    for (i in 0 until sl.length()) {
                        val x = sl.optJSONObject(i) ?: continue
                        val n = x.optString("name", "").ifEmpty { x.optString("singerName", "") }
                        if (n.isNotEmpty()) parts.add(n)
                    }
                    singer = parts.joinToString(" / ")
                }
                if (singer.isEmpty()) singer = a.optString("singerName", "").ifEmpty { a.optString("singer", "") }
                var pic = a.optString("albumPic", "").ifEmpty { a.optString("pic", "") }
                    .ifEmpty { a.optString("albumPic50", "") }
                if (pic.isEmpty() && mid.isNotEmpty()) pic = coverUrl(mid)
                val o = JSONObject()
                o.put("mid", mid); o.put("name", name)
                o.put("cover", if (pic.isNotEmpty()) fixCover(pic.replace(Regex("^http:"), "https:")) else "")
                o.put("artist", stripEm(singer))
                o.put("albummid", mid)
                o.put("source", "qq")
                push(o)
            }
        } catch (_: Exception) {
        }
        if (out.isEmpty()) {
            try {
                searchAlbumsFromSongs(kw).forEach { push(it) }
            } catch (_: Exception) {
            }
        }
        return out
    }

    private fun searchAlbumsNetease(kw: String): List<JSONObject> {
        val hdr = mapOf("Referer" to "https://music.163.com/")
        val url = "https://music.163.com/api/search/get?s=" + enc(kw) + "&type=10&limit=20&offset=0"
        try {
            val d = parseBody(getText(url, hdr, 5))
            val albs = arrToList(d?.optJSONObject("result")?.optJSONArray("albums"))
            val out = ArrayList<JSONObject>()
            for (a in albs) {
                if (a.optString("name", "").isEmpty()) continue
                var pic = a.optString("picUrl", "").ifEmpty { a.optString("blurPicUrl", "") }
                    .ifEmpty { a.optJSONObject("artist")?.optString("picUrl", "") ?: "" }
                var artist = a.optJSONObject("artist")?.optString("name", "") ?: ""
                if (artist.isEmpty()) {
                    artist = arrToList(a.optJSONArray("artists")).map { it.optString("name", "") }
                        .filter { it.isNotEmpty() }.joinToString(" / ")
                }
                val o = JSONObject()
                o.put("mid", "ne_alb_" + a.optString("id", ""))
                o.put("name", a.optString("name", ""))
                o.put("cover", if (pic.isNotEmpty()) fixCover(pic.replace(Regex("^http:"), "https:")) else "")
                o.put("artist", artist)
                o.put("albummid", a.optString("id", ""))
                o.put("type", "album"); o.put("source", "netease")
                o.put("neteaseAlbumId", a.optString("id", ""))
                out.add(o)
            }
            return out
        } catch (_: Exception) {
        }
        return emptyList()
    }

    private fun searchAlbums(kw: String): List<JSONObject> {
        if (kw.isEmpty()) return emptyList()
        val p = plat()
        var list: List<JSONObject> = try {
            when (p) {
                "netease" -> searchAlbumsNetease(kw)
                "qq" -> searchAlbumsQQ(kw)
                else -> searchAlbumsFromSongs(kw)
            }
        } catch (_: Exception) {
            emptyList()
        }
        if (list.isEmpty() && p != "qq") {
            try {
                list = searchAlbumsFromSongs(kw)
            } catch (_: Exception) {
            }
        }
        return list
    }

    private fun fetchAlbumSongs(alb: JSONObject): List<JSONObject> {
        var songs: List<JSONObject> = emptyList()
        val src = alb.optString("source", "").ifEmpty { plat() }
        val mid = alb.optString("albummid", "").ifEmpty { alb.optString("mid", "") }
        // QQ 专辑曲目
        if ((src == "qq" || src.isEmpty()) && mid.isNotEmpty() &&
            !Regex("(?i)^(ne_alb_|alb_)").containsMatchIn(mid)
        ) {
            try {
                val payload = "{\"comm\":{\"ct\":24,\"cv\":0,\"g_tk\":5381,\"uin\":\"0\",\"format\":\"json\",\"platform\":\"yqq.json\"}," +
                    "\"req_1\":{\"module\":\"music.musichallAlbum.AlbumSongList\",\"method\":\"GetAlbumSongList\",\"param\":{\"albumMid\":" +
                    JSONObject.quote(mid) + ",\"begin\":0,\"num\":100,\"order\":2}}}"
                val url = "https://u.y.qq.com/cgi-bin/musicu.fcg?data=" + enc(payload)
                val d = jsonp(url, 12)
                val list = arrToList(
                    d?.optJSONObject("req_1")?.optJSONObject("data")?.optJSONArray("songList")
                        ?: d?.optJSONObject("req_1")?.optJSONObject("data")?.optJSONArray("songlist")
                )
                songs = list.mapNotNull { normSong(it.optJSONObject("songInfo") ?: it) }
            } catch (_: Exception) {
                songs = emptyList()
            }
        }
        // 网易专辑
        if (songs.isEmpty() && (src == "netease" || Regex("(?i)^ne_alb_").containsMatchIn(mid))) {
            try {
                val aid = alb.optString("neteaseAlbumId", "").ifEmpty { mid }.replace(Regex("(?i)^ne_alb_"), "")
                if (aid.isNotEmpty()) {
                    val hdr = mapOf("Referer" to "https://music.163.com/")
                    val d2 = parseBody(getText("https://music.163.com/api/album/" + enc(aid), hdr, 6))
                    val al = d2?.optJSONObject("album") ?: d2
                    val raw = arrToList(al?.optJSONArray("songs") ?: d2?.optJSONArray("songs"))
                    val mapped = ArrayList<JSONObject>()
                    for (s in raw) {
                        if (s.optString("name", "").isEmpty()) continue
                        val artists = arrToList(s.optJSONArray("artists") ?: s.optJSONArray("ar"))
                            .map { it.optString("name", "") }.filter { it.isNotEmpty() }.joinToString(" / ")
                        val salb = s.optJSONObject("album") ?: s.optJSONObject("al")
                        var pic = salb?.optString("picUrl", "")?.ifEmpty { salb.optString("blurPicUrl", "") } ?: ""
                        if (pic.isEmpty()) pic = al?.optString("picUrl", "") ?: ""
                        if (pic.isEmpty()) pic = alb.optString("cover", "")
                        val o = JSONObject()
                        o.put("name", s.optString("name", ""))
                        o.put("artist", artists.ifEmpty { alb.optString("artist", "").ifEmpty { "未知" } })
                        o.put("songmid", s.optString("id", "")); o.put("id", s.optString("id", ""))
                        o.put("albummid", salb?.optString("id", "")?.ifEmpty { aid } ?: aid)
                        o.put("album", al?.optString("name", "")?.ifEmpty { alb.optString("name", "") } ?: "")
                        o.put("cover", if (pic.isNotEmpty()) fixCover(pic.replace(Regex("^http:"), "https:")) else alb.optString("cover", ""))
                        val durMs = if (s.has("duration")) s.optDouble("duration", 0.0) else s.optDouble("dt", 0.0)
                        o.put("interval", (durMs / 1000).roundToInt())
                        o.put("source", "netease"); o.put("neteaseId", s.optString("id", ""))
                        mapped.add(o)
                    }
                    songs = mapped
                }
            } catch (_: Exception) {
                songs = emptyList()
            }
        }
        // 兜底：按专辑名+歌手搜歌过滤
        if (songs.isEmpty()) {
            try {
                val q = alb.optString("name", "") +
                    (if (alb.optString("artist", "").isNotEmpty()) " " + alb.optString("artist", "") else "")
                val rawS = searchSongs(q.ifEmpty { alb.optString("name", "") })
                val an = alb.optString("name", "").lowercase()
                val hit = rawS.filter {
                    it.optString("album", "").lowercase().contains(an) ||
                        it.optString("albummid", "") == alb.optString("albummid", "").ifEmpty { alb.optString("mid", "") }
                }
                songs = if (hit.isNotEmpty()) hit else rawS.take(30)
            } catch (_: Exception) {
                songs = emptyList()
            }
        }
        for (s in songs) {
            if (s.optString("cover", "").isEmpty() && alb.optString("cover", "").isNotEmpty()) {
                s.put("cover", alb.optString("cover", ""))
            }
            if (s.optString("album", "").isEmpty()) s.put("album", alb.optString("name", ""))
        }
        return songs
    }

    // ---------------- 歌手内页（网页 openSingerInPage/singerSongsPage） ----------------

    private fun singerSongsPage(singermid: String, begin: Int, num: Int): Pair<List<JSONObject>, Int> {
        if (singermid.isEmpty()) return Pair(emptyList(), 0)
        val payload = "{\"comm\":{\"ct\":24,\"cv\":0,\"g_tk\":5381,\"uin\":\"0\",\"format\":\"json\",\"platform\":\"yqq.json\"}," +
            "\"req_1\":{\"module\":\"musichall.song_list_server\",\"method\":\"GetSingerSongList\",\"param\":{\"singerMid\":" +
            JSONObject.quote(singermid) + ",\"begin\":" + begin + ",\"num\":" + num + ",\"order\":1}}}"
        try {
            val url = "https://u.y.qq.com/cgi-bin/musicu.fcg?data=" + enc(payload)
            val d = jsonp(url, 12)
            val data = d?.optJSONObject("req_1")?.optJSONObject("data")
            val list = arrToList(data?.optJSONArray("songList") ?: data?.optJSONArray("songlist"))
            val songs = list.mapNotNull { normSong(it.optJSONObject("songInfo") ?: it) }
            val total = data?.optInt("totalNum", data.optInt("total", songs.size)) ?: songs.size
            return Pair(songs, total)
        } catch (_: Exception) {
        }
        return Pair(emptyList(), 0)
    }

    // ---------------- 快照组装（网页 buildSearch 的移植） ----------------

    private fun srcLabelOf(s: JSONObject?): String {
        val src = s?.optString("source", "")?.ifEmpty { plat() } ?: plat()
        return when (src) {
            "qq" -> "QQ"; "netease" -> "网易"; "kugou" -> "酷狗"
            "kuwo" -> "酷我"; "migu" -> "咪咕"; "local" -> "本地"
            else -> src.uppercase()
        }
    }

    private fun platKeyOf(s: JSONObject?): String {
        var p = (s?.optString("source", "")?.ifEmpty { plat() } ?: plat()).lowercase()
        when (p) {
            "wy" -> p = "netease"; "kw" -> p = "kuwo"; "kg" -> p = "kugou"
            "mg" -> p = "migu"; "tx" -> p = "qq"
        }
        return p
    }

    private fun songLite(s: JSONObject): JSONObject {
        val o = JSONObject()
        o.put("name", s.optString("aiName", "").ifEmpty { s.optString("name", "") })
        val artist = s.optString("aiArtist", "").ifEmpty { s.optString("artist", "") }
            .ifEmpty { s.optString("singer", "") }.ifEmpty { s.optString("singername", "") }
            .ifEmpty { "未知" }
        o.put("sub", artist + if (s.optString("album", "").isNotEmpty()) " · " + s.optString("album", "") else "")
        o.put("cover", s.optString("cover", ""))
        val sec = songDurationSec(s)
        o.put("dur", if (sec > 0) fmt(sec.toDouble()) else "")
        o.put("src", srcLabelOf(s))
        o.put("plat", platKeyOf(s))
        o.put("liked", isLiked(s))
        return o
    }

    private fun singerRowLite(s: JSONObject): JSONObject {
        val o = JSONObject()
        o.put("name", s.optString("aiName", "").ifEmpty { s.optString("name", "") })
        val artist = s.optString("aiArtist", "").ifEmpty { s.optString("artist", "") }
            .ifEmpty { s.optString("singer", "") }.ifEmpty { s.optString("singername", "") }
            .ifEmpty { "未知" }
        o.put("sub", artist + if (s.optString("album", "").isNotEmpty()) " · " + s.optString("album", "") else "")
        o.put("cover", s.optString("cover", "").ifEmpty { PLACEHOLDER })
        val sec = songDurationSec(s)
        o.put("dur", if (sec > 0) fmt(sec.toDouble()) else "")
        o.put("src", srcLabelOf(s))
        o.put("plat", platKeyOf(s))
        o.put("liked", isLiked(s))
        return o
    }

    private val CHIP_POOL = listOf(
        "晴天", "海阔天空", "演员", "起风了", "光年之外", "孤勇者", "稻香", "消愁",
        "夜曲", "七里香", "告白气球", "青花瓷", "安静", "回到过去", "特别的人", "像我这样的人",
        "成全", "体面", "句号", "多远都要在一起", "红色高跟鞋", "小幸运", "理想三旬", "成都",
        "董小姐", "南山南", "泡沫", "画面太美", "热歌", "抖音", "流行", "怀旧",
        "英文歌", "说唱", "民谣", "摇滚"
    )

    // 热词星星闪(照网页 twinkleChips):每 3.2 秒随机 2-4 个静默换词
    private fun startChipRotate() {
        if (chipTimerOn) return
        chipTimerOn = true
        val r = object : Runnable {
            override fun run() {
                if (owns() && kw.isEmpty() && chips.isNotEmpty() && singerPage == null) {
                    val cur = chips.toMutableList()
                    val shown = cur.toMutableSet()
                    val flashN = minOf(cur.size, 2 + (Math.random() * 3).toInt())
                    val picked = HashSet<Int>()
                    while (picked.size < flashN) {
                        picked.add((Math.random() * cur.size).toInt())
                    }
                    for (ix in picked) {
                        val cand = CHIP_POOL.filter { it !in shown }
                        if (cand.isEmpty()) break
                        val w = cand[(Math.random() * cand.size).toInt()]
                        shown.remove(cur[ix]); shown.add(w)
                        cur[ix] = w
                    }
                    chips = cur
                    push()
                }
                mainHandler.postDelayed(this, 3200)
            }
        }
        mainHandler.postDelayed(r, 3200)
    }

    private fun pickChipBatch(): List<String> {
        val cssW = if (NativeHomeStore.dprF > 0) {
            (NativeHomeStore.screenWPx / NativeHomeStore.dprF).toInt()
        } else 390
        val n = if (cssW >= 380) 8 else 6
        return CHIP_POOL.shuffled().take(n)
    }

    @Synchronized
    private fun buildSnapshot(): JSONObject {
        val st = JSONObject()
        st.put("v", 1)
        st.put("tab", tab)
        st.put("ph", if (NativeAi.searchOn()) "歌曲、歌手，或一句话描述你想听的歌" else "歌曲、歌手、专辑、歌单")
        st.put("hdrTitle", if (NativeAi.searchOn()) "AI搜索" else "搜索")
        if (chips.isEmpty()) chips = pickChipBatch()
        st.put("chips", JSONArray(chips))
        st.put("count", "")
        st.put("emptyText", "")
        st.put("loading", false)
        st.put("rows", JSONArray())
        st.put("singerPage", JSONObject.NULL)
        st.put("sheet", false)
        st.put("aiActive", aiActiveNow())
        val sp = singerPage
        if (sp != null) {
            val sgs = JSONArray()
            for (s in sp.songs) sgs.put(singerRowLite(s))
            val mt = sp.moreText
            val spObj = JSONObject()
            spObj.put("name", sp.name)
            spObj.put("sub", sp.sub)
            spObj.put("cover", sp.cover)
            spObj.put("songs", sgs)
            spObj.put("hasMore", mt.contains("加载更多"))
            spObj.put("moreText", if (mt.contains("加载更多") || mt.contains("没有更多")) mt else "")
            st.put("singerPage", spObj)
            return st
        }
        val list: List<JSONObject> = when (tab) {
            "singer" -> cacheSinger
            "album" -> cacheAlbum
            "playlist" -> cachePlaylist
            else -> cacheSong
        }
        if (busy) {
            st.put("emptyText", busyText)
            st.put("loading", true)
        } else if (tab == "song" && aiNoHit) {
            st.put("emptyText", "AI 没找到相关歌曲，换个说法试试")
        } else if (kw.isEmpty()) {
            st.put(
                "emptyText",
                if (NativeAi.searchOn())
                    "搜索 " + platName() + " 曲库 · 歌曲、歌手，或一句话描述你想听的歌"
                else "搜索 " + platName() + " 曲库 · 歌曲、歌手、专辑、歌单"
            )
        } else if (list.isEmpty()) {
            val noun = when (tab) {
                "singer" -> "歌手"; "album" -> "专辑"; "playlist" -> "歌单"; else -> "歌曲"
            }
            st.put("emptyText", "在 " + platName() + " 没有找到相关" + noun)
        } else {
            val count = when (tab) {
                "singer" -> platName() + " · 找到 " + list.size + " 位歌手"
                "album" -> platName() + " · 找到 " + list.size + " 张专辑"
                "playlist" -> platName() + " · 找到 " + list.size + " 个歌单"
                else -> if (aiMode) {
                    var c = "AI搜索 · 找到 " + list.size + " 首歌曲"
                    val a = aiMs
                    if (a != null) {
                        c += " · AI " + String.format("%.1f", a / 1000.0) + "s"
                        val v = verMs
                        if (v != null) c += " · 验证 " + String.format("%.1f", v / 1000.0) + "s"
                    }
                    c
                } else platName() + " · 找到 " + list.size + " 首歌曲"
            }
            st.put("count", count)
        }
        val rows = JSONArray()
        when (tab) {
            "song" -> if (!aiNoHit && !(busy && aiPending)) for (s in cacheSong) rows.put(songLite(s))
            "singer" -> for (sg in cacheSinger) {
                val sub = ArrayList<String>()
                if (sg.optInt("songnum", 0) > 0) sub.add(sg.optInt("songnum", 0).toString() + " 首")
                if (sg.optInt("albumnum", 0) > 0) sub.add(sg.optInt("albumnum", 0).toString() + " 专辑")
                val o = JSONObject()
                o.put("name", stripEm(sg.optString("name", "")))
                o.put("sub", sub.joinToString(" · ").ifEmpty { "歌手" })
                o.put("cover", sg.optString("cover", ""))
                rows.put(o)
            }
            "album" -> for ((idx, a) in cacheAlbum.withIndex()) {
                var subTxt = a.optString("artist", "").ifEmpty { "专辑" }
                val pt = a.optString("pubTime", "").ifEmpty { a.optString("time", "") }
                    .ifEmpty { a.optString("date", "") }
                if (pt.isNotEmpty()) subTxt = pt
                else if (a.optString("artist", "").isNotEmpty()) subTxt = a.optString("artist", "")
                val o = JSONObject()
                o.put("name", stripEm(a.optString("name", "")))
                o.put("sub", subTxt)
                o.put("cover", a.optString("cover", ""))
                o.put("open", false); o.put("exState", ""); o.put("exCount", "")
                o.put("tracks", JSONArray())
                val ex = albumEx[idx]
                if (ex != null && ex.open) {
                    o.put("open", true)
                    val exSongs = ex.songs
                    if (ex.phase == "loaded" && exSongs != null && exSongs.isNotEmpty()) {
                        o.put("exState", "loaded")
                        o.put("exCount", exSongs.size.toString() + " 首")
                        val tracks = JSONArray()
                        for (s in exSongs) {
                            val t = JSONObject()
                            t.put("name", s.optString("name", "").ifEmpty { "未知" })
                            val ar = s.optString("artist", "").ifEmpty { s.optString("singer", "") }
                                .ifEmpty { "未知" }
                            t.put("sub", ar + if (s.optString("album", "").isNotEmpty()) " · " + s.optString("album", "") else "")
                            val sec = songDurationSec(s)
                            t.put("dur", if (sec > 0) fmt(sec.toDouble()) else "")
                            t.put("liked", isLiked(s))
                            tracks.put(t)
                        }
                        o.put("tracks", tracks)
                    } else if (ex.phase == "loaded") {
                        o.put("exState", "empty"); o.put("exCount", "暂无歌曲")
                    } else if (ex.phase == "failed") {
                        o.put("exState", "empty"); o.put("exCount", "加载失败")
                    } else {
                        o.put("exState", "loading")
                    }
                }
                rows.put(o)
            }
            else -> for (p in cachePlaylist) {
                val o = JSONObject()
                o.put("name", p.optString("name", ""))
                val listen = p.optLong("listen", 0)
                o.put("sub", if (listen != 0L) "播放 $listen" else "歌单")
                o.put("cover", p.optString("cover", ""))
                rows.put(o)
            }
        }
        st.put("rows", rows)
        return st
    }

    private fun push() {
        val json = buildSnapshot().toString()
        mainHandler.post {
            NativeSearchStore.received = true
            NativeSearchStore.parse(json)
            try { MainActivity.instance?.onNativeSearchPush() } catch (_: Exception) {}
        }
    }

    /** 3.105.0：收藏写入原生化后由 NativeFavs 通知刷新 liked 标记 */
    fun refreshFavs() {
        favKeys = AqData.favKeys
        if (started) push()
    }

    /** 3.107.0：AI 搜索开关变化后重推快照（标题/占位文案跟着变） */
    fun refreshAiFlags() {
        if (started) push()
    }

    // ---------------- 搜索主流程（网页 doSearch 的移植） ----------------

    private fun doSearch(forceSong: Boolean = false) {
        val myKw = kw.trim()
        if (myKw.isEmpty()) {
            cacheSong = emptyList(); cacheSinger = emptyList()
            cacheAlbum = emptyList(); cachePlaylist = emptyList()
            albumEx.clear()
            busy = false
            push()
            return
        }
        val mySeq = ++seq
        aiMode = false; aiNoHit = false; aiMs = null; verMs = null
        val aiOnSongTab = (forceSong || tab == "song") && NativeAi.searchOn() && NativeAi.configured()
        aiPending = aiOnSongTab
        busy = true
        busyText = "正在 " + platName() + " 搜索中..."
        singerPage = null
        if (forceSong) tab = "song"
        cacheSong = emptyList(); cacheSinger = emptyList()
        cacheAlbum = emptyList(); cachePlaylist = emptyList()
        albumEx.clear()
        push()
        io.execute {
            val fSong = io.submit<List<JSONObject>> { searchSongs(myKw) }
            val fSinger = io.submit<List<JSONObject>> { searchSingers(myKw) }
            val fPl = io.submit<List<JSONObject>> { searchPlaylists(myKw) }
            val fAlb = io.submit<List<JSONObject>> { searchAlbums(myKw) }
            try {
                val songs = fSong.get() ?: emptyList()
                if (mySeq != seq) return@execute
                synchronized(this) { cacheSong = songs }
                // 歌手为空时从单曲结果抽歌手（网页同款合并）
                if (cacheSinger.isEmpty() && songs.isNotEmpty()) {
                    val seen = HashSet<String>()
                    val extra = ArrayList<JSONObject>()
                    for (s in songs) {
                        for (part in s.optString("artist", "").split(Regex("[/、,&｜|]"))) {
                            val name = part.trim()
                            if (name.isEmpty() || name == "未知" || seen.contains(name)) continue
                            seen.add(name)
                            val o = JSONObject()
                            o.put("mid", "sg_" + s.optString("source", "x") + "_" + name)
                            o.put("name", name)
                            o.put("cover", s.optString("cover", ""))
                            o.put("songnum", 0); o.put("albumnum", 0)
                            o.put("type", "singer")
                            o.put("source", s.optString("source", "").ifEmpty { plat() })
                            extra.add(o)
                        }
                    }
                    if (extra.isNotEmpty()) synchronized(this) { cacheSinger = extra }
                }
                push()
            } catch (_: Exception) {
            }
            try {
                val singers = fSinger.get() ?: emptyList()
                if (mySeq != seq) return@execute
                if (singers.isNotEmpty()) {
                    val seen = HashSet<String>()
                    val merged = ArrayList<JSONObject>()
                    for (sg in singers + cacheSinger) {
                        val n = sg.optString("name", "")
                        if (n.isEmpty() || seen.contains(n)) continue
                        seen.add(n); merged.add(sg)
                    }
                    synchronized(this) { cacheSinger = merged }
                }
                push()
            } catch (_: Exception) {
            }
            try {
                val pls = fPl.get() ?: emptyList()
                if (mySeq != seq) return@execute
                synchronized(this) { cachePlaylist = pls }
                push()
            } catch (_: Exception) {
            }
            try {
                val albs = fAlb.get() ?: emptyList()
                if (mySeq != seq) return@execute
                synchronized(this) { cacheAlbum = albs }
                push()
            } catch (_: Exception) {
            }
            if (mySeq != seq) return@execute
            // 3.104.0：老搜索跑完才判定——有强匹配用老结果，无强匹配 AI 兜底（v11.192 规矩）
            if (aiOnSongTab && !aiStrongMatch(myKw, cacheSong)) {
                busy = true
                busyText = "AI 正在为你找歌"
                push()
                runAiSearchNative(mySeq, myKw)
            } else {
                aiPending = false
                busy = false
                push()
            }
        }
    }

    // ---------------- AI 搜索（网页 runAiSearch/fetchAiSongs 移植） ----------------

    /** 强匹配判定（2026-12-14 cheng 定版四条，网页 aiStrongMatch 同步）：
     * 1) ≤4字 → 老搜索（没结果也不兜底）
     * 2) 5字+ 命中 → 老搜索：全部结果里标题逐字全等一首，或歌手+歌名
     *    对上输入去掉「的」后的全部字，或「谁的歌/的歌曲/的音乐」结尾
     *    去尾后与结果歌手名全等一首、或前5首至少4首同一歌手
     *    （结果不足5首时至少3首同一歌手且占大半）
     * 3) 5字+ 非句子非偏正短语 → 老搜索（旧搜索为空也不兜底）
     * 4) 5字+ 句子（疑问/语气/意图词）或偏正短语（含「的」）→ AI */
    private fun aiStrongMatch(kwIn: String, songs: List<JSONObject>): Boolean {
        val k = kwIn.replace(Regex("\\s+"), "")
        if (k.length <= 4) return true
        val kl = k.lowercase()
        fun norm(s: String): String = s.replace(Regex("\\s+"), "").lowercase()
        // 规则2a：全部结果里标题逐字全等一首
        for (s in songs) {
            val t = norm(s.optString("name", ""))
            if (t.isNotEmpty() && t == kl) return true
        }
        // 规则2b：歌手+歌名对上输入去掉「的」后的全部字
        val noDe = kl.replace("的", "")
        for (s in songs) {
            val at = norm(s.optString("artist", "")) + norm(s.optString("name", ""))
            if (at.isNotEmpty() && at == noDe) return true
        }
        // 规则2c：「谁的歌/的歌曲/的音乐」结尾
        val suffix = listOf("的歌曲", "的音乐", "的歌").firstOrNull { k.endsWith(it) }
        if (suffix != null && songs.isNotEmpty()) {
            val prefix = k.dropLast(suffix.length).lowercase()
            if (prefix.isNotEmpty()) {
                for (s in songs) {
                    if (norm(s.optString("artist", "")) == prefix) return true
                }
                val top = songs.take(5)
                val counts = HashMap<String, Int>()
                var best = 0
                for (s in top) {
                    val a = norm(s.optString("artist", ""))
                    if (a.isEmpty()) continue
                    val c = (counts[a] ?: 0) + 1
                    counts[a] = c
                    if (c > best) best = c
                }
                if (songs.size >= 5) {
                    if (best >= 4) return true
                } else if (best >= 3 && best * 2 > songs.size) return true
            }
        }
        // 规则4：句子（疑问/语气/意图词）或偏正短语（含「的」）→ AI
        if (Regex("谁|什么|啥|哪|怎么|为什么|多少|几|吗|呢|吧|推荐|想听|适合|来点|有没有|合唱|合作|对唱|写过|描述").containsMatchIn(kwIn)) return false
        if (kwIn.contains("的")) return false
        // 规则3：非句子非偏正短语 → 老搜索
        return true
    }

    /** 数量解析（网页 parseAiCount）：明说数量才严格执行 */
    private fun parseAiCount(kwIn: String): Pair<Int, Boolean> {
        val m = Regex("(\\d+)\\s*首").find(kwIn)
        if (m != null) {
            val n = m.groupValues[1].toIntOrNull() ?: 0
            return Pair(n.coerceIn(1, 30), true)
        }
        val mc = Regex("([零一二两三四五六七八九十]+)\\s*首").find(kwIn)
        if (mc != null) {
            val map = mapOf('零' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)
            val str = mc.groupValues[1]
            var n = 0
            if (str == "十") n = 10
            else if (str.contains("十")) {
                val parts = str.split("十")
                val tens = if (parts[0].isEmpty()) 1 else (map[parts[0][0]] ?: 0)
                val ones = if (parts.size > 1 && parts[1].isNotEmpty()) (map[parts[1][0]] ?: 0) else 0
                n = tens * 10 + ones
            } else n = map[str[0]] ?: 0
            if (n > 0) return Pair(minOf(30, n), true)
        }
        if (kwIn.contains("几首")) return Pair(5, true)
        return Pair(15, false)
    }

    private fun runAiSearchNative(mySeq: Int, myKw: String) {
        NativeAi.io.execute {
            val r = fetchAiSongs(mySeq, myKw)
            io.execute {
                if (mySeq != seq) return@execute
                aiPending = false
                busy = false
                if (r != null) {
                    synchronized(this) { cacheSong = r.first }
                    aiMode = true
                    aiMs = r.second
                    verMs = r.third
                    tab = "song"
                } else {
                    aiNoHit = true
                }
                push()
            }
        }
    }

    /** 返回 (歌曲, AI耗时ms, 验证耗时ms)；照网页 fetchAiSongs：内部全吞，
     *  一切失败（传输/格式/无结果）都返回 null（页面显示「AI 没找到」） */
    private fun fetchAiSongs(mySeq: Int, kwIn: String): Triple<List<JSONObject>, Long, Long>? {
      try {
        val (wantN, explicit) = parseAiCount(kwIn)
        val countRule = if (explicit) "最后JSON数组里严格" + wantN + "首。" else "最后JSON数组有几首列几首。"
        val prompt = "用户在音乐 App 里想找这样的歌：「" + kwIn + "」。" +
            "先在第一行写出题中艺人对应：把题中出现的歌手昵称、中文译名或别名对应到艺人最常用的正式名（如「霉霉=Taylor Swift」），题中没有昵称就写「艺人对应：无」。写完对应再列歌。" +
            "请列出符合的歌曲，每首用一句话说明理由：" +
            "问事实（谁作曲、谁演唱、哪张专辑）的，理由必须写出可核实的依据，依据不足的直接删掉；" +
            "求推荐（好听的、适合…的），理由写推荐点（曲风、传唱度、贴合度）。" +
            "题中指定的歌手、作曲者等条件，每首必须严格符合；JSON里artist写曲库常用名（如英文名）；昵称对应明确的，不要因为叫法不同就删掉。" +
            "然后在最后用一个JSON数组列出。" + countRule +
            "绝不编造歌名或歌手；事实存疑的宁可少列，不要列错。" +
            "格式：[{\"name\":\"歌名\",\"artist\":\"歌手\"},...]。除艺人对应行、理由和最后的JSON数组外，不要返回其他内容。"
        val capN = if (explicit) wantN else 30
        val maxTok = maxOf(600, capN * 80)
        val t0 = System.currentTimeMillis()
        val msgs = JSONArray().put(JSONObject().put("role", "user").put("content", prompt))
        val text = NativeAi.chat(msgs, maxTok)
        val aiMsL = System.currentTimeMillis() - t0
        if (mySeq != seq) return null
        val list = NativeAiRec.parseAiJson(text).filter { it.optString("name", "").isNotEmpty() }.take(capN)
        if (mySeq != seq) return null
        val t1 = System.currentTimeMillis()
        val songs = resolveSongsAi(list)
        val verMsL = System.currentTimeMillis() - t1
        if (mySeq != seq) return null
        return if (songs.isNotEmpty()) Triple(songs, aiMsL, verMsL) else null
      } catch (e: Exception) {
        return null
      }
    }

    /** AI 名单逐首落实（网页 resolveSongs preferClean=true）：6 并发、保序、按 key 去重 */
    private fun resolveSongsAi(list: List<JSONObject>): List<JSONObject> {
        val items = list.take(40)
        val slots = arrayOfNulls<JSONObject>(items.size)
        val idx = java.util.concurrent.atomic.AtomicInteger(0)
        val workers = (0 until 6).map {
            io.submit(Callable {
                while (true) {
                    val i = idx.getAndIncrement()
                    if (i >= items.size) break
                    val item = items[i]
                    try {
                        val kwS = item.optString("name", "") + " " + item.optString("artist", "")
                        val results = searchSongs(kwS)
                        val hit = NativeAiRec.pickAiBestMatch(results, item.optString("name", ""), item.optString("artist", ""))
                        if (hit != null) {
                            hit.put("aiName", item.optString("name", ""))
                            val ar = item.optString("artist", "")
                            if (ar.isNotEmpty()) hit.put("aiArtist", ar)
                            slots[i] = hit
                        }
                    } catch (_: Exception) {
                    }
                }
            })
        }
        for (w in workers) try {
            w.get(120, TimeUnit.SECONDS)
        } catch (_: Exception) {
        }
        val out = ArrayList<JSONObject>()
        val seen = HashSet<String>()
        for (sg in slots) {
            if (sg == null) continue
            val k = AqData.keyOf(sg)
            if (k.isNotEmpty() && !seen.contains(k)) {
                seen.add(k)
                out.add(sg)
            }
        }
        return out
    }

    fun onPlatformChanged() {
        if (!started) return
        if (kw.isNotEmpty() && NativeDockStore.page == "search") {
            tab = "song"
            doSearch(forceSong = false)
        }
    }

    // ---------------- 歌手内页流程 ----------------

    private fun openSinger(sg: JSONObject) {
        tab = "singer"
        val mid = sg.optString("mid", "").ifEmpty { sg.optString("singerMID", "") }
        val src = sg.optString("source", "").ifEmpty { plat() }
        val isQQMid = mid.isNotEmpty() && !Regex("(?i)^(ne_ar_|kw_ar_|kg_ar_|mg_ar_|sg_)").containsMatchIn(mid)
        val sp = SingerPageState(
            sg = sg,
            name = stripEm(sg.optString("name", "")).ifEmpty { "歌手" },
            cover = sg.optString("cover", "").ifEmpty { PLACEHOLDER },
            isQQMid = isQQMid,
            src = src
        )
        singerPage = sp
        push()
        io.execute { singerLoadMore(sp) }
    }

    private fun filterByArtist(list: List<JSONObject>, name: String): List<JSONObject> {
        val n = name.trim().lowercase()
        if (n.isEmpty()) return list
        val hit = list.filter { it.optString("artist", "").lowercase().contains(n) }
        return if (hit.isNotEmpty()) hit else list
    }

    private fun singerLoadMore(sp: SingerPageState) {
        if (sp.loading) return
        sp.loading = true
        sp.moreText = "加载中…"
        push()
        var add: List<JSONObject> = emptyList()
        var total = sp.total
        try {
            if (sp.isQQMid && (sp.src == "qq" || sp.src.isEmpty())) {
                val (songs, t) = singerSongsPage(sp.sg.optString("mid", "").ifEmpty { sp.sg.optString("singerMID", "") }, sp.begin, 50)
                add = songs; total = t
            } else {
                val pageNo = sp.begin / 30 + 1
                var raw: List<JSONObject> = when (sp.src) {
                    "netease" -> try { searchNetease(sp.name, pageNo) } catch (_: Exception) { emptyList() }
                    "kuwo" -> try { searchKuwo(sp.name, pageNo) } catch (_: Exception) { emptyList() }
                    "kugou" -> try { searchKugou(sp.name, pageNo) } catch (_: Exception) { emptyList() }
                    "migu" -> try { searchMigu(sp.name, pageNo) } catch (_: Exception) { emptyList() }
                    else -> try { searchQQ(sp.name, pageNo) } catch (_: Exception) { emptyList() }
                }
                if (raw.isEmpty()) {
                    raw = try {
                        searchSongs(sp.name, pageNo)
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
                raw = filterByArtist(raw, sp.name)
                add = raw
                total = if (raw.size >= 20) sp.begin + raw.size + 30 else sp.begin + raw.size
            }
        } catch (_: Exception) {
            add = emptyList()
        }
        if (add.isNotEmpty()) {
            val seen = HashSet<String>()
            for (s in sp.songs) seen.add(keyOf(s))
            for (s in add) {
                val k = keyOf(s)
                if (seen.contains(k)) continue
                seen.add(k); sp.songs.add(s)
            }
            sp.begin += if (sp.isQQMid) 50 else 30
        }
        sp.total = total
        sp.sub = sp.songs.size.toString() +
            (if (total > sp.songs.size) " / " + total else "") + " 首 · 下滑或点加载更多"
        sp.loading = false
        sp.moreText = if (add.isEmpty() || (total > 0 && sp.songs.size >= total)) {
            if (sp.songs.isNotEmpty()) "已加载全部" else "暂无歌曲"
        } else "加载更多"
        if (singerPage === sp) push()
    }

    // ---------------- 播放（走脑子的既有通道，与网页点播同路） ----------------

    private fun playSong(song: JSONObject, list: List<JSONObject>) {
        val act = MainActivity.instance ?: return
        try {
            var mode = "list"
            try {
                val snap = KeepAliveService.instance?.queueUiSnapshot()
                if (snap != null) mode = snap.optString("mode", "list").ifEmpty { "list" }
            } catch (_: Exception) {
            }
            val q = JSONArray()
            for (s in list) q.put(s)
            val payload = JSONObject()
            payload.put("v", 3)
            payload.put("mode", mode)
            payload.put("curKey", keyOf(song))
            payload.put("queue", q)
            val i1 = Intent(act, KeepAliveService::class.java).apply {
                action = KeepAliveService.ACTION_QUEUE_SNAPSHOT
                putExtra("json", payload.toString())
            }
            act.startService(i1)
            val i2 = Intent(act, KeepAliveService::class.java).apply {
                action = KeepAliveService.ACTION_BRAIN_CMD
                putExtra("cmd", "playkey")
                putExtra("key", keyOf(song))
            }
            act.startService(i2)
        } catch (_: Exception) {
        }
    }

    private fun runJs(js: String) {
        MainActivity.instance?.runJsOnPage(js)
    }

    private fun escJs(s: String): String = s
        .replace("\\", "\\\\").replace("'", "\\'")
        .replace("\n", "\\n").replace("\r", "")

    // ---------------- 动作入口（MainActivity.searchAction 先问这里） ----------------

    /** 3.108.2：首次进搜索页时补第一份快照（原靠数据页开机推送） */
    fun ensureStarted() {
        if (!owns()) return
        if (!started) {
            started = true
            if (chips.isEmpty()) chips = pickChipBatch()
            push()
        }
        startChipRotate()
    }

    /** 返回 true = 已原生处理，不要再转发网页 */
    fun action(act: String, a: String, b: String): Boolean {
        if (!owns()) return false
        started = true
        when (act) {
            "input" -> {
                kw = a
                inputDebounce?.let { mainHandler.removeCallbacks(it) }
                if (kw.isEmpty()) {
                    cacheSong = emptyList(); cacheSinger = emptyList()
                    cacheAlbum = emptyList(); cachePlaylist = emptyList()
                    singerPage = null; busy = false
                    if (chips.isEmpty()) chips = pickChipBatch()
                    push()
                } else {
                    val r = Runnable {
                        if (kw.trim().isNotEmpty()) doSearch()
                    }
                    inputDebounce = r
                    mainHandler.postDelayed(r, 450)
                }
            }
            "submit" -> {
                inputDebounce?.let { mainHandler.removeCallbacks(it) }
                doSearch()
            }
            "chip" -> {
                val idx = a.toIntOrNull() ?: return true
                val w = chips.getOrNull(idx) ?: return true
                kw = w
                doSearch()
            }
            "tab" -> {
                singerPage = null
                tab = a.ifEmpty { "song" }
                push()
            }
            "row" -> {
                val idx = a.toIntOrNull() ?: return true
                val sp = singerPage
                if (sp != null) {
                    sp.songs.getOrNull(idx)?.let { playSong(it, sp.songs) }
                } else when (tab) {
                    "singer" -> cacheSinger.getOrNull(idx)?.let { openSinger(it) }
                    "playlist" -> cachePlaylist.getOrNull(idx)?.let {
                        // 3.108.4：详情打开归原生引擎（原经网页入口转交）
                        NativeDetailEngine.openFromJson(it.toString())
                    }
                    "song" -> cacheSong.getOrNull(idx)?.let { playSong(it, cacheSong) }
                }
            }
            "like" -> {
                val idx = a.toIntOrNull() ?: return true
                val s = singerPage?.songs?.getOrNull(idx) ?: cacheSong.getOrNull(idx) ?: return true
                if (NativeFavs.owns()) {
                    NativeFavs.toggleSong(s)
                } else {
                    // 本地先翻（网页 postFavKeys 回来再校准），存储仍归网页单写
                    val k = keyOf(s)
                    favKeys = if (favKeys.contains(k)) favKeys - k else favKeys + k
                    push()
                    runJs("window.__aqToggleFavSong&&window.__aqToggleFavSong('" + escJs(s.toString()) + "')")
                }
            }
            "rowLong" -> {
                val idx = a.toIntOrNull() ?: return true
                val sp = singerPage
                val s = sp?.songs?.getOrNull(idx) ?: cacheSong.getOrNull(idx) ?: return true
                val list = sp?.songs ?: cacheSong
                mainHandler.post {
                    NativeSongSheetStore.show(
                        liked = isLiked(s),
                        onPlay = { playSong(s, list) },
                        onLike = { action("like", idx.toString(), "") },
                        onDownload = { action("download", idx.toString(), "") }
                    )
                }
            }
            "download" -> {
                val idx = a.toIntOrNull() ?: return true
                val s = singerPage?.songs?.getOrNull(idx) ?: cacheSong.getOrNull(idx) ?: return true
                if (!NativeDownloads.download(s.toString())) {
                    runJs("window.__aqDownloadSong&&window.__aqDownloadSong('" + escJs(s.toString()) + "')")
                }
            }
            "albumHead" -> {
                val idx = a.toIntOrNull() ?: return true
                val alb = cacheAlbum.getOrNull(idx) ?: return true
                val ex = albumEx.getOrPut(idx) { AlbumEx(alb) }
                ex.open = !ex.open
                if (ex.open && ex.phase.isEmpty()) {
                    ex.phase = "loading"
                    push()
                    io.execute {
                        try {
                            ex.songs = fetchAlbumSongs(alb)
                            ex.phase = "loaded"
                        } catch (_: Exception) {
                            ex.phase = "failed"
                        }
                        push()
                    }
                } else {
                    push()
                }
            }
            "albumPlay" -> {
                val idx = a.toIntOrNull() ?: return true
                val ex = albumEx[idx]
                val songs = ex?.songs
                if (ex != null && songs != null && songs.isNotEmpty()) {
                    playSong(songs[0], songs)
                }
            }
            "albumTrack" -> {
                val idx = a.toIntOrNull() ?: return true
                val tIdx = b.toIntOrNull() ?: return true
                val ex = albumEx[idx]
                val songs = ex?.songs
                if (ex != null && songs != null) {
                    songs.getOrNull(tIdx)?.let { playSong(it, songs) }
                }
            }
            "albumLike" -> {
                val idx = a.toIntOrNull() ?: return true
                val tIdx = b.toIntOrNull() ?: return true
                val s = albumEx[idx]?.songs?.getOrNull(tIdx) ?: return true
                if (NativeFavs.owns()) {
                    NativeFavs.toggleSong(s)
                } else {
                    val k = keyOf(s)
                    favKeys = if (favKeys.contains(k)) favKeys - k else favKeys + k
                    push()
                    runJs("window.__aqToggleFavSong&&window.__aqToggleFavSong('" + escJs(s.toString()) + "')")
                }
            }
            "more" -> {
                val sp = singerPage
                if (sp != null) io.execute { singerLoadMore(sp) }
            }
            else -> return false
        }
        return true
    }
}
