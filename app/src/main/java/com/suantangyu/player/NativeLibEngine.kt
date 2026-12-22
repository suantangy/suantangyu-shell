package com.suantangyu.player

import android.content.Intent
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * 3.106.0：资料库本地化（删加载第九批）——快照组装与全部动作从数据页
 * __aqLibPush/__aqLibAction 搬进壳：五段名单（喜欢/喜欢的歌单/最近/
 * 本地/已下载）读 NativeStorage 与壳本地音乐缓存，字段公式逐项照
 * 网页 buildLib/libRowOf；历史记录也归壳（脑子 noteBrainStarted 钩子
 * → recordRecent，照网页 pushRecent：unshift+去重+100 封顶），再经
 * __aqSyncRecent（网页 1_230）对齐页面镜像防覆写。
 */
object NativeLibEngine {

    private val mainHandler = Handler(Looper.getMainLooper())

    fun owns(): Boolean = MainActivity.instance?.webDataMode == true

    @Volatile
    private var openKey: String = "recent"

    @Volatile
    private var removeMode: Boolean = false

    private val coverMap = ConcurrentHashMap<String, String>()
    private val coverAsked = ConcurrentHashMap.newKeySet<String>()

    private val DEFS = listOf(
        "fav" to "喜欢的音乐",
        "favPl" to "喜欢的歌单",
        "recent" to "最近播放",
        "local" to "本地音乐",
        "dl" to "已下载"
    )

    private fun readArr(key: String): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        try {
            val raw = NativeStorage.get(key) ?: return out
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { out.add(it) }
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun localList(): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        try {
            val arr = BaoBridge.instance?.localSongsCached() ?: return out
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { out.add(it) }
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun listOf(key: String): List<JSONObject> = when (key) {
        "fav" -> readArr("aq_fav").filter { it.optString("source") != "radio" }
        "favPl" -> readArr("aq_fav_pl")
        "recent" -> readArr("aq_recent").filter { it.optString("source") != "radio" }
        "local" -> localList()
        "dl" -> readArr("aq_dl")
        else -> emptyList()
    }

    private fun libPlatOf(song: JSONObject): String {
        var plat = song.optString("source").ifEmpty { AqData.plat() }.lowercase()
        when (plat) {
            "wy" -> plat = "netease"
            "kw" -> plat = "kuwo"
            "kg" -> plat = "kugou"
            "mg" -> plat = "migu"
            "tx" -> plat = "qq"
        }
        return plat
    }

    private fun srcLabelOf(song: JSONObject): String {
        val map = mapOf(
            "qq" to "QQ", "netease" to "网易", "kugou" to "酷狗",
            "kuwo" to "酷我", "migu" to "咪咕", "local" to "本地"
        )
        val s = song.optString("source").ifEmpty { AqData.plat() }
        return map[s] ?: s.uppercase()
    }

    private fun libRowOf(s: JSONObject, isLocal: Boolean): JSONObject {
        val sec = AqData.songDurationSec(s)
        var cover = AqData.songCover(s).ifEmpty { AqData.PLACEHOLDER }
        // 十七期：本地歌封面直接给标记，行图加载时现抠现解码。
        // 原链路（askLocalCover→coverMap→push 回填 data URI）真机
        // 不出图（cheng 实锤，网页版时代同抠图是有图的），绕开它。
        // 喜欢/最近里的本地歌同理按 songmid 补标记。
        val lk = s.optString("songmid").ifEmpty { s.optString("id") }
        if ((isLocal || s.optString("source") == "local" ||
                lk.startsWith("local:")) && lk.isNotEmpty()
        ) {
            cover = "localcover:$lk"
        }
        val artist = s.optString("aiArtist")
            .ifEmpty { s.optString("artist") }
            .ifEmpty { s.optString("singer") }
            .ifEmpty { s.optString("singername") }
            .ifEmpty { "未知" }
        val album = s.optString("album")
        val r = JSONObject()
        r.put("name", s.optString("aiName").ifEmpty { s.optString("name") })
        r.put("sub", artist + if (album.isNotEmpty()) " · $album" else "")
        r.put("cover", cover)
        r.put("dur", if (sec > 0) AqData.fmt(sec.toDouble()) else "")
        r.put("src", srcLabelOf(s))
        r.put("plat", libPlatOf(s))
        r.put("liked", AqData.isLiked(s))
        r.put("rm", if (isLocal) removeMode else false)
        return r
    }

    private fun askLocalCover(lk: String, luri: String = "") {
        if (!coverAsked.add(lk)) return
        val bridge = BaoBridge.instance ?: run { coverAsked.remove(lk); return }
        AqData.io.execute {
            try {
                val uri = bridge.computeLocalCoverDataUri(lk, luri)
                if (uri.isNotEmpty()) {
                    coverMap[lk] = uri
                    push()
                } else {
                    // 十六期：抠空不锁死，下次进段再试（文件可能后补图）
                    coverAsked.remove(lk)
                }
            } catch (_: Exception) {
                coverAsked.remove(lk)
            }
        }
    }

    fun buildSnapshot(): String {
        val st = JSONObject()
        st.put("v", 1)
        val blocks = JSONArray()
        for ((key, label) in DEFS) {
            val b = JSONObject()
            b.put("key", key)
            b.put("label", label)
            b.put("count", listOf(key).size.toString())
            b.put("open", openKey == key)
            b.put("hidden", false)
            blocks.put(b)
        }
        st.put("blocks", blocks)
        st.put("openKey", openKey)
        val rows = JSONArray()
        var emptyText = ""
        var snapRemoveMode = false
        var tail = ""
        val key = openKey
        if (key.isNotEmpty()) {
            val list = listOf(key)
            when (key) {
                "favPl" -> {
                    if (list.isEmpty()) emptyText = "还没有收藏的歌单"
                    val srcMap = mapOf(
                        "qq" to "QQ", "netease" to "网易", "kuwo" to "酷我",
                        "kugou" to "酷狗", "migu" to "咪咕"
                    )
                    for (pl in list.take(80)) {
                        val r = JSONObject()
                        r.put("name", pl.optString("name").ifEmpty { pl.optString("title") }.ifEmpty { "歌单" })
                        val srcName = srcMap[pl.optString("source")] ?: pl.optString("source")
                        r.put("sub", srcName + " · " + if (pl.optString("kind") == "toplist") "榜单" else "歌单")
                        r.put("cover", pl.optString("cover").ifEmpty { AqData.PLACEHOLDER })
                        r.put("dur", "")
                        r.put("src", "")
                        r.put("plat", "")
                        r.put("liked", false)
                        r.put("rm", false)
                        rows.put(r)
                    }
                }
                "local" -> {
                    snapRemoveMode = removeMode && list.isNotEmpty()
                    tail = if (snapRemoveMode) "done" else "import"
                    for (s in list.take(80)) rows.put(libRowOf(s, true))
                }
                else -> {
                    if (list.isEmpty()) emptyText = "空空如也"
                    for (s in list.take(80)) rows.put(libRowOf(s, false))
                }
            }
        }
        st.put("rows", rows)
        st.put("emptyText", emptyText)
        st.put("removeMode", snapRemoveMode)
        st.put("tail", tail)
        return st.toString()
    }

    fun push() {
        if (!owns()) return
        val json = buildSnapshot()
        mainHandler.post {
            try {
                NativeLibStore.parse(json)
            } catch (_: Exception) {
            }
        }
    }

    fun onLocalChanged() {
        coverAsked.clear()
        push()
    }

    fun onStorageChanged(key: String) {
        if (key == "aq_fav" || key == "aq_fav_pl" || key == "aq_recent" || key == "aq_dl") {
            push()
        }
    }

    /** 照网页 pushRecent：unshift、按 key 去重、100 封顶 */
    fun recordRecent(song: JSONObject) {
        if (song.optString("source") == "radio") return // 电台不进资料库（cheng 2026-12-22 定）
        if (!owns()) return
        try {
            val k = AqData.keyOf(song)
            if (k.isEmpty()) return
            val out = JSONArray()
            out.put(song)
            var n = 1
            for (x in readArr("aq_recent")) {
                if (n >= 100) break
                if (AqData.keyOf(x) == k) continue
                out.put(x)
                n++
            }
            NativeStorage.set("aq_recent", out.toString())
            try {
                MainActivity.instance?.runJsOnPage(
                    "window.__aqSyncRecent&&window.__aqSyncRecent(" +
                        JSONObject.quote(out.toString()) + ")"
                )
            } catch (_: Exception) {
            }
            push()
        } catch (_: Exception) {
        }
    }

    private fun playQueue(songs: List<JSONObject>, startIdx: Int) {
        // 喜欢/最近里的 AI 创作作品直链 7 天过期：点播前先刷新再播
        if (songs.any { it.optString("source") == "suno" }) {
            AqData.io.execute {
                try { NativeCreateEngine.refreshSongUrls(songs) } catch (_: Exception) {}
                val act = MainActivity.instance
                act?.runOnUiThread { playQueueInner(songs, startIdx) }
            }
            return
        }
        playQueueInner(songs, startIdx)
    }

    private fun playQueueInner(songs: List<JSONObject>, startIdx: Int) {
        try {
            val svc = KeepAliveService.instance ?: return
            val arr = JSONArray()
            for (s in songs) arr.put(s)
            val mode = try {
                svc.queueUiSnapshot().optString("mode", "list")
            } catch (_: Exception) {
                "list"
            }
            if (mode.isEmpty()) return
            val start = songs.getOrNull(startIdx) ?: return
            val snap = JSONObject()
            snap.put("v", 3)
            snap.put("mode", mode)
            snap.put("curKey", AqData.keyOf(start))
            snap.put("queue", arr)
            val act = MainActivity.instance ?: return
            act.startService(
                Intent(act, KeepAliveService::class.java)
                    .setAction(KeepAliveService.ACTION_QUEUE_SNAPSHOT)
                    .putExtra("json", snap.toString())
            )
            act.startService(
                Intent(act, KeepAliveService::class.java)
                    .setAction(KeepAliveService.ACTION_BRAIN_CMD)
                    .putExtra("cmd", "playkey")
                    .putExtra("key", AqData.keyOf(start))
            )
        } catch (_: Exception) {
        }
    }

    /** 返回 true 表示已接管（调用方不要再转发页面） */
    fun action(act: String, a: String, b: String): Boolean {
        if (!owns()) return false
        val key = openKey
        when (act) {
            "toggle" -> {
                val target = a
                if (openKey == target) {
                    openKey = ""
                    if (target == "local") removeMode = false
                } else {
                    openKey = target
                    if (target == "local") {
                        try { BaoBridge.instance?.rescanLocal() } catch (_: Exception) {}
                    }
                }
                push()
                return true
            }
            "row" -> {
                val idx = a.toIntOrNull() ?: return true
                val list = listOf(key)
                val s = list.getOrNull(idx) ?: return true
                if (key == "favPl") {
                    val o = JSONObject(s.toString())
                    o.put("kind", if (s.optString("kind") == "toplist") "toplist" else "playlist")
                    NativeDetailEngine.openFromJson(o.toString())
                } else {
                    playQueue(list, idx)
                }
                return true
            }
            "like" -> {
                val idx = a.toIntOrNull() ?: return true
                if (key == "favPl") return true
                val s = listOf(key).getOrNull(idx) ?: return true
                NativeFavs.toggleSong(s)
                push()
                return true
            }
            "rowLong" -> {
                if (key == "local") {
                    removeMode = true
                    push()
                }
                return true
            }
            "download" -> {
                val idx = a.toIntOrNull() ?: return true
                if (key == "favPl") return true
                val s = listOf(key).getOrNull(idx) ?: return true
                NativeDownloads.download(s.toString())
                return true
            }
            "rm" -> {
                val idx = a.toIntOrNull() ?: return true
                if (key != "local") return true
                val s = listOf(key).getOrNull(idx) ?: return true
                val mid = s.optString("songmid").ifEmpty { s.optString("id") }
                try { BaoBridge.instance?.removeLocalSong(mid) } catch (_: Exception) {}
                push()
                return true
            }
            "tail" -> {
                if (key == "local") {
                    if (removeMode && listOf(key).isNotEmpty()) {
                        removeMode = false
                        push()
                    } else {
                        try { BaoBridge.instance?.importFiles() } catch (_: Exception) {}
                    }
                }
                return true
            }
        }
        return false
    }
}
