package com.suantangyu.player

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * 3.99.0：共享数据核心——从 NativeSearchEngine 的已验证移植机械抽出
 * （HTTP/解析/五站搜索/歌手/歌单/专辑/歌手内页），供主页引擎复用。
 * NativeSearchEngine 保留自己的一份（3.98 已交付，不动）。
 */
object AqData {

    val io = Executors.newCachedThreadPool()

    /** 收藏键集（BaoBridge.postFavKeys 同步写入，与搜索侧同一份语义） */
    @Volatile var favKeys: Set<String> = emptySet()

    fun plat(): String = NativeHomeStore.plat.ifEmpty { "qq" }

    fun platName(p: String = plat()): String = when (p) {
        "netease" -> "网易"; "kuwo" -> "酷我"; "kugou" -> "酷狗"; "migu" -> "咪咕"
        else -> "QQ"
    }

    // ---------------- HTTP 与解析 ----------------

    fun enc(s: String): String =
        URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun getText(url: String, headers: Map<String, String> = emptyMap(), timeoutSec: Int = 8): String? {
        return try {
            val r = LxHttp.raw(url, "GET", headers, null, timeoutSec)
            if (r.status in 200..299) r.bodyText else null
        } catch (_: Exception) {
            null
        }
    }

    /** 网页 parseSearchBody 的移植：JSONP 外壳/宽松引号/切片兜底 */
    fun parseBody(txt: String?): JSONObject? {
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

    fun jsonp(url: String, timeoutSec: Int = 10): JSONObject? =
        parseBody(getText(url, emptyMap(), timeoutSec))

    // ---------------- 网页小工具移植 ----------------

    val PLACEHOLDER: String = "data:image/svg+xml," + try {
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

    fun fixCover(url: String?): String {
        if (url.isNullOrEmpty()) return ""
        var u = url.trim()
        if (u.startsWith("//")) u = "https:$u"
        return u.replace(Regex("^http:"), "https:")
    }

    fun upgradeCoverUrl(url: String?, preferSize: Int): String {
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

    fun coverUrl(mid: String?, type: String? = null, size: Int = 300): String {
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

    fun fmt(t: Double): String {
        if (!t.isFinite() || t < 0) return "0:00"
        val m = (t / 60).toInt()
        val sec = (t % 60).toInt()
        return m.toString() + ":" + sec.toString().padStart(2, '0')
    }

    fun keyOf(s: JSONObject?): String {
        if (s == null) return ""
        val mid = s.optString("songmid", "").ifEmpty { s.optString("id", "") }
        return mid + "|" + s.optString("name", "")
    }

    fun isLiked(s: JSONObject?): Boolean = s != null && favKeys.contains(keyOf(s))

    /** 网页 songDurationSec 的移植 */
    fun songDurationSec(s: JSONObject?): Int {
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

    fun extractArtistName(s: JSONObject): String {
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
    fun normSong(raw: JSONObject?): JSONObject? {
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

    fun kuwoResolvePic(raw: String?, baseHint: String? = null): String {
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

    fun arrToList(arr: JSONArray?): List<JSONObject> {
        if (arr == null) return emptyList()
        val out = ArrayList<JSONObject>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        return out
    }

    fun searchQQ(kw: String, page: Int = 1): List<JSONObject> {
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

    fun searchNetease(kw: String, page: Int = 1): List<JSONObject> {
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

    fun mapKuwoList(list: List<JSONObject>): List<JSONObject> {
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

    fun searchKuwo(kw: String, page: Int = 1): List<JSONObject> {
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

    fun searchKugou(kw: String, page: Int = 1): List<JSONObject> {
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

    fun searchMigu(kw: String, page: Int = 1): List<JSONObject> {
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

    fun searchSongs(kw: String, page: Int = 1, platOverride: String? = null): List<JSONObject> {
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

    fun normSinger(s: JSONObject): JSONObject? {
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

    fun smartbox(kw: String): Triple<List<JSONObject>, List<JSONObject>, List<JSONObject>> {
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

    fun searchSingersFromSongs(kw: String): List<JSONObject> {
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

    fun searchSingersQQ(kw: String): List<JSONObject> {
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

    fun searchSingersNetease(kw: String): List<JSONObject> {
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

    fun searchSingersKuwo(kw: String): List<JSONObject> {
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

    fun searchSingersKugou(kw: String): List<JSONObject> {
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

    fun searchSingersMigu(kw: String): List<JSONObject> {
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

    fun searchSingers(kw: String): List<JSONObject> {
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

    fun normPlaylist(raw: JSONObject?): JSONObject? {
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

    fun digPlaylistRaw(d: JSONObject?): List<JSONObject> {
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

    fun searchPlaylistsQQ(kw: String): List<JSONObject> {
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

    fun searchPlaylistsNetease(kw: String): List<JSONObject> {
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

    fun searchPlaylistsKuwo(kw: String): List<JSONObject> {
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

    fun searchPlaylistsKugou(kw: String): List<JSONObject> {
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

    fun searchPlaylistsMigu(kw: String): List<JSONObject> {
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

    fun searchPlaylists(kw: String): List<JSONObject> {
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

    fun searchAlbumsFromSongs(kw: String): List<JSONObject> {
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

    fun searchAlbumsQQ(kw: String): List<JSONObject> {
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

    fun searchAlbumsNetease(kw: String): List<JSONObject> {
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

    fun searchAlbums(kw: String): List<JSONObject> {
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

    fun fetchAlbumSongs(alb: JSONObject): List<JSONObject> {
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

    fun singerSongsPage(singermid: String, begin: Int, num: Int): Pair<List<JSONObject>, Int> {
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


    // ---------------- 3.99.0 主页数据（榜单/新歌/推荐/热门） ----------------

    fun shuffleL(list: List<JSONObject>): List<JSONObject> {
        val a = ArrayList(list)
        for (i in a.size - 1 downTo 1) {
            val j = (Math.random() * (i + 1)).toInt()
            val t = a[i]; a[i] = a[j]; a[j] = t
        }
        return a
    }

    fun <T> shuffleAny(list: List<T>): List<T> {
        val a = ArrayList(list)
        for (i in a.size - 1 downTo 1) {
            val j = (Math.random() * (i + 1)).toInt()
            val t = a[i]; a[i] = a[j]; a[j] = t
        }
        return a
    }

    fun fmtDur(sec: Int): String {
        if (sec <= 0) return ""
        return (sec / 60).toString() + ":" + (sec % 60).toString().padStart(2, '0')
    }

    fun srcLabelOf(s: JSONObject?): String {
        val src = if (s != null && s.optString("source", "").isNotEmpty()) s.optString("source") else plat()
        return when (src) {
            "qq" -> "QQ"; "netease" -> "网易"; "kugou" -> "酷狗"; "kuwo" -> "酷我"; "migu" -> "咪咕"; "local" -> "本地"
            else -> src.uppercase()
        }
    }

    fun songCover(s: JSONObject?): String {
        if (s == null) return ""
        var raw = ""
        for (k in listOf("cover", "pic", "albumPic", "album_pic", "picurl", "picUrl", "albumpic", "hts_albumpic", "img", "image", "albumImg")) {
            val v = s.optString(k, "")
            if (v.isNotEmpty()) { raw = v; break }
        }
        if (raw.startsWith("localcover:") || raw.startsWith("data:")) return raw
        if (raw.isNotEmpty()) {
            var fixed = fixCover(raw)
            if (!fixed.startsWith("http://") && !fixed.startsWith("https://") &&
                (s.optString("source", "") == "kuwo" || s.optString("kuwoId", "").isNotEmpty() || s.optString("rid", "").isNotEmpty())
            ) {
                fixed = kuwoResolvePic(raw, "album")
            }
            if (fixed.startsWith("http://") || fixed.startsWith("https://")) return fixed
        }
        val amid = s.optString("albummid", "").ifEmpty { s.optString("albumMid", "") }.ifEmpty { s.optString("album_mid", "") }
        if (amid.isNotEmpty()) return coverUrl(amid)
        return ""
    }

    fun rankCover(url: String?): String {
        if (url.isNullOrEmpty()) return ""
        val u = fixCover(url.replace(Regex("""\{size\}""", RegexOption.IGNORE_CASE), "480").replace(Regex("""^http://""", RegexOption.IGNORE_CASE), "https://"))
        return upgradeCoverUrl(u, 800)
    }

    fun songCoverHi(s: JSONObject?): String {
        val base = songCover(s)
        if (base.isEmpty()) return base
        val up = upgradeCoverUrl(base, 800)
        return if (up.isNotEmpty()) up else base
    }

    private fun sOf(o: JSONObject?, vararg keys: String): String {
        if (o == null) return ""
        for (k in keys) {
            val v = o.opt(k)
            if (v != null && v != JSONObject.NULL) {
                val s = v.toString()
                if (s.isNotEmpty() && s != "null") return s
            }
        }
        return ""
    }

    private fun arrOf(o: JSONObject?, vararg keys: String): JSONArray? {
        if (o == null) return null
        for (k in keys) {
            val a = o.optJSONArray(k)
            if (a != null) return a
        }
        return null
    }

    private fun objOf(o: JSONObject?, vararg keys: String): JSONObject? {
        if (o == null) return null
        for (k in keys) {
            val c = o.optJSONObject(k)
            if (c != null) return c
        }
        return null
    }

    fun jList(a: JSONArray?): List<JSONObject> {
        if (a == null) return emptyList()
        val out = ArrayList<JSONObject>()
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { out.add(it) }
        return out
    }

    /** 网页 musicuJsonp 的移植：GET musicu.fcg 带 data 参数 */
    fun musicu(body: JSONObject, timeoutSec: Int = 12): JSONObject? {
        val url = "https://u.y.qq.com/cgi-bin/musicu.fcg?_=" + System.currentTimeMillis() +
            "&data=" + enc(body.toString()) +
            "&format=jsonp&inCharset=utf8&outCharset=utf-8&platform=yqq.json&needNewCode=0"
        return parseBody(getText(url, emptyMap(), timeoutSec))
    }

    private fun musicuBody(reqModule: String, reqMethod: String, param: JSONObject): JSONObject {
        val req = JSONObject()
        req.put("module", reqModule); req.put("method", reqMethod); req.put("param", param)
        val body = JSONObject()
        body.put("comm", JSONObject().put("ct", 24).put("cv", 0))
        body.put("req_0", req)
        return body
    }

    val neHdrMap: Map<String, String> = mapOf(
        "Referer" to "https://music.163.com/",
        "Origin" to "https://music.163.com",
        "Accept" to "*/*",
        "User-Agent" to "Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 CloudMusic/8.9.0"
    )

    fun neJson(url: String, timeoutSec: Int = 18): JSONObject? =
        parseBody(getText(url, neHdrMap, timeoutSec))

    // ---------------- 榜单总表（网页 fetchToplistOverview 一套） ----------------

    fun qqToplistOverview(): List<JSONObject> {
        return try {
            val d = musicu(musicuBody("musicToplist.ToplistInfoServer", "GetAll", JSONObject()), 12)
            val data = d?.optJSONObject("req_0")?.optJSONObject("data") ?: return emptyList()
            val groups = data.optJSONArray("group") ?: return emptyList()
            val out = ArrayList<JSONObject>()
            for (gi in 0 until groups.length()) {
                val g = groups.optJSONObject(gi) ?: continue
                val tops = g.optJSONArray("toplist") ?: continue
                for (ti in 0 until tops.length()) {
                    val t = tops.optJSONObject(ti) ?: continue
                    val cov = rankCover(sOf(t, "headPicUrl", "frontPicUrl", "picUrl"))
                    val o = JSONObject()
                    o.put("topId", t.opt("topId") ?: JSONObject.NULL)
                    o.put("id", t.opt("topId") ?: JSONObject.NULL)
                    o.put("topTitle", sOf(t, "title"))
                    o.put("title", sOf(t, "title"))
                    o.put("name", sOf(t, "title").ifEmpty { "榜单" })
                    o.put("intro", sOf(t, "intro", "titleDetail"))
                    o.put("update", sOf(t, "updateTime", "period"))
                    o.put("frontPicUrl", cov); o.put("pic", cov); o.put("cover", cov)
                    o.put("type", "toplist"); o.put("source", "qq")
                    out.add(o)
                }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun neToplistNormalize(list: List<JSONObject>): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        for (t in list) {
            val id = sOf(t, "id", "playlistId")
            if (id.isEmpty()) continue
            val o = JSONObject()
            o.put("topId", id); o.put("id", id)
            o.put("name", sOf(t, "name", "title").ifEmpty { "榜单" })
            o.put("title", sOf(t, "name", "title"))
            o.put("intro", sOf(t, "description", "updateFrequency", "updateFreq"))
            o.put("update", sOf(t, "updateFrequency", "updateFreq"))
            o.put("cover", rankCover(sOf(t, "coverImgUrl", "cover", "picUrl")))
            o.put("type", "toplist"); o.put("source", "netease")
            o.put("playCount", t.optLong("playCount", 0))
            out.add(o)
        }
        return out
    }

    fun neToplistOverview(): List<JSONObject> {
        val fallbackRaw = listOf(
            "19723756|飙升榜", "3779629|新歌榜", "3778678|热歌榜", "2884035|原创榜",
            "1978921795|电音榜", "5059661515|网络热歌榜", "991319590|说唱榜", "71385702|古典音乐榜",
            "180106|UK排行榜", "60198|美国Billboard", "11641012|iTunes榜", "120001|Hit FM Top"
        ).map {
            val p = it.split("|")
            JSONObject().put("id", p[0]).put("name", p[1]).put("updateFrequency", if (p[0] == "19723756" || p[0] == "3779629") "每天更新" else "每周更新")
        }
        return try {
            val d = neJson("https://music.163.com/api/toplist", 12)
            val list = jList(arrOf(d, "list", "toplist")).ifEmpty { jList(d?.optJSONObject("data")?.let { arrOf(it, "list") }) }
            val out = neToplistNormalize(list)
            if (out.size >= 4) out.take(24) else neToplistNormalize(fallbackRaw)
        } catch (_: Exception) {
            neToplistNormalize(fallbackRaw)
        }
    }

    private fun walkKuwoBang(node: JSONObject?, out: ArrayList<JSONObject>) {
        if (node == null) return
        val children = arrOf(node, "child", "children")
        if (children != null && children.length() > 0) {
            for (i in 0 until children.length()) walkKuwoBang(children.optJSONObject(i), out)
            return
        }
        val bangId = sOf(node, "sourceid", "SOURCEID", "sourceId")
        val id = bangId.ifEmpty { sOf(node, "id", "bangId") }
        if (id.isEmpty()) return
        val name = sOf(node, "name", "NAME", "disname", "title")
        if (name.isEmpty()) return
        var pic = sOf(node, "pic5", "pic", "pic2", "img", "PIC", "pic240", "pic120")
        pic = kuwoResolvePic(pic, "album")
        val o = JSONObject()
        o.put("topId", id); o.put("id", id); o.put("bangId", bangId.ifEmpty { id })
        o.put("name", name); o.put("title", name)
        o.put("intro", sOf(node, "intro", "tips", "pub"))
        o.put("cover", rankCover(pic))
        o.put("type", "toplist"); o.put("source", "kuwo")
        out.add(o)
    }

    fun kwToplistOverview(): List<JSONObject> {
        val hdr = mapOf("Referer" to "https://www.kuwo.cn/", "Accept" to "application/json, text/plain, */*")
        val urls = listOf(
            "https://wapi.kuwo.cn/api/pc/bang/list?pn=1&rn=100&httpsStatus=1",
            "https://wapi.kuwo.cn/api/pc/bang/list?httpsStatus=1"
        )
        var d: JSONObject? = null
        for (u in urls) {
            if (d != null) break
            d = parseBody(getText(u, hdr, 10))
            if (d != null && d.optJSONObject("child") == null && d.opt("data") == null && d.optString("name", "").isEmpty()) d = null
        }
        if (d == null) return emptyList()
        val out = ArrayList<JSONObject>()
        val dataObj = d.optJSONObject("data")
        when {
            dataObj != null && (dataObj.opt("child") != null || dataObj.opt("list") != null) -> {
                walkKuwoBang(dataObj, out)
                if (out.isEmpty()) jList(dataObj.optJSONArray("list")).forEach { walkKuwoBang(it, out) }
            }
            else -> walkKuwoBang(d, out)
        }
        val seen = HashSet<String>()
        return out.filter { seen.add(it.optString("id")) }
    }

    fun kgToplistOverview(): List<JSONObject> {
        val hdr = mapOf("Referer" to "https://www.kugou.com/", "Accept" to "application/json, text/plain, */*")
        val urls = listOf(
            "https://mobileservice.kugou.com/api/v5/rank/list?version=9108&plat=0&showtype=2&parentid=0&apiver=6&area_code=1&withsong=1",
            "https://m.kugou.com/rank/list&json=true"
        )
        var d: JSONObject? = null
        for (u in urls) {
            if (d != null) break
            d = parseBody(getText(u, hdr, 10))
            if (d != null && d.opt("data") == null && d.opt("rank") == null && d.opt("list") == null) d = null
        }
        if (d == null) return emptyList()
        val info = jList(d.optJSONObject("data")?.optJSONArray("info"))
            .ifEmpty { jList(d.optJSONObject("rank")?.optJSONArray("list")) }
            .ifEmpty { jList(d.optJSONArray("info")) }
            .ifEmpty { jList(d.optJSONArray("list")) }
        val out = ArrayList<JSONObject>()
        for (t in info) {
            val id = sOf(t, "rankid", "rank_id", "id")
            if (id.isEmpty()) continue
            var pic = sOf(t, "img_9", "imgurl", "img_cover", "banner_9", "bannerurl", "album_img_9", "album_img")
            if (pic.isNotEmpty()) pic = pic.replace(Regex("""\{size\}""", RegexOption.IGNORE_CASE), "400")
            val o = JSONObject()
            o.put("topId", id); o.put("id", id)
            o.put("name", sOf(t, "rankname", "rank_name", "classname", "name").ifEmpty { "榜单" })
            o.put("title", sOf(t, "rankname", "rank_name"))
            o.put("intro", sOf(t, "intro", "update_frequency"))
            o.put("cover", rankCover(pic))
            o.put("type", "toplist"); o.put("source", "kugou")
            o.put("ranktype", t.optInt("ranktype", 1))
            out.add(o)
        }
        return out
    }

    fun toplistOverview(): List<JSONObject> {
        return try {
            when (plat()) {
                "netease" -> neToplistOverview()
                "kuwo" -> kwToplistOverview()
                "kugou" -> kgToplistOverview()
                else -> qqToplistOverview()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    // ---------------- 曲目映射与网易详情辅助 ----------------

    fun mapNeteaseTrack(t: JSONObject?): JSONObject? {
        if (t == null) return null
        val idv = t.opt("id") ?: return null
        val arArr = arrOf(t, "ar", "artists")
        val ar = jList(arArr).map { it.optString("name", "") }.filter { it.isNotEmpty() }.joinToString(" / ")
        val al = objOf(t, "al", "album") ?: JSONObject()
        val pic = sOf(al, "picUrl", "blurPicUrl")
        val o = JSONObject()
        o.put("name", t.optString("name", ""))
        o.put("artist", ar.ifEmpty { "未知" })
        o.put("songmid", idv.toString()); o.put("id", idv.toString())
        o.put("albummid", sOf(al, "id"))
        o.put("album", al.optString("name", ""))
        o.put("cover", fixCover(pic))
        o.put("source", "netease")
        o.put("neteaseId", idv.toString())
        return o
    }

    fun neteaseFetchSongDetails(ids: List<String>): List<JSONObject> {
        val clean = ids.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return emptyList()
        val out = ArrayList<JSONObject>()
        var i = 0
        while (i < clean.size) {
            val part = clean.subList(i, minOf(i + 50, clean.size))
            val cParam = part.joinToString(",", "[", "]") { "{\"id\":${it.toLongOrNull() ?: "\"$it\""}}" }
            val urls = listOf(
                "https://music.163.com/api/song/detail/?ids=[" + part.joinToString(",") + "]",
                "https://music.163.com/api/v3/song/detail?c=" + enc(cParam),
                "https://interface.music.163.com/api/song/detail/?ids=[" + part.joinToString(",") + "]"
            )
            var got: List<JSONObject> = emptyList()
            for (u in urls) {
                if (got.isNotEmpty()) break
                try {
                    val det = neJson(u, 15)
                    val songs = jList(arrOf(det, "songs")).ifEmpty { jList(det?.optJSONObject("data")?.let { arrOf(it, "songs") }) }
                    if (songs.isNotEmpty()) got = songs
                } catch (_: Exception) {
                }
            }
            out.addAll(got)
            i += 50
        }
        return out
    }

    fun neteaseTrackAll(pid: String, limit: Int = 200, offset: Int = 0): List<JSONObject> {
        val urls = listOf(
            "https://music.163.com/api/v6/playlist/detail?id=" + enc(pid) + "&n=" + limit + "&s=" + offset,
            "https://music.163.com/api/playlist/track/all?id=" + enc(pid) + "&limit=" + limit + "&offset=" + offset,
            "https://interface.music.163.com/api/playlist/track/all?id=" + enc(pid) + "&limit=" + limit + "&offset=" + offset
        )
        for (u in urls) {
            try {
                val d = neJson(u, 18) ?: continue
                val songs = jList(arrOf(d, "songs")).ifEmpty { jList(d.optJSONObject("data")?.let { arrOf(it, "songs") }) }
                if (songs.isNotEmpty()) return songs
                val pl = objOf(d, "playlist") ?: d.optJSONObject("result")?.optJSONObject("playlist")
                val tracks = pl?.let { jList(arrOf(it, "tracks")) } ?: emptyList()
                if (tracks.isNotEmpty()) return tracks
            } catch (_: Exception) {
            }
        }
        return emptyList()
    }

    fun neteasePlaylistSongs(pidRaw: String): List<JSONObject> {
        return try {
            val pid = pidRaw.replace(Regex("""^ne_pl_""", RegexOption.IGNORE_CASE), "").replace(Regex("""\D"""), "")
            if (pid.isEmpty()) return emptyList()
            var d = neJson("https://music.163.com/api/v6/playlist/detail?id=$pid&n=100000", 18)
            if (d?.optJSONObject("playlist") == null) d = neJson("https://music.163.com/api/v1/playlist/detail?id=$pid&n=100000", 18)
            if (d?.optJSONObject("playlist") == null) d = neJson("https://music.163.com/api/playlist/detail?id=$pid", 15)
            val pl = d?.optJSONObject("playlist") ?: d?.optJSONObject("result")?.optJSONObject("playlist")
            val trackMap = HashMap<String, JSONObject>()
            var trackIds = ArrayList<String>()
            var tracks: List<JSONObject> = emptyList()
            if (pl != null) {
                tracks = jList(arrOf(pl, "tracks"))
                for (t in tracks) {
                    val idv = t.opt("id")
                    if (idv != null && idv != JSONObject.NULL) trackMap[idv.toString()] = t
                }
                val idsArr = pl.optJSONArray("trackIds")
                if (idsArr != null && idsArr.length() > 0) {
                    for (i in 0 until idsArr.length()) {
                        val e = idsArr.opt(i)
                        val idv = when (e) {
                            is JSONObject -> e.opt("id")
                            else -> e
                        }
                        if (idv != null && idv != JSONObject.NULL && idv.toString().isNotEmpty()) trackIds.add(idv.toString())
                    }
                }
                if (trackIds.isEmpty() && tracks.isNotEmpty()) {
                    trackIds = ArrayList(tracks.mapNotNull { it.opt("id")?.toString() })
                }
            }
            if (trackIds.size > trackMap.size) {
                var missing = trackIds.filter { !trackMap.containsKey(it) }
                if (missing.size > 1000) missing = missing.subList(0, 1000)
                if (missing.isNotEmpty()) {
                    for (s in neteaseFetchSongDetails(missing)) {
                        val idv = s.opt("id")
                        if (idv != null && idv != JSONObject.NULL) trackMap[idv.toString()] = s
                    }
                }
            }
            val haveCount = trackMap.size
            if ((trackIds.isEmpty() && haveCount < 20) || (trackIds.isNotEmpty() && haveCount < minOf(trackIds.size, 30))) {
                var offset = 0
                for (page in 0 until 10) {
                    val more = neteaseTrackAll(pid, 200, offset)
                    if (more.isEmpty()) break
                    for (t in more) {
                        val idv = t.opt("id") ?: continue
                        trackMap[idv.toString()] = t
                        if (!trackIds.contains(idv.toString())) trackIds.add(idv.toString())
                    }
                    if (more.size < 200) break
                    offset += 200
                }
                if (trackIds.isEmpty()) trackIds = ArrayList(trackMap.keys)
            }
            val useIds = (if (trackIds.isNotEmpty()) trackIds else ArrayList(trackMap.keys)).take(1000)
            val result = ArrayList<JSONObject>()
            val seen = HashSet<String>()
            for (tid in useIds) {
                if (!seen.add(tid)) continue
                val m = mapNeteaseTrack(trackMap[tid]) ?: continue
                if (m.optString("name", "").isNotEmpty() && m.optString("songmid", "").isNotEmpty()) result.add(m)
            }
            if (result.isEmpty() && tracks.isNotEmpty()) {
                return tracks.mapNotNull { mapNeteaseTrack(it) }.filter { it.optString("name", "").isNotEmpty() && it.optString("songmid", "").isNotEmpty() }
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun mapKuwoBangSong(s: JSONObject?): JSONObject? {
        if (s == null) return null
        var id = sOf(s, "rid", "id", "musicrid", "MUSICRID", "songid")
        id = id.replace(Regex("""^MUSIC_""", RegexOption.IGNORE_CASE), "").trim()
        val name = sOf(s, "name", "SONGNAME", "songName", "songname", "N")
        val artist = sOf(s, "artist", "ARTIST", "singer", "artist_name", "singername", "ARTISTNAME")
        val albumId = sOf(s, "albumid", "ALBUMID", "albumId", "albummid")
        val coverRaw = sOf(s, "pic", "PIC", "albumpic", "hts_albumpic", "web_albumpic_short", "img", "hts_png", "pic500", "pic120", "album_pic", "MVPIC", "hts_MVPIC", "v9_pic2")
        var cover = ""
        if (coverRaw.isNotEmpty()) {
            cover = kuwoResolvePic(coverRaw, "album")
            cover = cover.replace("/120/", "/500/").replace(Regex("""/120\b"""), "/500")
                .replace("_120.", "_500.").replace("_150.", "_500.")
            cover = rankCover(cover)
            if (cover.isNotEmpty() && (Regex("""/albumcover/?\d+$""", RegexOption.IGNORE_CASE).containsMatchIn(cover) ||
                    Regex("""/albumcover/?$""", RegexOption.IGNORE_CASE).containsMatchIn(cover))) {
                cover = ""
            }
        }
        if (name.isEmpty() || id.isEmpty()) return null
        val o = JSONObject()
        o.put("name", stripEm(name))
        o.put("artist", stripEm(artist).ifEmpty { "未知" })
        o.put("songmid", id); o.put("id", id)
        o.put("albummid", albumId)
        o.put("cover", cover)
        o.put("source", "kuwo")
        o.put("kuwoId", id); o.put("rid", id)
        return o
    }

    fun fillKuwoSongCovers(songs: List<JSONObject>, limitIn: Int = 200) {
        val limit = minOf(limitIn, songs.size)
        val need = ArrayList<JSONObject>()
        for (s in songs) {
            if (need.size >= limit) break
            if (s.optString("cover", "").isEmpty()) need.add(s)
        }
        if (need.isEmpty()) return
        val hdr = mapOf("Referer" to "https://www.kuwo.cn/", "Accept" to "application/json, text/plain, */*")
        var off = 0
        while (off < need.size) {
            val slice = need.subList(off, minOf(off + 6, need.size))
            val futs = slice.map { song ->
                io.submit {
                    try {
                        val mid = sOf(song, "rid", "kuwoId", "songmid", "id")
                        if (mid.isNotEmpty()) {
                            val d = parseBody(getText("https://wapi.kuwo.cn/api/www/music/musicInfo?mid=" + enc(mid) + "&httpsStatus=1", hdr, 6))
                            val data = d?.optJSONObject("data") ?: d
                            var pic = sOf(data, "pic", "albumpic", "pic120")
                            if (pic.isNotEmpty()) {
                                pic = kuwoResolvePic(pic, "album").replace("/120/", "/500/").replace("_120.", "_500.")
                                song.put("cover", rankCover(pic).ifEmpty { fixCover(pic) })
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
            }
            futs.forEach { try { it.get(8, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) {} }
            off += 6
        }
    }

    // ---------------- 榜单详情（网页 fetchToplistDetail 一套） ----------------

    private fun pack(info: JSONObject, songs: List<JSONObject>): JSONObject {
        val o = JSONObject()
        o.put("info", info)
        val a = JSONArray()
        songs.forEach { a.put(it) }
        o.put("songs", a)
        return o
    }

    fun packSongs(p: JSONObject?): List<JSONObject> = jList(p?.optJSONArray("songs"))
    fun packInfo(p: JSONObject?): JSONObject = p?.optJSONObject("info") ?: JSONObject()

    fun qqToplistDetail(topid: String): JSONObject {
        return try {
            val param = JSONObject().put("topId", topid.toIntOrNull() ?: 62).put("offset", 0).put("num", 100).put("period", "")
            val d = musicu(musicuBody("musicToplist.ToplistInfoServer", "GetDetail", param), 12)
            val data = d?.optJSONObject("req_0")?.optJSONObject("data") ?: return pack(JSONObject(), emptyList())
            val infoRaw = data.optJSONObject("data") ?: JSONObject()
            val songs = ArrayList<JSONObject>()
            for (s in jList(data.optJSONArray("songInfoList"))) {
                val amid = sOf(objOf(s, "album"), "mid", "pmid").ifEmpty { s.optString("albummid", "") }
                val singer = jList(s.optJSONArray("singer")).map { it.optString("name", "") }.filter { it.isNotEmpty() }.joinToString("/")
                val raw = JSONObject()
                raw.put("mid", s.optString("mid", "")); raw.put("songmid", s.optString("mid", ""))
                raw.put("name", sOf(s, "title", "name")); raw.put("title", sOf(s, "title", "name"))
                raw.put("singer", singer); raw.put("artist", singer)
                raw.put("albummid", amid); raw.put("albumMid", amid)
                raw.put("albumname", sOf(objOf(s, "album"), "title", "name"))
                raw.put("cover", sOf(objOf(s, "album"), "pic").ifEmpty { s.optString("pic", "") }.ifEmpty { if (amid.isNotEmpty()) coverUrl(amid) else "" })
                raw.put("interval", s.optInt("interval", 0))
                raw.put("source", "qq")
                normSong(raw)?.let { songs.add(it) }
            }
            val info = JSONObject()
            info.put("title", sOf(infoRaw, "title", "titleDetail"))
            info.put("topTitle", sOf(infoRaw, "title"))
            info.put("cover", rankCover(sOf(infoRaw, "headPicUrl", "frontPicUrl", "picUrl")))
            info.put("frontPicUrl", rankCover(sOf(infoRaw, "headPicUrl")))
            info.put("intro", infoRaw.optString("intro", ""))
            info.put("playCount", infoRaw.optLong("listenNum", 0))
            pack(info, songs)
        } catch (_: Exception) {
            pack(JSONObject(), emptyList())
        }
    }

    fun neToplistDetail(topid: String): JSONObject {
        return try {
            val pid = topid.replace(Regex("""^ne_pl_""", RegexOption.IGNORE_CASE), "").replace(Regex("""\D"""), "").trim()
            if (pid.isEmpty()) return pack(JSONObject(), emptyList())
            val info = JSONObject().put("title", "").put("cover", "").put("intro", "")
            val urls = listOf(
                "https://music.163.com/api/v6/playlist/detail?id=" + enc(pid) + "&n=100000",
                "https://music.163.com/api/v1/playlist/detail?id=" + enc(pid) + "&n=100000",
                "https://music.163.com/api/toplist/detail?id=" + enc(pid),
                "https://music.163.com/api/playlist/detail?id=" + enc(pid)
            )
            var pl: JSONObject? = null
            for (u in urls) {
                val d = neJson(u, 18) ?: continue
                pl = d.optJSONObject("playlist") ?: d.optJSONObject("result")?.optJSONObject("playlist")
                if (pl == null && d.optJSONArray("songs") != null && (d.optJSONArray("songs")?.length() ?: 0) > 0) {
                    val fake = JSONObject()
                    fake.put("name", d.optJSONObject("list")?.optString("name", "") ?: "")
                    fake.put("coverImgUrl", "")
                    fake.put("tracks", d.optJSONArray("songs"))
                    val ids = JSONArray()
                    for (s in jList(d.optJSONArray("songs"))) ids.put(JSONObject().put("id", s.opt("id") ?: JSONObject.NULL))
                    fake.put("trackIds", ids)
                    pl = fake
                }
                if (pl != null) break
            }
            if (pl == null) {
                return pack(info, neteasePlaylistSongs(pid))
            }
            if (pl.optString("name", "").isNotEmpty()) info.put("title", pl.optString("name"))
            if (pl.optString("coverImgUrl", "").isNotEmpty()) info.put("cover", rankCover(pl.optString("coverImgUrl")))
            if (pl.optString("description", "").isNotEmpty()) {
                info.put("intro", pl.optString("description").replace(Regex("""\n+"""), " ").trim())
            }
            val trackMap = HashMap<String, JSONObject>()
            val tracks = jList(arrOf(pl, "tracks"))
            for (t in tracks) {
                val idv = t.opt("id")
                if (idv != null && idv != JSONObject.NULL) trackMap[idv.toString()] = t
            }
            var trackIds = ArrayList<String>()
            val idsArr = pl.optJSONArray("trackIds")
            if (idsArr != null && idsArr.length() > 0) {
                for (i in 0 until idsArr.length()) {
                    val e = idsArr.opt(i)
                    val idv = when (e) { is JSONObject -> e.opt("id"); else -> e }
                    if (idv != null && idv != JSONObject.NULL && idv.toString().isNotEmpty()) trackIds.add(idv.toString())
                }
            }
            if (trackIds.isEmpty() && tracks.isNotEmpty()) {
                trackIds = ArrayList(tracks.mapNotNull { it.opt("id")?.toString() })
            }
            if (trackIds.size > 500) trackIds = ArrayList(trackIds.subList(0, 500))
            val missing = trackIds.filter { !trackMap.containsKey(it) }
            if (missing.isNotEmpty()) {
                for (s in neteaseFetchSongDetails(missing)) {
                    val idv = s.opt("id")
                    if (idv != null && idv != JSONObject.NULL) trackMap[idv.toString()] = s
                }
            }
            var songs = ArrayList<JSONObject>()
            for (tid in trackIds) {
                val m = mapNeteaseTrack(trackMap[tid]) ?: continue
                if (m.optString("name", "").isNotEmpty() && m.optString("songmid", "").isNotEmpty()) songs.add(m)
            }
            if (songs.isEmpty() && tracks.isNotEmpty()) {
                songs = ArrayList(tracks.mapNotNull { mapNeteaseTrack(it) }.filter { it.optString("name", "").isNotEmpty() && it.optString("songmid", "").isNotEmpty() })
            }
            if (songs.isEmpty()) {
                try { songs = ArrayList(neteasePlaylistSongs(pid)) } catch (_: Exception) { }
            }
            pack(info, songs)
        } catch (_: Exception) {
            pack(JSONObject(), emptyList())
        }
    }

    fun kwToplistDetail(topid: String): JSONObject {
        return try {
            val bangId = topid.replace(Regex("""^MUSIC_""", RegexOption.IGNORE_CASE), "").trim()
            if (bangId.isEmpty()) return pack(JSONObject(), emptyList())
            val hdr = mapOf("Referer" to "https://www.kuwo.cn/", "Accept" to "application/json, text/plain, */*")
            val info = JSONObject().put("title", "").put("cover", "").put("intro", "")
            val all = ArrayList<JSONObject>()
            val seen = HashSet<String>()
            fun mapBangList(list: List<JSONObject>): List<JSONObject> {
                val out = ArrayList<JSONObject>()
                for (s in list) {
                    val m = mapKuwoBangSong(s)
                    if (m == null) {
                        val id = sOf(s, "rid", "id", "musicrid").replace(Regex("""^MUSIC_""", RegexOption.IGNORE_CASE), "").trim()
                        val name = sOf(s, "name", "SONGNAME", "songName")
                        if (id.isEmpty() || name.isEmpty() || !seen.add(id)) continue
                        val o = JSONObject()
                        o.put("name", name); o.put("artist", sOf(s, "artist", "ARTIST", "singer").ifEmpty { "未知" })
                        o.put("songmid", id); o.put("id", id); o.put("rid", id); o.put("kuwoId", id)
                        o.put("albummid", s.optString("albumid", "")); o.put("cover", ""); o.put("source", "kuwo")
                        out.add(o)
                    } else {
                        if (!seen.add(m.optString("songmid"))) continue
                        out.add(m)
                    }
                }
                return out
            }
            fun fetchPage(pn: Int): List<JSONObject> {
                val urls = listOf(
                    "https://wapi.kuwo.cn/api/www/bang/bang/musicList?bangId=" + enc(bangId) + "&pn=" + pn + "&rn=100&httpsStatus=1",
                    "https://m.kuwo.cn/newh5app/wapi/api/www/bang/bang/musicList?bangId=" + enc(bangId) + "&pn=" + pn + "&rn=100&httpsStatus=1",
                    "https://kbangserver.kuwo.cn/ksong.s?from=pc&fmt=json&pn=" + pn + "&rn=100&type=bang&id=" + enc(bangId)
                )
                for (u in urls) {
                    val d = parseBody(getText(u, hdr, 12)) ?: continue
                    val data = d.optJSONObject("data") ?: d
                    val nm = sOf(data, "name", "NAME", "bangName")
                    if (nm.isNotEmpty()) info.put("title", nm)
                    val intro = sOf(data, "info", "intro")
                    if (intro.isNotEmpty()) info.put("intro", intro)
                    val pic = sOf(data, "pic", "img", "pic500", "pic300")
                    if (pic.isNotEmpty()) info.put("cover", rankCover(kuwoResolvePic(pic, "playlist")))
                    val list = jList(arrOf(data, "musicList", "musiclist", "list", "songlist", "abslist"))
                        .ifEmpty { jList(arrOf(d, "musiclist", "musicList", "list")) }
                    if (list.isEmpty()) continue
                    return mapBangList(list)
                }
                return emptyList()
            }
            for (page in 0 until 5) {
                val batch = fetchPage(page)
                if (batch.isEmpty()) break
                all.addAll(batch)
                if (batch.size < 100) break
            }
            if (all.isNotEmpty()) {
                try { fillKuwoSongCovers(all, minOf(all.size, 300)) } catch (_: Exception) { }
            }
            pack(info, all)
        } catch (_: Exception) {
            pack(JSONObject(), emptyList())
        }
    }

    fun kgToplistDetail(topid: String, ranktype: Int?): JSONObject {
        return try {
            val rawId = topid.trim()
            if (rawId.isEmpty()) return pack(JSONObject(), emptyList())
            val types = ArrayList<Int>()
            for (t in listOf(ranktype, 1, 2, 0)) {
                if (t != null && !types.contains(t)) types.add(t)
            }
            if (types.isEmpty()) types.addAll(listOf(1, 2))
            val hdr = mapOf("Referer" to "https://www.kugou.com/", "Accept" to "application/json, text/plain, */*")
            var songs: List<JSONObject> = emptyList()
            val info = JSONObject().put("title", "").put("cover", "")
            fun mapKugouSongs(list: List<JSONObject>): List<JSONObject> {
                val out = ArrayList<JSONObject>()
                for (s in list) {
                    var hash = sOf(s, "hash", "FileHash", "sqhash", "HQFileHash", "320hash")
                    var name = sOf(s, "songname", "SongName", "song_name")
                    var artist = sOf(s, "singername", "SingerName", "author_name", "choric_singer", "author")
                    if (name.isEmpty() && s.optString("filename", "").isNotEmpty()) {
                        val fn = s.optString("filename")
                        val idx = fn.indexOf(" - ")
                        if (idx > 0) {
                            if (artist.isEmpty()) artist = fn.substring(0, idx)
                            name = fn.substring(idx + 3)
                        } else name = fn
                    }
                    if (name.isEmpty() && s.optString("name", "").isNotEmpty()) {
                        name = s.optString("name")
                        if (artist.isEmpty()) artist = s.optString("author", "")
                    }
                    var cover = sOf(s, "album_img", "album_sizable_cover", "imgUrl", "album_cover", "sizable_cover")
                    if (cover.isEmpty()) cover = s.optJSONObject("trans_param")?.optString("union_cover", "") ?: ""
                    if (cover.isNotEmpty()) cover = cover.replace(Regex("""\{size\}""", RegexOption.IGNORE_CASE), "240")
                    if (name.isEmpty()) continue
                    val mid = hash.ifEmpty { sOf(s, "audio_id", "album_audio_id") }
                    if (mid.isEmpty()) continue
                    if (artist.isEmpty()) {
                        val auths = s.optJSONArray("authors")
                        if (auths != null) {
                            artist = jList(auths).map { sOf(it, "author_name", "name") }.filter { it.isNotEmpty() }.joinToString(" / ")
                        }
                    }
                    val o = JSONObject()
                    o.put("name", name); o.put("artist", artist.ifEmpty { "未知" })
                    o.put("songmid", mid); o.put("id", mid); o.put("hash", hash)
                    o.put("album_id", s.opt("album_id") ?: JSONObject.NULL)
                    o.put("cover", rankCover(cover)); o.put("source", "kugou"); o.put("kugouHash", hash)
                    out.add(o)
                }
                return out
            }
            outer@ for (rt in types) {
                if (songs.isNotEmpty()) break
                val rid = enc(rawId)
                val urls = listOf(
                    "https://mobileservice.kugou.com/api/v3/rank/song?version=9108&ranktype=" + rt + "&rankid=" + rid + "&page=1&pagesize=100&area_code=1&apiver=6&with_cover=1",
                    "https://mobileservice.kugou.com/api/v3/rank/song?rankid=" + rid + "&page=1&pagesize=100&ranktype=" + rt + "&version=9108&apiver=6",
                    "https://mobi.kugou.com/api/v5/rank/song?version=9108&rankid=" + rid + "&ranktype=" + rt + "&page=1&pagesize=100&area_code=1"
                )
                for (u in urls) {
                    if (songs.isNotEmpty()) break
                    val d = parseBody(getText(u, hdr, 12)) ?: continue
                    val list = jList(d.optJSONObject("data")?.optJSONArray("info"))
                        .ifEmpty { jList(d.optJSONObject("data")?.optJSONArray("list")) }
                        .ifEmpty { jList(d.optJSONObject("data")?.optJSONArray("songs")) }
                        .ifEmpty { jList(d.optJSONArray("songs")) }
                        .ifEmpty { jList(d.optJSONArray("info")) }
                    val mapped = mapKugouSongs(list)
                    if (mapped.isNotEmpty()) {
                        songs = mapped
                        val rn = sOf(d.optJSONObject("data"), "rankname", "rank_name")
                        if (rn.isNotEmpty()) info.put("title", rn)
                    }
                }
            }
            pack(info, songs)
        } catch (_: Exception) {
            pack(JSONObject(), emptyList())
        }
    }

    fun toplistDetail(topid: String, source: String?, board: JSONObject?): JSONObject {
        val src = if (!source.isNullOrEmpty()) source else (board?.optString("source", "") ?: "").ifEmpty { "qq" }
        return try {
            when (src) {
                "netease" -> neToplistDetail(topid)
                "kuwo" -> kwToplistDetail(board?.optString("bangId", "")?.ifEmpty { topid } ?: topid)
                "kugou" -> kgToplistDetail(topid, if (board != null && board.has("ranktype")) board.optInt("ranktype", 1) else null)
                else -> qqToplistDetail(topid)
            }
        } catch (_: Exception) {
            pack(JSONObject(), emptyList())
        }
    }

    // ---------------- 新歌首发（网页 fetchNewSongs 一套） ----------------

    fun qqNewSongs(): List<JSONObject> {
        return try {
            val param = JSONObject().put("type", 5)
            val d = musicu(musicuBody("newsong.NewSongServer", "get_new_song_info", param), 12)
            val data = d?.optJSONObject("req_0")?.optJSONObject("data") ?: return emptyList()
            var list = jList(data.optJSONArray("songlist"))
            if (list.isEmpty()) list = jList(data.optJSONObject("new_song")?.optJSONObject("data")?.optJSONArray("songlist"))
            if (list.isEmpty()) list = jList(data.optJSONObject("new_song")?.optJSONArray("songlist"))
            val out = ArrayList<JSONObject>()
            for (s in list) {
                val amid = sOf(objOf(s, "album"), "mid", "pmid").ifEmpty { s.optString("albummid", "") }
                val singerArr = s.optJSONArray("singer")
                val singer = if (singerArr != null) {
                    jList(singerArr).map { it.optString("name", "") }.filter { it.isNotEmpty() }.joinToString("/")
                } else sOf(s, "singer", "artist")
                val raw = JSONObject()
                raw.put("mid", sOf(s, "mid", "songmid")); raw.put("songmid", sOf(s, "mid", "songmid"))
                raw.put("name", sOf(s, "title", "name")); raw.put("title", sOf(s, "title", "name"))
                raw.put("singer", singer); raw.put("artist", singer)
                raw.put("albummid", amid); raw.put("albumMid", amid)
                raw.put("albumname", sOf(objOf(s, "album"), "title", "name"))
                raw.put("cover", if (amid.isNotEmpty()) coverUrl(amid) else "")
                raw.put("interval", s.optInt("interval", 0))
                raw.put("source", "qq")
                normSong(raw)?.let { out.add(it) }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun neNewSongs(): List<JSONObject> {
        try {
            val d = neJson("https://music.163.com/api/v1/discovery/new/songs?areaId=7&limit=30", 15)
            val songs = jList(d?.optJSONObject("data")?.optJSONArray("songs"))
            val out = songs.mapNotNull { mapNeteaseTrack(it) }
            if (out.isNotEmpty()) return out
        } catch (_: Exception) {
        }
        return try {
            val d2 = neJson("https://music.163.com/api/personalized/newsong?limit=30", 15)
            val arr = jList(d2?.optJSONArray("result"))
            arr.mapNotNull { mapNeteaseTrack(it.optJSONObject("song") ?: it) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun kwNewSongs(): List<JSONObject> {
        val hdr = mapOf("Referer" to "https://www.kuwo.cn/", "Accept" to "application/json, text/plain, */*")
        val urls = listOf(
            "https://wapi.kuwo.cn/api/www/bang/bang/musicList?bangId=17&pn=0&rn=30&httpsStatus=1",
            "https://m.kuwo.cn/newh5app/wapi/api/www/bang/bang/musicList?bangId=17&pn=0&rn=30&httpsStatus=1"
        )
        for (u in urls) {
            val d = parseBody(getText(u, hdr, 12)) ?: continue
            val data = d.optJSONObject("data") ?: d
            val list = jList(arrOf(data, "musicList", "musiclist", "list", "songlist"))
                .ifEmpty { jList(arrOf(d, "musiclist", "musicList", "list")) }
            if (list.isEmpty()) continue
            val out = list.mapNotNull { mapKuwoBangSong(it) }
            if (out.isNotEmpty()) return out
        }
        return emptyList()
    }

    fun kgNewSongs(): List<JSONObject> {
        return try {
            val boards = kgToplistOverview()
            var found: JSONObject? = null
            for (b in boards) {
                val n = sOf(b, "name", "title")
                if (found == null && n.contains("新歌榜")) found = b
            }
            if (found == null) return emptyList()
            val r = kgToplistDetail(found.optString("topId"), if (found.has("ranktype")) found.optInt("ranktype", 1) else null)
            packSongs(r)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun mgNewSongs(): List<JSONObject> {
        val hdr = mapOf(
            "appid" to "h5", "channel" to "014X031", "subchannel" to "014X031", "platform" to "H5",
            "Referer" to "https://music.migu.cn/", "Accept" to "application/json, text/plain, */*"
        )
        val url = "https://app.c.nf.migu.cn/pc/bmw/rank/rank-info/v1.0?rankId=27553319"
        val d = parseBody(getText(url, hdr, 12)) ?: return emptyList()
        if (d.optString("code", "") != "000000") return emptyList()
        val list = jList(d.optJSONObject("data")?.optJSONArray("contents"))
        val out = ArrayList<JSONObject>()
        for (it in list) {
            var sd: JSONObject? = null
            val sdRaw = it.opt("songData")
            if (sdRaw is String) sd = parseBody(sdRaw) else if (sdRaw is JSONObject) sd = sdRaw
            val mid = sOf(it, "copyrightId", "songId", "resId").ifEmpty { sOf(sd, "copyrightId", "contentId") }
            val name = sOf(it, "txt").ifEmpty { sOf(sd, "songName") }.ifEmpty { it.optString("songName", "") }
            var artist = it.optString("txt2", "")
            if (artist.isEmpty() && sd != null) {
                val sl = sd.optJSONArray("singerList")
                if (sl != null) artist = jList(sl).map { it.optString("name", "") }.filter { x -> x.isNotEmpty() }.joinToString(" / ")
            }
            val album = sd?.optString("album", "") ?: ""
            val pic = sOf(it, "img").ifEmpty { sOf(sd, "img1", "img2") }
            if (mid.isEmpty() || name.isEmpty()) continue
            val o = JSONObject()
            o.put("name", name)
            o.put("artist", artist.ifEmpty { "未知" })
            o.put("songmid", mid); o.put("id", mid)
            o.put("copyrightId", sOf(it, "copyrightId").ifEmpty { sOf(sd, "copyrightId") })
            o.put("contentId", sOf(it, "resId").ifEmpty { sOf(sd, "contentId") })
            o.put("miguSongId", sOf(it, "songId").ifEmpty { sOf(sd, "songId") })
            o.put("album", album)
            o.put("cover", if (pic.isNotEmpty()) fixCover(pic) else "")
            o.put("interval", sd?.optInt("duration", 0) ?: 0)
            o.put("source", "migu")
            out.add(o)
        }
        return out
    }

    fun newSongs(): List<JSONObject> {
        return try {
            when (plat()) {
                "qq" -> qqNewSongs()
                "netease" -> neNewSongs()
                "kuwo" -> kwNewSongs()
                "kugou" -> kgNewSongs()
                "migu" -> mgNewSongs()
                else -> emptyList()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    // ---------------- 热门/推荐池（网页 fetchPool / fetchHotDaily 规则） ----------------

    fun artistKeyOf(s: JSONObject?): String {
        var a = if (s == null) "" else sOf(s, "artist", "singer", "singername")
        a = a.replace(Regex("""\s+"""), "").replace(Regex("""[/／、,&|｜]"""), "/").split("/")[0]
        return a.lowercase().ifEmpty { "_unknown" }
    }

    private fun <T> withTimeoutF(f: java.util.concurrent.Future<T>, ms: Long): T? {
        return try {
            f.get(ms, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            null
        }
    }

    fun fetchPool(kwPool: List<String>, count: Int, excludeSet: Set<String>, kwPickCount: Int): List<JSONObject> {
        var maxPerArtist = 1
        val picks = shuffleAny(kwPool).take(maxOf(kwPickCount, 5))
        val p = plat()
        val chunks = ArrayList<List<JSONObject>>()
        val futs = picks.map { k -> io.submit<List<JSONObject>> { searchSongs(k) } }
        for (f in futs) chunks.add(withTimeoutF(f, 4500) ?: emptyList())
        val out = ArrayList<JSONObject>()
        val seen = HashSet(excludeSet)
        val artistCnt = HashMap<String, Int>()
        fun tryPush(s: JSONObject?): Boolean {
            if (s == null) return false
            val mid = s.optString("songmid", "")
            if (mid.isEmpty() || seen.contains(mid)) return false
            val ak = artistKeyOf(s)
            if ((artistCnt[ak] ?: 0) >= maxPerArtist) return false
            seen.add(mid)
            artistCnt[ak] = (artistCnt[ak] ?: 0) + 1
            if (s.optString("source", "").isEmpty()) s.put("source", p)
            out.add(s)
            return true
        }
        for (arr in chunks) {
            shuffleL(arr).take(8).forEach { tryPush(it) }
        }
        if (out.isEmpty() && p != "qq") {
            val futs2 = picks.map { k -> io.submit<List<JSONObject>> { searchQQ(k) } }
            val chunks2 = futs2.map { withTimeoutF(it, 3500) ?: emptyList() }
            for (arr in chunks2) shuffleL(arr).take(8).forEach { tryPush(it) }
        }
        if (out.size < count) {
            maxPerArtist = 2
            for (arr in chunks) shuffleL(arr).forEach { tryPush(it) }
        }
        val buckets = LinkedHashMap<String, ArrayList<JSONObject>>()
        for (s in out) {
            val ak = artistKeyOf(s)
            buckets.getOrPut(ak) { ArrayList() }.add(s)
        }
        val keys = shuffleAny(buckets.keys.toList())
        val interleaved = ArrayList<JSONObject>()
        var more = true
        while (more && interleaved.size < count) {
            more = false
            for (k in keys) {
                val b = buckets[k]
                if (b != null && b.isNotEmpty() && interleaved.size < count) {
                    interleaved.add(b.removeAt(0))
                    more = true
                }
            }
        }
        return interleaved.take(count)
    }

    fun hotWindow(list: List<JSONObject>, off: Int, n: Int): List<JSONObject> {
        val len = list.size
        if (len == 0) return emptyList()
        if (len < n) return ArrayList(list)
        val out = ArrayList<JSONObject>()
        for (i in 0 until n) out.add(list[(off + i) % len])
        return out
    }

    val HOT_KW: List<String> = listOf(
        "飙升", "网络热歌", "抖音热歌", "快手热歌", "伤感情歌", "AI翻唱", "汽水音乐", "新歌",
        "粤语金曲", "经典老歌", "古风热歌", "DJ热歌", "欧美热歌", "日韩热歌", "影视热歌"
    )

    // ---------------- 为你推荐（网页 fetchRecommendFromCharts） ----------------

    @Volatile var recPool: List<JSONObject> = emptyList()
    @Volatile var recPoolPlat: String = ""
    @Volatile var recPoolAt: Long = 0

    fun fetchRecommendFromCharts(countIn: Int, forceRefresh: Boolean): List<JSONObject> {
        val count = if (countIn <= 0) 24 else countIn
        val p = plat()
        val now = System.currentTimeMillis()
        fun artistKey(s: JSONObject?): String {
            var a = if (s == null) "" else sOf(s, "artist", "singer")
            a = a.replace(Regex("""\s+"""), "").replace(Regex("""[/／、,&|｜]"""), "/").split("/")[0]
            return a.lowercase().ifEmpty { "_unknown" }
        }
        fun pickFromPool(pool: List<JSONObject>, n: Int): List<JSONObject> {
            val shuffled = shuffleL(pool)
            val seenMid = HashSet<String>()
            val seenArt = HashSet<String>()
            val out = ArrayList<JSONObject>()
            for (s in shuffled) {
                if (out.size >= n) break
                val mid = s.optString("songmid", "")
                if (mid.isEmpty() || seenMid.contains(mid)) continue
                val ak = artistKey(s)
                if (seenArt.contains(ak)) continue
                seenMid.add(mid); seenArt.add(ak); out.add(s)
            }
            if (out.size < n) {
                for (s in shuffled) {
                    if (out.size >= n) break
                    val mid = s.optString("songmid", "")
                    if (mid.isEmpty() || seenMid.contains(mid)) continue
                    seenMid.add(mid); out.add(s)
                }
            }
            return out.take(n)
        }
        if (!forceRefresh && recPoolPlat == p && recPool.size >= count && now - recPoolAt < 5 * 60 * 1000) {
            return pickFromPool(recPool, count)
        }
        val known: Map<String, String> = when (p) {
            "qq" -> mapOf("hot" to "26", "neu" to "27", "rise" to "62", "net" to "27")
            "netease" -> mapOf("hot" to "3778678", "neu" to "3779629", "rise" to "19723756", "net" to "5059661515")
            else -> emptyMap()
        }
        val buckets = HashMap<String, List<JSONObject>>()
        try {
            val boards = toplistOverview()
            val found = HashMap<String, String?>()
            found["hot"] = null; found["neu"] = null; found["rise"] = null; found["net"] = null
            for (b in boards) {
                val n = sOf(b, "name", "title", "topTitle")
                val id = sOf(b, "topId", "id")
                if (id.isEmpty()) continue
                if (found["hot"] == null && n.contains("热歌榜") && !n.contains("网络")) found["hot"] = id
                if (found["neu"] == null && n.contains("新歌榜")) found["neu"] = id
                if (found["rise"] == null && n.contains("飙升")) found["rise"] = id
                if (found["net"] == null && (n.contains("网络热歌") || n.contains("流行指数") || n.contains("潮流"))) found["net"] = id
            }
            if (found["hot"] == null) {
                for (b in boards) {
                    val n = sOf(b, "name", "title")
                    val id = sOf(b, "topId", "id")
                    if (id.isNotEmpty() && n.contains("热歌") && found["hot"] == null) found["hot"] = id
                }
            }
            for (k in listOf("hot", "neu", "rise", "net")) {
                if (found[k] == null && known.containsKey(k)) found[k] = known[k]
            }
            val jobs = ArrayList<Pair<String, java.util.concurrent.Future<JSONObject>>>()
            for (pair in listOf("hot" to "热歌榜", "neu" to "新歌榜", "rise" to "飙升榜", "net" to "网络/流行榜")) {
                val key = pair.first
                val id = found[key] ?: continue
                var dup = false
                for (k in found.keys) {
                    if (k != key && found[k] == id && buckets.containsKey(k)) dup = true
                }
                if (dup && (key == "net" || key == "rise")) continue
                val board = JSONObject().put("topId", id).put("id", id).put("name", pair.second).put("source", p)
                jobs.add(key to io.submit<JSONObject> { toplistDetail(id, p, board) })
            }
            for ((key, f) in jobs) {
                val pk = withTimeoutF(f, 15000)
                val songs = packSongs(pk).map { s ->
                    val o = JSONObject(s.toString())
                    o.put("_recFrom", key)
                    if (o.optString("source", "").isEmpty()) o.put("source", p)
                    o
                }
                buckets[key] = songs
            }
        } catch (_: Exception) {
        }
        val pool = ArrayList<JSONObject>()
        val seenPool = HashSet<String>()
        fun addPool(arr: List<JSONObject>?, skipHead: Boolean) {
            var a = arr ?: emptyList()
            if (skipHead && a.size > 15) a = a.subList(3, a.size)
            for (s in a) {
                val mid = s.optString("songmid", "")
                if (mid.isEmpty() || !seenPool.add(mid)) continue
                pool.add(s)
            }
        }
        addPool(buckets["neu"], false)
        addPool(buckets["rise"], false)
        addPool(buckets["hot"], true)
        addPool(buckets["net"], true)
        if (pool.size < 40) {
            try {
                val extra = fetchPool(listOf("热歌榜", "新歌榜", "华语热歌", "华语新歌", "飙升", "网络热歌", "流行热歌", "抖音热歌"), 48, seenPool, 6)
                for (s in extra) {
                    val mid = s.optString("songmid", "")
                    if (mid.isEmpty() || !seenPool.add(mid)) continue
                    if (s.optString("source", "").isEmpty()) s.put("source", p)
                    pool.add(s)
                }
            } catch (_: Exception) {
            }
        }
        recPool = pool
        recPoolPlat = p
        recPoolAt = System.currentTimeMillis()
        return pickFromPool(pool, count)
    }

    // ---------------- 猜你喜欢（网页 fetchGuessLike） ----------------

    fun fetchGuessLike(sizeIn: Int): List<JSONObject> {
        val size = if (sizeIn <= 0) 40 else sizeIn
        val p = plat()
        val out = ArrayList<JSONObject>()
        val seen = HashSet<String>()
        val artistCnt = HashMap<String, Int>()
        fun artistKey(s: JSONObject?): String {
            var a = if (s == null) "" else sOf(s, "artist", "singer", "singername")
            a = a.replace(Regex("""\s+"""), "").replace(Regex("""[/／、,&|｜]"""), "/").split("/")[0]
            return a.lowercase().ifEmpty { "_unknown" }
        }
        fun pushSongs(arr: List<JSONObject>, forceSrc: String?, maxPerArtist: Int) {
            for (s0 in arr) {
                var raw = objOf(s0, "songInfo", "track", "Track") ?: s0
                val inner = raw.optJSONObject("songInfo")
                if (inner != null) raw = inner
                val mid = sOf(raw, "mid", "songmid", "songMid").ifEmpty { sOf(s0, "mid", "songmid", "id") }
                val name = sOf(raw, "name", "title", "songname").ifEmpty { sOf(s0, "name", "title") }
                if (mid.isEmpty() || name.isEmpty()) continue
                val amid = sOf(raw, "albummid", "albumMid", "album_mid")
                    .ifEmpty { sOf(objOf(raw, "album"), "mid", "pmid", "albumMid") }
                    .ifEmpty { sOf(objOf(s0, "album"), "mid", "pmid") }
                    .ifEmpty { s0.optString("albummid", "") }
                val pic = sOf(raw, "cover", "pic").ifEmpty { sOf(objOf(raw, "album"), "picUrl", "pic") }.ifEmpty { s0.optString("cover", "") }
                val merged = JSONObject(raw.toString())
                merged.put("mid", mid); merged.put("songmid", mid)
                merged.put("name", name); merged.put("title", name)
                merged.put("albummid", amid); merged.put("albumMid", amid)
                merged.put("cover", pic.ifEmpty { if (amid.isNotEmpty()) coverUrl(amid) else "" })
                merged.put("source", if (!forceSrc.isNullOrEmpty()) forceSrc else s0.optString("source", "").ifEmpty { p })
                val n = normSong(merged) ?: continue
                if (n.optString("songmid", "").isEmpty() || seen.contains(n.optString("songmid"))) continue
                if (n.optString("cover", "").isEmpty() && n.optString("albummid", "").isNotEmpty()) {
                    n.put("cover", coverUrl(n.optString("albummid")))
                }
                val t = (n.optString("name") + " " + n.optString("artist") + " " + n.optString("album")).lowercase()
                if (Regex("""[\u3040-\u30ff]""").containsMatchIn(t)) continue
                if (Regex("""日语|日文|日本|j-pop|jpop|儿歌|童谣|儿童|少儿|幼儿|宝宝巴士|贝瓦""").containsMatchIn(t)) continue
                if (Regex("""^dj\s|电台|广播|播客|有声|伴奏|纯音乐版|铃声""").containsMatchIn(n.optString("name").lowercase())) continue
                if (Regex("""ai翻唱|suno|虚拟歌手|洛天依|初音|汽水音乐翻唱|抖音bgm|快手热歌""").containsMatchIn(t)) continue
                if (Regex("""伤感翻唱|热门翻唱|网络翻唱|男女对唱版""").containsMatchIn(t)) continue
                val ak = artistKey(n)
                if ((artistCnt[ak] ?: 0) >= maxPerArtist) continue
                seen.add(n.optString("songmid"))
                artistCnt[ak] = (artistCnt[ak] ?: 0) + 1
                n.put("source", if (!forceSrc.isNullOrEmpty()) forceSrc else n.optString("source", "").ifEmpty { p })
                out.add(n)
            }
        }
        val genreKw: Map<String, List<String>> = linkedMapOf(
            "pop" to listOf("华语流行", "内地流行", "流行歌曲", "华语热歌", "国语流行"),
            "ballad" to listOf("华语情歌", "抒情歌曲", "慢歌", "温柔情歌", "伤感情歌"),
            "folk" to listOf("华语民谣", "民谣歌曲", "独立民谣", "校园民谣"),
            "rnb" to listOf("华语R&B", "R&B歌曲", "节奏布鲁斯", "灵魂乐"),
            "rap" to listOf("华语说唱", "说唱歌曲", "嘻哈", "国风说唱"),
            "rock" to listOf("华语摇滚", "摇滚歌曲", "独立摇滚"),
            "canto" to listOf("粤语流行", "粤语歌曲", "粤语经典", "广东歌"),
            "classic" to listOf("华语经典", "经典老歌", "怀旧金曲", "华语金曲"),
            "newhit" to listOf("华语新歌", "流行新歌", "热门新歌")
        )
        val genreArtists: Map<String, List<String>> = mapOf(
            "pop" to listOf("周杰伦", "林俊杰", "薛之谦", "邓紫棋", "李荣浩", "张杰", "周深", "汪苏泷", "许嵩", "胡彦斌"),
            "ballad" to listOf("毛不易", "张碧晨", "袁娅维", "金志文", "郁可唯", "张靓颖", "梁静茹", "林宥嘉", "戴羽彤", "庄心妍", "程响", "任然"),
            "folk" to listOf("赵雷", "陈鸿宇", "宋冬野", "马頔", "尧十三", "陈粒", "万能青年旅店", "海来阿木", "隔壁老樊", "柏松"),
            "rnb" to listOf("陶喆", "王力宏", "方大同", "Jony J", "艾热", "那英"),
            "rap" to listOf("GAI", "VaVa", "马思唯", "法老", "KEY.L刘聪", "Tizzy T"),
            "rock" to listOf("五月天", "痛仰", "新裤子", "刺猬", "二手玫瑰", "逃跑计划"),
            "canto" to listOf("陈奕迅", "张学友", "Beyond", "杨千嬅", "容祖儿", "古巨基", "李克勤"),
            "classic" to listOf("邓丽君", "王菲", "张国荣", "刘若英", "孙燕姿", "蔡依林", "周华健")
        )
        val genreOrder = listOf("pop", "ballad", "folk", "rnb", "rap", "rock", "canto", "classic", "newhit")
        var kwJobs = ArrayList<Pair<String, String>>()
        for (g in genreOrder) {
            val kws = shuffleAny(genreKw[g] ?: emptyList()).take(2)
            for (k in kws) kwJobs.add(g to k)
            val arts = shuffleAny(genreArtists[g] ?: emptyList()).take(if (g == "pop" || g == "ballad") 3 else 2)
            for (a in arts) kwJobs.add(g to a)
        }
        kwJobs = ArrayList(shuffleAny(kwJobs).take(18))
        val boardFut = io.submit<List<JSONObject>> {
            try {
                val boards = toplistOverview()
                if (boards.isEmpty()) return@submit emptyList()
                val prefer = boards.filter {
                    Regex("""热歌|流行|新歌|飙升|潮流|国风|说唱|民谣|摇滚""").containsMatchIn(sOf(it, "name", "title"))
                }
                val pick = (if (prefer.isNotEmpty()) prefer else boards).take(4)
                val all = ArrayList<JSONObject>()
                for (b in pick) {
                    val pk = toplistDetail(sOf(b, "topId", "id"), b.optString("source", "").ifEmpty { p }, b)
                    var songs = packSongs(pk)
                    songs = when {
                        songs.size > 20 -> songs.subList(3, minOf(22, songs.size))
                        songs.size > 10 -> songs.subList(1, songs.size)
                        else -> songs
                    }
                    all.addAll(shuffleL(songs).take(14))
                }
                all
            } catch (_: Exception) {
                emptyList()
            }
        }
        val kwFuts = kwJobs.map { (g, q) -> g to io.submit<List<JSONObject>> { searchSongs(q) } }
        try {
            val bucketBoard = shuffleL(withTimeoutF(boardFut, 7000) ?: emptyList())
            val byGenre = HashMap<String, ArrayList<JSONObject>>()
            for ((g, f) in kwFuts) {
                val list = withTimeoutF(f, 4500) ?: emptyList()
                byGenre.getOrPut(g) { ArrayList() }.addAll(shuffleL(list).take(10))
            }
            pushSongs(bucketBoard, "qq", 2)
            for (g in genreOrder) {
                val pool = shuffleL(byGenre[g] ?: emptyList())
                val before = out.size
                pushSongs(pool, "qq", 2)
                val need = when (g) {
                    "pop" -> (size * 0.14).roundToInt(); "ballad" -> (size * 0.12).roundToInt()
                    "folk" -> (size * 0.08).roundToInt(); "rnb" -> (size * 0.07).roundToInt()
                    "rap" -> (size * 0.06).roundToInt(); "rock" -> (size * 0.06).roundToInt()
                    "canto" -> (size * 0.07).roundToInt(); "classic" -> (size * 0.07).roundToInt()
                    "newhit" -> (size * 0.06).roundToInt(); else -> 2
                }
                if (out.size - before < maxOf(1, need / 2)) {
                    pushSongs(pool, "qq", 3)
                }
            }
        } catch (_: Exception) {
        }
        if (out.size < size) {
            try {
                val fillKw = shuffleAny(listOf("华语流行", "华语情歌", "流行歌曲", "经典老歌", "粤语流行", "华语民谣", "华语新歌", "华语摇滚", "R&B", "说唱")).take(5)
                val futs = fillKw.map { k -> io.submit<List<JSONObject>> { searchQQ(k) } }
                val extraMerged = ArrayList<JSONObject>()
                for (f in futs) extraMerged.addAll(shuffleL(withTimeoutF(f, 3500) ?: emptyList()).take(10))
                pushSongs(extraMerged, "qq", 2)
            } catch (_: Exception) {
            }
        }
        val buckets = LinkedHashMap<String, ArrayList<JSONObject>>()
        for (s in out) buckets.getOrPut(artistKey(s)) { ArrayList() }.add(s)
        val keys = shuffleAny(buckets.keys.toList())
        val merged = ArrayList<JSONObject>()
        var more = true
        while (more) {
            more = false
            for (k in keys) {
                val b = buckets[k]
                if (b != null && b.isNotEmpty()) {
                    merged.add(b.removeAt(0))
                    more = true
                }
            }
        }
        return merged.take(size)
    }

    // ---------------- 听歌雷达（网页 fetchRadarSongs） ----------------

    fun fetchRadarSongs(sizeIn: Int, guessList: List<JSONObject>, guessPool: List<JSONObject>): List<JSONObject> {
        val size = if (sizeIn <= 0) 40 else sizeIn
        val out = ArrayList<JSONObject>()
        val seen = HashSet<String>()
        fun pushSong(s: JSONObject?) {
            if (s == null) return
            if (s.optString("songmid", "").isEmpty() && s.optString("id", "").isEmpty() && s.optString("name", "").isEmpty()) return
            val k = keyOf(s)
            if (k.isEmpty() || seen.contains(k)) return
            seen.add(k)
            if (s.optString("source", "").isEmpty()) s.put("source", plat())
            out.add(s)
        }
        val kws = shuffleAny(listOf("流行", "华语热歌", "抖音热歌", "独立音乐", "民谣", "电子", "说唱", "轻音乐", "R&B", "摇滚", "经典老歌", "新歌"))
        val need = minOf(size, 24)
        val searchFuts = kws.take(5).map { kw -> io.submit<List<JSONObject>> { searchSongs(kw) } }
        val chartFut = io.submit<List<JSONObject>> {
            try {
                val rec = fetchRecommendFromCharts(maxOf(16, size), false)
                if (rec.isNotEmpty()) return@submit rec
            } catch (_: Exception) {
            }
            try {
                val boards = toplistOverview()
                if (boards.isNotEmpty()) {
                    val b = boards[(Math.random() * minOf(boards.size, 4)).toInt()]
                    val pk = toplistDetail(sOf(b, "topId", "id"), b.optString("source", "").ifEmpty { plat() }, b)
                    return@submit packSongs(pk)
                }
            } catch (_: Exception) {
            }
            emptyList()
        }
        for (f in searchFuts) {
            val list = withTimeoutF(f, 4200) ?: continue
            for (s in list) {
                if (out.size >= size) break
                pushSong(s)
            }
        }
        val chartList = withTimeoutF(chartFut, 5000)
        if (chartList != null) {
            for (s in chartList) {
                if (out.size >= size) break
                pushSong(s)
            }
        }
        if (out.size < 8) {
            val moreFuts = kws.subList(5, minOf(9, kws.size)).map { kw -> io.submit<List<JSONObject>> { searchSongs(kw) } }
            for (f in moreFuts) {
                val list = withTimeoutF(f, 4000) ?: continue
                for (s in list) {
                    if (out.size >= size) break
                    pushSong(s)
                }
            }
        }
        if (out.size < 6 && guessList.isNotEmpty()) {
            for (s in guessList) {
                if (out.size >= need) break
                pushSong(s)
            }
        }
        if (out.size < 6 && guessPool.isNotEmpty()) {
            for (s in guessPool) {
                if (out.size >= need) break
                pushSong(s)
            }
        }
        return shuffleL(out).take(size)
    }

    // ---------------- 主页歌单（网页 loadRandomHomePlaylists，无 QQ 兜底） ----------------

    fun searchPlaylistsNoFallback(kw: String): List<JSONObject> {
        if (kw.isEmpty()) return emptyList()
        val p = plat()
        fun dispatch(): List<JSONObject> = try {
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
        var list = dispatch()
        if (list.isEmpty() && p != "qq") {
            try { Thread.sleep(280) } catch (_: Exception) { }
            list = dispatch()
        }
        return list
    }

    fun loadRandomHomePlaylists(): List<JSONObject> {
        val p = plat()
        val kws = shuffleAny(listOf("流行", "热门", "华语", "情歌", "经典", "民谣", "摇滚", "电子", "轻音乐", "抖音")).take(3)
        var raw = ArrayList<JSONObject>()
        val futs = kws.map { k -> io.submit<List<JSONObject>> { searchPlaylistsNoFallback(k) } }
        for (f in futs) raw.addAll(withTimeoutF(f, 12000) ?: emptyList())
        if (raw.isEmpty() && p != "qq") {
            try { Thread.sleep(400) } catch (_: Exception) { }
            val futs2 = kws.map { k -> io.submit<List<JSONObject>> { searchPlaylistsNoFallback(k) } }
            for (f in futs2) raw.addAll(withTimeoutF(f, 12000) ?: emptyList())
        }
        val seen = HashSet<String>()
        val merged = ArrayList<JSONObject>()
        for (pl in shuffleL(raw)) {
            if (pl.optString("name", "").isEmpty()) continue
            val src = pl.optString("source", "").ifEmpty { p }
            val k = src + ":" + pl.optString("id", "")
            if (!seen.add(k)) continue
            pl.put("source", src)
            merged.add(pl)
        }
        return merged.take(18)
    }


    // ---------------- 3.100.0 详情数据（歌单歌曲/歌单元信息） ----------------


    /** 平台全名（详情页副标题用，照网页 openPlaylistDetail 内联表） */
    fun platNameFull(p: String): String = when (p) {
        "qq" -> "QQ音乐"
        "netease" -> "网易云"
        "kuwo" -> "酷我"
        "kugou" -> "酷狗"
        "migu" -> "咪咕"
        else -> p
    }

    fun normalizeIntroText(s: String?): String {
        if (s == null) return ""
        var t = s.replace(Regex("""<[^>]+>"""), " ")
            .replace(Regex("""&nbsp;""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""&amp;""", RegexOption.IGNORE_CASE), "&")
            .replace(Regex("""&lt;""", RegexOption.IGNORE_CASE), "<")
            .replace(Regex("""&gt;""", RegexOption.IGNORE_CASE), ">")
            .replace(Regex("""&quot;""", RegexOption.IGNORE_CASE), "\"")
            .replace("\r\n", "\n").replace("\r", "\n")
        t = t.replace(Regex("""[ \t]+\n"""), "\n").replace(Regex("""\n{3,}"""), "\n\n").trim()
        return t
    }

    fun digDissSongs(data: JSONObject?): List<JSONObject> {
        if (data == null) return emptyList()
        var raw: JSONArray? = arrOf(data, "songlist", "song_list", "songList")
        if (raw == null) {
            val dir = data.optJSONObject("dirinfo")
            if (dir != null) raw = arrOf(dir, "songlist", "song_list")
        }
        var list: List<JSONObject> = jList(raw)
        if (list.isEmpty() && raw == null) {
            // raw 可能是 {list:[...]} 对象形态
            for (k in listOf("songlist", "song_list", "songList")) {
                val o = data.optJSONObject(k)
                if (o != null) {
                    list = jList(arrOf(o, "list", "itemlist", "songlist"))
                    if (list.isNotEmpty()) break
                }
            }
        }
        val out = ArrayList<JSONObject>()
        for (it in list) {
            val s = objOf(it, "songInfo", "song") ?: it
            val n = normSong(s)
            if (n != null) {
                out.add(n)
                continue
            }
            val mid = sOf(s, "songmid", "mid", "media_mid")
            val name = stripEm(sOf(s, "songname", "title", "name"))
            if (mid.isEmpty() || name.isEmpty()) continue
            val singers = s.optJSONArray("singer")
            val artist = if (singers != null) {
                jList(singers).map { stripEm(it.optString("name", "")) }.filter { x -> x.isNotEmpty() }.joinToString(" / ")
            } else ""
            val amid = s.optString("albummid", "").ifEmpty { sOf(objOf(s, "album"), "mid") }
            val o = JSONObject()
            o.put("name", name)
            o.put("artist", artist.ifEmpty { "未知" })
            o.put("songmid", mid)
            o.put("albummid", amid); o.put("albumMid", amid)
            o.put("album", sOf(objOf(s, "album"), "name").ifEmpty { s.optString("albumname", "") })
            o.put("cover", if (amid.isNotEmpty()) coverUrl(amid) else "")
            o.put("source", "qq")
            out.add(o)
        }
        return out
    }

    private fun musicuDiss(module: String, method: String, param: JSONObject): JSONObject? {
        val comm = JSONObject()
        comm.put("ct", 24); comm.put("cv", 0); comm.put("g_tk", 5381); comm.put("uin", "0")
        comm.put("format", "json"); comm.put("platform", "yqq.json")
        val req = JSONObject()
        req.put("module", module); req.put("method", method); req.put("param", param)
        val payload = JSONObject()
        payload.put("comm", comm); payload.put("req_0", req)
        val url = "https://u.y.qq.com/cgi-bin/musicu.fcg?data=" + enc(payload.toString())
        return parseBody(getText(url, emptyMap(), 10))
    }

    private fun dissDataOf(d: JSONObject?): JSONObject {
        if (d == null) return JSONObject()
        val r0 = d.optJSONObject("req_0")?.optJSONObject("data")
        if (r0 != null) return r0
        val r1 = d.optJSONObject("req_1")?.optJSONObject("data")
        if (r1 != null) return r1
        return JSONObject()
    }

    /** 网页 playlistSongs：四路竞速、谁先非空用谁 */
    fun playlistSongsQQ(dissidRaw: String): List<JSONObject> {
        if (dissidRaw.isEmpty()) return emptyList()
        val dissid = dissidRaw.replace(Regex("""\D"""), "").ifEmpty { dissidRaw }
        val idNum: Any = dissid.toLongOrNull() ?: dissid
        fun paramOf(songNum: Int, extra: JSONObject): JSONObject {
            val p = JSONObject()
            p.put("disstid", idNum)
            p.put("song_begin", 0)
            p.put("song_num", songNum)
            for (k in extra.keys()) p.put(k, extra.get(k))
            return p
        }
        val cs = java.util.concurrent.ExecutorCompletionService<List<JSONObject>>(io)
        val tasks = ArrayList<java.util.concurrent.Future<List<JSONObject>>>()
        tasks.add(cs.submit(java.util.concurrent.Callable<List<JSONObject>> {
            val p = paramOf(80, JSONObject().put("dirid", 0).put("onlysonglist", 0).put("userinfo", 1).put("orderlist", 1).put("pic_dpi", 800))
            digDissSongs(dissDataOf(musicuDiss("srf_diss_info.DissInfoServer", "CgiGetDiss", p)))
        }))
        tasks.add(cs.submit(java.util.concurrent.Callable<List<JSONObject>> {
            val p = paramOf(80, JSONObject())
            digDissSongs(dissDataOf(musicuDiss("music.srfDissInfo.aiDissInfo", "uniform_get_Dissinfo", p)))
        }))
        tasks.add(cs.submit(java.util.concurrent.Callable<List<JSONObject>> {
            val p = paramOf(80, JSONObject().put("userinfo", 1))
            digDissSongs(dissDataOf(musicuDiss("srf_diss_info.DissInfoServer", "CgiGetDissInfo", p)))
        }))
        tasks.add(cs.submit(java.util.concurrent.Callable<List<JSONObject>> {
            val url = "https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg?type=1&json=1&utf8=1&onlysong=0&nosign=1&disstid=" +
                enc(dissid) + "&format=jsonp&g_tk=5381&loginUin=0&hostUin=0&inCharset=utf8&outCharset=utf-8&platform=yqq.json&needNewCode=0"
            val data = parseBody(getText(url, emptyMap(), 10))
            val cd = data?.optJSONArray("cdlist")?.optJSONObject(0) ?: JSONObject()
            digDissSongs(cd)
        }))
        var left = tasks.size
        while (left > 0) {
            val f = try { cs.poll(11, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) { null } ?: break
            left--
            val list = try { f.get() } catch (_: Exception) { emptyList() }
            if (list.isNotEmpty()) {
                tasks.forEach { try { it.cancel(true) } catch (_: Exception) {} }
                return list
            }
        }
        return emptyList()
    }

    fun digDissMeta(data: JSONObject?): JSONObject {
        val empty = JSONObject().put("intro", "").put("title", "").put("cover", "")
        if (data == null) return empty
        val dir = objOf(data, "dirinfo", "dirInfo", "diss_info", "dissInfo") ?: data
        val cd = data.optJSONArray("cdlist")?.optJSONObject(0) ?: data
        var intro = sOf(dir, "desc", "description", "introduction", "intro", "title_desc", "basic_desc", "tag_desc")
        if (intro.isEmpty()) intro = sOf(cd, "desc", "description", "introduction", "intro")
        if (intro.isEmpty()) intro = sOf(data, "desc", "description", "introduction", "intro")
        var title = sOf(dir, "title", "dissname", "name")
        if (title.isEmpty()) title = sOf(cd, "dissname", "title")
        if (title.isEmpty()) title = data.optString("title", "")
        var cover = sOf(dir, "logo", "picurl", "pic_url", "cover")
        if (cover.isEmpty()) cover = sOf(cd, "logo", "picurl", "cover")
        if (cover.isEmpty()) cover = sOf(data, "logo", "cover")
        if (cover.isNotEmpty()) cover = upgradeCoverUrl(fixCover(cover), 800)
        val o = JSONObject()
        o.put("intro", normalizeIntroText(intro))
        o.put("title", title.trim())
        o.put("cover", cover)
        return o
    }

    fun fetchPlaylistMetaQQ(dissidRaw: String): JSONObject {
        val empty = JSONObject().put("intro", "").put("title", "").put("cover", "")
        if (dissidRaw.isEmpty()) return empty
        val dissid = dissidRaw.replace(Regex("""\D"""), "").ifEmpty { dissidRaw }
        val idNum: Any = dissid.toLongOrNull() ?: dissid
        fun paramOf(extra: JSONObject): JSONObject {
            val p = JSONObject()
            p.put("disstid", idNum)
            p.put("song_begin", 0)
            p.put("song_num", 1)
            for (k in extra.keys()) p.put(k, extra.get(k))
            return p
        }
        val cs = java.util.concurrent.ExecutorCompletionService<JSONObject>(io)
        val tasks = ArrayList<java.util.concurrent.Future<JSONObject>>()
        tasks.add(cs.submit(java.util.concurrent.Callable<JSONObject> {
            val p = paramOf(JSONObject().put("dirid", 0).put("onlysonglist", 0).put("userinfo", 1).put("orderlist", 1).put("pic_dpi", 800))
            digDissMeta(dissDataOf(musicuDiss("srf_diss_info.DissInfoServer", "CgiGetDiss", p)))
        }))
        tasks.add(cs.submit(java.util.concurrent.Callable<JSONObject> {
            digDissMeta(dissDataOf(musicuDiss("music.srfDissInfo.aiDissInfo", "uniform_get_Dissinfo", paramOf(JSONObject()))))
        }))
        tasks.add(cs.submit(java.util.concurrent.Callable<JSONObject> {
            digDissMeta(dissDataOf(musicuDiss("srf_diss_info.DissInfoServer", "CgiGetDissInfo", paramOf(JSONObject().put("userinfo", 1)))))
        }))
        tasks.add(cs.submit(java.util.concurrent.Callable<JSONObject> {
            val url = "https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg?type=1&json=1&utf8=1&onlysong=0&nosign=1&disstid=" +
                enc(dissid) + "&format=jsonp&g_tk=5381&loginUin=0&hostUin=0&inCharset=utf8&outCharset=utf-8&platform=yqq.json&needNewCode=0"
            digDissMeta(parseBody(getText(url, emptyMap(), 10)))
        }))
        val best = JSONObject().put("intro", "").put("title", "").put("cover", "")
        var left = tasks.size
        while (left > 0) {
            val f = try { cs.poll(11, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) { null } ?: break
            left--
            val m = try { f.get() } catch (_: Exception) { null } ?: continue
            if (m.optString("intro", "").isNotEmpty()) {
                tasks.forEach { try { it.cancel(true) } catch (_: Exception) {} }
                return m
            }
            if (best.optString("intro", "").isEmpty() && m.optString("intro", "").isNotEmpty()) best.put("intro", m.optString("intro"))
            if (best.optString("title", "").isEmpty() && m.optString("title", "").isNotEmpty()) best.put("title", m.optString("title"))
            if (best.optString("cover", "").isEmpty() && m.optString("cover", "").isNotEmpty()) best.put("cover", m.optString("cover"))
        }
        return best
    }

    fun fetchPlaylistMetaNetease(pidRaw: String): JSONObject {
        val empty = JSONObject().put("intro", "").put("title", "").put("cover", "")
        val pid = pidRaw.replace(Regex("""^ne_pl_""", RegexOption.IGNORE_CASE), "").replace(Regex("""\D"""), "")
        if (pid.isEmpty()) return empty
        val urls = listOf(
            "https://music.163.com/api/v6/playlist/detail?id=$pid&n=1",
            "https://music.163.com/api/v1/playlist/detail?id=$pid&n=1",
            "https://music.163.com/api/playlist/detail?id=$pid"
        )
        for (u in urls) {
            val d = neJson(u, 12) ?: continue
            val pl = d.optJSONObject("playlist") ?: d.optJSONObject("result")?.optJSONObject("playlist") ?: continue
            val o = JSONObject()
            o.put("intro", normalizeIntroText(sOf(pl, "description", "desc", "introduction")))
            o.put("title", pl.optString("name", "").trim())
            o.put("cover", if (pl.optString("coverImgUrl", "").isNotEmpty()) rankCover(pl.optString("coverImgUrl")) else "")
            return o
        }
        return empty
    }

    fun fetchPlaylistMetaKuwo(pidRaw: String): JSONObject {
        val empty = JSONObject().put("intro", "").put("title", "").put("cover", "")
        val pid = pidRaw.replace(Regex("""^kw_pl_""", RegexOption.IGNORE_CASE), "").trim()
        if (pid.isEmpty()) return empty
        val hdr = mapOf("Referer" to "https://www.kuwo.cn/", "Accept" to "application/json")
        val urls = listOf(
            "https://nplserver.kuwo.cn/pl.svc?op=getlistinfo&pid=" + enc(pid) + "&pn=0&rn=1&encode=utf8&keyset=pl2012&identity=kuwo&pcmp4=1&vipver=MUSIC_9.0.5.0_BCS31&newver=1",
            "https://wapi.kuwo.cn/api/www/playlist/playListInfo?pid=" + enc(pid) + "&pn=0&rn=1&httpsStatus=1",
            "https://m.kuwo.cn/newh5app/wapi/api/www/playlist/playListInfo?pid=" + enc(pid) + "&pn=0&rn=1"
        )
        for (u in urls) {
            val d = parseBody(getText(u, hdr, 10)) ?: continue
            val data = d.optJSONObject("data") ?: d
            var intro = sOf(data, "info", "intro", "description", "desc")
            if (intro.isEmpty()) intro = sOf(d, "info", "intro", "description")
            var title = sOf(data, "name", "title", "TITLE")
            if (title.isEmpty()) title = d.optString("name", "")
            var pic = sOf(data, "pic", "img", "pic500", "pic300", "img700")
            if (pic.isNotEmpty()) pic = kuwoResolvePic(pic, "playlist")
            if (intro.isNotEmpty() || title.isNotEmpty()) {
                val o = JSONObject()
                o.put("intro", normalizeIntroText(intro))
                o.put("title", title.trim())
                o.put("cover", if (pic.isNotEmpty()) fixCover(pic) else "")
                return o
            }
        }
        return empty
    }

    fun fetchPlaylistMetaKugou(pidRaw: String): JSONObject {
        val empty = JSONObject().put("intro", "").put("title", "").put("cover", "")
        val pid = pidRaw.trim()
        if (pid.isEmpty()) return empty
        val hdr = mapOf("Referer" to "https://www.kugou.com/", "Accept" to "application/json")
        val urls = listOf(
            "https://mobileservice.kugou.com/api/v5/special/info?specialid=" + enc(pid) + "&page=1&pagesize=1&version=9108&apiver=6",
            "https://mobiles.kugou.com/api/v5/special/info?specialid=" + enc(pid) + "&page=1&pagesize=1",
            "https://www2.kugou.kugou.com/yueku/v9/special/getSpecial?specialid=" + enc(pid) + "&page=1&pagesize=1"
        )
        for (u in urls) {
            val d = parseBody(getText(u, hdr, 10)) ?: continue
            var info: JSONObject? = d.optJSONObject("data") ?: d.optJSONObject("info") ?: d
            val dataArr = d.optJSONArray("data")
            if (dataArr != null && dataArr.length() > 0) info = dataArr.optJSONObject(0)
            val node = (if (d.optJSONObject("data") != null) d.optJSONObject("data") else null) ?: info ?: d
            var intro = sOf(node, "intro", "introduction", "description", "desc", "special_intro", "specialname_intro")
            if (intro.isEmpty()) intro = sOf(node.optJSONObject("info"), "intro", "description")
            val title = sOf(node, "specialname", "special_name", "name", "filename")
            var cover = sOf(node, "imgurl", "imgUrl", "user_avatar", "cover", "pic")
            if (cover.isNotEmpty()) cover = cover.replace(Regex("""\{size\}"""), "480")
            if (intro.isNotEmpty() || title.isNotEmpty()) {
                val o = JSONObject()
                o.put("intro", normalizeIntroText(intro))
                o.put("title", title.trim())
                o.put("cover", if (cover.isNotEmpty()) fixCover(cover) else "")
                return o
            }
        }
        return empty
    }

    fun fetchPlaylistMeta(id: String, source: String?): JSONObject {
        val src = (source ?: "qq").lowercase()
        val tid = id.trim()
        val empty = JSONObject().put("intro", "").put("title", "").put("cover", "")
        if (tid.isEmpty()) return empty
        return try {
            when (src) {
                "netease" -> fetchPlaylistMetaNetease(tid)
                "kuwo" -> fetchPlaylistMetaKuwo(tid)
                "kugou" -> fetchPlaylistMetaKugou(tid)
                else -> fetchPlaylistMetaQQ(tid)
            }
        } catch (_: Exception) {
            empty
        }
    }

    fun kuwoPlaylistSongs(pidRaw: String): List<JSONObject> {
        return try {
            val pid = pidRaw.replace(Regex("""^kw_pl_""", RegexOption.IGNORE_CASE), "").trim()
            if (pid.isEmpty()) return emptyList()
            val hdr = mapOf("Referer" to "https://www.kuwo.cn/", "Accept" to "application/json")
            val pageSize = 100
            val maxPages = 8
            val all = ArrayList<JSONObject>()
            val seen = HashSet<String>()
            var total = 0
            fun mapList(list: List<JSONObject>): List<JSONObject> {
                val out = ArrayList<JSONObject>()
                for (s in list) {
                    var id = sOf(s, "rid", "id", "musicrid")
                    id = id.replace(Regex("""^MUSIC_""", RegexOption.IGNORE_CASE), "").trim()
                    val name = sOf(s, "name", "SONGNAME", "songName", "songname")
                    val artist = sOf(s, "artist", "ARTIST", "singer", "artist_name")
                    if (name.isEmpty() || id.isEmpty()) continue
                    if (!seen.add(id)) continue
                    val albumId = sOf(s, "albumid", "ALBUMID", "albumId", "albummid")
                    val picRaw = sOf(s, "pic", "albumpic", "hts_albumpic", "web_albumpic_short", "img", "pic120", "pic500", "MVPIC")
                    var cover = ""
                    if (picRaw.isNotEmpty()) {
                        cover = kuwoResolvePic(picRaw, "album")
                        cover = cover.replace("/120/", "/500/").replace("_120.", "_500.").replace("_150.", "_500.")
                        cover = fixCover(cover)
                        if (cover.isNotEmpty() && Regex("""/albumcover/?\d+$""", RegexOption.IGNORE_CASE).containsMatchIn(cover)) cover = ""
                    }
                    val o = JSONObject()
                    o.put("name", name)
                    o.put("artist", artist.ifEmpty { "未知" })
                    o.put("songmid", id); o.put("id", id)
                    o.put("albummid", albumId)
                    o.put("album", sOf(s, "album", "ALBUM"))
                    o.put("cover", cover)
                    o.put("source", "kuwo")
                    o.put("kuwoId", id); o.put("rid", id)
                    out.add(o)
                }
                return out
            }
            fun fetchPage(pn: Int): List<JSONObject> {
                val urls = listOf(
                    "https://nplserver.kuwo.cn/pl.svc?op=getlistinfo&pid=" + enc(pid) + "&pn=" + pn + "&rn=" + pageSize + "&encode=utf8&keyset=pl2012&identity=kuwo&pcmp4=1&vipver=MUSIC_9.0.5.0_BCS31&newver=1",
                    "https://wapi.kuwo.cn/api/www/playlist/playListInfo?pid=" + enc(pid) + "&pn=" + pn + "&rn=" + pageSize + "&httpsStatus=1",
                    "https://m.kuwo.cn/newh5app/wapi/api/www/playlist/playListInfo?pid=" + enc(pid) + "&pn=" + pn + "&rn=" + pageSize
                )
                for (u in urls) {
                    val d = parseBody(getText(u, hdr, 12)) ?: continue
                    val data = d.optJSONObject("data") ?: d
                    val list = jList(arrOf(data, "musicList", "musiclist", "list"))
                        .ifEmpty { jList(arrOf(d, "musiclist", "abslist")) }
                    if (list.isEmpty()) continue
                    val t = sOf(data, "total", "songnum", "songNum").toIntOrNull() ?: (sOf(d, "total").toIntOrNull() ?: 0)
                    if (t > total) total = t
                    return mapList(list)
                }
                return emptyList()
            }
            for (page in 0 until maxPages) {
                val batch = fetchPage(page)
                if (batch.isEmpty()) break
                all.addAll(batch)
                if (batch.size < pageSize) break
                if (total > 0 && all.size >= total) break
            }
            all
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun kugouPlaylistSongs(pid: String): List<JSONObject> {
        return try {
            val urls = listOf(
                "https://mobileservice.kugou.com/api/v5/special/info?specialid=" + enc(pid) + "&page=1&pagesize=100&version=9108&apiver=6",
                "https://mobiles.kugou.com/api/v5/special/info?specialid=" + enc(pid) + "&page=1&pagesize=100",
                "https://www2.kugou.kugou.com/yueku/v9/special/getSpecial?specialid=" + enc(pid) + "&page=1&pagesize=100"
            )
            val hdr = mapOf("Referer" to "https://www.kugou.com/", "Accept" to "application/json")
            for (u in urls) {
                val d = parseBody(getText(u, hdr, 8)) ?: continue
                val list = jList(d.optJSONObject("data")?.optJSONArray("info"))
                    .ifEmpty { jList(d.optJSONObject("data")?.optJSONArray("list")) }
                    .ifEmpty { jList(d.optJSONObject("data")?.optJSONArray("songs")) }
                    .ifEmpty { jList(arrOf(d, "info", "list")) }
                if (list.isEmpty()) continue
                val out = ArrayList<JSONObject>()
                for (s in list) {
                    val hash = sOf(s, "hash", "FileHash", "sqhash")
                    var name = sOf(s, "songname", "filename", "SongName", "name")
                    var artist = sOf(s, "singername", "SingerName", "author_name", "singer")
                    if (artist.isEmpty() && name.contains(" - ")) {
                        val parts = name.split(" - ")
                        artist = parts[0]
                        name = parts.subList(1, parts.size).joinToString(" - ")
                    }
                    var cover = sOf(s, "album_img", "imgUrl", "cover")
                    if (cover.isNotEmpty()) cover = cover.replace(Regex("""\{size\}"""), "240")
                    val mid = hash.ifEmpty { sOf(s, "audio_id", "album_audio_id", "id") }
                    if (name.isEmpty() || mid.isEmpty()) continue
                    val o = JSONObject()
                    o.put("name", name)
                    o.put("artist", artist.ifEmpty { "未知" })
                    o.put("songmid", mid); o.put("id", mid)
                    o.put("hash", hash)
                    o.put("cover", fixCover(cover))
                    o.put("source", "kugou")
                    o.put("kugouHash", hash)
                    out.add(o)
                }
                return out
            }
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

}
