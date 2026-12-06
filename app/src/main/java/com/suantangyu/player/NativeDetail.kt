package com.suantangyu.player

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.max
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** 3.87.0 原生详情页（歌单/专辑/榜单详情），与网页 1_192 对接：
 * 网页保留数据与状态机（detailState/加载/播放/收藏），推快照给壳绘制，
 * 壳把点击回线到网页的真实 DOM/处理函数（__aqDetailAction）。
 * Dock 毛玻璃照搬主页方案：本视图逐帧录底部条带 GraphicsLayer，
 * Dock 侧 DockBackdropSlice 在详情在场时切这一层（3.86.58 同机制）。 */
data class DetailSong(
    val name: String, val artist: String, val album: String,
    val cover: String, val durSec: Int, val liked: Boolean, val playing: Boolean
)

object NativeDetailStore {
    var open by mutableStateOf(false)
    // 3.108.14 帧探针：详情列表是否正在滑动（详情页写入、探针读）
    var scrolling: Boolean = false
    var title by mutableStateOf("")
    var sub by mutableStateOf("")
    var desc by mutableStateOf("")
    var cover by mutableStateOf("")
    // 1_195/3.87.10：墙专用封面（打开瞬间先到、可是瓷砖图，糊完只剩
    // 颜色）；cover 只报大图（真封面，未到时为空、大图留空不塞瓷砖）
    var wallCover by mutableStateOf("")
    var liked by mutableStateOf(false)
    var loaded by mutableStateOf(false)
    var tip by mutableStateOf("")
    var songs by mutableStateOf<List<DetailSong>>(emptyList())
    var dataVersion by mutableStateOf(0)
    var detailLayer by mutableStateOf<GraphicsLayer?>(null)
    // 3.108.16 烘焙层：详情图层（带 BlurEffect＋饱和）每次录制后把
    // 成品烘进这张无效果的普通图层，Dock 切片改贴它——带效果的
    // 图层被 Dock 每帧 drawLayer 是详情模式帧成本比主页多一倍的
    // 来源（探针：主页贴 1 张满帧 120、详情贴 2 张会整段锁死
    // ~28fps）。烘焙内容与原图层像素一致、录制节奏不变
    var detailBakedLayer by mutableStateOf<GraphicsLayer?>(null)
    var bakedReady by mutableStateOf(false)
    // 详情页完全落位（入场动画完＋无拖动）：此时详情图层整片
    // 不透明、底下那张页面图层全被盖住，Dock 切片可跳过不画
    var pageSettled by mutableStateOf(false)
    var winLeftPx by mutableStateOf(0)
    var winTopPx by mutableStateOf(0)
    var rootShown by mutableStateOf(false)
    var onHidden: (() -> Unit)? = null

    // 3.87.1 世代锁（与网页 1_193 的 seq/openTs 对应）：已应用会话的
    // 身份键（oid，空则标题）与打开墙钟时刻。换身份的快照只有打开
    // 时刻更新才收，旧榜单的迟到快照整份丢弃（3.87.0 实测：打开
    // 综艺新歌榜后页面在综艺/Melon 两榜间按 3 秒周期横跳）
    private var appliedKey = ""
    private var appliedOts = 0L
    private var appliedOpen = false

    fun blurActive(): Boolean =
        rootShown && detailLayer != null && Build.VERSION.SDK_INT >= 31

    fun parse(json: String) {
        try {
            val o = JSONObject(json)
            val nOpen = o.optBoolean("open", false)
            val nTitle = o.optString("title", "")
            val nOid = o.optString("oid", "")
            val nOts = o.optLong("ots", 0L)
            val nKey = nOid.ifEmpty { nTitle }
            // 世代锁裁决（先于一切字段写入）：以打开墙钟时刻 ots 为序，
            // 旧会话的快照整份丢弃；同会话更新（ots 相等、身份相同）放行
            if (nOts < appliedOts) return
            if (nOpen) {
                if (nOts == appliedOts && nKey != appliedKey) return
                if (!appliedOpen && appliedOts != 0L && nOts == appliedOts) return
                appliedKey = nKey
                appliedOts = nOts
                appliedOpen = true
            } else {
                if (nOts == appliedOts && appliedOpen && nKey != appliedKey) return
                appliedOpen = false
                if (nOts > appliedOts) appliedOts = nOts
            }
            open = nOpen
            title = nTitle
            sub = o.optString("sub", "")
            desc = o.optString("desc", "")
            cover = o.optString("cover", "")
            wallCover = o.optString("wallCover", "")
            liked = o.optBoolean("liked", false)
            loaded = o.optBoolean("loaded", false)
            tip = o.optString("tip", "")
            val arr = o.optJSONArray("songs")
            val list = ArrayList<DetailSong>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val r = arr.optJSONObject(i) ?: continue
                    list.add(
                        DetailSong(
                            name = r.optString("n", ""),
                            artist = r.optString("a", ""),
                            album = r.optString("al", ""),
                            cover = r.optString("c", ""),
                            durSec = r.optInt("d", 0),
                            liked = r.optBoolean("f", false),
                            playing = r.optBoolean("p", false)
                        )
                    )
                }
            }
            songs = list
            dataVersion++
        } catch (_: Exception) {
        }
    }
}

private val DetailEase = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
private val CssEase = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
private const val DETAIL_HEART_PATH =
    "M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.6l-1-1a5.5 5.5 0 0 0-7.8 7.8l1 1L12 21l7.8-7.6 1-1a5.5 5.5 0 0 0 0-7.8z"

private fun satBrightMatrix(s: Float, b: Float): ColorMatrix {
    val r0 = (0.213f + 0.787f * s) * b
    val r1 = (0.715f - 0.715f * s) * b
    val r2 = (0.072f - 0.072f * s) * b
    val g0 = (0.213f - 0.213f * s) * b
    val g1 = (0.715f + 0.285f * s) * b
    val g2 = (0.072f - 0.072f * s) * b
    val b0 = (0.213f - 0.213f * s) * b
    val b1 = (0.715f - 0.715f * s) * b
    val b2 = (0.072f + 0.928f * s) * b
    return ColorMatrix(
        floatArrayOf(
            r0, r1, r2, 0f, 0f,
            g0, g1, g2, 0f, 0f,
            b0, b1, b2, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
    )
}

private fun detailTextStyle(
    color: Color, size: Float, weight: FontWeight, lineHeight: Float,
    letterSpacing: Float = Float.NaN, align: TextAlign = TextAlign.Start,
    trimBoth: Boolean = true
): TextStyle = TextStyle(
    color = color,
    fontSize = size.sp,
    fontWeight = weight,
    // 3.92.1：未显式给值时按网页全局 -0.01em；显式值（hero 标题/描述
    // 的手调值）原样保留
    letterSpacing = (if (letterSpacing.isNaN()) -0.01f * size else letterSpacing).sp,
    lineHeight = lineHeight.sp,
    textAlign = align,
    platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
        alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
        // hero 三行文字网页写死 line-height（CSS 半行距、整盒高=line-height）：
        // Trim.Both 会把行盒削成字体自然高、整摞文字下沉（标题实测低 3.1dp）
        trim = if (trimBoth) {
            androidx.compose.ui.text.style.LineHeightStyle.Trim.Both
        } else {
            androidx.compose.ui.text.style.LineHeightStyle.Trim.None
        }
    )
)

/** 彩色投影（照 homeShadow 的 BlurMaskFilter 手绘法，颜色可定） */
private fun Modifier.detailColorShadow(
    radiusDp: Float, offYDp: Float, blurDp: Float, color: Color, alpha: Float
): Modifier = this.drawBehind {
    val r = radiusDp.dp.toPx()
    val oy = offYDp.dp.toPx()
    val paint = android.graphics.Paint().apply {
        this.color = android.graphics.Color.argb(
            (alpha * 255).toInt().coerceIn(0, 255),
            (color.red * 255).toInt(), (color.green * 255).toInt(), (color.blue * 255).toInt()
        )
        maskFilter = android.graphics.BlurMaskFilter(
            blurDp.dp.toPx() / 2f, android.graphics.BlurMaskFilter.Blur.NORMAL
        )
    }
    drawContext.canvas.nativeCanvas.drawRoundRect(0f, oy, size.width, size.height + oy, r, r, paint)
}

@Composable
private fun DetailHeart(size: androidx.compose.ui.unit.Dp, color: Color, filled: Boolean, strokeW: Float) {
    Canvas(Modifier.size(size)) {
        val path = PathParser().parsePathString(DETAIL_HEART_PATH).toPath()
        val k = size.toPx() / 24f
        withTransform({ scale(k, k, Offset.Zero) }) {
            if (filled) drawPath(path, color)
            drawPath(
                path, color,
                style = Stroke(
                    // 3.87.6：描边宽是 viewBox 单位（网页 stroke-width:2），
                    // 3.87.0 误除 k 后只剩 2 设备 px、图标显瘦显小
                    width = strokeW,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    join = androidx.compose.ui.graphics.StrokeJoin.Round
                )
            )
        }
    }
}

@Composable
private fun DetailPlayIcon(size: androidx.compose.ui.unit.Dp, color: Color) {
    Canvas(Modifier.size(size)) {
        val path = PathParser().parsePathString("M8 5v14l11-7z").toPath()
        val k = size.toPx() / 24f
        withTransform({ scale(k, k, Offset.Zero) }) { drawPath(path, color) }
    }
}

@Composable
private fun DetailShuffleIcon(size: androidx.compose.ui.unit.Dp, color: Color) {
    Canvas(Modifier.size(size)) {
        val k = size.toPx() / 24f
        val parts = listOf(
            "M16 3h5v5", "M4 20L21 3", "M21 16v5h-5", "M15 15l6 6", "M4 4l5 5"
        )
        withTransform({ scale(k, k, Offset.Zero) }) {
            parts.forEach { d ->
                drawPath(
                    PathParser().parsePathString(d).toPath(), color,
                    style = Stroke(
                        width = 2f,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                        join = androidx.compose.ui.graphics.StrokeJoin.Round
                    )
                )
            }
        }
    }
}

@Composable
fun NativeDetailRoot(onAction: (String, String) -> Unit) {
    val st = NativeDetailStore
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var shown by remember { mutableStateOf(false) }
    val enterT = remember { Animatable(0f) }
    val enterA = remember { Animatable(0f) }
    val dragA = remember { Animatable(0f) }
    val ratioA = remember { Animatable(1f) }
    var dragEngaged by remember { mutableStateOf(false) }
    var gestureClosing by remember { mutableStateOf(false) }
    var rootHpx by remember { mutableStateOf(0f) }
    val listState = rememberLazyListState()
    var recordFrame by remember { mutableStateOf(0) }
    // 3.108.13：玻璃图层录制节流（上次录制时刻）——见根部 drawWithContent
    var lastRecordMs by remember { mutableStateOf(0L) }

    // Dock 玻璃图层：与主页同配方（半尺寸录、BlurEffect 75 Clamp、饱和 1.85）
    val layer = rememberGraphicsLayer()
    // 3.108.16 烘焙层：无任何效果，录制后把 layer 的成品烘进来
    val bakedLayer = rememberGraphicsLayer()
    var layerFxSet by remember { mutableStateOf(false) }
    SideEffect {
        st.detailLayer = layer
        st.detailBakedLayer = bakedLayer
        if (!layerFxSet && Build.VERSION.SDK_INT >= 31) {
            layerFxSet = true
            try {
                layer.renderEffect = androidx.compose.ui.graphics.BlurEffect(
                    75f, 75f, TileMode.Clamp
                )
                val s = 1.85f
                layer.colorFilter = ColorFilter.colorMatrix(
                    ColorMatrix(
                        floatArrayOf(
                            0.213f + 0.787f * s, 0.715f - 0.715f * s, 0.072f - 0.072f * s, 0f, 0f,
                            0.213f - 0.213f * s, 0.715f + 0.285f * s, 0.072f - 0.072f * s, 0f, 0f,
                            0.213f - 0.213f * s, 0.715f - 0.715f * s, 0.072f + 0.928f * s, 0f, 0f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            } catch (_: Exception) {
            }
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow {
            listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }.collect { recordFrame++ }
    }
    LaunchedEffect(st.dataVersion) { recordFrame++ }
    // 3.108.14 帧探针：滑动状态外报（探针汇总时标注长帧是否赶上滑动）
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { st.scrolling = it }
    }
    // 3.108.16：落位外报——入场动画走完且无拖动时页面整片不透明，
    // Dock 切片跳过底下那张页面图层（全被盖住、画了也看不见）
    LaunchedEffect(Unit) {
        snapshotFlow {
            enterT.value >= 0.999f && dragA.value == 0f && !gestureClosing
        }.collect { st.pageSettled = it }
    }

    // 3.90.12：页面的淡出（ratioA）改由详情视图本身的 alpha 承担，
    // 位移（dragA）留在页面内的墙/内容图层上。原先两者同挂页面
    // 图层，Dock 的糊底是录制回放、回放引用活图层——墙一淡糊底
    // 跟着淡，底下锐的主页鬼影透出（cheng 复看后定：跟着墙实时
    // 糊是对的、跟着透明不对；网页版迷你条全程不透明）。ratioA
    // 搬到视图层后，录制内容里再无这对引用：糊底继续实时跟随墙
    // 的位移，浓度永远是在位时的样子。页面自身外观不变（视图
    // alpha 与图层 alpha 乘积等价）
    val hostView = LocalView.current
    LaunchedEffect(Unit) {
        snapshotFlow { ratioA.value }.collect { hostView.alpha = it }
    }

    LaunchedEffect(st.open) {
        if (st.open) {
            gestureClosing = false
            if (!shown) {
                shown = true
                st.rootShown = true
                enterT.snapTo(0f)
                enterA.snapTo(0f)
                dragA.snapTo(0f)
                ratioA.snapTo(1f)
                // 3.90.12：视图 alpha 同步复位，防重开时墙晚一帧
                hostView.alpha = 1f
                if (listState.firstVisibleItemIndex != 0 ||
                    listState.firstVisibleItemScrollOffset != 0
                ) {
                    try { listState.scrollToItem(0) } catch (_: Exception) {}
                }
            }
            // 3.87.2：等一帧再起步——shown 刚翻 true、内容还没画出来时
            // 就开跑，450ms 的前一段会被合成吃掉、实测可见滑动只剩约
            // 230ms，发跳不丝滑
            // 3.87.11：打开时长对齐上游（am-4u2）原值 420/320——详情页
            // 整套从上游搬来时漂成了 450/360，cheng 定改回
            launch { withFrameNanos { }; enterT.animateTo(1f, tween(420, easing = DetailEase)) }
            launch { withFrameNanos { }; enterA.animateTo(1f, tween(320, easing = CssEase)) }
            // 关闭动画中途又被打开（极快连点）：把滑出量收回来
            if (dragA.value != 0f) {
                launch { dragA.animateTo(0f, tween(250, easing = DetailEase)) }
            }
            if (ratioA.value != 1f) {
                launch { ratioA.animateTo(1f, tween(200, easing = CssEase)) }
            }
        } else if (shown) {
            if (gestureClosing) {
                shown = false
                st.rootShown = false
                gestureClosing = false
                st.onHidden?.invoke()
            } else {
                // 3.87.9：返回关复用下拉松手那套（滑满整页高＋淡出）——
                // 网页两种关法终点动作相同（.closing 也是整页滑走＋
                // opacity 0）；原先倒放打开动画只沉 10% 页高，看着不
                // 像滑走（cheng 指出）。enterT/enterA 保持 1，位移与
                // 透明度全走 dragA/ratioA，和手势关同一条路
                val target = if (rootHpx > 0f) rootHpx else 4000f
                launch { dragA.animateTo(target, tween(360, easing = DetailEase)) }
                launch { ratioA.animateTo(0f, tween(300, easing = CssEase)) }
                delay(375)
                if (!st.open) {
                    shown = false
                    st.rootShown = false
                    st.onHidden?.invoke()
                }
            }
        }
    }
    if (!shown) return

    val accent = NativeDockStore.accent
    val safeTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned {
                val p = it.positionInWindow()
                st.winLeftPx = p.x.toInt()
                st.winTopPx = p.y.toInt()
                rootHpx = it.size.height.toFloat()
            }
    ) {
        val viewH = maxHeight
        val viewHpx = with(density) { viewH.toPx() }
        val heroH = minOf(viewH * 0.64f, 460.dp)
        Box(
            Modifier
                .fillMaxSize()
                .clipToBounds()
                    .pointerInput(listState) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var downByButton = false
                            var firstEvent = true
                            var engaged = false
                            var dy = 0f
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id }
                                    ?: break
                                if (firstEvent) {
                                    firstEvent = false
                                    downByButton = ch.isConsumed
                                }
                                if (!ch.pressed) break
                                dy = ch.position.y - down.position.y
                                if (!engaged && !downByButton &&
                                    dy > 12.dp.toPx() &&
                                    listState.firstVisibleItemIndex == 0 &&
                                    listState.firstVisibleItemScrollOffset <= 4.dp.roundToPx()
                                ) {
                                    engaged = true
                                    dragEngaged = true
                                }
                                if (engaged) {
                                    val d = maxOf(0f, dy)
                                    // snapTo 是外部 suspend 函数,awaitEachGesture 的
                                    // 受限作用域里不能直接调——走页面自己的协程作用域
                                    scope.launch {
                                        dragA.snapTo(d)
                                        ratioA.snapTo(
                                            maxOf(0.28f, 1f - d / viewHpx)
                                        )
                                    }
                                }
                            }
                            if (engaged) {
                                if (dragA.value > 90.dp.toPx()) {
                                    gestureClosing = true
                                    scope.launch {
                                        launch {
                                            dragA.animateTo(
                                                viewHpx, tween(360, easing = DetailEase)
                                            )
                                        }
                                        launch {
                                            ratioA.animateTo(
                                                0f, tween(300, easing = CssEase)
                                            )
                                        }
                                        delay(290)
                                        dragEngaged = false
                                        onAction("close", "")
                                    }
                                } else {
                                    scope.launch {
                                        launch {
                                            dragA.animateTo(
                                                0f, tween(400, easing = DetailEase)
                                            )
                                        }
                                        launch {
                                            ratioA.animateTo(
                                                1f, tween(280, easing = CssEase)
                                            )
                                        }
                                        delay(410)
                                        dragEngaged = false
                                    }
                                }
                            }
                        }
                    }
                .drawWithContent {
                    FrameProbe.onDetailDraw()
                    val frame = recordFrame
                    // 3.108.13：录制节流 50ms——原先详情页每画一帧就把
                    // 整页（全屏 112 模糊墙＋列表）重录一遍进玻璃图层，
                    // 滑动时每 3–4 帧就爆掉一帧的预算，Dock 的粒子跟着
                    // 一卡一卡（cheng 录屏实证：滑动时粒子有时丝滑
                    // 有时糊）；玻璃底本身是 75 重模糊，50ms 一录肉眼
                    // 分辨不出，录制开销砍到零头。首帧 lastRecordMs=0
                    // 立即录，不影响打开
                    val nowR = android.os.SystemClock.uptimeMillis()
                    if (frame >= 0 && nowR - lastRecordMs >= 50L) {
                        lastRecordMs = nowR
                        try {
                            val recT0 = System.nanoTime()
                            val cds = this
                            val strip = 240.dp.toPx()
                            val fw = size.width
                            val fh = size.height
                            layer.record(
                                IntSize((fw / 2f).toInt(), (fh / 2f).toInt())
                            ) {
                                scale(0.5f, 0.5f, Offset.Zero) {
                                    clipRect(0f, fh - strip, fw, fh) {
                                        with(cds) { drawContent() }
                                    }
                                }
                            }
                            FrameProbe.onDetailRecord((System.nanoTime() - recT0) / 1_000_000)
                            // 3.108.16 烘焙：带效果图层的成品当场烘进
                            // 无效果图层，Dock 切片之后只贴烘焙层
                            bakedLayer.record(
                                IntSize((fw / 2f).toInt(), (fh / 2f).toInt())
                            ) {
                                drawLayer(layer)
                            }
                            st.bakedReady = true
                        } catch (_: Exception) {
                        }
                    }
                    drawContent()
                }
        ) {
            // —— 模糊墙（打开即整幅在位、无过渡；关闭瞬间撤） ——
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        // 网页 applyDrag：墙和页面一起位移、一起变透明
                        // （同一个 ratio）。3.87.2 时我把网页代码读反了、
                        // 把墙改成全程不透明，下拉就没有网页那种透出
                        // 后面主页的效果——3.87.8 改回跟随 ratioA。
                        // 3.90.12：位移仍在此（Dock 糊底要实时跟随），
                        // 透明改由详情视图的 alpha 承担（见根部注释）
                        translationY = dragA.value
                    }
                    .background(Color(0xFF0C0C0E))
            ) {
                val wallBmp = CoverBitmap(st.wallCover.ifEmpty { st.cover }, full = true)
                if (wallBmp != null && Build.VERSION.SDK_INT >= 31) {
                    Box(Modifier.fillMaxSize().clipToBounds()) {
                        Box(
                            Modifier
                                .align(Alignment.Center)
                                .fillMaxSize(0.2f)
                                .graphicsLayer {
                                    // 3.108.15：墙改小图渲染——内容缩到
                                    // 1/5、模糊半径同步除以 5、图层总缩放
                                    // = 原 1.44/1.32 × 5，几何与糊度与
                                    // 全尺寸渲染等价（112 强模糊下肉眼
                                    // 无差），但模糊要吃的像素量降到约
                                    // 1/25。帧探针实证（3.108.14 日志）：
                                    // 滑动时整页重录回放这堵全屏墙是长帧
                                    // 主源，重活后帧率还会整段锁死在
                                    // ~28fps 十几秒（显示管线被打进低
                                    // 功耗档），触发器都是这堵墙的全
                                    // 尺寸反复渲染
                                    scaleX = 1.44f * 5f
                                    scaleY = 1.32f * 5f
                                    renderEffect = androidx.compose.ui.graphics.BlurEffect(
                                        112f / 5f, 112f / 5f, TileMode.Clamp
                                    )
                                }
                        ) {
                            Image(
                                bitmap = wallBmp.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                                alignment = BiasAlignment(0f, -0.44f),
                                colorFilter = ColorFilter.colorMatrix(
                                    satBrightMatrix(1.45f, 0.58f)
                                )
                            )
                        }
                    }
                }
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.42f)))
            }
            // —— 内容层（开：上移 10%→0＋淡入；关：反向滑出） ——
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationY = (1f - enterT.value) * 0.10f * viewHpx + dragA.value
                        // 3.90.12：ratioA 改由详情视图 alpha 承担
                        alpha = enterA.value
                    }

            ) {
                LazyColumn(
                    state = listState,
                    userScrollEnabled = !dragEngaged,
                    contentPadding = PaddingValues(
                        bottom = 142.dp + navBottom
                    ),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item(key = "hero") {
                        DetailHero(
                            heroH = heroH, safeTop = safeTop, accent = accent,
                            onAction = onAction
                        )
                    }
                    // 网页 .detail-song-list 有 padding-top:4px——播放全部
                    // 按钮到第一首歌封面的间距因此是 36dp，原生漏了这 4dp
                    // 只有 32dp（cheng 实测指出）
                    item(key = "gapTop") {
                        androidx.compose.foundation.layout.Spacer(
                            Modifier.height(4.dp)
                        )
                    }
                    if (st.songs.isEmpty()) {
                        item(key = "tipEmpty") {
                            Box(
                                Modifier.fillMaxWidth()
                                    .padding(
                                        start = 20.dp, end = 20.dp,
                                        top = if (st.loaded) 40.dp else 36.dp,
                                        bottom = if (st.loaded) 40.dp else 36.dp
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                androidx.compose.material3.Text(
                                    text = if (st.loaded) "暂无歌曲" else "加载歌曲…",
                                    style = detailTextStyle(
                                        Color.White.copy(alpha = 0.38f), 13f,
                                        FontWeight.Normal, 18f, align = TextAlign.Center
                                    )
                                )
                            }
                        }
                    } else {
                        itemsIndexed(st.songs, key = { i, _ -> i }) { i, song ->
                            DetailSongRow(i, song, accent, onAction)
                        }
                        if (st.tip.isNotEmpty()) {
                            item(key = "tip") {
                                Box(
                                    Modifier.fillMaxWidth()
                                        .padding(
                                            start = 20.dp, end = 20.dp,
                                            top = 16.dp, bottom = 28.dp
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    androidx.compose.material3.Text(
                                        text = st.tip,
                                        style = detailTextStyle(
                                            Color.White.copy(alpha = 0.38f), 13f,
                                            FontWeight.Normal, 18f, align = TextAlign.Center
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
                // grab 条：36×5 白 28%，top=10+safe-t，随滚动上移（网页原样）
                val scrollOff = if (listState.firstVisibleItemIndex == 0) {
                    with(density) { listState.firstVisibleItemScrollOffset.toDp() }
                } else 400.dp
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = (10.dp + safeTop) - scrollOff)
                        .size(width = 36.dp, height = 5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color.White.copy(alpha = 0.28f))
                )
            }
        }
    }
}

@Composable
private fun DetailHero(
    heroH: androidx.compose.ui.unit.Dp,
    safeTop: androidx.compose.ui.unit.Dp,
    accent: Color,
    onAction: (String, String) -> Unit
) {
    val st = NativeDetailStore
    // 列表左右各有 12dp contentPadding，hero 须出血到页边（网页 hero 无边距）：
    // 用负边距抵消——LazyColumn 的 item 宽 = 内容宽，这里放大到全宽
    Box(
        Modifier
            .fillMaxWidth()
            .height(heroH)
            // 网页 .detail-hero 是 overflow:hidden：封面 scale(1.02) 的
            // 外溢必须裁掉——3.87.2 实测底部漏出一条未渐隐的亮蓝线
            .clipToBounds()
    ) {
        val bmp = CoverBitmap(st.cover, full = true)
        if (bmp != null) {
            // 3.87.3：封面渐隐不用 BlendMode.DstIn——3.87.0-3.87.2 实测
            // 渐隐区里墙透不上来、整片压成黑带（播放全部按钮周围发黑，
            // Melon/综艺两张封面同病、与内容无关，亮度线性滑到纯黑）。
            // 改分带 alpha 直画：42% 前整幅 α=1，其后 288 带按网页 mask
            // 断点插值递减，普通 SrcOver 合成，墙自然透出、无混合模式。
            Canvas(Modifier.fillMaxSize()) {
                val iw = bmp.width.toFloat()
                val ih = bmp.height.toFloat()
                val w = size.width
                val h = size.height
                // object-fit: cover + object-position center 28%
                val s0 = max(w / iw, h / ih)
                var dw = iw * s0
                var dh = ih * s0
                var ox = (w - dw) * 0.5f
                var oy = (h - dh) * 0.28f
                // transform: scale(1.02)，transform-origin center 28%
                val cx = w * 0.5f
                val cy = h * 0.28f
                ox = cx + (ox - cx) * 1.02f
                oy = cy + (oy - cy) * 1.02f
                dw *= 1.02f
                dh *= 1.02f
                val img = bmp.asImageBitmap()
                val cf = ColorFilter.colorMatrix(satBrightMatrix(1.04f, 0.94f))
                fun drawSlice(top: Float, bottom: Float, a: Float) {
                    if (a <= 0.001f) return
                    clipRect(0f, top, w, bottom) {
                        // 3.87.5：源必须是整幅图 → 目标是整幅显示框。
                        // 3.87.3 把「可见窗」当源、整幅框当目标，横向
                        // 多拉了约 13%、封面变形（cheng 量图实锤）
                        drawImage(
                            image = img,
                            srcOffset = IntOffset(0, 0),
                            srcSize = IntSize(bmp.width, bmp.height),
                            dstOffset = IntOffset(ox.toInt(), oy.toInt()),
                            dstSize = IntSize(dw.toInt(), dh.toInt()),
                            alpha = a,
                            colorFilter = cf,
                            filterQuality = FilterQuality.High
                        )
                    }
                }
                drawSlice(0f, h * 0.42f, 1f)
                val stops = listOf(
                    0.42f to 1f, 0.62f to 0.78f, 0.80f to 0.35f,
                    0.92f to 0.08f, 1f to 0f
                )
                fun maskAt(f: Float): Float {
                    for (i in 0 until stops.size - 1) {
                        val (x0, a0) = stops[i]
                        val (x1, a1) = stops[i + 1]
                        if (f <= x1) return a0 + (a1 - a0) * (f - x0) / (x1 - x0)
                    }
                    return 0f
                }
                val bands = 288
                for (i in 0 until bands) {
                    val f0 = 0.42f + 0.58f * i / bands
                    val f1 = 0.42f + 0.58f * (i + 1) / bands
                    drawSlice(h * f0, h * f1, maskAt((f0 + f1) / 2f))
                }
            }
        }
        // veil：顶部压暗渐变
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0f to Color.Black.copy(alpha = 0.36f),
                        0.16f to Color.Black.copy(alpha = 0.08f),
                        0.36f to Color.Transparent
                    )
                )
            )
        )
        // ::after：底部标题区压暗（高 48%，末端归透明）
        Box(
            Modifier.fillMaxSize(fraction = 1f)
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(heroH * 0.48f)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0f to Color.Transparent,
                                0.48f to Color.Black.copy(alpha = 0.28f),
                                0.78f to Color.Black.copy(alpha = 0.22f),
                                1f to Color.Transparent
                            )
                        )
                    )
            )
        }
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = 54.dp + safeTop, start = 20.dp, end = 20.dp, bottom = 22.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Bottom,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            androidx.compose.material3.Text(
                text = st.title,
                style = detailTextStyle(
                    Color.White, 22f, FontWeight.W700, 29.04f,
                    letterSpacing = -0.2f, align = TextAlign.Center,
                    trimBoth = false
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
            if (st.sub.isNotEmpty()) {
                androidx.compose.material3.Text(
                    text = st.sub,
                    style = detailTextStyle(
                        Color.White.copy(alpha = 0.78f), 13f, FontWeight.Normal,
                        18.2f, align = TextAlign.Center, trimBoth = false
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp).fillMaxWidth()
                )
            }
            if (st.desc.isNotEmpty()) {
                androidx.compose.material3.Text(
                    text = st.desc,
                    style = detailTextStyle(
                        Color.White.copy(alpha = 0.52f), 12f, FontWeight.Normal,
                        18.6f, letterSpacing = -0.25f,
                        align = TextAlign.Center, trimBoth = false
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp).fillMaxWidth(0.92f)
                )
            }
            Row(
                Modifier.padding(top = 18.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 喜欢（歌单收藏）：40dp，on 时固定 #FA2D48 填充（网页原值）
                val likeSrc = remember { MutableInteractionSource() }
                val likePressed by likeSrc.collectIsPressedAsState()
                Box(
                    Modifier
                        .size(40.dp)
                        .graphicsLayer {
                            scaleX = if (likePressed) 0.92f else 1f
                            scaleY = if (likePressed) 0.92f else 1f
                            alpha = if (likePressed) 0.9f else 1f
                        }
                        .clickable(interactionSource = likeSrc, indication = null) {
                            onAction("like", "")
                        },
                    contentAlignment = Alignment.Center
                ) {
                    DetailHeart(
                        22.dp,
                        if (st.liked) Color(0xFFFA2D48) else Color.White,
                        filled = st.liked, strokeW = 2f
                    )
                }
                // 播放全部：高 46、min 宽 260、主题色、彩色投影
                val playSrc = remember { MutableInteractionSource() }
                val playPressed by playSrc.collectIsPressedAsState()
                Box(
                    Modifier
                        // 网页 min-width:260px——3.87.0 注释写了、代码漏了，
                        // 实测按钮只有 224dp（网页 259dp），整行都跟着偏
                        .widthIn(min = 260.dp)
                        .height(46.dp)
                        .graphicsLayer {
                            scaleX = if (playPressed) 0.95f else 1f
                            scaleY = if (playPressed) 0.95f else 1f
                            alpha = if (playPressed) 0.9f else 1f
                        }
                        .detailColorShadow(23f, 4f, 14f, accent, 0.35f)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(accent)
                        .clickable(interactionSource = playSrc, indication = null) {
                            onAction("playAll", "")
                        }
                        .padding(horizontal = 72.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DetailPlayIcon(14.dp, Color.White)
                        androidx.compose.material3.Text(
                            text = "播放全部",
                            style = detailTextStyle(
                                Color.White, 15f, FontWeight.W600, 20f
                            )
                        )
                    }
                }
                // 随机播放：40dp 图标钮
                val shSrc = remember { MutableInteractionSource() }
                val shPressed by shSrc.collectIsPressedAsState()
                Box(
                    Modifier
                        .size(40.dp)
                        .graphicsLayer {
                            scaleX = if (shPressed) 0.92f else 1f
                            scaleY = if (shPressed) 0.92f else 1f
                            alpha = if (shPressed) 0.9f else 1f
                        }
                        .clickable(interactionSource = shSrc, indication = null) {
                            onAction("shuffle", "")
                        },
                    contentAlignment = Alignment.Center
                ) {
                    DetailShuffleIcon(20.dp, Color.White)
                }
            }
        }
    }
}

@Composable
private fun DetailSongRow(
    index: Int, song: DetailSong, accent: Color,
    onAction: (String, String) -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    var lastHeartAt by remember { mutableStateOf(0L) }
    val nameColor = if (song.playing) accent else Color.White
    val idxColor = if (song.playing) accent else Color.White.copy(alpha = 0.42f)
    val durColor = if (song.playing) accent.copy(alpha = 0.7f)
    else Color.White.copy(alpha = 0.42f)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(10.dp))
            // 3.89.0：按压改整行淡到 0.72（全 App 歌曲行统一值，网页
            // .detail-song-row:active 同步改）；原先压一层白 0.08 罩是
            // 网页自加、上游没有。长按改弹共用原生卡——原先转发网页
            // openSheet，卡画在 WebView 里被原生详情层压住看不见
            .graphicsLayer { alpha = if (pressed) 0.72f else 1f }
            .pointerInput(index) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onTap = {
                        if (System.currentTimeMillis() - lastHeartAt > 60) {
                            onAction("row", index.toString())
                        }
                    },
                    onLongPress = {
                        if (System.currentTimeMillis() - lastHeartAt > 600) {
                            NativeSongSheetStore.show(
                                liked = song.liked,
                                onPlay = { onAction("row", index.toString()) },
                                onLike = { onAction("rowLike", index.toString()) },
                                onDownload = { onAction("download", index.toString()) }
                            )
                        }
                    }
                )
            }
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        androidx.compose.material3.Text(
            text = (index + 1).toString(),
            style = detailTextStyle(idxColor, 13f, FontWeight.W600, 17f),
            textAlign = TextAlign.Center,
            modifier = Modifier.width(22.dp)
        )
        val bmp = CoverBitmap(song.cover)
        Box(
            Modifier
                .size(48.dp)
                .detailColorShadow(8f, 2f, 8f, Color.Black, 0.25f)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White.copy(alpha = 0.08f))
        ) {
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(), contentDescription = null,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop
                )
            }
        }
        Column(Modifier.weight(1f)) {
            androidx.compose.material3.Text(
                text = song.name,
                style = detailTextStyle(nameColor, 16f, FontWeight.W500, 20.8f),
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            androidx.compose.material3.Text(
                text = if (song.album.isNotEmpty()) {
                    song.artist + " · " + song.album
                } else song.artist,
                style = detailTextStyle(
                    Color.White.copy(alpha = 0.48f), 12f, FontWeight.Normal, 16f
                ),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp)
            )
        }
        // 网页 .detail-song-side：margin-left 4、内部 gap 0——时长盒
        // min-width 36＋左右 padding 4（文字右缘离盒右 4），红心钮 36 贴着。
        // 3.87.0 把时长和红心当行内两个并列项、中间吃了一道 12dp 行间隙，
        // 时长→红心实测 23.7dp、网页约 12dp
        Row(
            Modifier.padding(start = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.material3.Text(
                text = if (song.durSec > 0) {
                    "%d:%02d".format(song.durSec / 60, song.durSec % 60)
                } else "",
                style = detailTextStyle(durColor, 12f, FontWeight.Normal, 16f),
                textAlign = TextAlign.End,
                modifier = Modifier.width(36.dp).padding(horizontal = 4.dp)
            )
            Box(
                Modifier
                    .size(36.dp)
                    .pointerInput(index) {
                        detectTapGestures(
                            onPress = {
                                lastHeartAt = System.currentTimeMillis()
                                tryAwaitRelease()
                            },
                            onTap = { onAction("rowLike", index.toString()) }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                DetailHeart(
                    20.dp,
                    if (song.liked) accent else Color.White.copy(alpha = 0.42f),
                    filled = song.liked, strokeW = 2.15f
                )
            }
        }
    }
}
