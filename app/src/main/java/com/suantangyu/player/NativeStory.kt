package com.suantangyu.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

// -638:歌曲故事原生化(照网页 openStorySheet / AI_REC.fetchSongStory):
// 标题「歌曲故事 · 歌名」,正文 15sp/行高 1.95 两端对齐,卡片与
// 评论/播放列表同风格同手势,高上限 70vh;提示词、缓存键照网页,
// AI 走 NativeAi 直连。

object NativeStoryStore {
    var open by mutableStateOf(false)
    var title by mutableStateOf("歌曲故事")
    var body by mutableStateOf("")
    var loading by mutableStateOf(false)
    var gen by mutableStateOf(0)
    var hideSignal by mutableStateOf(0)
    var name: String = ""
    var artist: String = ""
    var ownLyrics: String = ""
    var ownStyle: String = ""

    fun openWith(n: String, a: String, lyrics: String = "", style: String = "") {
        name = n
        artist = a
        ownLyrics = lyrics
        ownStyle = style
        title = "歌曲故事 · $n"
        body = ""
        loading = true
        gen++
        open = true
    }
}

private fun fetchSongStory(
    name: String, artist: String, ownLyrics: String = "", ownStyle: String = ""
): String {
    if (!NativeAi.configured()) throw Exception("请先在设置 → AI服务中配置 AI 模型")
    val isCreate = artist == "AI 创作" || ownLyrics.isNotEmpty()
    val key = "aq_story_" + (if (isCreate) "create_" else "") +
        name.replace(Regex("\\s+"), "").take(24) +
        "_" + artist.replace(Regex("\\s+"), "").take(24)
    val hit = NativeStorage.get(key)
    if (!hit.isNullOrEmpty()) return hit
    // AI 创作作品：只讲这首自己的歌词和风格，不许联想同名真歌
    val prompt = if (isCreate) {
        "这是一首 AI 生成的原创歌曲《" + name + "》，不是任何已发行歌曲。" +
            (if (ownStyle.isNotEmpty()) "风格是：" + ownStyle + "。" else "") +
            (if (ownLyrics.isNotEmpty()) "歌词如下：\n" + ownLyrics.take(1500) + "\n" else "") +
            "请用200字左右，优美简洁地赏析这首歌的歌词意境和情绪，不要编造创作背景、" +
            "不要提及任何同名歌曲或歌手。只返回正文段落，不要标题、不要序号。"
    } else {
        "请用200字左右，优美简洁地介绍歌曲《" + name + "》" +
            (if (artist.isNotEmpty()) "（" + artist + "演唱）的创作背景、歌曲含义或赏析。"
             else "的创作背景、歌曲含义或赏析。") +
            "只返回正文段落，不要标题、不要序号。"
    }
    val msgs = JSONArray().put(JSONObject().put("role", "user").put("content", prompt))
    var text = NativeAi.chat(msgs).trim()
    text = text.replace(Regex("^```[\\s\\S]*?\\n"), "").replace(Regex("```$"), "").trim()
    if (text.isEmpty()) throw Exception("AI未返回内容")
    NativeStorage.set(key, text)
    return text
}

@Composable
fun StorySheet(dark: Boolean) {
    val store = NativeStoryStore
    if (!store.open) return
    val density = LocalDensity.current
    val conf = LocalConfiguration.current
    val screenHPx = with(density) { conf.screenHeightDp.dp.toPx() }
    val surface = if (dark) Color(0xFF1C1C1E) else Color.White
    val nameColor = if (dark) Color(0xFFF5F5F7) else Color(0xFF1C1C1E)
    val label2 = if (dark) Color(0xB8EBEBF5) else Color(0xB83C3C43)
    val label3 = if (dark) Color(0x73EBEBF5) else Color(0x8C3C3C43)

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

    val gen = store.gen
    LaunchedEffect(gen) {
        if (!store.open) return@LaunchedEffect
        val g = gen
        try {
            val text = withContext(Dispatchers.IO) {
                fetchSongStory(store.name, store.artist, store.ownLyrics, store.ownStyle)
            }
            if (g != store.gen || !store.open) return@LaunchedEffect
            store.body = text
        } catch (e: Exception) {
            if (g != store.gen || !store.open) return@LaunchedEffect
            store.body = "获取失败：" + (e.message ?: "").take(80)
        }
        store.loading = false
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
                    .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp)
            ) {
                Text(
                    text = store.title,
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    color = label2, letterSpacing = 0.26.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
            if (store.loading) {
                // 十期：开海报墙（下层不可见）期间不组合无限动画，
                // 静态透明度；关墙 opaque 翻回即恢复呼吸
                val a = if (NativePosterStore.opaque) 0.7f else {
                    val pulse = rememberInfiniteTransition(label = "storyPulse")
                    val av by pulse.animateFloat(
                        initialValue = 0.45f, targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            tween(durationMillis = 700), RepeatMode.Reverse
                        ),
                        label = "storyPulseA"
                    )
                    av
                }
                Box(
                    Modifier.fillMaxWidth().padding(top = 26.dp, bottom = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "AI 正在书写…", color = label3, fontSize = 15.sp,
                        modifier = Modifier.alpha(a)
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = listMaxH)
                        .padding(horizontal = 20.dp)
                        .nestedScroll(sheetNested)
                ) {
                    item {
                        Text(
                            store.body, color = nameColor, fontSize = 15.sp,
                            lineHeight = 29.25.sp, textAlign = TextAlign.Justify,
                            letterSpacing = 0.15.sp,
                            modifier = Modifier.padding(bottom = 24.dp)
                        )
                    }
                }
            }
        }
    }
}
