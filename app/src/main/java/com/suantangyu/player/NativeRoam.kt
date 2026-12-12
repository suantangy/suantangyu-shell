package com.suantangyu.player

import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import org.json.JSONObject

// -612:版本漫游原生化(照网页版 roamOpen/roamPlay,2026-11-08):
// 同款 sheet:标题「漫游 · 核心歌名」+ 版本列表;五站搜核心歌名,
// 同名去伴奏、原唱/Live/翻唱打标签排序,点一行换版本从头播。

data class RoamRow(
val song: JSONObject,
val plat: String,
val platLabel: String,
val tag: String,
val cur: Boolean
)

object NativeRoamStore {
var open by mutableStateOf(false)
var title by mutableStateOf("漫游")
var loading by mutableStateOf(false)
var empty by mutableStateOf(false)
var rows by mutableStateOf<List<RoamRow>>(emptyList())
var gen by mutableStateOf(0)
var hideSignal by mutableStateOf(0)
var curName by mutableStateOf("")
var curArtist by mutableStateOf("")

fun open(name: String, artist: String) {
curName = name
curArtist = artist
title = "漫游 · " + roamCore(name)
rows = emptyList()
empty = false
loading = true
gen++
open = true
}

fun close() {
gen++
open = false
}
}

private val ROAM_PLATS = listOf(
"qq" to "QQ音乐", "netease" to "网易云", "kuwo" to "酷我",
"kugou" to "酷狗", "migu" to "咪咕"
)

// ---------- 网页版核心歌名/歌手归一(原样移植) ----------
private fun coreTitle(name: String): String {
var t = name
t = t.replace(Regex("]*】"), "")
t = t.replace(Regex("\\[[^\\]]*\\]"), "")
t = t.replace(Regex("（[^）]*）"), "")
t = t.replace(Regex("\\([^)]*\\)"), "")
return t.replace(Regex("\\s+"), " ").trim()
}

private fun normName(t: String): String =
coreTitle(t).lowercase().replace(Regex("""[\s·・'’"“”.,，。、!！?？:：;；\-—_~～/\\]"""), "")

fun roamCore(name: String): String {
var t = coreTitle(name)
for (i in 0 until 3) {
val before = t
t = t.replace(Regex("""[\s·・\-–—~～]+(live|dj|现场|演唱会)(版)?$""", RegexOption.IGNORE_CASE), "")
val m = Regex("""(live|dj|现场|演唱会)(版)?$""", RegexOption.IGNORE_CASE).find(t)
if (m!= null) {
val pre = t.substring(0, t.length - m.value.length)
if (pre.isNotEmpty() &&!Regex("[a-zA-Z]$").containsMatchIn(pre)) t = pre
}
t = t.replace(Regex("\\s+$"), "")
if (t == before) break
}
return t.ifEmpty { coreTitle(name)}
}

private fun normRoam(name: String): String = normName(roamCore(name))

private fun primArtist(a: String): String =
a.split(Regex("[、/&，,]"))[0].trim()

private fun normArtist(a: String): String =
primArtist(a).lowercase().replace(Regex("""[\s·・]"""), "")

private fun artistSet(a: String): Set<String> {
val set = mutableSetOf<String>()
a.split(Regex("[、/&，,]")).forEach { p ->
val n = p.trim().lowercase().replace(Regex("""[\s·・]"""), "")
if (n.isNotEmpty()) set.add(n)
}
return set
}

private fun artistHit(set: Set<String>, a: String): Boolean {
var hit = false
a.split(Regex("[、/&，,]")).forEach { p ->
val n = p.trim().lowercase().replace(Regex("""[\s·・]"""), "")
if (n.isNotEmpty() && set.contains(n)) hit = true
}
return hit
}

private class RoamStat(
val raw: String,
val plats: MutableSet<String> = mutableSetOf(),
val barePlats: MutableSet<String> = mutableSetOf(),
var rankSum: Int = 0,
var total: Int = 0
)

// 五站搜核心歌名 + 筛同名去伴奏 + 原唱共识打标签(照网页版 roamOpen)。
// 跑在 IO 线程;调用方负责 gen 守卫。
suspend fun roamSearch(name: String, artist: String, curKey: String): List<RoamRow> {
val core = roamCore(name).ifEmpty { name}
val results: List<List<JSONObject>> = coroutineScope {
ROAM_PLATS.map { (pid, _) ->
async(Dispatchers.IO) {
try {
when (pid) {
"netease" -> AqData.searchNetease(core, 1)
"kuwo" -> AqData.searchKuwo(core, 1)
"kugou" -> AqData.searchKugou(core, 1)
"migu" -> AqData.searchMigu(core, 1)
else -> AqData.searchQQ(core, 1)
}
} catch (_: Exception) {
emptyList()
}
}
}.map { it.await()}
}
val curCore = normRoam(name)
val curArtSet = artistSet(artist)
val seen = mutableSetOf<String>()
data class Cand(val r: JSONObject, val plat: String, val k: String, val rankInPlat: Int, val bare: Boolean)
val cands = mutableListOf<Cand>()
results.forEachIndexed { pi, listR ->
listR.forEachIndexed { j, r ->
if (r.optString("name", "").isEmpty()) return@forEachIndexed
if (normRoam(r.optString("name", ""))!= curCore) return@forEachIndexed
if (Regex("伴奏").containsMatchIn(r.optString("name", ""))) return@forEachIndexed
val k = AqData.keyOf(r)
if (k.isEmpty() || seen.contains(k)) return@forEachIndexed
seen.add(k)
val nm0 = r.optString("name", "").trim()
val bare = nm0.isNotEmpty() &&!Regex("[（(【\\[]").containsMatchIn(nm0) &&
roamCore(nm0) == nm0
cands.add(Cand(r, ROAM_PLATS[pi].first, k, j, bare))
}
}
// 真原唱识别:跨平台共识。门槛=裸名录音室版覆盖 >=2 个平台;
// 主判据=候选总量,并列再比平台内排名和、裸名平台数。
val stats = mutableMapOf<String, RoamStat>()
cands.forEach { c ->
val key = normArtist(c.r.optString("artist", ""))
if (key.isEmpty()) return@forEach
val st = stats.getOrPut(key) { RoamStat(primArtist(c.r.optString("artist", "")))}
st.plats.add(c.plat)
st.total += 1
if (c.bare &&!st.barePlats.contains(c.plat)) {
st.barePlats.add(c.plat)
st.rankSum += c.rankInPlat
}
}
var origSet = curArtSet
var bestOrig: RoamStat? = null
var bestOrig1: RoamStat? = null
stats.values.forEach { st ->
val bare = st.barePlats.size
if (bare == 0) return@forEach
fun better(o: RoamStat?): Boolean {
if (o == null) return true
return st.total > o.total ||
(st.total == o.total && st.rankSum < o.rankSum) ||
(st.total == o.total && st.rankSum == o.rankSum && bare > o.barePlats.size)
}
if (bare >= 2) {
if (better(bestOrig)) bestOrig = st
} else if (better(bestOrig1)) bestOrig1 = st
}
if (bestOrig == null) bestOrig = bestOrig1
if (bestOrig!= null) origSet = artistSet(bestOrig.raw)
var rows = cands.map { c ->
val r = c.r
val isOrig = artistHit(origSet, r.optString("artist", ""))
val isLive = Regex("live|现场|演唱会", RegexOption.IGNORE_CASE)
.containsMatchIn(r.optString("name", ""))
val tag = if (isOrig) {
if (isLive) "Live" else "原唱"
} else {
if (isLive) "Live" else "翻唱"
}
val ord = if (tag == "原唱") 0 else if (tag == "Live") 1 else 2
RoamRow(r, c.plat, ROAM_PLATS.first { it.first == c.plat}.second, tag, c.k == curKey) to ord
}.sortedBy { it.second}.map { it.first}
if (rows.size > 24) {
val curIdx = rows.indexOfFirst { it.cur}
val keep = rows.subList(0, 24).toMutableList()
if (curIdx >= 24) keep[23] = rows[curIdx]
rows = keep
}
return rows
}

private fun fmtRoamDur(sec: Int): String {
if (sec <= 0) return ""
return "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}"
}

// ---------- 漫游卡片:与播放列表卡片同风格同参数(-617 cheng 定),
// 只有列表高度不同:播放列表 7 首半(整屏高 54%),漫游 6 首半 ----------
@Composable
fun RoamSheet(dark: Boolean, accent: Color) {
    val store = NativeRoamStore
    if (!store.open) return
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val conf = LocalConfiguration.current
    val screenHPx = with(density) { conf.screenHeightDp.dp.toPx() }
    val surface = if (dark) Color(0xFF1C1C1E) else Color.White
    val surface2 = if (dark) Color(0xFF2C2C2E) else Color(0xFFEEEEEF)
    val nameColor = if (dark) Color(0xFFF5F5F7) else Color(0xFF1C1C1E)
    val subColor = if (dark) Color(0x73EBEBF5) else Color(0x8C3C3C43)
    val titleColor = if (dark) Color(0xADEBEBF5) else Color(0xB83C3C43)
    val curBg = accent.copy(alpha = if (dark) 0.18f else 0.10f)

    val scope = rememberCoroutineScope()
    val maskAlpha = remember { Animatable(0f) }
    val panelAlpha = remember { Animatable(0f) }
    val offsetY = remember { Animatable(10000f) }
    val sheetHPx = remember { mutableStateOf(0) }
    var closing by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    // 列表高 6 首半:播放列表整屏高 54%(7 首半)按 6.5/7.5 缩;
    // 整屏高取 maximumWindowMetrics 全屏 bounds(窗口高扣系统栏,-615 踩过)
    val listMaxH = remember {
        val wm = ctx.getSystemService(android.view.WindowManager::class.java)
        val fullPx = if (android.os.Build.VERSION.SDK_INT >= 30) {
            wm.maximumWindowMetrics.bounds.height()
        } else {
            wm.currentWindowMetrics.bounds.height()
        }
        with(density) { fullPx.toDp() * 0.54f * 6.5f / 7.5f }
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

    // 返回键:Activity 返回链先收漫游(同队列 hideSignal 规矩),走滑出动画
    val openSignal = remember { store.hideSignal }
    LaunchedEffect(store.hideSignal) { if (store.hideSignal > openSignal) dismiss() }

    // 打开:等量到面板高再滑入(同播放列表卡片)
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

    // 打开即搜;gen 守卫防旧结果覆盖新一轮
    val gen = store.gen
    LaunchedEffect(gen) {
        if (!store.open) return@LaunchedEffect
        val g = gen
        val name = store.curName
        val artist = store.curArtist
        val curKey = NativeQueueStore.curKey
        val found = try {
            withContext(Dispatchers.IO) { roamSearch(name, artist, curKey) }
        } catch (_: Exception) {
            emptyList()
        }
        if (g != store.gen || !store.open) return@LaunchedEffect
        store.rows = found
        store.loading = false
        store.empty = found.isEmpty()
    }

    // 列表到顶判定(照网页 atTop:离顶 8px 以内算到顶)
    fun listAtTop(): Boolean =
        listState.firstVisibleItemIndex == 0 &&
            listState.firstVisibleItemScrollOffset <= with(density) { 8.dp.roundToPx() }

    // 拖动跟手淡出(照网页):卡片透明度 max(0.28, 1-位移/卡高),遮罩不动
    fun snapDragAlpha(off: Float) {
        val h = sheetHPx.value
        if (h > 0) {
            scope.launch {
                panelAlpha.snapTo(maxOf(0.28f, 1f - (off / h).coerceIn(0f, 1f)))
            }
        }
    }

    // 下滑关闭(与播放列表卡片同一手势):下拉过 10dp 判定,列表到顶才
    // 拖卡片;没到顶本次触摸取消。只认手指拖,甩回顶部不关;松手过
    // 70dp 关、没过回弹,不看速度
    var gestureMode by remember { mutableStateOf(0) } // 0未定 1拖卡片 2取消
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
        // 遮罩:点击关闭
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
                .padding(bottom = 8.dp)
        ) {
            // 标题行:漫游 · 核心歌名(居中);整行可拖关(列表到顶才拖得动)
            Box(
                Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        var dragPos = 0f
                        var active = false
                        detectVerticalDragGestures(
                            onDragStart = {
                                active = listAtTop()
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
                    .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 12.dp)
            ) {
                Text(
                    text = store.title,
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    color = titleColor, letterSpacing = 0.3.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
            if (store.loading) {
                Box(
                    Modifier.fillMaxWidth().padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("正在找其它版本…", color = subColor, fontSize = 14.sp)
                }
            } else if (store.empty) {
                Box(
                    Modifier.fillMaxWidth().padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("没找到其它版本", color = subColor, fontSize = 14.sp)
                }
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 2.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = listMaxH)
                        .padding(horizontal = 10.dp)
                        .nestedScroll(sheetNested)
                ) {
                    items(store.rows, key = { AqData.keyOf(it.song) + "|" + it.plat }) { row ->
                        RoamRowItem(
                            row, nameColor, subColor, surface2, curBg, accent,
                            onClick = {
                                val songJson = row.song.toString()
                                dismiss()
                                try {
                                    ctx.startService(
                                        Intent(ctx, KeepAliveService::class.java).apply {
                                            action = KeepAliveService.ACTION_BRAIN_CMD
                                            putExtra("cmd", "roam_play")
                                            putExtra("song", songJson)
                                            putExtra("plat", row.plat)
                                            putExtra("platLabel", row.platLabel)
                                        }
                                    )
                                } catch (_: Exception) {
                                    try {
                                        Toast.makeText(ctx, "切换失败", Toast.LENGTH_SHORT).show()
                                    } catch (_: Exception) {
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RoamRowItem(
row: RoamRow,
nameColor: Color,
subColor: Color,
artBg: Color,
curBg: Color,
accent: Color,
onClick: () -> Unit
) {
val cover = row.song.optString("cover", "")
val bmp by produceState<android.graphics.Bitmap?>(
initialValue = CoverCache.get(cover), cover
) {
value = CoverCache.load(cover)
}
val album = row.song.optString("album", "")
val sub = row.platLabel + if (album.isNotEmpty()) " · $album" else ""
val dur = fmtRoamDur(AqData.songDurationSec(row.song))
Row(
Modifier.fillMaxWidth()
.clip(RoundedCornerShape(12.dp))
.background(if (row.cur) curBg else Color.Transparent)
.clickable { onClick()}
.padding(10.dp),
verticalAlignment = Alignment.CenterVertically
) {
Box(
Modifier.size(44.dp)
.clip(RoundedCornerShape(10.dp))
.background(artBg)
) {
val b = bmp
if (b!= null) {
Image(
bitmap = b.asImageBitmap(), contentDescription = null,
modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop
)
}
}
Spacer(Modifier.width(12.dp))
Column(Modifier.weight(1f)) {
Text(
row.song.optString("artist", ""),
color = if (row.cur) accent else nameColor,
fontSize = 15.sp, letterSpacing = (-0.15).sp,
fontWeight = if (row.cur) FontWeight.Bold else FontWeight.SemiBold,
maxLines = 1, overflow = TextOverflow.Ellipsis
)
Spacer(Modifier.height(3.dp))
Text(
sub, color = subColor, fontSize = 12.sp, letterSpacing = (-0.12).sp,
maxLines = 1, overflow = TextOverflow.Ellipsis
)
}
if (dur.isNotEmpty()) {
Text(dur, color = subColor, fontSize = 12.sp)
}
}
}
