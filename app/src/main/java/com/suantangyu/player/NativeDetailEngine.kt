package com.suantangyu.player

import android.content.Intent
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/**
 * 3.100.0：详情页数据引擎（数据本地化第三批）——逐函数移植网页 1_224 的
 * openToplistDetail/openPlaylistDetail 与详情快照（__aqDetailPush 同构）：
 * 打开由网页入口经 BaoBridge.postDetailOpen 按对象转交（主页/搜索/资料库
 * 三处入口在 1_224 里拦截），快照直喂 NativeDetailStore，UI 零改动。
 * 封面规则照 applyDetailCover/applyDetailWallOnly：打开只上墙、大图留空，
 * 数据回来才落大图；榜单最后强制用前 15 首里第一张可用歌曲封面。
 * 歌单收藏（liked）走网页存储：状态吃 BaoBridge.postFavPlKeys 的
 * favPlKey 集合，动作经 __aqToggleFavPlaylist 按对象回交（第二档再搬）。
 * 播放/行收藏/下载与搜索、主页同路：播放走脑子队列快照＋playkey，
 * 行收藏/下载按对象回交网页入口；长按走原生歌曲菜单。
 */
object NativeDetailEngine {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val io = java.util.concurrent.Executors.newCachedThreadPool()

    @Volatile
    var favPlKeys: Set<String> = emptySet()

    private var open = false
    private var seq = 0
    private var openTs = 0L
    private var dId = ""
    private var dKind = ""
    private var dSource = ""
    private var dTitle = ""
    private var dSub = ""
    private var dDesc = ""
    private var dCover = ""      // detailState.cover（已升级 800）
    private var heroSrc = ""     // _detailHeroSrc
    private var wallUrl = ""     // _detailWallUrl
    private var dInfo: JSONObject = JSONObject()
    private var dSongs: List<JSONObject> = emptyList()
    private var listEmpty = false
    private var dTip = ""
    private var boardObj: JSONObject = JSONObject()  // 打开时的原始对象（like 回交用）
    // 十五期频道换一批：下一批起始页（两词一起翻）与防连点
    private var chNextPage = 4
    private var chSwapping = false

    private class Cached(
        val songs: List<JSONObject>, val info: JSONObject, val cover: String,
        val title: String, val sub: String, val desc: String,
        val chNextPage: Int = 4
    )

    private val cache = HashMap<String, Cached>()

    fun owns(): Boolean = try {
        MainActivity.instance?.webDataMode == true
    } catch (_: Exception) {
        false
    }

    private fun usable(u: String?): Boolean {
        val s = (u ?: "").trim()
        return s.startsWith("http://") || s.startsWith("https://")
    }

    private fun applyCover(url: String, force: Boolean) {
        if (!usable(url)) return
        val hi = AqData.upgradeCoverUrl(AqData.fixCover(url.trim()), 800)
        if (dCover == hi && !force) {
            if (heroSrc.isEmpty()) heroSrc = hi
            wallUrl = hi
            return
        }
        dCover = hi
        heroSrc = hi
        wallUrl = hi
    }

    private fun applyWallOnly(url: String) {
        if (!usable(url)) return
        val hi = AqData.upgradeCoverUrl(AqData.fixCover(url.trim()), 800)
        dCover = hi
        heroSrc = ""
        wallUrl = hi
    }

    private fun favPlKeyOf(id: String, kind: String, source: String): String =
        "$source:${kind.ifEmpty { "playlist" }}:$id"

    private fun curLiked(): Boolean =
        favPlKeys.contains(favPlKeyOf(dId, dKind, dSource))

    fun buildSnapshot(): String {
        val curKey = try {
            KeepAliveService.instance?.queueUiSnapshot()?.optString("curKey", "") ?: ""
        } catch (_: Exception) {
            ""
        }
        val arr = JSONArray()
        for (sg in dSongs) {
            val cs0 = AqData.songCover(sg)
            val cs = cs0.ifEmpty { sg.optString("cover", "").ifEmpty { sg.optString("pic", "").ifEmpty { sg.optString("album_img", "") } } }
                .ifEmpty { dCover }
            val o = JSONObject()
            o.put("n", sg.optString("name", "").ifEmpty { "未知" })
            o.put("a", sg.optString("artist", "").ifEmpty { "未知" })
            o.put("al", sg.optString("album", ""))
            o.put("c", cs)
            o.put("d", AqData.songDurationSec(sg))
            o.put("f", AqData.favKeys.contains(AqData.keyOf(sg)))
            o.put("p", curKey.isNotEmpty() && AqData.keyOf(sg) == curKey)
            o.put("k", AqData.keyOf(sg))
            arr.put(o)
        }
        val root = JSONObject()
        root.put("open", open)
        root.put("seq", seq)
        root.put("oid", dId)
        root.put("ots", openTs)
        root.put("title", dTitle)
        root.put("sub", dSub)
        root.put("desc", dDesc)
        root.put("cover", heroSrc)
        root.put("wallCover", wallUrl.ifEmpty { dCover.ifEmpty { heroSrc } })
        root.put("liked", if (open) curLiked() else false)
        root.put("kind", dKind)
        root.put("loaded", dSongs.isNotEmpty() || listEmpty)
        root.put("tip", dTip)
        root.put("songs", arr)
        return root.toString()
    }

    fun push() {
        if (!owns()) return
        val json = buildSnapshot()
        mainHandler.post {
            try {
                NativeDetailStore.parse(json)
                // 3.105.0：Dock 的 detail 标记改原生自给（原靠数据页
                // dock 推送）——详情在场就顶住，释放仍走 onHidden 时序
                // 3.108.7：条件改跟引擎自身的 open——原判 rootShown 是
                // 详情界面画出后才置的异步信号，push 回调先到就漏置，
                // 迷你条整场不拉长（cheng 真机录屏实证的竞态）
                if (open) NativeDockStore.detail = true
                try { MainActivity.instance?.onNativeDetailPush() } catch (_: Exception) {}
            } catch (_: Exception) {
            }
        }
    }

    /** 播放状态变化时刷新行 playing 标记（桥 postPlayerData 驱动） */
    fun onPlayerTick() {
        if (open) push()
    }

    fun setFavPlKeys(json: String) {
        try {
            val arr = JSONArray(json)
            val set = HashSet<String>()
            for (i in 0 until arr.length()) {
                val k = arr.optString(i, "")
                if (k.isNotEmpty()) set.add(k)
            }
            favPlKeys = set
            if (open) push()
        } catch (_: Exception) {
        }
    }

    /** 3.105.0：收藏写入原生化后由 NativeFavs 直接喂键集 */
    fun setFavPlKeysNative(set: Set<String>) {
        favPlKeys = set
        if (open) push()
    }

    /** 3.105.0：收藏变化后刷新 liked 标记 */
    fun refreshFavs() {
        if (open) push()
    }

    private fun cacheKey(kind: String, source: String, id: String): String = "$kind:$source:$id"

    private fun applyCached(hit: Cached): Boolean {
        chNextPage = hit.chNextPage
        dSongs = hit.songs
        dInfo = hit.info
        if (usable(hit.cover)) applyCover(hit.cover, force = true)
        dSub = hit.sub.ifEmpty { "共 " + hit.songs.size + " 首" }
        if (hit.desc.isNotEmpty()) dDesc = hit.desc
        if (hit.title.isNotEmpty()) dTitle = hit.title
        listEmpty = hit.songs.isEmpty()
        dTip = if (hit.songs.isNotEmpty()) "已加载全部 " + hit.songs.size + " 首" else ""
        push()
        return true
    }

    private fun openShell(
        title: String, cover: String, sub: String, desc: String,
        kind: String, source: String, id: String, info: JSONObject
    ) {
        dTitle = title
        dCover = cover
        dSongs = emptyList()
        dInfo = info
        dKind = kind
        dSource = source
        dId = id
        seq += 1
        // 换一批标记随新开详情清掉：旧任务还没跑完时按钮也不能死
        // （-695 只在旧任务收工时清，中间那几秒还是点不动）
        chSwapping = false
        openTs = System.currentTimeMillis()
        open = true
        // 3.108.7：Dock 的 detail 标记在打开瞬间同步置真，不再等
        // push 的异步回调（与 rootShown 的竞态见 push 内注释）
        NativeDockStore.detail = true
        heroSrc = ""
        wallUrl = ""
        dSub = sub.ifEmpty { "加载中…" }
        dDesc = desc
        dTip = ""
        listEmpty = false
        if (usable(cover)) applyWallOnly(cover)
        push()
    }

    /** 网页入口转交的打开请求（board/playlist 原对象＋kind） */
    fun openFromJson(json: String) {
        if (!owns()) return
        val obj = try {
            JSONObject(json)
        } catch (_: Exception) {
            return
        }
        boardObj = obj
        when (obj.optString("kind", "")) {
            "toplist" -> openToplist(obj)
            // -564：主页频道瓷砖也进详情页（cheng 令），不再点下直接随机播
            "channel" -> openChannel(obj)
            else -> openPlaylist(obj)
        }
    }

    private fun openToplist(board: JSONObject) {
        val titleText0 = board.optString("name", "").ifEmpty { board.optString("title", "").ifEmpty { "榜单" } }
        val cover0 = board.optString("cover", "")
        val intro = board.optString("intro", "")
            .ifEmpty { board.optString("desc", "").ifEmpty { board.optString("description", "").ifEmpty { board.optString("update", "") } } }
        val src = board.optString("source", "").ifEmpty { AqData.plat() }
        val id = board.optString("topId", "").ifEmpty { board.optString("id", "") }
        openShell(titleText0, cover0, "官方榜单 · 加载中…", intro, "toplist", src, id, board)
        val mySeq = seq
        val hit = cache[cacheKey("toplist", src, id)]
        if (hit != null && hit.songs.isNotEmpty()) {
            applyCached(hit)
            return
        }
        io.execute {
            var titleText = titleText0
            try {
                val pack = AqData.toplistDetail(id, src, board)
                if (mySeq != seq) {
                    // 二十一期：换一批中途退出再进，旧任务提前收工
                    // 必须清标记，否则按钮一直点不动（cheng 定修）
                    chSwapping = false
                    return@execute
                }
                var songs = AqData.jList(pack.optJSONArray("songs"))
                val info = pack.optJSONObject("info") ?: JSONObject()
                if (usable(info.optString("cover", ""))) {
                    applyCover(info.optString("cover"), force = false)
                } else if (usable(board.optString("cover", ""))) {
                    applyCover(board.optString("cover"), force = false)
                }
                if (!usable(dCover) && songs.isNotEmpty()) {
                    for (ci in 0 until minOf(songs.size, 8)) {
                        val sc = AqData.songCover(songs[ci])
                        if (usable(sc)) {
                            applyCover(sc, force = false)
                            break
                        }
                    }
                }
                if (info.optString("title", "").isNotEmpty()) titleText = info.optString("title")
                if (src == "kuwo" && songs.isNotEmpty()) {
                    try {
                        AqData.fillKuwoSongCovers(songs, minOf(songs.size, 200))
                    } catch (_: Exception) {
                    }
                    if (mySeq != seq) return@execute
                    if (!usable(dCover)) {
                        for (ki in 0 until minOf(songs.size, 12)) {
                            val ksc = AqData.songCover(songs[ki])
                            if (usable(ksc)) {
                                applyCover(ksc, force = false)
                                break
                            }
                        }
                    }
                }
                dSongs = songs
                dInfo = info
                if (songs.isNotEmpty()) {
                    for (fi in 0 until minOf(songs.size, 15)) {
                        val fsc = AqData.songCover(songs[fi])
                        if (usable(fsc)) {
                            applyCover(fsc, force = true)
                            break
                        }
                    }
                }
                dSub = info.optString("update", "")
                    .ifEmpty { board.optString("update", "").ifEmpty { "官方榜单" } } + " · 共 " + songs.size + " 首"
                if (info.optString("intro", "").isNotEmpty() || intro.isNotEmpty()) {
                    dDesc = info.optString("intro", "").ifEmpty { intro }
                }
                listEmpty = songs.isEmpty()
                dTip = if (songs.isNotEmpty()) "已加载全部 " + songs.size + " 首" else ""
                cache[cacheKey("toplist", src, id)] = Cached(
                    songs, info, dCover.ifEmpty { cover0 }, titleText, dSub,
                    intro.ifEmpty { info.optString("intro", "") }
                )
                push()
            } catch (_: Exception) {
                if (mySeq == seq) {
                    dTip = "加载失败"
                    listEmpty = true
                    push()
                }
            }
        }
    }

    private fun openPlaylist(pl: JSONObject) {
        val id = pl.optString("id", "")
            .ifEmpty { pl.optString("dissid", "").ifEmpty { pl.optString("tid", "").ifEmpty { pl.optString("pid", "") } } }.trim()
        val psrc = pl.optString("source", "").ifEmpty { AqData.plat() }
        val titleText = pl.optString("name", "").ifEmpty { pl.optString("title", "").ifEmpty { "歌单" } }
        val cover0 = pl.optString("cover", "").ifEmpty { pl.optString("pic", "") }
        val seedIntro = pl.optString("intro", "")
            .ifEmpty { pl.optString("desc", "").ifEmpty { pl.optString("description", "").ifEmpty { pl.optString("introduction", "") } } }
        openShell(
            titleText, cover0,
            AqData.platNameFull(psrc) + " · 加载中…", seedIntro,
            "playlist", psrc, id, pl
        )
        val mySeq = seq
        val hit = cache[cacheKey("playlist", psrc, id)]
        if (hit != null && hit.songs.isNotEmpty()) {
            applyCached(hit)
            return
        }
        io.execute {
            try {
                val songsF = io.submit<List<JSONObject>> {
                    try {
                        when {
                            id.isEmpty() -> emptyList()
                            psrc == "netease" -> AqData.neteasePlaylistSongs(id)
                            psrc == "kuwo" -> AqData.kuwoPlaylistSongs(id)
                            psrc == "kugou" -> AqData.kugouPlaylistSongs(id)
                            else -> AqData.playlistSongsQQ(id)
                        }
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
                val metaF = io.submit<JSONObject> {
                    if (id.isEmpty()) JSONObject().put("intro", "").put("title", "").put("cover", "")
                    else try {
                        AqData.fetchPlaylistMeta(id, psrc)
                    } catch (_: Exception) {
                        JSONObject().put("intro", "").put("title", "").put("cover", "")
                    }
                }
                var songs = try { songsF.get() } catch (_: Exception) { emptyList() }
                val meta = try { metaF.get() } catch (_: Exception) { JSONObject() }
                if (mySeq != seq) return@execute
                if (songs.isEmpty() && titleText.isNotEmpty()) {
                    songs = try { AqData.searchSongs(titleText, 1) } catch (_: Exception) { emptyList() }
                }
                if (psrc == "kuwo" && songs.isNotEmpty()) {
                    try {
                        AqData.fillKuwoSongCovers(songs, minOf(songs.size, 300))
                    } catch (_: Exception) {
                    }
                }
                if (mySeq != seq) return@execute
                dSongs = songs
                val introText = AqData.normalizeIntroText(meta.optString("intro", "").ifEmpty { seedIntro })
                if (introText.isNotEmpty()) {
                    try {
                        dInfo.put("intro", introText)
                        dInfo.put("desc", introText)
                    } catch (_: Exception) {
                    }
                    dDesc = introText
                }
                if (usable(meta.optString("cover", "")) && !usable(dCover)) {
                    applyCover(meta.optString("cover"), force = false)
                }
                dSub = AqData.platNameFull(psrc) + " · 共 " + songs.size + " 首"
                if (!usable(dCover)) {
                    for (pi in 0 until minOf(songs.size, 8)) {
                        val psc = AqData.songCover(songs[pi])
                        if (usable(psc)) {
                            applyCover(psc, force = false)
                            break
                        }
                    }
                } else {
                    applyCover(dCover, force = false)
                }
                listEmpty = songs.isEmpty()
                dTip = if (songs.isNotEmpty()) "已加载全部 " + songs.size + " 首" else "暂无歌曲"
                cache[cacheKey("playlist", psrc, id)] = Cached(
                    songs, meta, dCover.ifEmpty { cover0 }, titleText, dSub, seedIntro
                )
                push()
            } catch (_: Exception) {
                if (mySeq == seq) {
                    dTip = "加载失败"
                    listEmpty = true
                    push()
                }
            }
        }
    }

    /** -564：频道详情——取歌照原 playChannel 的路子（关键词搜 3 页，
     * 不足 20 首再补池，封顶 80 首），只是不再随机起播，落进详情页
     * 列表由用户自己点。频道没有封面图，数据回来用第一首歌的封面。 */
    fun openChannel(ch: JSONObject) {
        if (!owns()) return
        boardObj = ch
        val titleText = ch.optString("name", "").ifEmpty { "频道" }
        val kw = ch.optString("kw", "").ifEmpty { titleText }
        val src = AqData.plat()
        openShell(titleText, "", AqData.platNameFull(src) + " · 加载中…", "", "channel", src, "", ch)
        val hit = cache[cacheKey("channel", src, kw)]
        if (hit != null && hit.songs.isNotEmpty()) {
            applyCached(hit)
            return
        }
        chNextPage = 4
        loadChannelBatch(kw, titleText, src, 1, emptySet())
    }

    /** 十五期频道一批：关键词与频道名两词一起搜 startPage 起 3 页，
     *  去重封顶 80；不足 20 首补池（排除上一批，防换一批捞回旧歌）。
     *  搜空且不是第一批时绕回第 1 页再搜，不给空列表。 */
    private fun loadChannelBatch(
        kw: String, titleText: String, src: String,
        startPage: Int, excludeKeys: Set<String>
    ) {
        val mySeq = seq
        io.execute {
            try {
                val kwList = listOf(kw, titleText).filter { it.isNotBlank() }.distinct()
                val songs = ArrayList<JSONObject>()
                val seenMid = HashSet<String>(excludeKeys)
                fun pushUnique(arr: List<JSONObject>) {
                    for (sg in arr) {
                        val k = AqData.keyOf(sg)
                        if (k.isEmpty() || !seenMid.add(k)) continue
                        songs.add(sg)
                    }
                }
                val futs = ArrayList<java.util.concurrent.Future<List<JSONObject>>>()
                for (k in kwList) {
                    for (pg in startPage until startPage + 3) {
                        futs.add(io.submit<List<JSONObject>> {
                            if (src != "qq") AqData.searchSongs(k, pg) else AqData.searchQQ(k, pg)
                        })
                    }
                }
                for (f in futs) {
                    try { pushUnique(f.get(10, java.util.concurrent.TimeUnit.SECONDS)) } catch (_: Exception) { }
                }
                if (songs.size < 20) {
                    try {
                        val poolExclude = HashSet<String>()
                        for (sg in songs) poolExclude.add(sg.optString("songmid", ""))
                        // fetchPool 按裸 songmid 排除，keyOf 是 mid|name，两样都给
                        poolExclude.addAll(excludeKeys)
                        poolExclude.addAll(excludeKeys.map { it.substringBefore("|") })
                        pushUnique(AqData.fetchPool(kwList, 80, poolExclude, 2))
                    } catch (_: Exception) { }
                }
                if (mySeq != seq) return@execute
                if (songs.isEmpty() && startPage > 1) {
                    // 后面页搜空：绕回第一批
                    chNextPage = 4
                    loadChannelBatch(kw, titleText, src, 1, emptySet())
                    return@execute
                }
                val trimmed = if (songs.size > 80) ArrayList(songs.subList(0, 80)) else songs
                dSongs = trimmed
                if (trimmed.isNotEmpty()) {
                    for (ci in 0 until minOf(trimmed.size, 8)) {
                        val sc = AqData.songCover(trimmed[ci])
                        if (usable(sc)) {
                            applyCover(sc, force = true)
                            break
                        }
                    }
                }
                dSub = AqData.platNameFull(src) + " · 共 " + trimmed.size + " 首"
                listEmpty = trimmed.isEmpty()
                dTip = if (trimmed.isNotEmpty()) "已加载全部 " + trimmed.size + " 首" else "暂无歌曲"
                cache[cacheKey("channel", src, kw)] = Cached(
                    trimmed, JSONObject(), dCover, titleText, dSub, "",
                    chNextPage = chNextPage
                )
                chSwapping = false
                push()
            } catch (_: Exception) {
                chSwapping = false
                if (mySeq == seq) {
                    dTip = "加载失败"
                    listEmpty = dSongs.isEmpty()
                    push()
                }
            }
        }
    }

    /** 十五期频道换一批（cheng 定）：两词一起往后翻 3 页真换新歌，
     *  上一批整批排除；翻过第 12 页绕回第一批 */
    private fun swapChannel() {
        if (dKind != "channel" || chSwapping) return
        val titleText = dTitle.ifEmpty { "频道" }
        val kw = boardObj.optString("kw", "").ifEmpty { titleText }
        val src = dSource.ifEmpty { AqData.plat() }
        val prevKeys = dSongs.map { AqData.keyOf(it) }.filter { it.isNotEmpty() }.toSet()
        var start = chNextPage
        if (start > 12) start = 1
        chNextPage = if (start == 1) 4 else start + 3
        chSwapping = true
        dSub = AqData.platNameFull(src) + " · 换一批中…"
        push()
        loadChannelBatch(kw, titleText, src, start, if (start == 1) emptySet() else prevKeys)
    }

    private fun playQueue(songs: List<JSONObject>, startIdx: Int) {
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
            mainHandler.postDelayed({ push() }, 350)
        } catch (_: Exception) {
        }
    }

    private fun runJs(js: String) {
        try {
            MainActivity.instance?.runJsOnPage(js)
        } catch (_: Exception) {
        }
    }

    private fun escJs(s: String): String = s
        .replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("\n", "\\n")
        .replace("\r", "\\r")

    /** 详情动作（MainActivity.detailAction 先问这里）；返回 false＝照旧回网页 */
    fun action(act: String, arg: String): Boolean {
        if (!owns()) return false
        when (act) {
            "close" -> {
                if (!open) return false
                open = false
                seq += 1
                openTs = System.currentTimeMillis()
                push()
                return true
            }
            "playAll" -> {
                if (!open) return false
                if (dSongs.isEmpty()) return true
                playQueue(dSongs, 0)
                return true
            }
            "swap" -> {
                if (!open) return false
                swapChannel()
                return true
            }
            "shuffle" -> {
                if (!open) return false
                if (dSongs.isEmpty()) return true
                playQueue(dSongs.shuffled(), 0)
                return true
            }
            "row" -> {
                if (!open) return false
                val i = arg.toIntOrNull() ?: 0
                if (i in dSongs.indices) playQueue(dSongs, i)
                return true
            }
            "rowLike" -> {
                if (!open) return false
                val i = arg.toIntOrNull() ?: 0
                val sg = dSongs.getOrNull(i) ?: return true
                if (NativeFavs.owns()) {
                    NativeFavs.toggleSong(sg)
                } else {
                    val willLike = !AqData.favKeys.contains(AqData.keyOf(sg))
                    AqData.favKeys = if (willLike) AqData.favKeys + AqData.keyOf(sg) else AqData.favKeys - AqData.keyOf(sg)
                    push()
                    runJs("window.__aqToggleFavSong&&window.__aqToggleFavSong('" + escJs(sg.toString()) + "')")
                }
                return true
            }
            "download" -> {
                if (!open) return false
                val i = arg.toIntOrNull() ?: 0
                val sg = dSongs.getOrNull(i) ?: return true
                if (!NativeDownloads.download(sg.toString())) {
                    runJs("window.__aqDownloadSong&&window.__aqDownloadSong('" + escJs(sg.toString()) + "')")
                }
                return true
            }
            "like" -> {
                if (!open) return false
                if (dId.isEmpty()) return true
                val pl = JSONObject()
                pl.put("id", dId)
                pl.put("topId", dId)
                pl.put("name", dTitle)
                pl.put("title", dTitle)
                pl.put("cover", dCover)
                pl.put("source", dSource)
                pl.put("kind", dKind.ifEmpty { "playlist" })
                pl.put("intro", dInfo.optString("intro", "").ifEmpty { dInfo.optString("desc", "") })
                if (NativeFavs.owns()) {
                    NativeFavs.togglePlaylist(pl)
                } else {
                    // 本地先翻（postFavPlKeys 回推再校准）
                    val k = favPlKeyOf(dId, dKind, dSource)
                    favPlKeys = if (favPlKeys.contains(k)) favPlKeys - k else favPlKeys + k
                    push()
                    runJs("window.__aqToggleFavPlaylist&&window.__aqToggleFavPlaylist('" + escJs(pl.toString()) + "')")
                }
                return true
            }
            "rowLong" -> {
                if (!open) return false
                val i = arg.toIntOrNull() ?: 0
                val sg = dSongs.getOrNull(i) ?: return true
                val liked = AqData.favKeys.contains(AqData.keyOf(sg))
                mainHandler.post {
                    try {
                        NativeSongSheetStore.show(
                            liked,
                            onPlay = { playQueue(dSongs, i) },
                            onLike = {
                                if (NativeFavs.owns()) {
                                    NativeFavs.toggleSong(sg)
                                } else {
                                    AqData.favKeys = if (liked) AqData.favKeys - AqData.keyOf(sg) else AqData.favKeys + AqData.keyOf(sg)
                                    push()
                                    runJs("window.__aqToggleFavSong&&window.__aqToggleFavSong('" + escJs(sg.toString()) + "')")
                                }
                            },
                            onDownload = {
                                if (!NativeDownloads.download(sg.toString())) {
                                    runJs("window.__aqDownloadSong&&window.__aqDownloadSong('" + escJs(sg.toString()) + "')")
                                }
                            }
                        )
                    } catch (_: Exception) {
                    }
                }
                return true
            }
        }
        return false
    }
}
