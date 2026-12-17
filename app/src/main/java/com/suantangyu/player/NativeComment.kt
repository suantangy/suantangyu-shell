package com.suantangyu.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// -634:精彩评论 + 评论弹幕原生化(照网页版 fetchSongCommentsPage /
// openCommentSheet / dmTick,2026-11-08):五平台评论直连接口(网页走
// /proxy,壳直连),20 条/页无限滚动;弹幕取第一页按点赞排序去重,
// 封面区多轨道右→左飘,80px/s,暂停停飘。

data class AqComment(
    val userName: String,
    val avatar: String,
    val text: String,
    val time: String,
    val liked: Int,
    val id: String = ""
)

private const val COMMENT_LIMIT = 20

private fun commentSourceOf(song: JSONObject): String {
    val src = song.optString("source", song.optString("platform", "")).lowercase()
    return when (src) {
        "netease", "wy" -> "wy"
        "kuwo", "kw" -> "kw"
        "qq", "tx" -> "qq"
        "kugou", "kg" -> "kg"
        "migu", "mg" -> "mg"
        else -> ""
    }
}

private fun fmtDate(ms: Long): String =
    if (ms <= 0) "" else SimpleDateFormat("yyyy/M/d", Locale.getDefault()).format(Date(ms))

private fun https(u: String): String = u.replace(Regex("^http://"), "https://")

// 总数可能是字符串;多键兜底
private fun flexInt(o: JSONObject?, vararg keys: String): Int {
    if (o == null) return 0
    for (k in keys) {
        val v = o.opt(k) ?: continue
        val n = when (v) {
            is Number -> v.toInt()
            is String -> v.trim().toIntOrNull() ?: 0
            else -> 0
        }
        if (n > 0) return n
    }
    return 0
}

// 评论正文里的字面 \n 还原成换行
private fun unesc(t: String): String =
    t.replace("\\r\\n", "\n").replace("\\n", "\n").replace("\\r", "\n")

private fun parseWy(data: JSONObject): List<AqComment> {
    val list = data.optJSONArray("comments") ?: return emptyList()
    return (0 until list.length()).mapNotNull { i ->
        val c = list.optJSONObject(i) ?: return@mapNotNull null
        val u = c.optJSONObject("user") ?: JSONObject()
        AqComment(
            u.optString("nickname", "匿名").ifEmpty { "匿名" },
            https(u.optString("avatarUrl", "")),
            c.optString("content", ""),
            fmtDate(c.optLong("time", 0)),
            c.optInt("likedCount", 0)
        )
    }
}

private fun parseKw(data: JSONObject): List<AqComment> {
    val list = data.optJSONArray("comments") ?: return emptyList()
    return (0 until list.length()).mapNotNull { i ->
        val c = list.optJSONObject(i) ?: return@mapNotNull null
        AqComment(
            c.optString("u_name", "匿名").ifEmpty { "匿名" },
            https(c.optString("u_pic", "")),
            c.optString("msg", ""),
            fmtDate(c.optLong("time", 0) * 1000),
            c.optInt("like_num", 0)
        )
    }
}

private fun parseQq(data: JSONObject): List<AqComment> {
    val list = data.optJSONObject("comment")?.optJSONArray("commentlist") ?: return emptyList()
    return (0 until list.length()).mapNotNull { i ->
        val c = list.optJSONObject(i) ?: return@mapNotNull null
        var avatar = c.optString("avatarurl", "")
        if (avatar.isNotEmpty() && !avatar.startsWith("http")) avatar = "http:$avatar"
        AqComment(
            c.optString("nick", "匿名").ifEmpty { "匿名" },
            https(avatar),
            c.optString("rootcommentcontent", "").replace(Regex("\\[em\\]e\\d+\\[/em\\]"), ""),
            fmtDate(c.optLong("time", 0) * 1000),
            c.optInt("praisenum", 0)
        )
    }
}

private fun parseKg(data: JSONObject): List<AqComment> {
    val list = data.optJSONArray("list") ?: return emptyList()
    return (0 until list.length()).mapNotNull { i ->
        val c = list.optJSONObject(i) ?: return@mapNotNull null
        val like = c.optJSONObject("like") ?: JSONObject()
        val add = c.optString("addtime", "")
        val t = try {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).parse(add)?.time ?: 0L
        } catch (_: Exception) {
            0L
        }
        AqComment(
            c.optString("user_name", "匿名").ifEmpty { "匿名" },
            https(c.optString("user_pic", "")),
            c.optString("content", ""),
            fmtDate(t),
            like.optInt("likenum", 0)
        )
    }
}

private fun parseMg(data: JSONObject): List<AqComment> {
    val list = data.optJSONObject("data")?.optJSONArray("comments") ?: return emptyList()
    return (0 until list.length()).mapNotNull { i ->
        val c = list.optJSONObject(i) ?: return@mapNotNull null
        val u = c.optJSONObject("user") ?: JSONObject()
        val op = c.optJSONObject("opNumItem") ?: JSONObject()
        val icon = u.optString("middleIcon", "").ifEmpty {
            u.optString("bigIcon", "").ifEmpty { u.optString("smallIcon", "") }
        }
        AqComment(
            u.optString("nickName", "匿名").ifEmpty { "匿名" },
            https(icon),
            c.optString("commentInfo", ""),
            c.optString("commentTime", ""),
            op.optInt("thumbNum", 0),
            c.optString("commentId", "")
        )
    }
}

private fun md5Hex(s: String): String {
    val d = MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
    return d.joinToString("") { "%02x".format(it) }
}

// 酷狗评论签名:MD5(key + 排序后参数拼接 + key),照网页 kgCommentSign
private fun kgCommentSign(params: String): String {
    val key = "OIlwieks28dk2k092lksi2UIkp"
    return md5Hex(key + params.split("&").sorted().joinToString("") + key)
}

private fun httpJson(
    url: String,
    headers: Map<String, String> = emptyMap(),
    body: String? = null
): JSONObject {
    val r = LxHttp.raw(url, if (body != null) "POST" else "GET", headers, body, 10)
    if (r.status !in 200..299) throw Exception("网络错误 ${r.status}")
    return AqData.parseBody(r.bodyText) ?: throw Exception("网络错误 ${r.status}")
}

/** 照网页 fetchSongCommentsPage;cursor 只咪咕用(上一页末条 id) */
fun fetchCommentsPage(
    song: JSONObject,
    page: Int,
    cursor: String
): Pair<List<AqComment>, Int> {
    val which = commentSourceOf(song)
    val mid = song.optString("songmid", "").ifEmpty { song.optString("id", "") }
    if (which.isEmpty()) throw Exception("该平台暂不支持评论")
    if (mid.isEmpty()) throw Exception("无歌曲ID")
    val offset = (page - 1) * COMMENT_LIMIT
    when (which) {
        "wy" -> {
            val url = "https://music.163.com/api/v1/resource/comments/R_SO_4_" +
                AqData.enc(mid) + "?limit=" + COMMENT_LIMIT + "&offset=" + offset
            val data = httpJson(url)
            return parseWy(data) to flexInt(data, "total")
        }
        "kw" -> {
            val url = "http://ncomment.kuwo.cn/com.s?f=web&type=get_comment&aapiver=1" +
                "&prod=kwplayer_ar_10.5.2.0&digest=15&sid=" + AqData.enc(mid) +
                "&start=" + offset + "&msgflag=1&count=" + COMMENT_LIMIT + "&newver=3&uid=0"
            val data = httpJson(
                url,
                mapOf("User-Agent" to "Dalvik/2.1.0 (Linux; U; Android 9;)")
            )
            return parseKw(data) to data.optInt("comments_counts", 0)
        }
        "qq" -> {
            var songId = song.optString("songid", "").ifEmpty { song.optString("songId", "") }
            if (songId.isEmpty()) {
                try {
                    val infoUrl = "https://c.y.qq.com/v8/fcg-bin/fcg_play_single_song.fcg?songmid=" +
                        AqData.enc(mid) + "&format=json"
                    val idata = httpJson(infoUrl)
                    val arr = idata.optJSONArray("data")
                    if (arr != null && arr.length() > 0) {
                        songId = arr.optJSONObject(0)?.opt("id")?.toString() ?: ""
                    }
                } catch (_: Exception) {
                }
            }
            if (songId.isEmpty() && song.optString("name", "").isNotEmpty()) {
                try {
                    val q = AqData.enc(song.optString("name", "") + " " + song.optString("artist", ""))
                    val su = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=" + q +
                        "&format=json&p=1&n=5&new_json=1&cr=1&t=0"
                    val sd = httpJson(su)
                    val sList = sd.optJSONObject("data")?.optJSONObject("song")
                        ?.optJSONArray("list")
                    if (sList != null) {
                        for (i in 0 until sList.length()) {
                            val it = sList.optJSONObject(i) ?: continue
                            val m = it.optString("mid", "").ifEmpty { it.optString("songmid", "") }
                            if (m == mid && it.opt("id") != null) {
                                songId = it.opt("id").toString()
                                break
                            }
                        }
                        if (songId.isEmpty() && sList.length() > 0) {
                            songId = sList.optJSONObject(0)?.opt("id")?.toString() ?: ""
                        }
                    }
                } catch (_: Exception) {
                }
            }
            if (songId.isEmpty()) throw Exception("无法获取QQ歌曲ID，请重新搜索后播放")
            val form = "uin=0&format=json&cid=205360772&reqtype=2&biztype=1&topid=" +
                AqData.enc(songId) + "&cmd=8&needmusiccrit=1&pagenum=" + (page - 1) +
                "&pagesize=" + COMMENT_LIMIT
            val data = httpJson(
                "https://c.y.qq.com/base/fcgi-bin/fcg_global_comment_h5.fcg",
                mapOf("Content-Type" to "application/x-www-form-urlencoded"),
                form
            )
            if (data.optInt("code", -1) != 0) throw Exception("QQ评论获取失败")
            val total = flexInt(
                data.optJSONObject("comment"),
                "commenttotal", "totalcount", "commentcount", "total"
            ).let { if (it > 0) it else flexInt(data, "total", "commenttotal") }
            return parseQq(data) to total
        }
        "kg" -> {
            val hash = song.optString("hash", "").ifEmpty {
                song.optString("HASH", "").ifEmpty { song.optString("kugouHash", "") }
            }
            if (hash.isEmpty()) throw Exception("无酷狗歌曲Hash")
            val ts = System.currentTimeMillis()
            val params = "dfid=0&mid=16249512204336365674023395779019&clienttime=" + ts +
                "&uuid=0&extdata=" + hash + "&appid=1005&code=fc4be23b4e972707f36b8a828a93ba8a" +
                "&schash=" + hash + "&clientver=11409&p=" + page +
                "&clienttoken=&pagesize=" + COMMENT_LIMIT + "&ver=10&kugouid=0"
            val url = "http://m.comment.service.kugou.com/r/v1/rank/newest?" + params +
                "&signature=" + kgCommentSign(params)
            val data = httpJson(
                url,
                mapOf(
                    "User-Agent" to
                        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/107.0.0.0 Safari/537.36"
                )
            )
            if (data.optInt("err_code", -1) != 0) throw Exception("酷狗评论获取失败")
            return parseKg(data) to data.optInt("count", 0)
        }
        "mg" -> {
            var mgId = song.optString("miguSongId", "").ifEmpty { song.optString("songId", "") }
            if (mgId.isEmpty()) {
                val sm = song.optString("songmid", "")
                val cp = song.optString("copyrightId", "")
                if (sm.isNotEmpty() && cp.isNotEmpty() && sm != cp) mgId = sm
            }
            if (mgId.isEmpty()) {
                mgId = song.optString("copyrightId", "").ifEmpty {
                    song.optString("contentId", "").ifEmpty { mid }
                }
            }
            if (mgId.isEmpty()) throw Exception("无咪咕歌曲ID")
            val url = "https://app.c.nf.migu.cn/MIGUM3.0/user/comment/stack/v1.0?pageSize=" +
                COMMENT_LIMIT + "&queryType=1&resourceId=" + AqData.enc(mgId) +
                "&resourceType=2&commentId=" + AqData.enc(cursor)
            val data = httpJson(
                url,
                mapOf(
                    "User-Agent" to
                        "Mozilla/5.0 (iPhone; CPU iPhone OS 13_2_3 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/13.0.3 Mobile/15E148 Safari/604.1"
                )
            )
            if (data.optString("code", "") != "000000") throw Exception("咪咕评论获取失败")
            val total = data.optJSONObject("data")?.optString("commentNums", "0")
                ?.toIntOrNull() ?: 0
            return parseMg(data) to total
        }
    }
    throw Exception("该平台暂不支持评论")
}

object NativeCommentStore {
    var open by mutableStateOf(false)
    var title by mutableStateOf("精彩评论")
    var loading by mutableStateOf(false)
    var error by mutableStateOf("")
    var items by mutableStateOf<List<AqComment>>(emptyList())
    var total by mutableStateOf(0)
    var page by mutableStateOf(1)
    var loadingMore by mutableStateOf(false)
    var hasMore by mutableStateOf(true)
    var gen by mutableStateOf(0)
    var hideSignal by mutableStateOf(0)
    var song: JSONObject? = null
    var cursor: String = ""

    fun openWith(s: JSONObject) {
        song = s
        title = "精彩评论"
        items = emptyList()
        total = 0
        page = 1
        cursor = ""
        error = ""
        loading = true
        loadingMore = false
        hasMore = true
        gen++
        open = true
    }
}

// ---------- 精彩评论卡片:与播放列表/漫游同风格同手势,高 70vh 照网页 ----------
@Composable
fun CommentSheet(dark: Boolean) {
    val store = NativeCommentStore
    if (!store.open) return
    val density = LocalDensity.current
    val conf = LocalConfiguration.current
    val screenHPx = with(density) { conf.screenHeightDp.dp.toPx() }
    val surface = if (dark) Color(0xFF1C1C1E) else Color.White
    val nameColor = if (dark) Color(0xFFF5F5F7) else Color(0xFF1C1C1E)
    val label2 = if (dark) Color(0xB8EBEBF5) else Color(0xB83C3C43)
    val label3 = if (dark) Color(0x73EBEBF5) else Color(0x8C3C3C43)
    val separator = if (dark) Color(0x2E545458) else Color(0x2E3C3C43)
    val avatarBg = if (dark) Color(0xFF2C2C2E) else Color(0xFFEEEEEF)

    val scope = rememberCoroutineScope()
    val maskAlpha = remember { Animatable(0f) }
    val panelAlpha = remember { Animatable(0f) }
    val offsetY = remember { Animatable(10000f) }
    val sheetHPx = remember { mutableStateOf(0) }
    var closing by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val listMaxH = with(density) {
        LocalWindowInfo.current.containerSize.height.toDp() * 0.70f - 52.dp
    }

    fun slideRatio(): Float {
        val h = sheetHPx.value
        return if (h > 0 && screenHPx > 0f) (h / screenHPx).coerceIn(0.3f, 1f) else 1f
    }

    fun rebound() {
        scope.launch {
            val h = sheetHPx.value
            val frac = if (h > 0) (offsetY.value / h).coerceIn(0f, 1f) else 0f
            val ratio = slideRatio()
            val dur = (450 * ratio * frac).toInt().coerceIn(80, 450)
            val fadeDur = (360 * ratio * frac).toInt().coerceIn(60, 360)
            launch {
                maskAlpha.animateTo(
                    0.45f,
                    tween(durationMillis = fadeDur, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))
                )
            }
            launch {
                panelAlpha.animateTo(
                    1f,
                    tween(durationMillis = fadeDur, easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f))
                )
            }
            try {
                offsetY.animateTo(
                    0f, tween(durationMillis = dur, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))
                )
            } catch (_: Exception) {
            }
        }
    }

    fun dismiss() {
        if (closing) return
        closing = true
        scope.launch {
            val h = sheetHPx.value
            val remaining = if (h > 0) ((h - offsetY.value) / h).coerceIn(0f, 1f) else 1f
            val ratio = slideRatio()
            val fadeDur = (360 * ratio * remaining).toInt().coerceIn(60, 360)
            launch {
                maskAlpha.animateTo(
                    0f,
                    tween(durationMillis = fadeDur, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))
                )
            }
            launch {
                panelAlpha.animateTo(
                    0f,
                    tween(durationMillis = fadeDur, easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f))
                )
            }
            try {
                val dur = (450 * ratio * remaining).toInt().coerceIn(80, 450)
                offsetY.animateTo(
                    if (h > 0) h.toFloat() else 10000f,
                    tween(durationMillis = dur, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))
                )
            } catch (_: Exception) {
            }
            store.open = false
            closing = false
        }
    }

    val openSignal = remember { store.hideSignal }
    LaunchedEffect(store.hideSignal) { if (store.hideSignal > openSignal) dismiss() }

    LaunchedEffect(Unit) {
        val h = withTimeoutOrNull(300) {
            snapshotFlow { sheetHPx.value }.first { it > 0 }
        }
        val ratio = slideRatio()
        val fadeDur = (360 * ratio).toInt().coerceIn(120, 360)
        launch {
            maskAlpha.animateTo(
                0.45f,
                tween(durationMillis = fadeDur, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))
            )
        }
        launch {
            panelAlpha.animateTo(
                1f,
                tween(durationMillis = fadeDur, easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f))
            )
        }
        offsetY.snapTo((h ?: screenHPx.toInt()).toFloat())
        offsetY.animateTo(
            0f,
            tween(
                durationMillis = (450 * ratio).toInt().coerceIn(120, 450),
                easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
            )
        )
    }

    // 打开即拉第一页;gen 守卫
    val gen = store.gen
    LaunchedEffect(gen) {
        if (!store.open) return@LaunchedEffect
        val g = gen
        val song = store.song ?: return@LaunchedEffect
        try {
            val (list, total) = withContext(Dispatchers.IO) {
                fetchCommentsPage(song, 1, "")
            }
            if (g != store.gen || !store.open) return@LaunchedEffect
            store.items = list
            store.total = maxOf(total, list.size)
            store.hasMore = list.size >= COMMENT_LIMIT
            store.title = "精彩评论 · ${store.total}条"
            if (list.isNotEmpty()) store.cursor = list.last().id
        } catch (e: Exception) {
            if (g != store.gen || !store.open) return@LaunchedEffect
            store.error = "获取失败：" + (e.message ?: "").take(60)
        }
        store.loading = false
    }

    // 无限滚动:离底 120dp 内拉下一页(照网页 scroll 判定)
    LaunchedEffect(listState, store.items.size) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            last != null && last.index >= info.totalItemsCount - 3
        }.collect { nearEnd ->
            if (!nearEnd || store.loading || store.loadingMore) return@collect
            if (!store.hasMore) return@collect
            val song = store.song ?: return@collect
            val g = store.gen
            store.loadingMore = true
            try {
                val next = store.page + 1
                val (list, total) = withContext(Dispatchers.IO) {
                    fetchCommentsPage(song, next, store.cursor)
                }
                if (g == store.gen && store.open) {
                    store.page = next
                    store.items = store.items + list
                    store.total = maxOf(if (total > 0) total else store.total, store.items.size)
                    store.hasMore = list.size >= COMMENT_LIMIT
                    store.title = "精彩评论 · ${store.total}条"
                    if (list.isNotEmpty()) store.cursor = list.last().id
                }
            } catch (_: Exception) {
            }
            if (g == store.gen) store.loadingMore = false
        }
    }

    fun listAtTop(): Boolean =
        listState.firstVisibleItemIndex == 0 &&
            listState.firstVisibleItemScrollOffset <= with(density) { 8.dp.roundToPx() }

    fun snapDragAlpha(off: Float) {
        val h = sheetHPx.value
        if (h > 0) {
            scope.launch {
                panelAlpha.snapTo(maxOf(0.28f, 1f - (off / h).coerceIn(0f, 1f)))
            }
        }
    }

    var gestureMode by remember { mutableStateOf(0) }
    var gestureAccum by remember { mutableStateOf(0f) }
    var gesturePending by remember { mutableStateOf(0f) }
    var gestureOffset by remember { mutableStateOf(0f) }
    var gestureFlinging by remember { mutableStateOf(false) }
    val sheetNested = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.Drag) return Offset.Zero
            if (gestureFlinging) {
                gestureFlinging = false
                gestureMode = 0
                gestureAccum = 0f
                gesturePending = 0f
            }
            gestureAccum += available.y
            if (gestureMode == 0 && gestureAccum > with(density) { 10.dp.toPx() }) {
                gestureMode = if (listAtTop()) 1 else 2
                if (gestureMode == 1) {
                    scope.launch { offsetY.stop() }
                    gestureOffset = (offsetY.value + gesturePending)
                        .coerceIn(0f, if (sheetHPx.value > 0) sheetHPx.value.toFloat() else Float.MAX_VALUE)
                    gesturePending = 0f
                    scope.launch { offsetY.snapTo(gestureOffset) }
                    snapDragAlpha(gestureOffset)
                }
            }
            if (gestureMode == 1 && gestureOffset > 0f && available.y < 0f) {
                val consumed = maxOf(available.y, -gestureOffset)
                gestureOffset += consumed
                scope.launch { offsetY.snapTo(gestureOffset) }
                snapDragAlpha(gestureOffset)
                return Offset(0f, consumed)
            }
            return Offset.Zero
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.Drag) return Offset.Zero
            if (available.y > 0f) {
                when (gestureMode) {
                    1 -> {
                        gestureOffset = (gestureOffset + available.y)
                            .coerceIn(0f, if (sheetHPx.value > 0) sheetHPx.value.toFloat() else Float.MAX_VALUE)
                        scope.launch { offsetY.snapTo(gestureOffset) }
                        snapDragAlpha(gestureOffset)
                        return Offset(0f, available.y)
                    }
                    0 -> {
                        gesturePending += available.y
                        return Offset(0f, available.y)
                    }
                }
            }
            return Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            gestureFlinging = true
            return Velocity.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            gestureFlinging = false
            if (gestureMode == 1) {
                if (gestureOffset > with(density) { 70.dp.toPx() }) dismiss() else rebound()
            }
            gestureMode = 0
            gestureAccum = 0f
            gesturePending = 0f
            return Velocity.Zero
        }
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = maskAlpha.value))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = sheetHPx.value > 0
                ) { dismiss() }
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .offset { IntOffset(0, offsetY.value.roundToInt()) }
                .alpha(panelAlpha.value)
                .onSizeChanged { sheetHPx.value = it.height }
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 12.dp, end = 12.dp, bottom = 16.dp)
                .shadow(16.dp, RoundedCornerShape(18.dp))
                .clip(RoundedCornerShape(18.dp))
                .background(surface)
                .padding(top = 6.dp)
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        var dragPos = 0f
                        var active = false
                        detectVerticalDragGestures(
                            onDragStart = {
                                active = true // 标题栏下拉无条件关，不受列表位置影响（cheng 定）
                                dragPos = offsetY.value
                                if (active) scope.launch { offsetY.stop() }
                            },
                            onVerticalDrag = { change, dy ->
                                if (!active) return@detectVerticalDragGestures
                                change.consume()
                                dragPos = (dragPos + dy)
                                    .coerceIn(0f, if (sheetHPx.value > 0) sheetHPx.value.toFloat() else Float.MAX_VALUE)
                                scope.launch { offsetY.snapTo(dragPos) }
                                snapDragAlpha(dragPos)
                            },
                            onDragEnd = {
                                if (!active) return@detectVerticalDragGestures
                                if (dragPos > with(density) { 70.dp.toPx() }) dismiss() else rebound()
                            },
                            onDragCancel = { if (active) rebound() }
                        )
                    }
                    .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp)
            ) {
                Text(
                    text = store.title,
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    color = label2, letterSpacing = 0.26.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
            when {
                store.loading -> Box(
                    Modifier.fillMaxWidth().padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("评论加载中…", color = label3, fontSize = 13.sp)
                }
                store.error.isNotEmpty() -> Box(
                    Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(store.error, color = label3, fontSize = 13.sp)
                }
                store.items.isEmpty() -> Box(
                    Modifier.fillMaxWidth().padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("暂无评论", color = label3, fontSize = 13.sp)
                }
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = listMaxH)
                        .padding(horizontal = 20.dp)
                        .nestedScroll(sheetNested)
                ) {
                    itemsIndexed(store.items) { idx, c ->
                        CommentRow(c, nameColor, label2, label3, avatarBg)
                        if (idx < store.items.size - 1) {
                            HorizontalDivider(color = separator, thickness = 0.5.dp)
                        }
                    }
                    item {
                        val done = !store.hasMore && store.items.isNotEmpty()
                        Box(
                            Modifier.fillMaxWidth().padding(vertical = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                when {
                                    store.loadingMore -> "加载更多…"
                                    done -> "— 已全部加载 —"
                                    else -> ""
                                },
                                color = label3, fontSize = 13.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentRow(
    c: AqComment,
    nameColor: Color,
    label2: Color,
    label3: Color,
    avatarBg: Color
) {
    val bmp by produceState<android.graphics.Bitmap?>(
        initialValue = if (c.avatar.isEmpty()) null else CoverCache.get(c.avatar),
        c.avatar
    ) {
        value = if (c.avatar.isEmpty()) null else CoverCache.load(c.avatar)
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 12.dp)
    ) {
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(avatarBg)
        ) {
            val b = bmp
            if (b != null) {
                Image(
                    bitmap = b.asImageBitmap(), contentDescription = null,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    c.userName, color = label2, fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (c.time.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    Text(c.time, color = label3, fontSize = 11.sp, maxLines = 1)
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                unesc(c.text), color = nameColor, fontSize = 15.sp, lineHeight = 24.75.sp
            )
            if (c.liked > 0) {
                Spacer(Modifier.height(6.dp))
                Text("👍 ${c.liked}", color = label3, fontSize = 12.sp)
            }
        }
    }
}

// ---------- 评论弹幕:封面区多轨道飘字,照网页 dmTick/dmSpawn ----------
private data class DmItem(
    val text: String,
    val lane: Int,
    val startClock: Float,
    val widthPx: Float,
    val color: Color = Color.White
)

// 十五期彩色弹幕（cheng 试）：白占一半，粉黄青绿紫橙轮换点缀，
// 都是偏亮色，深浅封面都看得见；阴影调淡（黑 0.5→0.28）
private val DM_COLORS = listOf(
    Color.White, Color(0xFFFF8FAB), Color.White, Color(0xFFFFD93D),
    Color.White, Color(0xFF6EE7E0), Color.White, Color(0xFF9BE15D),
    Color.White, Color(0xFFC39BFF), Color.White, Color(0xFFFFB26B)
)

@Composable
fun DanmakuLayer(songKey: String, playing: Boolean, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    var texts by remember { mutableStateOf<List<String>>(emptyList()) }
    var loadedKey by remember { mutableStateOf("") }
    val items = remember { mutableStateListOf<DmItem>() }
    var clock by remember { mutableStateOf(0f) }
    var boxW by remember { mutableStateOf(0f) }
    var boxH by remember { mutableStateOf(0f) }
    var nextIdx by remember { mutableStateOf(0) }

    // 切歌重新拉第一页评论,按点赞排序去重截 64 字(照网页 dmLoad)
    LaunchedEffect(songKey) {
        if (songKey.isEmpty() || songKey == loadedKey) return@LaunchedEffect
        loadedKey = songKey
        texts = emptyList()
        items.clear()
        nextIdx = 0
        val song = try {
            KeepAliveService.instance?.currentSongJson()
        } catch (_: Exception) {
            null
        } ?: return@LaunchedEffect
        val list = try {
            withContext(Dispatchers.IO) { fetchCommentsPage(song, 1, "").first }
        } catch (_: Exception) {
            emptyList()
        }
        if (loadedKey != songKey) return@LaunchedEffect
        val seen = mutableSetOf<String>()
        texts = list.filter { it.text.isNotBlank() }
            .sortedByDescending { it.liked }
            .mapNotNull { c ->
                var t = c.text.replace(Regex("\\s+"), " ").trim()
                if (t.length > 64) t = t.take(64) + "…"
                if (t.isEmpty() || seen.contains(t)) null else {
                    seen.add(t); t
                }
            }
    }

    // 飘动时钟:播放才走,暂停冻结(照网页 anim.pause)
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        var last = 0L
        while (true) {
            // 八期：开墙弹幕时钟冻结，关墙接着飘
            if (awaitPosterUnderVisible()) last = 0L
            withFrameMillis { ts ->
                if (last == 0L) last = ts
                val dt = ((ts - last) / 1000f).coerceIn(0f, 0.05f)
                last = ts
                clock += dt
            }
        }
    }

    // 每 1.1 秒尝试发一条(照网页 setInterval 1100)
    LaunchedEffect(playing, texts) {
        if (!playing || texts.isEmpty()) return@LaunchedEffect
        while (true) {
            if (boxW > 0f && boxH > 0f) {
                val laneH = with(density) { 30.dp.toPx() }
                val laneCount = (boxH / laneH).toInt().coerceIn(2, 5)
                val speed = with(density) { 80.dp.toPx() }
                var lane = -1
                for (i in 0 until laneCount) {
                    val it = items.lastOrNull { d -> d.lane == i }
                    if (it == null || (clock - it.startClock) * speed > it.widthPx + with(density) { 40.dp.toPx() }) {
                        lane = i
                        break
                    }
                }
                if (lane >= 0) {
                    val text = texts[nextIdx % texts.size]
                    nextIdx++
                    val w = measurer.measure(
                        text,
                        TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    ).size.width.toFloat()
                    items.add(DmItem(text, lane, clock, w, DM_COLORS[(nextIdx - 1) % DM_COLORS.size]))
                }
            }
            delay(1100)
        }
    }

    // 清掉飘完的
    LaunchedEffect(clock) {
        if (boxW <= 0f) return@LaunchedEffect
        val speed = with(density) { 80.dp.toPx() }
        items.removeAll { (clock - it.startClock) * speed > boxW + it.widthPx + 6f }
    }

    Box(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .onSizeChanged {
                boxW = it.width.toFloat()
                boxH = it.height.toFloat()
            }
    ) {
        val speed = with(density) { 80.dp.toPx() }
        for (it in items) {
            val x = boxW - (clock - it.startClock) * speed
            Text(
                it.text,
                color = it.color,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                style = TextStyle(
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.28f),
                        offset = Offset(0f, with(density) { 1.dp.toPx() }),
                        blurRadius = with(density) { 2.dp.toPx() }
                    )
                ),
                modifier = Modifier.offset {
                    IntOffset(
                        x.roundToInt(),
                        with(density) { (8 + it.lane * 30).dp.roundToPx() }
                    )
                }
            )
        }
    }
}
