// NativePlayer.kt — 逐面原生化二期:播放页全复刻(3.84.0;3.84.1 按
// cheng 截图对照批次对齐:工具格 (100%-6)/5.28、图标 24/描边 2.15/
// 透明色、卡圆角 18、背景换网页原图模糊、整列按网页间距重排、
// 控制键 56/40 分大小号;3.84.2 修背景糊度(中间图 72→20px)+
// 亮度矩阵只乘对角发灰的 bug)。
// 氛围底+明暗自适应(网页取色算法)+标题/歌手+原封面+译+整行歌词+
// 歌曲故事/喜欢/评论+四种进度样式(orbit 星轨/heart 心跳波/bar/glow,
// 跟随网页 aq_np_seek)+模式/上下首/播放/队列+工具卡全套(倍速/定时
// 原生直改;音质/海报/漫游/弹幕/音效/封面/跟唱/切源切网页播放页执行,
// 网页 1_179 的 __aqPlayerCmd tool:*)+网页版入口。
// 状态读脑 playerUiSnapshot(标题/封面/播放/进度锚点/时长/模式/倍速);
// 歌词与喜欢由网页 __aqPlayerPush 经 postPlayerData 推(壳开页后 2 秒轮询要)。
// 开合=弹簧整页平移(Compose 合成器执行,不是 WebView 的 JS 动画,不受
// 1_173/1_174 那条结案影响);顶部区可下拉关闭,松手弹簧吸附。
package com.suantangyu.player

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Canvas as GraphicsCanvas
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Density
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

data class PlayerWord(val t: Long, val e: Long, val x: String)

data class PlayerLine(
    val t: Long, val x: String, val tr: String = "",
    val w: List<PlayerWord> = emptyList()
)

object NativePlayerStore {
    var visible by mutableStateOf(false)
    var hideSignal by mutableStateOf(0)
    var title by mutableStateOf("")
    var artist by mutableStateOf("")
    var cover by mutableStateOf("")
    var quality by mutableStateOf("")
    var fav by mutableStateOf(false)
    var lyrics by mutableStateOf<List<PlayerLine>>(emptyList())
    var playing by mutableStateOf(false)
    var mode by mutableStateOf("list")
    var rate by mutableStateOf(1f)
    var anchorPosMs by mutableStateOf(0L)
    var anchorAtMs by mutableStateOf(0L)
    var durMs by mutableStateOf(0L)
    var sleepLabel by mutableStateOf("定时")
    var pageDark by mutableStateOf(false)
    var npAccent by mutableStateOf(Color(0xFFB83A4E))
    var seekStyle by mutableStateOf("orbit")
    var storyOn by mutableStateOf(false)
    var commentOn by mutableStateOf(true)
    var dmOn by mutableStateOf(false)
    var songKey by mutableStateOf("")
    var ktvOn by mutableStateOf(false)
    var lyricsFull by mutableStateOf(false)
    var npStyle by mutableStateOf("classic")
    var transOn by mutableStateOf(false)
    var composeBeat by mutableStateOf(0)
    var accent by mutableStateOf(Color(0xFFE4002B))

    fun livePosMs(): Long {
        var p = anchorPosMs
        if (playing && anchorAtMs > 0) {
            p += ((SystemClock.elapsedRealtime() - anchorAtMs) * rate).toLong()
        }
        if (durMs > 0) p = p.coerceIn(0, durMs)
        return maxOf(0, p)
    }
}

private const val P_PLAY = "M8 5v14l11-7z"
private const val P_PAUSE = "M6 5h4v14H6zM14 5h4v14h-4z"
private const val P_PREV = "M6 6h2v12H6zm3.5 6l8.5 6V6z"
private const val P_NEXT = "M6 18l8.5-6L6 6v12zM16 6h2v12h-2z"
private const val P_REPEAT = "M7 7h10v3l4-4-4-4v3H5v6h2V7zm10 10H7v-3l-4 4 4 4v-3h12v-6h-2v4z"
private const val P_SHUFFLE =
    "M10.59 9.17L5.41 4 4 5.41l5.17 5.17 1.42-1.41zM14.5 4l2.04 2.04L4 18.59 5.41 20 17.96 7.46 20 9.5V4h-5.5zm.33 9.83l-1.41 1.41 3.13 3.13L14.5 20H20v-5.5l-2.04 2.04-3.13-3.13z"
private const val P_HEART =
    "M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.6l-1-1a5.5 5.5 0 0 0-7.8 7.8l1 1L12 21l7.8-7.6 1-1a5.5 5.5 0 0 0 0-7.8z"
private const val P_COMMENT =
    "M21 11.5a8.38 8.38 0 0 1-.9 3.8 8.5 8.5 0 0 1-7.6 4.7 8.38 8.38 0 0 1-3.8-.9L3 21l1.9-5.7a8.38 8.38 0 0 1-.9-3.8 8.5 8.5 0 0 1 4.7-7.6 8.38 8.38 0 0 1 3.8-.9h.5a8.48 8.48 0 0 1 8 8v.5z M8.3 10.2h7.4 M8.3 13.6h4.6"
private const val P_LIST = "M3 13h2v-2H3v2zm0 4h2v-2H3v2zm0-8h2V7H3v2zm4 4h14v-2H7v2zm0 4h14v-2H7v2zM7 7v2h14V7H7z"
private const val P_MOON = "M21 14.3A8.5 8.5 0 1 1 9.7 3 7 7 0 0 0 21 14.3z"
private const val P_GRID = "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z"

@Composable
private fun SvgIcon(pathData: String, size: Dp, color: Color, modifier: Modifier = Modifier) {
    // 缩放必须预先烘进路径坐标:drawContext.transform.scale 的支点是画布
    // 中心,24 单位的小路径会被整体推出画布外——3.82.0/3.82.1 真机所有
    // 图标 invisible 的真凶(文字/图片/色块不走这条路,故只有图标全灭)
    val density = LocalDensity.current
    val px = with(density) { size.toPx() }
    val path: Path = remember(pathData, px) {
        val p = PathParser().parsePathString(pathData).toPath()
        val m = Matrix()
        m.scale(px / 24f, px / 24f)
        p.transform(m)
        p
    }
    Canvas(modifier.size(size)) { drawPath(path, color) }
}

@Composable
private fun SvgIconStroke(pathData: String, size: Dp, color: Color, strokeDp: Dp) {
    val density = LocalDensity.current
    val px = with(density) { size.toPx() }
    val path: Path = remember(pathData, px) {
        val p = PathParser().parsePathString(pathData).toPath()
        val m = Matrix()
        m.scale(px / 24f, px / 24f)
        p.transform(m)
        p
    }
    Canvas(Modifier.size(size)) {
        drawPath(
            path, color,
            style = Stroke(
                width = strokeDp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round
            )
        )
    }
}

// 3.95.0 跟唱逐字（照网页 buildWordFrames/applyKtvWordMasks 语义）：
// 每字按 [t,e] 算进度、ease-out 1-(1-p)^1.35；≥0.998 已唱（亮色），
// 0.002~0.998 当前字（亮色横扫：同文覆层只亮当前字、按字形路径∩
// 进度竖线裁切，等效网页 --w-prog 渐变）；其余暗色（网页 --ly-dim：
// 亮字页 base×0.34、暗字页 base×0.30）
// 十三期：去 private 供海报卡复用；maxLines 供卡里单行截断（播放页默认不限）
@Composable
fun KtvWordsText(
    line: PlayerLine, posMs: Long, sizeSp: Float, lyOn: Color, dim: Color,
    alignLeft: Boolean = false, maxLines: Int = Int.MAX_VALUE
) {
    val words = line.w
    val progs = FloatArray(words.size)
    var cur = -1
    for (i in words.indices) {
        val w = words[i]
        val dur = (w.e - w.t).coerceAtLeast(1L)
        val raw = ((posMs - w.t).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
        val p = when {
            raw <= 0f -> 0f
            raw >= 1f -> 1f
            else -> 1f - (1f - raw).pow(1.35f)
        }
        progs[i] = p
        if (p > 0.002f && p < 0.998f && cur < 0) cur = i
    }
    val style = androidx.compose.ui.text.TextStyle(
        fontSize = sizeSp.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.03f * sizeSp).sp,
        lineHeight = (sizeSp * 1.4f).sp,
        textAlign = if (alignLeft) TextAlign.Start else TextAlign.Center
    )
    val baseAnn = androidx.compose.ui.text.AnnotatedString.Builder().apply {
        words.forEachIndexed { i, w ->
            pushStyle(
                androidx.compose.ui.text.SpanStyle(
                    color = if (progs[i] >= 0.998f) lyOn else dim
                )
            )
            append(w.x)
            pop()
        }
    }.toAnnotatedString()
    // 十五期修闪退：layout 必须按行记。旧版 remember 不带键，切行后
    // 先拿上一行的排版算扫字范围，新行更长时 getPathForRange 越界崩
    // （End(17) out of range [0..14)，海报卡跟唱切歌实测）
    var layout by remember(line) { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    Box(Modifier.fillMaxWidth()) {
        Text(
            baseAnn, style = style, modifier = Modifier.fillMaxWidth(),
            maxLines = maxLines, overflow = TextOverflow.Ellipsis,
            onTextLayout = { layout = it }
        )
        val lr = layout
        var start = 0
        if (cur >= 0) for (i in 0 until cur) start += words[i].x.length
        val end = if (cur >= 0) start + words[cur].x.length else 0
        // 保险：范围超出排版文本长度就不画覆层（截断/切行竞态都不崩）
        if (cur >= 0 && lr != null && end <= lr.layoutInput.text.length && start < end) {
            val path = lr.getPathForRange(start, end)
            val firstBox = lr.getBoundingBox(start)
            val lastBox = lr.getBoundingBox(end - 1)
            val sweepX = firstBox.left + progs[cur] * (lastBox.right - firstBox.left)
            val overAnn = androidx.compose.ui.text.AnnotatedString.Builder().apply {
                words.forEachIndexed { i, w ->
                    pushStyle(
                        androidx.compose.ui.text.SpanStyle(
                            color = if (i == cur) lyOn else Color.Transparent
                        )
                    )
                    append(w.x)
                    pop()
                }
            }.toAnnotatedString()
            Text(
                overAnn, style = style,
                maxLines = maxLines, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().drawWithContent {
                    val cds = this
                    clipPath(path) {
                        clipRect(right = sweepX) { with(cds) { drawContent() } }
                    }
                }
            )
        }
    }
}

// 3.95.0 跟唱整句渐变兜底（无逐字帧时，照网页 .ly.on 的 --ly-prog
// 渐变：亮色 0→prog-6%、prog 处混色 60/40、prog+10% 转暗）
@Composable
fun KtvSweepText(
    line: PlayerLine, nextT: Long, posMs: Long, sizeSp: Float,
    lyOn: Color, dim: Color, alignLeft: Boolean = false,
    maxLines: Int = Int.MAX_VALUE
) {
    val span = (nextT - line.t).coerceAtLeast(1L)
    val prog = ((posMs - line.t).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    var wPx by remember { mutableStateOf(0f) }
    val brush = if (wPx > 0f) Brush.linearGradient(
        colorStops = arrayOf(
            0f to lyOn,
            maxOf(0f, prog - 0.06f) to lyOn,
            prog to androidx.compose.ui.graphics.lerp(lyOn, dim, 0.4f),
            minOf(1f, prog + 0.10f) to dim,
            1f to dim
        ),
        start = Offset(0f, 0f), end = Offset(wPx, 0f)
    ) else androidx.compose.ui.graphics.SolidColor(dim)
    Text(
        line.x,
        style = androidx.compose.ui.text.TextStyle(
            brush = brush,
            fontSize = sizeSp.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.03f * sizeSp).sp,
            lineHeight = (sizeSp * 1.4f).sp,
            textAlign = if (alignLeft) TextAlign.Start else TextAlign.Center
        ),
        modifier = Modifier.fillMaxWidth(),
        maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        onTextLayout = { wPx = it.size.width.toFloat() }
    )
}

// 播放页歌词行(3.84.24 照网页 .ly 三档复刻):当前 22px/800、相邻
// 15px、远行 14px;远行带 0.5px 模糊与 0.94 缩放、相邻 0.97;字号用
// 网页同款弹簧曲线 .28s 涨落、颜色 .25s 过渡;长行换行不截断;
// 开译时主行下跟 12px 译文行(网页 .ly-trans)。
// 3.84.34 行槽回到网页 .ly 的档位真高:当前 padding 8+字 22*1.4=
// 46.8、相邻 7+21=35、远行 7+19.6=33.6——网页行距本就不均匀:
// 内距(当前↔相邻)40.9、外距(相邻↔远行)34.3。3.84.32 曾改统一
// 41dp 固定槽治回跳,回跳是治住了,但行距被抹成均匀 41,cheng
// 对照截图指出间距不对(实测 App 外距 4.4% vs 网页 3.7%)。回跳
// 的根源是旧滚动 animateScrollToItem 反复锚定,3.84.32 已换
// animateScrollBy 定距滑行、与字号动画同期进行,档位高差造成
// 的位移和网页 smooth 滚动一样并进滑行里、落定不再二次跳
@Composable
private fun PlayerLyricLine(
    line: PlayerLine, tier: Int, lyOn: Color, base: Color,
    darkUi: Boolean, showTr: Boolean, onClick: () -> Unit,
    ktvOn: Boolean = false,
    ktvPos: androidx.compose.runtime.State<Long>? = null,
    nextT: Long = 0L,
    alignLeft: Boolean = false
) {
    val targetSize = when (tier) { 2 -> 22f; 1 -> 15f; else -> 14f }
    val animSize by animateFloatAsState(
        targetSize,
        tween(280, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)),
        label = "lySize"
    )
    // 三档颜色照网页级联终局(3.84.36):网页 .ly 的颜色 alpha 还要
    // 再乘元素 opacity——near:色 .55(白字版 .58)×opacity .8≈.44/.46;
    // far:色 .32×opacity .4≈.128。旧版只抄了个大概(near .75/far
    // .42),实测 App 相邻行比网页深约一倍、远行深约三倍(cheng
    // 2026-11-28 截图指认「字体颜色不对、远行效果不对」)
    val targetColor = when (tier) {
        2 -> lyOn
        1 -> base.copy(alpha = if (darkUi) 0.44f else 0.46f)
        else -> base.copy(alpha = 0.128f)
    }
    // -711：沉浸（alignLeft）高亮颜色直接切、不渐变，免换行先闪白字；
    // 经典保持 250ms 渐变不动（cheng 定）
    val animColorState by animateColorAsState(targetColor, tween(250), label = "lyColor")
    val animColor = if (alignLeft) targetColor else animColorState
    val targetScale = when (tier) { 2 -> 1f; 1 -> 0.97f; else -> 0.94f }
    val animScale by animateFloatAsState(targetScale, tween(250), label = "lyScale")
    Column(
        Modifier.fillMaxWidth()
            .aqClickable(1f, 0.72f) { onClick() }
            .padding(horizontal = 12.dp, vertical = if (tier == 2) 8.dp else 7.dp)
            .graphicsLayer { scaleX = animScale; scaleY = animScale }
            .then(if (tier == 0) Modifier.blur(0.5.dp) else Modifier),
        horizontalAlignment = if (alignLeft) Alignment.Start else Alignment.CenterHorizontally
    ) {
        if (tier == 2 && ktvOn && line.w.isNotEmpty()) {
            KtvWordsText(
                line, ktvPos?.value ?: line.t, animSize, lyOn,
                base.copy(alpha = if (darkUi) 0.34f else 0.30f), alignLeft
            )
        } else if (tier == 2 && ktvOn) {
            KtvSweepText(
                line, nextT, ktvPos?.value ?: line.t, animSize, lyOn,
                base.copy(alpha = if (darkUi) 0.34f else 0.30f), alignLeft
            )
        } else {
            Text(
                line.x,
                color = animColor,
                fontSize = animSize.sp,
                fontWeight = if (tier == 2) FontWeight.ExtraBold else FontWeight.Medium,
                // 网页：高亮行 .ly.on 专项 -0.03em、其余行全局 -0.01em
                letterSpacing = if (tier == 2) (-0.03f * animSize).sp else (-0.01f * animSize).sp,
                lineHeight = (animSize * 1.4f).sp,
                textAlign = if (alignLeft) TextAlign.Start else TextAlign.Center
            )
        }
        if (showTr && line.tr.isNotEmpty()) {
            Text(
                line.tr,
                color = base.copy(alpha = 0.45f),
                fontSize = 12.sp,
                letterSpacing = (-0.12).sp,
                lineHeight = 16.8.sp,
                textAlign = if (alignLeft) TextAlign.Start else TextAlign.Center,
                modifier = Modifier.padding(top = 1.dp)
            )
        }
    }
}

// 网页版 #npWave 的 42 根预设高度(heart 样式),逐值照搬
// 网页 npWave 48 根:高度% / 左间距 / 是否 gap(小点)
private val WAVE_BARS = arrayOf(
    intArrayOf(44,6,0), intArrayOf(99,4,0), intArrayOf(70,4,0), intArrayOf(47,2,0),
    intArrayOf(11,4,0), intArrayOf(20,4,0), intArrayOf(39,3,0), intArrayOf(75,5,0),
    intArrayOf(18,3,0), intArrayOf(32,6,0), intArrayOf(70,3,0), intArrayOf(6,9,1),
    intArrayOf(30,4,0), intArrayOf(99,4,0), intArrayOf(95,5,0), intArrayOf(44,3,0),
    intArrayOf(100,4,0), intArrayOf(28,5,0), intArrayOf(32,8,0), intArrayOf(6,12,1),
    intArrayOf(65,4,0), intArrayOf(6,7,1), intArrayOf(66,6,0), intArrayOf(73,3,0),
    intArrayOf(48,5,0), intArrayOf(77,4,0), intArrayOf(82,2,0), intArrayOf(19,4,0),
    intArrayOf(67,3,0), intArrayOf(66,5,0), intArrayOf(67,8,0), intArrayOf(29,8,0),
    intArrayOf(6,11,1), intArrayOf(44,3,0), intArrayOf(97,2,0), intArrayOf(67,3,0),
    intArrayOf(6,10,1), intArrayOf(28,2,0), intArrayOf(19,5,0), intArrayOf(58,3,0),
    intArrayOf(6,4,1), intArrayOf(72,3,0), intArrayOf(15,6,0), intArrayOf(76,8,0),
    intArrayOf(43,5,0), intArrayOf(19,6,0), intArrayOf(33,3,0), intArrayOf(40,8,0)
)

// 音效原生面板(照网页 openEqPop:六预设 默认/流行/摇滚/古典/舞曲/民谣,
// 默认=关均衡器回原声;其余先开均衡器再按设备预设或自调曲线落段)
private fun eqReadState(ctx: android.content.Context): JSONObject {
    return try {
        val f = java.io.File(ctx.filesDir, "eq_state.json")
        if (!f.exists()) JSONObject("{\"available\":false}") else JSONObject(f.readText(Charsets.UTF_8))
    } catch (_: Exception) { JSONObject("{\"available\":false}") }
}
private fun eqSend(ctx: android.content.Context, json: String) {
    try {
        ctx.startService(Intent(ctx, KeepAliveService::class.java).apply {
            action = KeepAliveService.ACTION_BRAIN_CMD
            putExtra("cmd", "eq"); putExtra("json", json)
        })
    } catch (_: Exception) {}
}
private fun eqPresetIdx(presets: List<String>, tok: String, std: Int): Int {
    val keys = presets.map { it.lowercase().replace(Regex("[^a-z]+"), " ").trim().replace(Regex("\\s+"), " ") }
    for (i in keys.indices) if (keys[i].contains(tok)) return i
    return if (std < keys.size) std else -1
}

// conic 彩环一段段画(照网页 conic-gradient 色标,预乘色插值);
// 只在预渲染成图时跑一次,平时转图不重画——逐帧重画 720 段拖累列表滑动
private fun DrawScope.conicArc(radius: Float, width: Float, fromDeg: Float, opacity: Float,
                               stops: List<Pair<Float, Color>>) {
    val c = center
    val steps = 720
    for (i in 0 until steps) {
        val deg = i * 360f / steps
        var col = stops.last().second
        for (j in 0 until stops.size - 1) {
            val (d0, c0) = stops[j]; val (d1, c1) = stops[j + 1]
            if (deg >= d0 && deg <= d1) {
                val t = if (d1 > d0) (deg - d0) / (d1 - d0) else 0f
                // CSS 渐变按预乘色插值:透明端不发黑,照此算
                val a = c0.alpha + (c1.alpha - c0.alpha) * t
                fun ch(x0: Float, x1: Float) = if (a > 0.001f)
                    (x0 * c0.alpha + (x1 * c1.alpha - x0 * c0.alpha) * t) / a else 0f
                col = Color(ch(c0.red, c1.red), ch(c0.green, c1.green), ch(c0.blue, c1.blue), a); break
            }
        }
        if (col.alpha <= 0.001f) continue
        drawArc(
            col.copy(alpha = col.alpha * opacity),
            startAngle = fromDeg + deg - 90f, sweepAngle = 360f / steps + 0.5f,
            useCenter = false,
            topLeft = Offset(c.x - radius, c.y - radius),
            size = Size(radius * 2, radius * 2),
            style = Stroke(width = width, cap = StrokeCap.Butt)
        )
    }
}

// 把彩环预渲染成一张图,之后 graphicsLayer 转图(显卡的活,几乎不费劲)
private fun renderRingBitmap(sizeDp: Dp, density: Density, draw: DrawScope.() -> Unit): ImageBitmap {
    val px = (sizeDp.value * density.density).roundToInt().coerceAtLeast(1)
    val img = ImageBitmap(px, px)
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, GraphicsCanvas(img),
        Size(px.toFloat(), px.toFloat())) { draw() }
    return img
}

// 封面转动角度存页面外:播放页关掉整页拆掉,角度留着——
// 从迷你条进/切后台回来都接着转,不再从 0 开始(cheng 2026-12-12 定)
private object CoverAngleState {
    var angle by mutableStateOf(0f)
}

// 封面六款(照网页 .cs-stage CSS 数值):orig/vinyl/polaroid/sleeve/halo/holo
@Composable
private fun CoverArt(style: String, bmp: Bitmap?, title: String, playing: Boolean, accent: Color, artSize: androidx.compose.ui.unit.Dp) {
    var angle by CoverAngleState::angle
    LaunchedEffect(playing, style) {
        if (!playing) return@LaunchedEffect
        var last = 0L
        while (true) {
            // 八期：开墙下层暂停画面，角度冻结、关墙接着转（dt 钳制防跳）
            if (awaitPosterUnderVisible()) last = 0L
            withFrameMillis { ts ->
                if (last == 0L) last = ts
                val rawDt = (ts - last) / 1000f; last = ts
                // 间隔太久(切后台回来)第一帧不补跳,原地接着转;
                // 掉帧最多补 20ms 的量,免得封面顿一下跳过去
                val dt = if (rawDt > 0.05f) 0f else rawDt.coerceIn(0f, 0.02f)
                val period = if (style == "holo") 18f else 16f
                angle = (angle + dt * 360f / period) % 360f
            }
        }
    }
    @Composable
    fun Art(mod: Modifier, corner: androidx.compose.ui.unit.Dp = 16.dp) {
        Box(mod.clip(RoundedCornerShape(corner)).background(Color(0xFF2A2A2E))) {
            if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
    @Composable
    fun Grooves(mod: Modifier) {
        Canvas(mod) {
            val r = size.minDimension / 2f
            drawCircle(
                Brush.radialGradient(
                    0f to Color.Transparent, 0.32f to Color.Transparent,
                    0.335f to Color(0xFF09090B).copy(alpha = 0.985f), 1f to Color(0xFF09090B).copy(alpha = 0.985f),
                    center = center, radius = r
                ), radius = r, center = center
            )
            var rr = r * 0.36f
            while (rr < r) {
                drawCircle(Color.White.copy(alpha = 0.07f), radius = rr, center = center, style = Stroke(width = 1.dp.toPx()))
                rr += 4.dp.toPx()
            }
            drawCircle(
                Brush.radialGradient(
                    0f to Color.White.copy(alpha = 0.16f), 0.42f to Color.Transparent,
                    center = Offset(size.width * 0.32f, size.height * 0.28f), radius = r
                ), radius = r, center = center
            )
        }
    }
    when (style) {
        "vinyl" -> Box(Modifier.size(artSize).graphicsLayer { rotationZ = angle }) {
            Art(Modifier.fillMaxSize(), artSize / 2)
            Grooves(Modifier.fillMaxSize().clip(CircleShape))
            Box(
                Modifier.size(26.dp).align(Alignment.Center).clip(CircleShape)
                    .background(Color(0xFFF5F5F7))
                    .drawBehind {
                        drawCircle(Color(0xFFD9D9DF), radius = size.minDimension / 2f - 2.5.dp.toPx(), style = Stroke(width = 5.dp.toPx()))
                    }
            )
        }
        "polaroid" -> Box(
            Modifier.width(artSize).height(artSize * 4.72f / 4f)
                .graphicsLayer { rotationZ = -2.4f }
                .clip(RoundedCornerShape(6.dp)).background(Color(0xFFFDFDFA))
                .padding(start = 13.dp, end = 13.dp, top = 13.dp, bottom = 48.dp)
        ) {
            Art(Modifier.fillMaxSize(), 2.dp)
            Text(
                title, color = Color(0xFF3A3A3C), fontSize = 15.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.BottomCenter).offset(y = 37.dp).padding(horizontal = 20.dp)
            )
        }
        "sleeve" -> {
            val slide by animateFloatAsState(if (playing) 1f else 0f, tween(600), label = "sleeve")
            Box(Modifier.size(artSize)) {
                Box(
                    Modifier.size(artSize * 0.72f)
                        .offset(x = artSize * (0.14f + 0.22f * slide), y = artSize * (0.14f - 0.01f * slide))
                        .clip(CircleShape).background(Color(0xFF101012))
                ) { Grooves(Modifier.fillMaxSize()) }
                Art(
                    Modifier.size(artSize * 0.82f)
                        .offset(x = artSize * 0.09f * (1f - slide), y = artSize * 0.09f),
                    16.dp
                )
            }
        }
        // 光环:盘面缩小20,加上光圈总直径=artSize+36(约332);彩环预渲染转图
        "halo" -> Box(Modifier.size(artSize), contentAlignment = Alignment.Center) {
            Box(Modifier.size(artSize - 20.dp).graphicsLayer { rotationZ = angle }) {
                Art(Modifier.fillMaxSize(), artSize / 2)
            }
            val density = LocalDensity.current
            val ringD = artSize + 52.dp
            val tr = Color.Transparent
            // ::before inset:-5(相对 ring 的 -12)=盘外17,环宽2.5~3,4s,opacity.88;
            // 辉光(box-shadow 盘外12一圈)同图,同心圆转起来看不出
            val beforeBmp = remember(artSize, accent, density.density) {
                renderRingBitmap(ringD, density) {
                    val c = center; val r0 = (artSize - 20.dp).toPx() / 2f
                    for (i in 0 until 12) {
                        drawCircle(accent.copy(alpha = 0.16f * (1f - i / 12f) / 3f),
                            radius = r0 + 12.dp.toPx() + i * 2.dp.toPx(), center = c,
                            style = Stroke(width = 2.dp.toPx()))
                    }
                    conicArc(r0 + 17.dp.toPx() - 1.4.dp.toPx(), 2.75.dp.toPx(), 0f, 0.88f, listOf(
                        0f to tr, 250f to tr, 270f to accent.copy(alpha = 0.20f), 305f to accent,
                        328f to Color.White.copy(alpha = 0.7f), 348f to accent, 360f to tr))
                }
            }
            // ::after inset:-16=盘外28,环宽1.5~2,8s反转,opacity.4,from 180deg
            val afterBmp = remember(artSize, accent, density.density) {
                renderRingBitmap(ringD, density) {
                    val r0 = (artSize - 20.dp).toPx() / 2f
                    conicArc(r0 + 28.dp.toPx() - 0.9.dp.toPx(), 1.75.dp.toPx(), 180f, 0.4f, listOf(
                        0f to tr, 290f to tr, 310f to accent.copy(alpha = 0.28f),
                        330f to accent.copy(alpha = 0.45f), 360f to tr))
                }
            }
            Image(beforeBmp, null, Modifier.requiredSize(ringD).graphicsLayer { rotationZ = angle * 4f })
            Image(afterBmp, null, Modifier.requiredSize(ringD).graphicsLayer { rotationZ = -angle * 2f })
        }
        "holo" -> Box(Modifier.size(artSize)) {
            // 盘面(不裁外圈:光圈在盘外18)
            Box(Modifier.fillMaxSize().clip(CircleShape)
                .background(Brush.radialGradient(listOf(Color(0xFF14141C), Color(0xFF0A0A10)))))
            Box(
                Modifier.size(artSize * 0.86f).align(Alignment.Center)
                    .graphicsLayer { rotationZ = angle }
            ) { Art(Modifier.fillMaxSize(), artSize / 2) }
            // 彩虹环+内圈弧预渲染转图(整圈有色,逐帧重画约860段太贵)
            val density = LocalDensity.current
            val ringD = artSize + 40.dp
            val tr = Color.Transparent
            // .cs-holo-ring inset:-18,环宽2~3,6s,opacity.95,色标照网页
            val ringBmp = remember(artSize, accent, density.density) {
                renderRingBitmap(ringD, density) {
                    val r0 = artSize.toPx() / 2f
                    conicArc(r0 + 18.dp.toPx() - 1.25.dp.toPx(), 2.5.dp.toPx(), 0f, 0.95f, listOf(
                        0f to tr, 40f to accent.copy(alpha = 0.55f), 80f to Color(0xFF78DCFF).copy(alpha = 0.5f),
                        130f to Color(0xFFFF78DC).copy(alpha = 0.45f), 180f to tr,
                        230f to Color(0xFFB48CFF).copy(alpha = 0.5f), 280f to Color(0xFF50DCC8).copy(alpha = 0.45f), 360f to tr))
                }
            }
            // ::after inset:6(相对 ring)=盘外12,环宽1~1.5,10s反转,opacity.7,from 180
            val innerBmp = remember(artSize, density.density) {
                renderRingBitmap(ringD, density) {
                    val r0 = artSize.toPx() / 2f
                    conicArc(r0 + 12.dp.toPx() - 0.6.dp.toPx(), 1.25.dp.toPx(), 180f, 0.7f, listOf(
                        0f to tr, 260f to tr, 300f to Color.White.copy(alpha = 0.55f), 340f to tr, 360f to tr))
                }
            }
            Image(ringBmp, null, Modifier.requiredSize(ringD).align(Alignment.Center)
                .graphicsLayer { rotationZ = angle * 3f })
            Image(innerBmp, null, Modifier.requiredSize(ringD).align(Alignment.Center)
                .graphicsLayer { rotationZ = -angle * 1.8f })
            Canvas(Modifier.fillMaxSize()) {
                val c = center; val r0 = size.minDimension / 2f
                // .cs-holo-scan inset:-4,3.6s ease-in-out 上下扫,色标照网页
                val ph = ((angle / 360f * 18f / 3.6f) % 1f)
                val tri = if (ph < 0.5f) ph * 2f else (1f - ph) * 2f
                val ease = tri * tri * (3f - 2f * tri)
                val scanR = r0 + 4.dp.toPx()
                val bandY = c.y + (0.5f - ease) * scanR * 4.32f // 照网页 background-position -40%->140% 的行程
                clipPath(androidx.compose.ui.graphics.Path().apply {
                    addOval(androidx.compose.ui.geometry.Rect(c.x - scanR, c.y - scanR, c.x + scanR, c.y + scanR))
                }) {
                    drawRect(
                        Brush.verticalGradient(
                            0f to tr, 0.23f to Color(0xFF78DCFF).copy(alpha = 0.02f),
                            0.46f to Color(0xFF78DCFF).copy(alpha = 0.08f),
                            0.48f to Color.White.copy(alpha = 0.11f),
                            0.5f to Color.White.copy(alpha = 0.14f),
                            0.52f to accent.copy(alpha = 0.12f),
                            0.54f to accent.copy(alpha = 0.10f),
                            0.77f to accent.copy(alpha = 0.025f), 1f to tr,
                            startY = bandY - scanR * 2.2f, endY = bandY + scanR * 2.2f),
                        topLeft = Offset(c.x - scanR, c.y - scanR),
                        size = androidx.compose.ui.geometry.Size(scanR * 2, scanR * 2),
                        alpha = 0.35f + 0.4f * ease,
                        blendMode = androidx.compose.ui.graphics.BlendMode.Screen)
                }
            }
        }
        else -> Box(Modifier.size(artSize)) {
            Box(
                Modifier.fillMaxSize().drawBehind {
                    val paint = android.graphics.Paint().apply {
                        color = android.graphics.Color.argb(54, 0, 0, 0)
                        maskFilter = android.graphics.BlurMaskFilter(24.dp.toPx(), android.graphics.BlurMaskFilter.Blur.NORMAL)
                    }
                    drawContext.canvas.nativeCanvas.drawRoundRect(0f, 6.dp.toPx(), size.width, size.height + 6.dp.toPx(), 16.dp.toPx(), 16.dp.toPx(), paint)
                }
            )
            Art(Modifier.fillMaxSize(), 16.dp)
        }
    }
}

// -611:歌词区自己读进度 State,当前行只在歌词区内算、只刷歌词区。
// 根部只传 State 对象,不读值。
@Composable
private fun LyricsListContent(
    posState: State<Long>,
    lines: List<PlayerLine>,
    lyOn: Color, base: Color, darkUi: Boolean, accent: Color,
    transOn: Boolean, ktvOn: Boolean,
    ktvPos: State<Long>, emptyFg: Color, dimFg: Color,
    onSeek: (Long) -> Unit, onTool: (String) -> Unit,
    full: Boolean = false, onToggleFull: () -> Unit = {},
    alignLeft: Boolean = false
) {
    val curIdx = remember(posState.value, lines) {
        var idx = -1
        for (i in lines.indices) {
            if (lines[i].t <= posState.value) idx = i else break
        }
        idx
    }
            if (lines.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("暂无歌词", color = emptyFg, fontSize = 14.sp, letterSpacing = (-0.14).sp)
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                val listState = rememberLazyListState()
                var holdUntil by remember { mutableStateOf(0L) }
                val lyCenterShiftPx = with(LocalDensity.current) { 6.dp.roundToPx() }
                // 手动滚动后 3 秒不抢(3.84.35):旧版盯 isScrollInProgress,
                // 但程序自己的居中滚动也算 scrolling——一滚动就把
                // holdUntil 顶到 +3 秒,歌词换行间隔短于 3 秒时下一行
                // 的居中被自己堵死,当前行停在 +1 槽位不归位(cheng
                // 录屏实锤:《向山河》约 2 秒一行,「只知道还要向前」
                // 停在 66.1% 而非中心 63%)。改盯 interactionSource
                // 的 DragInteraction:只有用户真的拖动才 hold,拖完
                // (Stop/Cancel)再续 3 秒
                LaunchedEffect(listState) {
                    listState.interactionSource.interactions.collect { interaction ->
                        if (interaction is DragInteraction.Start ||
                            interaction is DragInteraction.Stop ||
                            interaction is DragInteraction.Cancel
                        ) {
                            holdUntil = SystemClock.elapsedRealtime() + 3000
                        }
                    }
                }
                var prevFull by remember { mutableStateOf(full) }
                LaunchedEffect(curIdx, full) {
                    val toggled = prevFull != full
                    prevFull = full
                    if (curIdx >= 0 && (toggled || SystemClock.elapsedRealtime() > holdUntil)) {
                        try {
                            // 对齐网页版(3.84.32):网页 syncLyrics 把当前行
                            // 滚到歌词框正中(行中心对框中心、smooth 滚动)。
                            // 旧公式 -0.42*vh+150 实测落在歌词区约 1/4 处,
                            // 当前行比网页高约 6% 屏高(上方只露 1 行、网页
                            // 露 2 行)。改按 layoutInfo 实测偏差居中:目标行
                            // 在视口内就 animateScrollBy 一次滑到正中(300ms
                            // 缓动);不在视口内(远跳/点行跳播)先 scrollToItem
                            // 拉进视口再居中。行槽已固定高,途中行高不变,
                            // 不再有落定后的反向小跳
                            val vh = listState.layoutInfo.viewportSize.height
                            if (vh > 0) {
                                var item = listState.layoutInfo.visibleItemsInfo
                                    .firstOrNull { it.index == curIdx }
                                if (item == null) {
                                    listState.scrollToItem(curIdx)
                                    item = withTimeoutOrNull(300) {
                                        snapshotFlow {
                                            listState.layoutInfo.visibleItemsInfo
                                                .firstOrNull { it.index == curIdx }
                                        }.first { it != null }
                                    }
                                }
                                if (item != null) {
                                    // 锚点下移 6dp(3.84.36):双截图实测
                                    // App 当前行停 62.45%、网页 63.09%,
                                    // 整体高约 0.64% 屏高≈6dp(cheng 指认
                                    // 「歌词整体位置偏上」),锚点补差
                                    val delta = (item.offset + item.size / 2) - vh / 2 -
                                        lyCenterShiftPx
                                    if (kotlin.math.abs(delta) > 2) {
                                        listState.animateScrollBy(
                                            delta.toFloat(),
                                            tween(
                                                300,
                                                easing = CubicBezierEasing(0.22f, 0.61f, 0.36f, 1f)
                                            )
                                        )
                                    }
                                }
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
                // 译(与网页版同位:歌词区上方、右对齐;开时用主题色;全屏藏)
                if (!full && !alignLeft) Row(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    Text(
                        "译",
                        color = if (transOn) accent else dimFg,
                        fontSize = 13.sp, lineHeight = 18.sp,
                        fontWeight = if (transOn) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp))
                            .aqClickable { onTool("trans") }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().weight(1f)
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                brush = Brush.verticalGradient(
                                    0f to Color.Transparent, 0.10f to Color.Black,
                                    0.90f to Color.Black, 1f to Color.Transparent
                                ),
                                blendMode = BlendMode.DstIn
                            )
                        }
                ) {
                    itemsIndexed(lines, key = { i, l -> "$i|${l.t}" }) { i, line ->
                        PlayerLyricLine(
                            line = line,
                            tier = when {
                                i == curIdx -> 2
                                kotlin.math.abs(i - curIdx) == 1 -> 1
                                else -> 0
                            },
                            lyOn = lyOn, base = base, darkUi = darkUi, showTr = transOn,
                            onClick = { onToggleFull() },
                            ktvOn = ktvOn,
                            ktvPos = ktvPos,
                            nextT = lines.getOrNull(i + 1)?.t ?: (line.t + 2500),
                            alignLeft = alignLeft
                        )
                    }
                }
                }
            }
}

// -611:进度条自己读进度 State 算 frac,200ms 只刷进度条;拖动写 seeking/seekPos State。
@Composable
private fun ProgressSeek(
    posState: State<Long>,
    durMs: Long, style: String, playing: Boolean,
    darkUi: Boolean, npAccent: Color, fg: Color,
    seekingState: MutableState<Boolean>, seekPosState: MutableState<Long>,
    onSeek: (Long) -> Unit,
    live: Boolean = false
) {
    val dur = maxOf(durMs, 1L)
    // 3.84.39:durMs=0(切歌先行展示期、真时长未到)时进度必须为空——旧写法把 dur
    // 兜底成 1ms,进度只要涨过 1ms 就拉满整条(点下一首画面跳过去了、进度条却是满的)。
    val seekFrac = if (live) {
        // 直播无总时长：5 分钟走满一圈循环（cheng 2026-12-22 定）
        ((posState.value % 300000L).toFloat() / 300000f).coerceIn(0f, 1f)
    } else if (durMs > 0) {
        (posState.value.toFloat() / dur).coerceIn(0f, 1f)
    } else {
        0f
    }
    // 盒高对齐网页 .np-seek(3.84.24):orbit 36、heart/glow 44;
    // 此前 orbit 48 把时间/控制行整体顶低约 14dp。
    val seekH = when (style) {
        "orbit" -> 36.dp
        "heart" -> 44.dp
        "wave" -> 32.dp
        else -> 28.dp
    }
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(seekH)
            .pointerInput(dur, live) {
                if (live) return@pointerInput
                fun fracOf(x: Float) = (x / size.width).coerceIn(0f, 1f)
                detectDragGestures(
                    onDragStart = { o ->
                        seekingState.value = true
                        seekPosState.value = (dur * fracOf(o.x)).toLong()
                    },
                    onDrag = { change, _ ->
                        seekPosState.value = (dur * fracOf(change.position.x)).toLong()
                    },
                    onDragEnd = { onSeek(seekPosState.value); seekingState.value = false },
                    onDragCancel = { seekingState.value = false }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        AnimatedSeekVisual(
            style, seekFrac, playing,
            darkUi, npAccent, fg
        )
    }
}

// -611:开始时间自己读进度 State;myMusic 同款 derivedStateOf,只在秒数变时重画。
@Composable
private fun ElapsedTimeText(posState: State<Long>, color: Color) {
    val seconds by remember(posState) { derivedStateOf { posState.value / 1000L } }
    Text(fmtTime(seconds * 1000L), color = color, fontSize = 11.sp, letterSpacing = (-0.11).sp)
}

// 波形逐帧动画收进自己体内:orbitAmp/orbitPhase/heartTime 只 SeekVisual 用,
// 放播放页根作用域时每帧带着整页(含工具栏)重组,工具栏滑动就掉帧(-610)。
// 暂停立刻收波幅(-604 规矩不变:target==0 直接归零)。
// 十三期：去 private 供海报卡复用。gateUnderWall=false 时不挂下层停画门控
// （卡在墙上、不是墙下层，原样复用会被自己的墙冻住）；compact=卡里压扁高度档
@Composable
fun AnimatedSeekVisual(
    style: String, frac: Float, playing: Boolean,
    darkUi: Boolean, npAccent: Color, fg: Color,
    gateUnderWall: Boolean = true, compact: Boolean = false,
    animateEnabled: Boolean = true
) {
    var orbitPhase by remember { mutableStateOf(0f) }
    var orbitAmp by remember { mutableStateOf(0f) }
    var heartTime by remember { mutableStateOf(0f) }
    val animated = style == "orbit" || style == "heart" || style == "wave"
    // 十四期 animateEnabled=false（海报卡离屏超一屏）：逐帧循环停转，
    // phase/amp/heartTime 保留在 remember 里，回来接着走不跳变；
    // 视觉 amp 传 0 让 wave 组件内部动画也停（离屏看不见）
    LaunchedEffect(playing, style, animateEnabled) {
        if (!animateEnabled) return@LaunchedEffect
        var last = 0L
        while (true) {
            if (gateUnderWall && awaitPosterUnderVisible()) last = 0L
            var settled = false
            withFrameMillis { ts ->
                if (last == 0L) last = ts
                var dt = (ts - last) / 1000f
                last = ts
                if (dt < 0f) dt = 0f
                if (dt > 0.05f) dt = 0.05f
                val target = if (playing && animated) 2.4f else 0f
                val diff = target - orbitAmp
                orbitAmp = if (target == 0f) 0f else if (kotlin.math.abs(diff) > 0.01f) {
                    orbitAmp + diff * minOf(1f, dt * 6.5f)
                } else target
                if (orbitAmp > 0.05f) {
                    heartTime += dt
                    orbitPhase += dt * (2f * Math.PI.toFloat() / 4.5f)
                    if (orbitPhase > 2f * Math.PI.toFloat()) {
                        orbitPhase -= 2f * Math.PI.toFloat()
                    }
                }
                settled = !playing && orbitAmp <= 0.05f
                if (settled) orbitAmp = 0f
            }
            if (settled) break
        }
    }
    SeekVisual(style, frac, orbitPhase, if (animateEnabled) orbitAmp else 0f, heartTime, darkUi, npAccent, fg, compact)
}

@Composable
private fun SeekVisual(
    style: String, frac: Float, phase: Float, amp: Float, heartTime: Float = 0f,
    darkUi: Boolean, npAccent: Color, fg: Color, compact: Boolean = false
) {
    when (style) {
        "heart" -> {
            val onN = (frac * WAVE_BARS.size).roundToInt().coerceIn(0, WAVE_BARS.size)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
            // 十四期 compact（海报卡约 114dp 宽）：48 柱固定宽合计 114dp、
            // 间距合计 233dp、设计总宽 347dp。旧版只缩间距不缩柱宽，
            // 卡里间距压到零柱子贴成一片。compact 柱宽与间距都按可用宽
            // 等比缩放（柱:距比略抬柱宽，免得柱子细成头发丝），
            // 总宽恒等于可用宽，任何屏宽不溢出；播放页非 compact 不变
            val barScale: Float
            val marginScale: Float
            if (compact) {
                val s = maxWidth.value / 347f
                barScale = s * 1.6f
                marginScale = s * 0.706f
            } else {
                barScale = 1f
                marginScale = ((maxWidth - 114.dp) / 233.dp).coerceAtLeast(0f)
            }
            Row(
                // 十五期 compact 心率盒高 28→24，与其它三套齐平（cheng 真机试）
                Modifier.fillMaxWidth().height(if (compact) 24.dp else 36.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                WAVE_BARS.forEachIndexed { i, bar ->
                    val h = bar[0]; val gapBar = bar[2] == 1
                    val played = i < onN
                    val hp = if (gapBar) 0.06f
                    else if (played) h.coerceIn(16, 100) / 100f
                    else (h * 0.28f).coerceIn(8f, 26f) / 100f
                    val pulse = if (amp > 0.05f && !gapBar) {
                        // 照网页 npHeartBeat:0.78-0.92s 五档错相,scaleY 0.5-1.35
                        val durs = floatArrayOf(0.78f, 0.85f, 0.92f, 0.8f, 0.88f)
                        val delays = floatArrayOf(0f, 0.12f, 0.28f, 0.4f, 0.55f)
                        val k = i % 5
                        val u = ((heartTime + delays[k]) % durs[k]) / durs[k]
                        val keys = arrayOf(0f to 0.55f, 0.15f to 1.15f, 0.3f to 0.5f, 0.45f to 1.35f, 0.6f to 0.6f, 1f to 0.55f)
                        var v = 0.55f
                        for (j in 0 until keys.size - 1) {
                            val (x0, y0) = keys[j]; val (x1, y1) = keys[j + 1]
                            if (u in x0..x1) { v = y0 + (y1 - y0) * (u - x0) / (x1 - x0); break }
                        }
                        1f + (v - 1f) * (amp / 2.4f)
                    } else 1f
                    Box(
                        Modifier.padding(start = if (i == 0) 0.dp else bar[1].dp * marginScale).width((if (gapBar) 1.5f else 2.5f).dp * barScale)
                            .fillMaxHeight((hp * pulse).coerceIn(0.05f, 1f))
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                if (gapBar) fg.copy(alpha = if (played) 0.20f else 0.12f)
                                else if (played) npAccent
                                else fg.copy(alpha = (if (darkUi) 0.30f else 0.42f) * 0.55f)
                            )
                    )
                }
            }
            }
        }
        "bar" -> {
            Box(
                Modifier.fillMaxWidth().height(if (compact) 24.dp else 28.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Box(
                    Modifier.fillMaxWidth().height(1.6.dp)
                        .clip(RoundedCornerShape(2.dp)).background(fg.copy(alpha = 0.22f))
                )
                Box(
                    Modifier.fillMaxWidth(frac).height(1.6.dp)
                        .clip(RoundedCornerShape(2.dp)).background(npAccent)
                )
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    Box(
                        Modifier.offset(x = (maxWidth - 8.dp) * frac)
                            .size(8.dp).clip(CircleShape).background(npAccent)
                    )
                }
            }
        }
        "wave" -> {
            // 波浪:material3 1.5 官方组件(同 myMusic),播放起浪暂停拉平
            Box(Modifier.fillMaxWidth().height(if (compact) 24.dp else 32.dp), contentAlignment = Alignment.Center) {
                LinearWavyProgressIndicator(
                    progress = { frac },
                    modifier = Modifier.fillMaxWidth(),
                    color = npAccent,
                    trackColor = fg.copy(alpha = 0.22f),
                    amplitude = { (amp / 2.4f).coerceIn(0f, 1f) }
                )
            }
        }
        else -> {
            // orbit 星轨(网页默认):暂停直线、播放起浪——18 周期正弦、
            // 波幅最大 2.4/48、相位 2π/4.5s 右→左推进,已播段与圆钮用主题深色
            Canvas(Modifier.fillMaxWidth().height(if (compact) 24.dp else 36.dp)) {
                val w = size.width
                val mid = size.height / 2f
                val ampPx = amp / 48f * size.height
                val dim = if (darkUi) Color(0xFF1C1C1E).copy(alpha = 0.22f)
                else Color.White.copy(alpha = 0.32f)
                val sw = 1.6.dp.toPx()
                val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
                fun yAt(t: Float): Float =
                    mid + sin(t * 18f * 2f * Math.PI.toFloat() + phase) * ampPx
                val inset = sw / 2f
                val dotInset = 4.dp.toPx()
                val dimPath = Path()
                val steps = 140
                for (i in 0..steps) {
                    val t = i / steps.toFloat()
                    val x = inset + t * (w - sw)
                    val y = yAt(t)
                    if (i == 0) dimPath.moveTo(x, y) else dimPath.lineTo(x, y)
                }
                drawPath(dimPath, dim, style = stroke)
                if (frac > 0.0008f) {
                    val litPath = Path()
                    val litSteps = maxOf(2, (steps * frac).toInt())
                    for (i in 0..litSteps) {
                        val t = frac * i / litSteps
                        val x = inset + t * (w - sw)
                        val y = yAt(t)
                        if (i == 0) litPath.moveTo(x, y) else litPath.lineTo(x, y)
                    }
                    drawPath(litPath, npAccent, style = stroke)
                }
                drawCircle(npAccent, radius = 4.dp.toPx(), center = Offset(dotInset + frac * (w - dotInset * 2f), yAt(frac)))
            }
        }
    }
}

// 按钮回馈对齐网页版(3.84.31):网页 :active 是按钮本体缩放
// (0.88~0.96)+透明度微降、基本不铺底色块;Compose 默认水波纹
// 会在按钮范围里闪灰块(圆钮圆块、工具格圆角方块、歌词行全宽
// 长方块),cheng 点破。故关掉 indication,改按压时整体缩放+
// 变淡,松手自动回弹。歌词行传 scaleTo=1 只变淡(照网页行 :active)
@Composable
private fun Modifier.aqClickable(
    scaleTo: Float = 0.92f, alphaTo: Float = 0.9f, onClick: () -> Unit
): Modifier {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) scaleTo else 1f, tween(120), label = "aqS")
    val a by animateFloatAsState(if (pressed) alphaTo else 1f, tween(120), label = "aqA")
    return this
        .graphicsLayer { scaleX = s; scaleY = s; this.alpha = a }
        .clickable(interactionSource = src, indication = null) { onClick() }
}

@Composable
private fun ToolItem(
    kind: String, label: String, fg: Color, onColor: Color,
    on: Boolean, cellW: Dp,
    pressed: Boolean = false,
    jiggleState: State<Long>? = null,
    jiggleIndex: Int = 0,
    jiggleOn: Boolean = false,
    dragOffsetState: State<Float>? = null,
    shiftPx: Float = 0f,
    shiftAnim: Boolean = false,
    dragging: Boolean = false,
    dragBg: Color = Color.Transparent,
    gesture: Modifier = Modifier
) {
    val tint = if (on) onColor else fg
    // -564 工具编排：让位照网页 transition transform .18s；被拖的那个
    // 不走动画、直接跟手，底色实底＋阴影（网页 .dragging 同款）
    val shift by animateFloatAsState(
        if (shiftAnim) shiftPx else 0f, tween(180), label = "toolShift"
    )
    val s by animateFloatAsState(if (pressed) 0.92f else 1f, tween(120), label = "toolS")
    val a by animateFloatAsState(if (pressed) 0.9f else 1f, tween(120), label = "toolA")
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        // 手势必须排在 offset/rotation 之前：排后面时指针坐标跟着
        // 被拖图标一起移，dx 自我反馈、拖动抖（-565 真机实锤）
        modifier = Modifier.width(cellW)
            .then(gesture)
            .zIndex(if (dragging) 1f else 0f)
            .offset {
                IntOffset(
                    (when {
                        dragging -> dragOffsetState?.value ?: shiftPx
                        shiftAnim -> shift
                        else -> shiftPx
                    }).roundToInt(), 0
                )
            }
            .graphicsLayer {
                // 抖动在绘制阶段读时钟，不逐帧重组工具栏
                rotationZ = if (jiggleOn && jiggleState != null) {
                    val phaseMs = when {
                        (jiggleIndex + 1) % 3 == 0 -> 60L
                        (jiggleIndex + 1) % 2 == 0 -> 120L
                        else -> 0L
                    }
                    val t = ((jiggleState.value + phaseMs) % 500L).toFloat() / 250f
                    val tri = if (t <= 1f) t else 2f - t
                    -1.7f + 3.4f * tri
                } else 0f
                transformOrigin = TransformOrigin(0.5f, 0.62f)
                scaleX = s; scaleY = s; alpha = a
            }
            .shadow(if (dragging) 10.dp else 0.dp, RoundedCornerShape(12.dp))
            .clip(RoundedCornerShape(12.dp))
            .background(if (dragging) dragBg else Color.Transparent)
            .padding(vertical = 5.dp)
    ) {
        when (kind) {
            "sleep" -> SvgIcon(P_MOON, 24.dp, tint)
            "fav" -> Box(Modifier.likeFxAnchor()) {
                if (on) SvgIcon(P_HEART, 24.dp, Color(0xFFFA2D48))
                else SvgIconStroke(P_HEART, 24.dp, tint, 1.8.dp)
            }
            else -> ToolIcon(kind, tint)
        }
        Spacer(Modifier.height(3.dp))
        Text(label, color = tint, fontSize = 11.sp, maxLines = 1, letterSpacing = (-0.11).sp)
    }
}

// 工具卡图标:照网页版 SVG 的描边画法(24 网格、圆头描边)
@Composable
private fun ToolIcon(kind: String, color: Color) {
    Canvas(Modifier.size(24.dp)) {
        val sc = size.width / 24f
        val sw = 2.15.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun pt(x: Float, y: Float) = Offset(x * sc, y * sc)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, pt(x1, y1), pt(x2, y2), strokeWidth = sw, cap = StrokeCap.Round)
        fun rrect(x: Float, y: Float, w: Float, h: Float, r: Float) =
            drawRoundRect(
                color, topLeft = pt(x, y), size = Size(w * sc, h * sc),
                cornerRadius = CornerRadius(r * sc, r * sc), style = stroke
            )
        fun circ(cx: Float, cy: Float, r: Float, fill: Boolean = false) =
            if (fill) drawCircle(color, r * sc, pt(cx, cy))
            else drawCircle(color, r * sc, pt(cx, cy), style = stroke)
        when (kind) {
            "speed" -> {
                drawArc(
                    color, startAngle = 150f, sweepAngle = 300f, useCenter = false,
                    topLeft = pt(3f, 3f), size = Size(18f * sc, 18f * sc), style = stroke
                )
                line(12f, 12f, 16.5f, 9f)
                circ(12f, 12f, 1.3f, fill = true)
            }
            "quality" -> {
                line(3f, 9f, 3f, 15f); line(8f, 5f, 8f, 19f); line(13f, 2f, 13f, 22f)
                line(18f, 6f, 18f, 18f); line(22f, 10.5f, 22f, 13.5f)
            }
            "poster" -> {
                rrect(3f, 3f, 7f, 7f, 1.5f); rrect(14f, 3f, 7f, 7f, 1.5f)
                rrect(3f, 14f, 7f, 7f, 1.5f); rrect(14f, 14f, 7f, 7f, 1.5f)
            }
            "roam" -> {
                circ(12f, 12f, 9f)
                val needle = Path()
                needle.moveTo(15.5f * sc, 8.5f * sc)
                needle.lineTo(13.5f * sc, 13.5f * sc)
                needle.lineTo(8.5f * sc, 15.5f * sc)
                needle.lineTo(10.5f * sc, 10.5f * sc)
                needle.close()
                drawPath(needle, color)
            }
            "danmaku" -> {
                rrect(3f, 5f, 18f, 14f, 3f)
                line(7f, 10f, 13f, 10f); line(7f, 14f, 17f, 14f)
            }
            "eq" -> {
                line(6f, 3f, 6f, 7f); line(6f, 11f, 6f, 21f)
                line(12f, 3f, 12f, 13f); line(12f, 17f, 12f, 21f)
                line(18f, 3f, 18f, 5f); line(18f, 9f, 18f, 21f)
                circ(6f, 9f, 2.2f); circ(12f, 15f, 2.2f); circ(18f, 7f, 2.2f)
            }
            "cover" -> {
                rrect(3f, 3f, 18f, 18f, 2f)
                circ(9f, 9f, 1.8f)
                val m = Path()
                m.moveTo(21f * sc, 16f * sc)
                m.lineTo(15f * sc, 10.5f * sc)
                m.lineTo(5f * sc, 20f * sc)
                drawPath(m, color, style = stroke)
            }
            "ktv" -> {
                rrect(9f, 2f, 6f, 11f, 3f)
                drawArc(
                    color, startAngle = 0f, sweepAngle = 180f, useCenter = false,
                    topLeft = pt(5f, 7f), size = Size(14f * sc, 10f * sc), style = stroke
                )
                line(12f, 17.5f, 12f, 21f)
                line(8.5f, 21f, 15.5f, 21f)
            }
            "more" -> {
                line(4f, 8f, 19f, 8f)
                line(15.5f, 4.5f, 19.5f, 8f); line(15.5f, 11.5f, 19.5f, 8f)
                line(20f, 16f, 5f, 16f)
                line(8.5f, 12.5f, 4.5f, 16f); line(8.5f, 19.5f, 4.5f, 16f)
            }
            else -> {
                rrect(4f, 4f, 16f, 16f, 3f)
            }
        }
    }
}

private fun fmtTime(ms: Long): String {
    val sec = (ms / 1000).toInt()
    return "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}"
}

// ================= 封面取色(网页版同算法) =================
// 48x48 采样:滤太黑/太白/近灰,16 级量化桶取众数色,再按鲜艳色加权混合;
// 明暗判定(网页 syncNpUiContrast):lum = 0.65*lum(c1) + 0.35*lum(c2),
// c1/c2 是提亮后的氛围色对(未过 sat14),lum>88 → 深字浅底
class CoverPalette(
    val darkUi: Boolean, val lyOn: Color, val c1: Color, val c2: Color,
    val c1Raw: Color, val c2Raw: Color,
    val immC1: Color, val immDarkUi: Boolean
)

private class PalBucket { var n = 0; var r = 0L; var g = 0L; var b = 0L; var sat = 0.0 }

private fun mixColor(c1: Color, c2: Color, t: Float): Color = Color(
    red = c1.red + (c2.red - c1.red) * t,
    green = c1.green + (c2.green - c1.green) * t,
    blue = c1.blue + (c2.blue - c1.blue) * t
)

fun sampleCoverPalette(bmp: Bitmap): CoverPalette? {
    try {
        val w = 48; val h = 48
        val scaled = Bitmap.createScaledBitmap(bmp, w, h, true)
        val px = IntArray(w * h)
        scaled.getPixels(px, 0, w, 0, 0, w, h)
        if (scaled !== bmp) scaled.recycle()
        val buckets = HashMap<Int, PalBucket>()
        var vividR = 0; var vividG = 0; var vividB = 0; var vividSat = 0.0; var vividScore = -1.0
        var validN = 0
        for (p in px) {
            if (android.graphics.Color.alpha(p) < 150) continue
            val rr = android.graphics.Color.red(p)
            val gg = android.graphics.Color.green(p)
            val bb = android.graphics.Color.blue(p)
            val mx = maxOf(rr, gg, bb); val mn = minOf(rr, gg, bb)
            val lum = 0.299 * rr + 0.587 * gg + 0.114 * bb
            if (lum < 38 || lum > 242) continue
            if (rr > 250 && gg > 250 && bb > 250) continue
            val sat = if (mx == 0) 0.0 else (mx - mn).toDouble() / mx
            if (sat < 0.12) continue
            validN++
            val key = ((rr shr 4) shl 8) or ((gg shr 4) shl 4) or (bb shr 4)
            val bk = buckets.getOrPut(key) { PalBucket() }
            bk.n++; bk.r += rr; bk.g += gg; bk.b += bb; bk.sat += sat
            if (sat >= 0.22) {
                val score = sat * 1.15 + ((mx - mn) / 255.0) * 0.55 + (lum / 255.0) * 0.35
                if (score > vividScore) {
                    vividScore = score; vividR = rr; vividG = gg; vividB = bb; vividSat = sat
                }
            }
        }
        if (validN == 0) return null
        var dom: PalBucket? = null
        for (b in buckets.values) {
            val cur = dom
            if (cur == null || b.n > cur.n) dom = b
        }
        val d = dom ?: return null
        val domR = d.r.toDouble() / d.n; val domG = d.g.toDouble() / d.n; val domB = d.b.toDouble() / d.n
        val domSat = d.sat / d.n
        var fr = domR; var fg2 = domG; var fb = domB
        if (vividScore >= 0) {
            val domShare = d.n.toDouble() / validN
            var wVivid = 0.18 + minOf(0.2, (vividSat - 0.22) * 0.45)
            if (domShare > 0.22 && domSat >= 0.18) wVivid = minOf(wVivid, 0.22)
            if (domShare > 0.35) wVivid = minOf(wVivid, 0.15)
            fr = domR * (1 - wVivid) + vividR * wVivid
            fg2 = domG * (1 - wVivid) + vividG * wVivid
            fb = domB * (1 - wVivid) + vividB * wVivid
        }
        val base = Color(
            fr.toInt().coerceIn(0, 255), fg2.toInt().coerceIn(0, 255), fb.toInt().coerceIn(0, 255)
        )
        // 明暗判定必须用提亮后的 c1/c2(网页 syncNpUiContrast 同口径,
        // c1/c2 取未过 sat14 的原对):早先用原始主色/鲜艳色判,落日类
        // 封面被误判成深底白字(3.84.7 真机与网页版对照实锤)
        fun punchRaw(v: Double, lift: Double) = minOf(255.0, v * 0.85 + lift)
        val pc1r = punchRaw(fr, 70.0); val pc1g = punchRaw(fg2, 40.0); val pc1b = punchRaw(fb, 50.0)
        val pc2r = minOf(255.0, fr * 0.5 + 120)
        val pc2g = minOf(255.0, fg2 * 0.5 + 110)
        val pc2b = minOf(255.0, fb * 0.5 + 120)
        val lum = (0.299 * pc1r + 0.587 * pc1g + 0.114 * pc1b) * 0.65 +
            (0.299 * pc2r + 0.587 * pc2g + 0.114 * pc2b) * 0.35
        val darkUi = lum > 88
        val lyOn = if (darkUi) mixColor(base, Color.Black, 0.42f) else mixColor(base, Color.White, 0.12f)
        // 网页 rgbToAmbientPair 经典分支:punch 提亮得 c1、半量提亮得 c2;
        // 再过一遍 backdrop 的 saturate(1.4)(与网页 ::after 同步作用于
        // 染色层;饱和矩阵系数同 Android ColorMatrix:0.213/0.715/0.072)
        fun punch(v: Double, lift: Double) = minOf(255.0, v * 0.85 + lift).toInt()
        fun sat14(r: Int, g: Int, b: Int): Color {
            val s = 1.4; val i = 1 - s
            val rr = (0.213 * i + s) * r + 0.715 * i * g + 0.072 * i * b
            val gg = 0.213 * i * r + (0.715 * i + s) * g + 0.072 * i * b
            val bb = 0.213 * i * r + 0.715 * i * g + (0.072 * i + s) * b
            return Color(
                rr.toInt().coerceIn(0, 255),
                gg.toInt().coerceIn(0, 255),
                bb.toInt().coerceIn(0, 255)
            )
        }
        val c1ri = punch(fr, 70.0); val c1gi = punch(fg2, 40.0); val c1bi = punch(fb, 50.0)
        val c2ri = minOf(255.0, fr * 0.5 + 120).toInt()
        val c2gi = minOf(255.0, fg2 * 0.5 + 110).toInt()
        val c2bi = minOf(255.0, fb * 0.5 + 120).toInt()
        val c1 = sat14(c1ri, c1gi, c1bi)
        val c2 = sat14(c2ri, c2gi, c2bi)
        // 原始 c1/c2(未过 sat14):浅底新栈的染色层用原色,饱和由
        // 整叠合成后的统一 saturate(1.4) 施加(网页 backdrop 同序)
        val c1Raw = Color(c1ri, c1gi, c1bi)
        val c2Raw = Color(c2ri, c2gi, c2bi)
        // 沉浸取色照网页 vividBoost：压暗保鲜艳，判定线 155（cheng 定）
        fun vividBoost(r0: Double, g0: Double, b0: Double): Triple<Double, Double, Double> {
            var r = r0; var g = g0; var b = b0
            val mx = maxOf(r, g, b); val mn = minOf(r, g, b); val mid = (mx + mn) / 2
            if (mx > mn) {
                val k = 1.05
                r = mid + (r - mid) * k; g = mid + (g - mid) * k; b = mid + (b - mid) * k
            }
            r *= 0.88; g *= 0.88; b *= 0.88
            val l = 0.299 * r + 0.587 * g + 0.114 * b
            if (l < 48) { val lift = (48 - l) * 0.7; r += lift; g += lift; b += lift }
            if (l > 175) { val cut = (l - 175) * 0.55; r -= cut; g -= cut; b -= cut }
            return Triple(r, g, b)
        }
        val (vr, vg, vb) = vividBoost(fr, fg2, fb)
        val immC1 = Color(
            vr.toInt().coerceIn(0, 255), vg.toInt().coerceIn(0, 255),
            vb.toInt().coerceIn(0, 255)
        )
        val immLum = (0.299 * vr + 0.587 * vg + 0.114 * vb) * 0.65 +
            (0.299 * minOf(255.0, vr * 0.75 + 20) +
                0.587 * minOf(255.0, vg * 0.75 + 20) +
                0.114 * minOf(255.0, vb * 0.75 + 20)) * 0.35
        return CoverPalette(darkUi, lyOn, c1, c2, c1Raw, c2Raw, immC1, immLum > 155)
    } catch (e: Exception) {
        return null
    }
}


// 浅底背景绘制用饱和画笔:整叠(底+染色+图)合成后统一 saturate
// (1.4),对应网页 ::after 的 backdrop-filter;白罩在其外、不参与
private val npBgSatPaint = android.graphics.Paint().apply {
    colorFilter = android.graphics.ColorMatrixColorFilter(
        android.graphics.ColorMatrix().apply { setSaturation(1.4f) }
    )
    isFilterBitmap = true
}

/** 浅底氛围底离线合成(半分辨率,网页 .np-bg 层序):底 #FAFAFC →
 *  c1 径向染色(中心 (50%,-10%)、有效半径 (0.66W, 0.44H)、alpha
 *  .28、原始色)→ c2 径向(中心 (100%,40%)、有效半径 (0.45W,
 *  0.275H)、alpha .22)→ 中央窗强模糊图(alpha .80、sat 1.25、
 *  亮 1.12)。整叠的 saturate(1.4) 在绘制本位图时由 npBgSatPaint
 *  施加。参数出自 21 首网页版截图离线全栈拟合(条带均差 8.2) */
fun composeLightBg(blur: Bitmap, pa: CoverPalette, w: Int, h: Int): Bitmap {
    // 3.84.22:1/6 分辨率——产物是 σ≈50 的扩散糊图,细节早被糊
    // 掉,拉伸回全屏与半分辨率版看不出差别;像素量降到约 1/9,
    // 合成只要几十毫秒,播放页得以同步算完、首帧即定版背景
    val W = maxOf(2, w / 6); val H = maxOf(2, h / 6)
    val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
    val cv = android.graphics.Canvas(out)
    cv.drawColor(android.graphics.Color.rgb(250, 250, 252))
    fun radial(cx: Float, cy: Float, rx: Float, ry: Float, col: Color, a: Float) {
        val argb = android.graphics.Color.argb(
            (a * 255).toInt().coerceIn(0, 255),
            (col.red * 255).toInt().coerceIn(0, 255),
            (col.green * 255).toInt().coerceIn(0, 255),
            (col.blue * 255).toInt().coerceIn(0, 255)
        )
        val sh = android.graphics.RadialGradient(
            cx, cy, rx, intArrayOf(argb, 0), floatArrayOf(0f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        val m = android.graphics.Matrix()
        m.setScale(1f, ry / rx, cx, cy)
        sh.setLocalMatrix(m)
        val p = android.graphics.Paint().apply { shader = sh; isAntiAlias = true }
        cv.drawRect(0f, 0f, W.toFloat(), H.toFloat(), p)
    }
    radial(W * 0.5f, -H * 0.10f, W * 0.66f, H * 0.44f, pa.c1Raw, 0.28f)
    radial(W.toFloat(), H * 0.40f, W * 0.45f, H * 0.275f, pa.c2Raw, 0.22f)
    val cm = android.graphics.ColorMatrix()
    cm.setSaturation(1.25f)
    val arr = cm.array
    for (r in 0..2) for (c in 0..2) arr[r * 5 + c] = arr[r * 5 + c] * 1.12f
    val ip = android.graphics.Paint().apply {
        alpha = 204
        colorFilter = android.graphics.ColorMatrixColorFilter(cm)
        isFilterBitmap = true
    }
    cv.drawBitmap(blur, null, android.graphics.Rect(0, 0, W, H), ip)
    return stackBlur(out)
}

/** 整叠扩散(网页 ::after 的 backdrop-filter: blur(12px)):底+染色
 *  +图合成后还要再过一遍约 σ50 CSS px 的高斯扩散,颜色才「摊开」
 *  而不是各层聚在自己的区域里(3.84.9 漏了这层,cheng 对照
 *  Got It 13 等多首指出网页版颜色扩散、App 版集聚)。这里用三遍
 *  可分离盒式模糊近似:半分辨率下半径 ≈ 宽×0.125(σ≈50),边缘钳制。
 *  3.84.10 的 σ≈13 在真机剖面上没登记出变化(与 3.84.9 逐点相同);
 *  Cherry Candy 对照剖面:网页版全宽缓坡、App 版高原+43 点陡降,
 *  离线验算 σ≈50 可把陡降压到约 18、形状贴网页版,故 3.84.11 加到此档 */
private fun stackBlur(src: Bitmap): Bitmap {
    val w = src.width; val h = src.height
    val radius = maxOf(3, (w * 0.125f).roundToInt())
    var cur = IntArray(w * h)
    src.getPixels(cur, 0, w, 0, 0, w, h)
    val tmp = IntArray(w * h)
    fun blurPassH(r: Int) {
        for (y in 0 until h) {
            var sr = 0L; var sg = 0L; var sb = 0L
            val row = y * w
            for (i in -r..r) {
                val c = cur[row + i.coerceIn(0, w - 1)]
                sr += (c shr 16) and 0xFF; sg += (c shr 8) and 0xFF; sb += c and 0xFF
            }
            val n = (2 * r + 1).toLong()
            for (x in 0 until w) {
                tmp[row + x] = android.graphics.Color.rgb(
                    (sr / n).toInt(), (sg / n).toInt(), (sb / n).toInt()
                )
                val co = cur[row + (x - r).coerceIn(0, w - 1)]
                val ci = cur[row + (x + r + 1).coerceIn(0, w - 1)]
                sr += ((ci shr 16) and 0xFF) - ((co shr 16) and 0xFF)
                sg += ((ci shr 8) and 0xFF) - ((co shr 8) and 0xFF)
                sb += (ci and 0xFF) - (co and 0xFF)
            }
        }
        System.arraycopy(tmp, 0, cur, 0, cur.size)
    }
    fun blurPassV(r: Int) {
        for (x in 0 until w) {
            var sr = 0L; var sg = 0L; var sb = 0L
            for (i in -r..r) {
                val c = cur[i.coerceIn(0, h - 1) * w + x]
                sr += (c shr 16) and 0xFF; sg += (c shr 8) and 0xFF; sb += c and 0xFF
            }
            val n = (2 * r + 1).toLong()
            for (y in 0 until h) {
                tmp[y * w + x] = android.graphics.Color.rgb(
                    (sr / n).toInt(), (sg / n).toInt(), (sb / n).toInt()
                )
                val co = cur[(y - r).coerceIn(0, h - 1) * w + x]
                val ci = cur[(y + r + 1).coerceIn(0, h - 1) * w + x]
                sr += ((ci shr 16) and 0xFF) - ((co shr 16) and 0xFF)
                sg += ((ci shr 8) and 0xFF) - ((co shr 8) and 0xFF)
                sb += (ci and 0xFF) - (co and 0xFF)
            }
        }
        System.arraycopy(tmp, 0, cur, 0, cur.size)
    }
    repeat(3) { blurPassH(radius); blurPassV(radius) }
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    out.setPixels(cur, 0, w, 0, 0, w, h)
    return out
}

@Composable
fun NativePlayerRoot(
    onClose: () -> Unit,
    onToggle: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onMode: () -> Unit,
    onFav: () -> Unit,
    onRate: (Float) -> Unit,
    onSleep: (Int, Boolean, String) -> Unit,
    onQuality: (String) -> Unit = {},
    onQueue: () -> Unit,
    onOpenWeb: () -> Unit,
    onTool: (String) -> Unit,
    onComposed: () -> Unit = {},
    // 3.96.0：数据模式下没有网页播放页可回，「网页版」入口不显示
    showWebBtn: Boolean = true
) {
    val st = NativePlayerStore
    if (!st.visible) return
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val conf = LocalConfiguration.current
    val screenHPx = with(density) { conf.screenHeightDp.dp.toPx() }
    val offsetY = remember { Animatable(screenHPx) }
    // 页面淡入淡出(3.84.17 对齐网页版 .np:opacity .36s ease):
    // 打开 0→1、关闭 1→0、拖动跟手溶解,与位移补间并行
    val pageAlpha = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    // 关闭:定长补间,到点即结束——和网页版收回同一个机制(网页版
    // 实测 3 帧加速出画、无尾巴)。旧版弹簧(ζ0.92、目标=屏高)在最
    // 后一段渐近爬行:原始帧率录屏实测主滑行后还有约 0.25s 低速
    // 蠕动(帧间差 22→9.7→4.3→2.0→1.2 缓降),页面顶条在屏底慢慢
    // 蹭完最后一程(cheng:「快回到底部了还停一下才彻底收回」)。
    // 3.84.17 起参数与网页版 .np 逐项对齐:位移 .45s
    // cubic-bezier(0.32,0.72,0,1)、淡入淡出 .36s ease,均按剩余
    // 距离等比时长(iv 仅保留签名,时长不再按速度缩短)
    fun close(iv: Float = 0f) {
        if (closing) return
        closing = true
        scope.launch {
            try {
                val frac = ((screenHPx - offsetY.value) / screenHPx).coerceIn(0f, 1f)
                val dur = (450 * frac).toInt().coerceIn(140, 450)
                launch {
                    pageAlpha.animateTo(
                        0f,
                        tween(
                            durationMillis = (360 * frac).toInt().coerceIn(120, 360),
                            easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
                        )
                    )
                }
                offsetY.animateTo(
                    screenHPx,
                    tween(durationMillis = dur, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))
                )
                st.visible = false
                onClose()
            } catch (e: CancellationException) {
                // 被新拖动打断:不算关闭,交还给手势
                closing = false
            }
        }
    }
    // hideSignal 跨开关持久累加:以本次合成时的值为基线,否则重开瞬间
    // 旧信号会被 LaunchedEffect 重放、页面刚合成就自我关闭(3.82.0/3.82.1
    // 「第一次能弹、后面弹不出」的真凶)
    val openSignal = remember { st.hideSignal }
    LaunchedEffect(st.hideSignal) { if (st.hideSignal > openSignal) close() }
    LaunchedEffect(st.visible) { if (!st.visible) st.lyricsFull = false }
    val dragMod = Modifier.pointerInput(Unit) {
        val tracker = VelocityTracker()
        var dragPos = 0f
        fun rebound(v: Float) {
            // 回位也走补间(3.84.16:播放页与队列开/关/回位全改滑、
            // 两面统一):时长按当前位移等比,上甩够快时缩短
            scope.launch {
                val frac = (offsetY.value / screenHPx).coerceIn(0f, 1f)
                val dur = (450 * frac).toInt().coerceIn(120, 450)
                launch {
                    pageAlpha.animateTo(
                        1f,
                        tween(
                            durationMillis = (360 * frac).toInt().coerceIn(100, 360),
                            easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
                        )
                    )
                }
                offsetY.animateTo(
                    0f, tween(durationMillis = dur, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))
                )
            }
        }
        detectVerticalDragGestures(
            onDragStart = {
                tracker.resetTracking()
                dragPos = offsetY.value
                scope.launch { offsetY.stop() }
            },
            onVerticalDrag = { change, dy ->
                dragPos = (dragPos + dy).coerceAtLeast(0f)
                tracker.addPosition(change.uptimeMillis, Offset(0f, dragPos))
                scope.launch {
                    offsetY.snapTo(dragPos)
                    pageAlpha.snapTo(1f - (dragPos / screenHPx).coerceIn(0f, 1f))
                }
            },
            onDragEnd = {
                val v = tracker.calculateVelocity().y
                when {
                    v < -1500f -> rebound(v) // 向上甩够快=想留下
                    offsetY.value > 130.dp.toPx() || v > 1500f -> close(v)
                    else -> rebound(v)
                }
            },
            onDragCancel = { rebound(0f) }
        )
    }

    // 显示进度(200ms 一跳;拖动时以拖动值为准)
    // -611:进度以 State 对象往下传,只在读它的三个小组件体内读 .value,
    // 根部不再读值,200ms 一跳只刷那三处,不再带着整页重组(myMusic 同款)。
    val dispPosState = remember { mutableStateOf(st.livePosMs()) }
    val seekingState = remember { mutableStateOf(false) }
    val seekPosState = remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            // 八期：开墙时不刷下层进度（关墙后 200ms 内自愈到实时位置）
            if (!NativePosterStore.opaque && !seekingState.value) {
                dispPosState.value = st.livePosMs()
            }
            delay(200)
        }
    }
    // 拖动时以拖动值为准,其余时间跟播放进度;只组装 State,不读值
    val shownPosState = remember {
        derivedStateOf {
            if (seekingState.value) seekPosState.value else dispPosState.value
        }
    }
    // 3.95.0 跟唱逐字驱动：开跟唱时逐帧刷新位置；State 只喂
    // PlayerLyricLine 的当前行（tier==2 才读），订阅范围限于一行
    val ktvPosState = remember { mutableStateOf(st.livePosMs()) }
    LaunchedEffect(st.ktvOn) {
        if (!st.ktvOn) return@LaunchedEffect
        while (true) {
            awaitPosterUnderVisible()
            if (st.playing) {
                withFrameMillis { ktvPosState.value = st.livePosMs() }
            } else {
                ktvPosState.value = st.livePosMs()
                delay(250)
            }
        }
    }
    val accent = st.accent
    // 切歌氛围黏性(3.84.24):网页版新封面没就绪前一直用上一首的氛围,
    // 齐了才整体换。原生此前新歌数据一到就切,而取色/合成还没好,
    // darkUi 默认 false 把整页塌成黑底白字一闪(cheng:切歌闪屏、
    // 没网页自然)。shownCover 黏住上一首,等新歌取色+(浅底时)合成
    // 背景都进缓存才整帧换过去;2.5s 兜底防死等
    var shownCover by remember { mutableStateOf(st.cover) }
    LaunchedEffect(st.cover) {
        val target = st.cover
        if (target != shownCover) {
            val deadline = SystemClock.elapsedRealtime() + 2500
            while (SystemClock.elapsedRealtime() < deadline) {
                val pa = CoverCache.paletteOf(target)
                if (pa != null && (!pa.darkUi || CoverCache.composedOf(target) != null)) break
                delay(50)
            }
            shownCover = target
        }
    }
    // 明暗自适应(网页版同规则):封面取色 lum>88 → 深字浅底,否则白字深底
    val fullBmp = CoverBitmap(shownCover)
    val asyncPalette = remember(fullBmp) { fullBmp?.let { sampleCoverPalette(it) } }
    // 切歌时已预合成取色(postTrack → CoverCache.precompute):命中
    // 缓存时首帧即有取色,不必等封面异步加载(3.84.18)
    val palette = CoverCache.paletteOf(shownCover) ?: asyncPalette
    val immersive = st.npStyle == "immersive"
    // 经典恒深字、沉浸恒白字，彻底区分（cheng 定）
    val darkUi = !immersive
    val lyOn = if (darkUi) mixColor(st.npAccent, Color.Black, 0.28f) else st.npAccent
    // 全屏歌词恒经典浅底一套（cheng 定），不受沉浸字色影响
    val fullDarkUi = true
    val fullLyOn = if (fullDarkUi) mixColor(st.npAccent, Color.Black, 0.28f) else st.npAccent
    val fullWht = if (fullDarkUi) Color(0xFF1C1C1E) else Color.White
    val wht = if (darkUi) Color(0xFF1C1C1E) else Color.White
    val w70 = wht.copy(alpha = if (darkUi) 0.62f else 0.72f)
    val w55 = wht.copy(alpha = if (darkUi) 0.48f else 0.55f)
    val w50 = wht.copy(alpha = 0.5f)

    // 封面取色就绪标记:fullBmp 到手的那次合成里 palette 已同步算出
    var artReady by remember { mutableStateOf(CoverCache.paletteOf(shownCover) != null) }
    LaunchedEffect(fullBmp) { if (fullBmp != null) artReady = true }
    LaunchedEffect(Unit) {
        st.composeBeat++
        onComposed()
        // 等取色就绪再滑入(250ms 超时兜底,封面拉不到照常开):取色
        // 未出时 darkUi 默认 false、页底纯黑,滑入时黑色页头会
        // 先在屏底露一截(cheng 实录:第一次点迷你条,底部先出黑色
        // 条块,然后才弹出播放页)。切歌时 postTrack 已预加载封面,
        // 常态下这里零等待
        if (st.cover.isNotEmpty() && !artReady) {
            withTimeoutOrNull(250) { snapshotFlow { artReady }.first { it } }
        }
        launch {
            pageAlpha.animateTo(
                1f,
                tween(durationMillis = 360, easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f))
            )
        }
        offsetY.animateTo(0f, tween(durationMillis = 450, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)))
    }

    // -564 工具栏长按编排（cheng 令，照网页版 .np-tools arranging）：
    // 长按 500ms 进编排，图标悬浮抖动，可左右滑动工具栏、拖工具换位，
    // 顺序存 aq_tools_order。状态放根部，工具栏外触摸退出要在这里判。
    val toolContext = LocalContext.current
    val toolHaptic = LocalHapticFeedback.current
    val defaultToolOrder = listOf(
        "speed", "quality", "sleep", "poster", "roam",
        "danmaku", "eq", "cover", "ktv", "more"
    )
    var toolOrder by remember {
        val saved = (NativeStorage.get("aq_tools_order") ?: "")
            .split(",").map { it.trim() }.filter { it in defaultToolOrder }
        mutableStateOf(saved + defaultToolOrder.filter { it !in saved })
    }
    // 沉浸隐藏封面工具（cheng 定）
    // 电台模式（cheng 2026-12-22 定）：工具栏只留收藏/定时/音效/封面
    val isRadio = st.songKey.startsWith("radio_")
    val visibleToolOrder = when {
        isRadio -> listOf("fav") + toolOrder.filter {
            it == "sleep" || it == "eq" || (it == "cover" && !immersive)
        }
        immersive -> toolOrder.filter { it != "cover" }
        else -> toolOrder
    }
    var toolArranging by remember { mutableStateOf(false) }
    var toolPressedId by remember { mutableStateOf<String?>(null) }
    var toolDraggingId by remember { mutableStateOf<String?>(null) }
    var toolDragStart by remember { mutableStateOf(-1) }
    var toolDragTarget by remember { mutableStateOf(-1) }
    val toolDragOffsetState = remember { mutableStateOf(0f) }
    var toolDragOffsetPx by toolDragOffsetState
    var toolDragLastDxPx by remember { mutableStateOf(0f) }
    var toolDragInitScroll by remember { mutableStateOf(0) }
    var toolDragFingerXPx by remember { mutableStateOf(0f) }
    var toolBarBounds by remember { mutableStateOf(Rect.Zero) }
    var qualityPopOpen by remember { mutableStateOf(false) }
    var qualityCur by remember {
        mutableStateOf(NativeStorage.get("aq_q") ?: "flac")
    }
    val qualityHazeState = remember { HazeState() }
    var morePopOpen by remember { mutableStateOf(false) }
    var coverPopOpen by remember { mutableStateOf(false) }
    var eqPopOpen by remember { mutableStateOf(false) }
    var sleepPopOpen by remember { mutableStateOf(false) }
    var eqSel by remember {
        mutableStateOf((NativeStorage.get("aq_eq_sel") ?: "normal").let {
            if (it in listOf("normal","pop","rock","classical","dance","folk")) it else "normal"
        })
    }
    var coverStyle by remember {
        mutableStateOf(
            (NativeStorage.get("aq_cover_style") ?: "orig").let {
                if (it in listOf("orig","vinyl","polaroid","sleeve","halo","holo")) it else "orig"
            }
        )
    }
    val toolScrollState = rememberScrollState()
    val toolCellPx = with(density) {
        ((conf.screenWidthDp.dp - 54.dp) / 5.28f).toPx()
    }
    val toolBarLeftPx = with(density) { 18.dp.toPx() }
    val toolBarRightPx = with(density) { (conf.screenWidthDp.dp - 18.dp).toPx() }
    fun enterToolArrange() {
        if (toolArranging || isRadio) return // 电台四工具不编排，免弄乱听歌顺序
        toolArranging = true
        try { toolHaptic.performHapticFeedback(HapticFeedbackType.LongPress) } catch (_: Exception) {}
        try {
            Toast.makeText(toolContext, "编排模式：拖动排序，点空白处完成", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {}
    }
    fun exitToolArrange() {
        toolArranging = false
        toolDraggingId = null
        toolDragStart = -1
        toolDragTarget = -1
        toolDragOffsetPx = 0f
        toolPressedId = null
    }
    fun updateToolDragTarget() {
        if (toolDragStart < 0 || toolCellPx <= 0f) return
        toolDragTarget = (toolDragStart + (toolDragOffsetPx / toolCellPx).roundToInt())
            .coerceIn(0, visibleToolOrder.lastIndex)
    }
    // 抖动时钟：网页 aqJiggle .25s alternate，拖动中全停（drag-on）
    val toolJiggleState = remember { mutableStateOf(0L) }
    var toolJiggleMs by toolJiggleState
    LaunchedEffect(toolArranging, toolDraggingId) {
        if (!toolArranging || toolDraggingId != null) return@LaunchedEffect
        while (true) {
            awaitPosterUnderVisible()
            withFrameMillis { toolJiggleMs = it }
        }
    }
    // 拖到边缘自动滚（网页 dragLoop：离边 46px 内每帧滚 7px）
    LaunchedEffect(toolDraggingId) {
        if (toolDraggingId == null) return@LaunchedEffect
        val edgePx = with(density) { 46.dp.toPx() }
        val stepPx = with(density) { 7.dp.toPx() }
        while (toolDraggingId != null) {
            withFrameMillis { }
            val dir = when {
                toolDragFingerXPx < toolBarLeftPx + edgePx -> -1
                toolDragFingerXPx > toolBarRightPx - edgePx -> 1
                else -> 0
            }
            if (dir != 0) {
                val before = toolScrollState.value
                toolScrollState.dispatchRawDelta(dir * stepPx)
                val scrolled = toolScrollState.value - before
                if (scrolled != 0) {
                    // 边缘自动滚时手指不动，图标在内容坐标里要跟着
                    // 多走滚掉的量，屏幕上才还贴着手指
                    toolDragOffsetPx += scrolled
                    updateToolDragTarget()
                }
            }
        }
    }

    // 染色垫已撤(3.84.30,cheng 判「感觉也没用」):3.84.29 曾在此
    // 给主页盖氛围色垫压顶边闪线,真机无感,整段删除回到 3.84.28 形态
    Box(
        Modifier
            .fillMaxSize()
            .offset { IntOffset(0, offsetY.value.roundToInt()) }
            .alpha(pageAlpha.value)
            .background(if (darkUi) Color(0xFFFAFAFC) else Color.Black)
            // 编排时触摸工具栏外：退出并吞掉这一下（网页 document 捕获同款）
            .pointerInput(toolArranging) {
                if (!toolArranging) return@pointerInput
                awaitPointerEventScope {
                    var swallowId: androidx.compose.ui.input.pointer.PointerId? = null
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        for (change in event.changes) {
                            if (swallowId == change.id) {
                                change.consume()
                                if (!change.pressed) swallowId = null
                            } else if (change.pressed && change.previousPressed.not()) {
                                val b = toolBarBounds
                                val inBar = b != Rect.Zero &&
                                    change.position.x >= b.left && change.position.x <= b.right &&
                                    change.position.y >= b.top - with(density) { 36.dp.toPx() } &&
                                    change.position.y <= b.bottom
                                if (!inBar) {
                                    exitToolArrange()
                                    swallowId = change.id
                                    change.consume()
                                }
                            }
                        }
                    }
                }
            }
    ) {
      Box(
        Modifier.fillMaxSize().then(
            if ((qualityPopOpen || morePopOpen || coverPopOpen || eqPopOpen || sleepPopOpen) && AqHazeEnabled) {
                Modifier.hazeSource(qualityHazeState)
            } else Modifier
        )
      ) {
        // 氛围底(3.84.9 按网页 .np-bg 的几何与层序重做):网页背景
        // 是封面 145% 居中 cover 铺放,屏幕只见封面中央窗,位置对
        // 位置;层序=底 #FAFAFC → c1/c2 径向染色(原始色 .28/.22)
        // → 图(中央窗强模糊、sat 1.25、亮 1.12、alpha .80)→
        // 整叠先过 ::after 的 backdrop blur(12px) 扩散、再
        // saturate(1.4)(npBgSatPaint)→ 白罩 .35
        // (页面深主题 .32)。参数由 21 首网页版截图离线全栈模拟
        // 拟合(条带均差 8.2,旧栈真机约 14)。浅底走 composeLightBg
        // 离线合成 + npBgSatPaint 绘制;深底仍走旧路径
        @Composable
        fun AtmosphereBg(fullLayer: Boolean = false) {
        val bgDarkUi = if (fullLayer) true else darkUi
        val blurBmp = CoverBitmap(shownCover, blurred = true)
        if (immersive && !fullLayer) {
            // 沉浸：纯色底（取色 c1 原色），无模糊图
            Box(
                Modifier.fillMaxSize().background(
                    palette?.immC1 ?: if (bgDarkUi) Color(0xFFFAFAFC) else Color.Black
                )
            )
            return
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val bw = constraints.maxWidth
            val bh = constraints.maxHeight
            val pa = palette
            // 3.84.9 起此处条件曾写反(!darkUi):浅底页(darkUi=true,
            // 绝大多数歌)一直走下面的旧路径,composeLightBg 只在深底页
            // 跑过——3.84.10/3.84.11 调的扩散对浅底页全程没生效,真机
            // 剖面逐点不变就是这个原因。3.84.12 改回 darkUi。
            if (bgDarkUi && pa != null && blurBmp != null) {
                // 合成背景优先读切歌时预合成的缓存;未命中才后台现算
                // (3.84.18:此前在 remember 里同步现算,stackBlur 在主
                //  线程阻塞滑动帧——真机表现为迟滞+闪屏)
                // 3.84.22:合成改同步——composeLightBg 已降到 1/6 分辨
                // 率(内容是 σ≈50 的扩散糊图,拉伸回全屏看不出差别),
                // 一次几十毫秒,remember 里当场算完,首帧就是定版背景。
                // 此前 produceState 异步现算:约 0.2s 才换上,封面上下
                // 两条背景带一步跳变(cheng 两段录屏逐帧实锤);异步到
                // 达这件事本身就是闪的来源,不再依赖缓存命中与否
                val comp = remember(blurBmp, pa, bw, bh, shownCover) {
                    CoverCache.composedOf(shownCover) ?: runCatching {
                        composeLightBg(blurBmp, pa, bw, bh)
                    }.getOrNull()?.also { CoverCache.putComposed(shownCover, it) }
                }
                if (comp != null) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawContext.canvas.nativeCanvas.drawBitmap(
                            comp, null,
                            android.graphics.RectF(0f, 0f, size.width, size.height),
                            npBgSatPaint
                        )
                    }
                    Box(
                        Modifier.fillMaxSize().background(
                            Color.White.copy(alpha = if (st.pageDark) 0.32f else 0.35f)
                        )
                    )
                } else {
                    // 预合成未就绪:先用强模糊图本体顶上(经同款饱和漆
                    // 绘制+同罩),与合成背景只差染色与扩散,合成图到达
                    // 时是小步切换而非整片闪变(3.84.21:录屏实锤开页
                    // 约 0.2s 时背景一步跳变,封面上下两条背景带最扎眼
                    // ——此前拿纯平浅底垫场,那一步跳变最大)
                    Canvas(Modifier.fillMaxSize()) {
                        drawContext.canvas.nativeCanvas.drawBitmap(
                            blurBmp, null,
                            android.graphics.RectF(0f, 0f, size.width, size.height),
                            npBgSatPaint
                        )
                    }
                    Box(
                        Modifier.fillMaxSize().background(
                            Color.White.copy(alpha = if (st.pageDark) 0.32f else 0.35f)
                        )
                    )
                }
            } else {
                Box(Modifier.fillMaxSize()) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawRect(if (bgDarkUi) Color(0xFFFAFAFC) else Color.Black)
                        if (pa != null) {
                            drawRect(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        pa.c1.copy(alpha = if (bgDarkUi) 0.28f else 0.36f),
                                        Color.Transparent
                                    ),
                                    center = Offset(bw * 0.5f, -bh * 0.10f),
                                    radius = bw * 0.66f
                                )
                            )
                            drawRect(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        pa.c2.copy(alpha = if (bgDarkUi) 0.22f else 0.23f),
                                        Color.Transparent
                                    ),
                                    center = Offset(bw.toFloat(), bh * 0.40f),
                                    radius = bw * 0.45f
                                )
                            )
                        }
                    }
                    if (blurBmp != null) {
                        val imgMatrix = remember(bgDarkUi) {
                            ColorMatrix().apply {
                                setToSaturation(if (bgDarkUi) 1.4f else 1.45f)
                                val b = if (bgDarkUi) 1.16f else 0.7f
                                for (r in 0..2) {
                                    for (c in 0..2) {
                                        this[r, c] = this[r, c] * b
                                    }
                                }
                            }
                        }
                        Image(
                            blurBmp.asImageBitmap(), null,
                            Modifier.fillMaxSize(),
                            contentScale = ContentScale.FillBounds,
                            alpha = if (bgDarkUi) 0.9f else 0.85f,
                            colorFilter = ColorFilter.colorMatrix(imgMatrix)
                        )
                    }
                }
                Box(
                    Modifier.fillMaxSize().background(
                        if (bgDarkUi) {
                            Color.White.copy(alpha = if (st.pageDark) 0.32f else 0.48f)
                        } else {
                            Color.Black.copy(alpha = 0.35f)
                        }
                    )
                )
            }
        }
        }
        AtmosphereBg()
        val safeTop0 = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        if (immersive) {
            // 顶部清晰海报：贴上沿、高 min(52vh,460)、底部 mask 淡出
            val posterH = minOf(conf.screenHeightDp * 0.52f, 460f).dp
            val posterBmp = CoverBitmap(shownCover)
            if (posterBmp != null) {
                Box(
                    Modifier.fillMaxWidth().height(posterH)
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                brush = Brush.verticalGradient(
                                    0f to Color.Black, 0.55f to Color.Black,
                                    0.78f to Color.Black.copy(alpha = 0.7f),
                                    1f to Color.Transparent
                                ),
                                blendMode = BlendMode.DstIn
                            )
                        }
                ) {
                    Image(
                        posterBmp.asImageBitmap(), null,
                        Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        alignment = BiasAlignment(0f, -0.56f),
                        colorFilter = ColorFilter.colorMatrix(
                            ColorMatrix().apply {
                                setToSaturation(1.04f)
                                for (r in 0..2) for (c in 0..2) this[r, c] = this[r, c] * 0.96f
                            }
                        )
                    )
                    if (st.dmOn && !isRadio) {
                        // 弹幕位置对齐经典封面区，不贴顶（cheng 定）
                        DanmakuLayer(
                            st.songKey, st.playing,
                            Modifier.fillMaxWidth()
                                .padding(top = safeTop0 + 106.dp)
                                .height(minOf(conf.screenWidthDp * 0.72f, 320f).dp)
                        )
                    }
                }
            }
            // 横条叠海报上
            Box(
                Modifier.fillMaxWidth().padding(top = safeTop0 + 8.dp).then(dragMod),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.size(width = 36.dp, height = 5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color.White.copy(alpha = 0.35f))
                )
            }
        }

        val safeTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val safeBot = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        Column(Modifier.fillMaxSize()) {
            // 抓手(网页 .np-grab:margin-top = 10px + 安全区,36x5)。
            // 3.84.33:实测封面比网页高 26px≈7.4dp——网页文本行盒高
            // (浏览器 normal 行高约 1.4 倍字号)比 Compose 默认(约
            // 1.29)高约 4dp、安全区约差 3dp;此处补 3dp,余下靠信息
            // 区标题/歌手显式行高(见下)补齐,封面落点与网页一致
            if (immersive) {
                // 信息区在海报下方：margin-top min(46vh,400)、左对齐
                // 海报区整片可下拉关闭（cheng 实锤漏挂）
                Box(
                    Modifier.fillMaxWidth()
                        .height(minOf(conf.screenHeightDp * 0.46f, 400f).dp)
                        .then(dragMod)
                )
                Column(
                    Modifier.fillMaxWidth().then(dragMod)
                        .padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 2.dp)
                ) {
                    Text(
                        st.title.ifEmpty { "—" }, color = wht, fontSize = 24.sp,
                        lineHeight = 34.sp, letterSpacing = (-0.72).sp,
                        fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        st.artist, color = w70, fontSize = 16.sp, lineHeight = 22.sp,
                        letterSpacing = (-0.16).sp,
                        fontWeight = FontWeight.Medium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            } else {
            Spacer(Modifier.height(safeTop + 13.dp))
            Box(
                Modifier.fillMaxWidth().then(dragMod),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.size(width = 36.dp, height = 5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(wht.copy(alpha = 0.28f))
                )
            }
            // 信息区(网页 .np-info:padding 8/28/4;可拖关闭)
            Column(
                Modifier.fillMaxWidth().then(dragMod)
                    .padding(start = 28.dp, end = 28.dp, top = 8.dp, bottom = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    st.title.ifEmpty { "—" }, color = wht, fontSize = 22.sp,
                    lineHeight = 31.sp,
                    // 网页 .np-title 专项 -0.03em
                    letterSpacing = (-0.66).sp,
                    fontWeight = FontWeight.Bold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
                )
                Text(
                    st.artist, color = w70, fontSize = 16.sp, lineHeight = 22.sp,
                    letterSpacing = (-0.16).sp,
                    fontWeight = FontWeight.Medium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            }
            // 封面(网页 .np-art-wrap:margin-top 10、padding 8/36/12、
            // margin-bottom 4;.np-art = min(72vw, 320px)、圆角 16;可拖关闭)
            if (!immersive) {
            Spacer(Modifier.height(10.dp))
            val artSize = minOf(conf.screenWidthDp * 0.72f, 320f).dp
            Box(
                Modifier.fillMaxWidth().then(dragMod)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { st.lyricsFull = true }
                    .padding(start = 36.dp, end = 36.dp, top = 8.dp, bottom = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                val bmp = CoverBitmap(shownCover)
                CoverArt(coverStyle, bmp, st.title, st.playing, accent, artSize)
                if (st.dmOn && !isRadio) {
                    // 弹幕整屏宽:右边缘进、左边缘出(照网页 dmLayer 铺满 wrap)
                    DanmakuLayer(
                        st.songKey, st.playing,
                        Modifier.requiredWidth(conf.screenWidthDp.dp)
                            .height(artSize)
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            }
            Column(Modifier.fillMaxWidth().weight(1f)) {
            // 歌词(整行;点行进全屏;自动跟当前行,手动滚动后 3 秒内不抢)
            // 歌词区(3.84.33 照网页版结构):网页歌词框 flex:1 直抵
            // 进度区顶,故事/喜欢/评论行(.np-extra-links)是
            // position:absolute;bottom:100% 浮在进度区上方、叠在
            // 歌词框底部。此前原生把这行排在列表下方占流,列表被
            // 吃掉约 44dp(行 38+距 6):当前行比网页高约 2.8% 屏高、
            // 上下第二行被挤到框外渐隐区里看不见(cheng 录屏实锤
            // 只各露一行)。改同构:外 Box 占满弹性区(空态同理,
            // 3.84.26),故事行改浮层贴框底,列表直抵进度区间距
            Box(Modifier.fillMaxWidth().weight(1f)) {
            // 电台无歌词区（cheng 2026-12-22 定藏）
            if (!isRadio) LyricsListContent(
                shownPosState, st.lyrics, lyOn, wht, darkUi, accent,
                st.transOn, st.ktvOn, ktvPosState, w50, w70, onSeek, onTool,
                full = false,
                onToggleFull = { st.lyricsFull = true },
                alignLeft = immersive
            )
            // 故事(左)/喜欢+评论(右)浮层:贴歌词框底部(网页
            // .np-extra-links 浮在歌词框底同理,歌词从其下滚过)。
            // 3.84.34 喜欢/评论照网页 .np-extra-ic:钮 30x28、图标
            // 20、描边 1.8、色 --label-2(浅底 rgba(60,60,67,.72)/
            // 深底 rgba(235,235,245,.68))、两钮间隔 8;喜欢态网页
            // 是固定粉 #FA2D48 填充(非主题色)。整行下移量 3.84.37
            // 改 9dp:双截图实测图标底边到进度线网页 60px(≈28dp)、
            // App 74px(≈35dp),差约 7dp,offset 2->9 补掉
            val label2 = if (darkUi) Color(0xFF3C3C43).copy(alpha = 0.72f)
                else Color(0xFFEBEBF5).copy(alpha = 0.68f)
            if (!isRadio) Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .offset(y = 9.dp)
                    .padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (st.storyOn && !immersive) {
                    Box(
                        Modifier.size(width = 30.dp, height = 28.dp).clip(CircleShape)
                            .aqClickable(0.88f, 1f) { onTool("story") },
                        contentAlignment = Alignment.Center
                    ) {
                        SvgIconStroke(
                            "M12 2.5l2.1 6.4 6.4 2.1-6.4 2.1L12 19.5l-2.1-6.4-6.4-2.1 6.4-2.1zM19 2v3M17.5 3.5h3M5 17v3M3.5 18.5h3",
                            20.dp, label2, 1.8.dp
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                if (!immersive) Box(
                    Modifier.size(width = 30.dp, height = 28.dp).clip(CircleShape)
                        .likeFxAnchor()
                        .aqClickable(0.88f, 1f) { onFav() },
                    contentAlignment = Alignment.Center
                ) {
                    if (st.fav) SvgIcon(P_HEART, 20.dp, Color(0xFFFA2D48))
                    else SvgIconStroke(P_HEART, 20.dp, label2, 1.8.dp)
                }
                if (st.commentOn && !immersive) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(width = 30.dp, height = 28.dp).clip(CircleShape)
                            .aqClickable(0.88f, 1f) { onTool("comment") },
                        contentAlignment = Alignment.Center
                    ) {
                        SvgIconStroke(P_COMMENT, 20.dp, label2, 1.8.dp)
                    }
                }
            }
            if (immersive && !isRadio) {
                // 右侧竖排：故事/评论/喜欢/译（cheng 定，治歌词重叠）
                Column(
                    Modifier.align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        "译",
                        color = if (st.transOn) accent else label2,
                        fontSize = 15.sp, lineHeight = 20.sp,
                        fontWeight = if (st.transOn) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.clip(CircleShape)
                            .aqClickable { onTool("trans") }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                    if (st.storyOn) {
                        Box(
                            Modifier.size(36.dp).clip(CircleShape)
                                .aqClickable(0.88f, 1f) { onTool("story") },
                            contentAlignment = Alignment.Center
                        ) {
                            SvgIconStroke(
                                "M12 2.5l2.1 6.4 6.4 2.1-6.4 2.1L12 19.5l-2.1-6.4-6.4-2.1 6.4-2.1zM19 2v3M17.5 3.5h3M5 17v3M3.5 18.5h3",
                                22.dp, label2, 1.8.dp
                            )
                        }
                    }
                    if (st.commentOn) {
                        Box(
                            Modifier.size(36.dp).clip(CircleShape)
                                .aqClickable(0.88f, 1f) { onTool("comment") },
                            contentAlignment = Alignment.Center
                        ) { SvgIconStroke(P_COMMENT, 22.dp, label2, 1.8.dp) }
                    }
                    Box(
                        Modifier.size(36.dp).clip(CircleShape)
                            .likeFxAnchor()
                            .aqClickable(0.88f, 1f) { onFav() },
                        contentAlignment = Alignment.Center
                    ) {
                        if (st.fav) SvgIcon(P_HEART, 22.dp, Color(0xFFFA2D48))
                        else SvgIconStroke(P_HEART, 22.dp, label2, 1.8.dp)
                    }
                }
            }
            }
            }
            Spacer(Modifier.height(6.dp))
            // 进度(四种样式与网页版一致:orbit 星轨/heart 心跳波/
            // bar 线条/glow 流光,跟随网页设置 aq_np_seek)
            ProgressSeek(
                shownPosState, st.durMs, st.seekStyle, st.playing,
                darkUi, st.npAccent, wht, seekingState, seekPosState, onSeek,
                live = isRadio
            )
            // 时间行留白对齐网页 .np-time(padding 4/24/8,3.84.25):
            // 此前原生是光秃一行字、比网页少 12dp——这才是进度条
            // 位置偏低的主因;3.84.24 把星轨盒高 48 改 36 只动了
            // 波形大小,盒底锚定下中心反而降了 6dp,方向算反了
            Row(
                Modifier.fillMaxWidth()
                    .padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 8.dp)
            ) {
                ElapsedTimeText(shownPosState, w55)
                Spacer(Modifier.weight(1f))
                Text(
                    if (isRadio) "直播" else fmtTime(st.durMs),
                    color = w55, fontSize = 11.sp, letterSpacing = (-0.11).sp
                )
            }
            // 控制行(网页 .np-controls:padding 8/18/10、gap 26)
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(26.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val sideTint = wht.copy(alpha = 0.88f)
                Box(
                    Modifier.size(40.dp).clip(CircleShape).aqClickable {
                        if (isRadio) {
                            // 随机换台（cheng 2026-12-22 定，队列内随机）
                            try {
                                val act = MainActivity.instance
                                act?.startService(
                                    android.content.Intent(act, KeepAliveService::class.java)
                                        .setAction(KeepAliveService.ACTION_BRAIN_CMD)
                                        .putExtra("cmd", "randomradio")
                                )
                            } catch (_: Exception) {
                            }
                        } else onMode()
                    },
                    contentAlignment = Alignment.Center
                ) {
                    if (isRadio) {
                        SvgIcon(P_SHUFFLE, 22.dp, sideTint)
                    } else {
                    when (st.mode) {
                        "shuffle" -> SvgIcon(P_SHUFFLE, 22.dp, sideTint)
                        "single" -> Box(contentAlignment = Alignment.Center) {
                            SvgIcon(P_REPEAT, 22.dp, sideTint)
                            Text(
                                "1", color = sideTint, fontSize = 8.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.offset(y = 1.dp)
                            )
                        }
                        else -> SvgIcon(P_REPEAT, 22.dp, sideTint)
                    }
                    }
                }
                Box(
                    Modifier.size(56.dp).clip(CircleShape).aqClickable { onPrev() },
                    contentAlignment = Alignment.Center
                ) { SvgIcon(P_PREV, 36.dp, wht) }
                Box(
                    // 播放键 64/44(3.84.29):网页 .np-play 实读
                    // 64px !important、svg 44px——3.84.1 审计读漏了
                    // 这条覆盖规则、误记 56/34,控制行因此矮 8dp,
                    // 上面进度/时间整串低 8dp(cheng 两图实测对账)
                    Modifier.size(64.dp).clip(CircleShape).aqClickable { onToggle() },
                    contentAlignment = Alignment.Center
                ) { SvgIcon(if (st.playing) P_PAUSE else P_PLAY, 44.dp, wht) }
                Box(
                    Modifier.size(56.dp).clip(CircleShape).aqClickable { onNext() },
                    contentAlignment = Alignment.Center
                ) { SvgIcon(P_NEXT, 36.dp, wht) }
                Box(
                    Modifier.size(40.dp).clip(CircleShape).aqClickable { onQueue() },
                    contentAlignment = Alignment.Center
                ) { SvgIconStroke("M4 6h16M4 12h16M4 18h10", 22.dp, sideTint, 2.2.dp) }
            }
            // 工具卡(网页 .np-tools 同款:margin 4/18/(18+安全区)、圆角 18、
            // padding 6;每格宽 = (卡内宽 - 6) / 5.28,一屏正好露 5.28 个;
            // 倍速/定时原生直改,其余经 onTool 切网页播放页执行)
            Spacer(Modifier.height(4.dp))
            val toolFg = if (darkUi) {
                Color(0xFF1C1C1E).copy(alpha = 0.72f)
            } else {
                Color.White.copy(alpha = 0.78f)
            }
            val rateText = if (st.rate == st.rate.toLong().toFloat()) {
                "${st.rate.toLong()}.0x"
            } else "${st.rate}x"
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                val cellW = if (isRadio) (maxWidth - 12.dp) / visibleToolOrder.size.coerceAtLeast(1).toFloat()
                    else (maxWidth - 12.dp - 6.dp) / 5.28f
                Box(
                    Modifier.fillMaxWidth()
                        .onGloballyPositioned { c ->
                            val p = c.positionInRoot()
                            toolBarBounds = Rect(
                                p.x, p.y,
                                p.x + c.size.width, p.y + c.size.height
                            )
                        }
                ) {
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(
                                if (immersive) Color.White.copy(alpha = 0.12f)
                                else if (darkUi) Color.White.copy(alpha = 0.55f)
                                else Color(0xFF1C1C1E).copy(alpha = 0.55f)
                            )
                            .horizontalScroll(toolScrollState)
                            .padding(horizontal = 6.dp, vertical = 3.5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        visibleToolOrder.forEachIndexed { index, id ->
                            val label: String
                            val on: Boolean
                            val action: () -> Unit
                            when (id) {
                                "speed" -> {
                                    label = rateText; on = false
                                    action = {
                                        val steps = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
                                        val cur = steps.minByOrNull {
                                            kotlin.math.abs(it - st.rate)
                                        } ?: 1f
                                        onRate(steps[(steps.indexOf(cur) + 1) % steps.size])
                                    }
                                }
                                "fav" -> {
                                    val cur = NativeRadioStore.stationForKey(
                                        st.songKey, st.title, st.cover
                                    )
                                    label = "收藏"
                                    on = cur != null && NativeRadioStore.isFav(cur)
                                    action = {
                                        if (cur != null) {
                                            val was = NativeRadioStore.isFav(cur)
                                            NativeRadioStore.toggleFav(cur)
                                            if (!was) {
                                                try {
                                                    NativeLikeFxStore.play()
                                                } catch (_: Exception) {
                                                }
                                            } else {
                                                NativeLikeFxStore.kind = ""
                                            }
                                        }
                                    }
                                }
                                "sleep" -> {
                                    label = st.sleepLabel; on = st.sleepLabel != "定时"
                                    action = { sleepPopOpen = true }
                                }
                                "quality" -> {
                                    label = "音质"; on = false
                                    action = {
                                        qualityCur = NativeStorage.get("aq_q") ?: "flac"
                                        qualityPopOpen = true
                                    }
                                }
                                "poster" -> { label = "海报"; on = false; action = { onTool("poster") } }
                                "roam" -> { label = "漫游"; on = false; action = {
                                        if (st.title.isEmpty()) {
                                            try { Toast.makeText(toolContext, "先播放一首歌吧", Toast.LENGTH_SHORT).show() } catch (_: Exception) {}
                                        } else NativeRoamStore.open(st.title, st.artist)
                                    } }
                                "danmaku" -> { label = "弹幕"; on = st.dmOn; action = { onTool("danmaku") } }
                                "eq" -> { label = "音效"; on = eqSel != "normal"; action = {
                                        val st = eqReadState(toolContext)
                                        if (!st.optBoolean("available", false)) {
                                            try { Toast.makeText(toolContext, "当前设备不支持音效", Toast.LENGTH_SHORT).show() } catch (_: Exception) {}
                                        } else eqPopOpen = true
                                    } }
                                "cover" -> { label = "封面"; on = coverStyle != "orig"; action = { coverPopOpen = true } }
                                "ktv" -> { label = "跟唱"; on = st.ktvOn; action = { onTool("ktv") } }
                                else -> {
                                    label = "切源"; on = false
                                    action = { morePopOpen = true }
                                }
                            }
                            val dragging = toolDraggingId == id
                            val shiftTarget = when {
                                toolDraggingId == null || dragging -> 0f
                                toolDragTarget > toolDragStart &&
                                    index > toolDragStart && index <= toolDragTarget -> -toolCellPx
                                toolDragTarget < toolDragStart &&
                                    index >= toolDragTarget && index < toolDragStart -> toolCellPx
                                else -> 0f
                            }
                            ToolItem(
                                id, label, toolFg, accent, on, cellW,
                                pressed = toolPressedId == id && !toolArranging,
                                jiggleState = toolJiggleState,
                                jiggleIndex = index,
                                jiggleOn = toolArranging && toolDraggingId == null,
                                dragOffsetState = toolDragOffsetState,
                                shiftPx = shiftTarget,
                                shiftAnim = !dragging && toolDraggingId != null,
                                dragging = dragging,
                                dragBg = if (darkUi) Color.White else Color(0xFF1C1C1E),
                                gesture = Modifier.pointerInput(id, index, label) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val down = awaitPointerEvent().changes
                                                .firstOrNull { it.pressed && !it.previousPressed }
                                                ?: continue
                                            val wasArranging = toolArranging
                                            val downPos = down.position
                                            val downT = SystemClock.uptimeMillis()
                                            val initScroll = toolScrollState.value
                                            var mode: String? = null
                                            var enteredAt = if (wasArranging) downT else 0L
                                            var maxDx = 0f
                                            var maxDy = 0f
                                            var firstMoveElapsed: Long? = null
                                            var finished = false
                                            toolPressedId = id
                                            while (!finished) {
                                                val elapsed = SystemClock.uptimeMillis() - downT
                                                val waitMs = when {
                                                    mode != null -> Long.MAX_VALUE
                                                    !toolArranging && elapsed < 500 -> 500 - elapsed
                                                    else -> Long.MAX_VALUE
                                                }
                                                val event = if (waitMs == Long.MAX_VALUE) {
                                                    awaitPointerEvent()
                                                } else {
                                                    withTimeoutOrNull(waitMs) {
                                                        awaitPointerEvent()
                                                    }
                                                }
                                                if (event == null) {
                                                    // 长按 500ms 到点：进编排，
                                                    // 同一根手指接着能拖（网页 cand 同款）
                                                    if (!toolArranging &&
                                                        maxDx <= 10.dp.toPx() &&
                                                        maxDy <= 18.dp.toPx() &&
                                                        kotlin.math.abs(
                                                            toolScrollState.value - initScroll
                                                        ) <= 2
                                                    ) {
                                                        enterToolArrange()
                                                        enteredAt = SystemClock.uptimeMillis() - 200
                                                    }
                                                    continue
                                                }
                                                val ch = event.changes
                                                    .firstOrNull { it.id == down.id }
                                                if (ch == null) {
                                                    finished = true
                                                    break
                                                }
                                                val dx = ch.position.x - downPos.x
                                                val dy = ch.position.y - downPos.y
                                                if (kotlin.math.abs(dx) > maxDx) {
                                                    maxDx = kotlin.math.abs(dx)
                                                }
                                                if (kotlin.math.abs(dy) > maxDy) {
                                                    maxDy = kotlin.math.abs(dy)
                                                }
                                                if (!ch.pressed) {
                                                    when {
                                                        mode == "drag" -> {
                                                            if (toolDragTarget >= 0 &&
                                                                toolDragTarget != toolDragStart
                                                            ) {
                                                                val vis = visibleToolOrder.toMutableList()
                                                                val movedId = vis.removeAt(toolDragStart)
                                                                vis.add(toolDragTarget, movedId)
                                                                val order = if (immersive && "cover" in toolOrder) {
                                                                    vis.toMutableList().apply {
                                                                        add(
                                                                            toolOrder.indexOf("cover")
                                                                                .coerceIn(0, size),
                                                                            "cover"
                                                                        )
                                                                    }
                                                                } else vis
                                                                toolOrder = order
                                                                NativeStorage.set(
                                                                    "aq_tools_order",
                                                                    order.joinToString(",")
                                                                )
                                                            }
                                                            toolDraggingId = null
                                                            toolDragStart = -1
                                                            toolDragTarget = -1
                                                            toolDragOffsetPx = 0f
                                                        }
                                                        mode == "scroll" -> { }
                                                        toolArranging -> { }
                                                        SystemClock.uptimeMillis() - downT <= 500 &&
                                                            maxDx <= 10.dp.toPx() &&
                                                            maxDy <= 18.dp.toPx() &&
                                                            kotlin.math.abs(
                                                                toolScrollState.value - initScroll
                                                            ) <= 2 -> action()
                                                    }
                                                    finished = true
                                                    break
                                                }
                                                if (mode == null && toolArranging) {
                                                    val candElapsed =
                                                        SystemClock.uptimeMillis() - enteredAt
                                                    val adx = kotlin.math.abs(dx)
                                                    val ady = kotlin.math.abs(dy)
                                                    if (firstMoveElapsed == null &&
                                                        (adx > 6.dp.toPx() || ady > 6.dp.toPx())
                                                    ) {
                                                        firstMoveElapsed = candElapsed
                                                    }
                                                    when {
                                                        // 没按压、手指一落就动：不管轻滑快滑
                                                        // 都是滑工具栏，交给系统滚动
                                                        firstMoveElapsed != null &&
                                                            firstMoveElapsed!! < 150 &&
                                                            adx > ady * 1.5f -> {
                                                            mode = "scroll"
                                                        }
                                                        // 按住不动满 150ms 再动：拖工具
                                                        candElapsed >= 150 &&
                                                            (adx > 6.dp.toPx() ||
                                                                ady > 6.dp.toPx()) -> {
                                                            mode = "drag"
                                                            toolDraggingId = id
                                                            toolDragStart = index
                                                            toolDragTarget = index
                                                            toolDragInitScroll = toolScrollState.value
                                                            toolDragLastDxPx = dx
                                                            toolDragOffsetPx = dx
                                                        }
                                                    }
                                                }
                                                when (mode) {
                                                    "scroll" -> { }
                                                    "drag" -> {
                                                        ch.consume()
                                                        toolDragLastDxPx = dx
                                                        // dx 是图标本地坐标，已含工具栏
                                                        // 滚掉的量，再加一遍滚动量图标
                                                        // 就会跑到手指前面、不跟手
                                                        toolDragOffsetPx = dx
                                                        toolDragFingerXPx = toolBarLeftPx +
                                                            6.dp.toPx() + index * toolCellPx -
                                                            initScroll + downPos.x + dx -
                                                            (toolScrollState.value - initScroll)
                                                        updateToolDragTarget()
                                                    }
                                                }
                                            }
                                            if (toolPressedId == id) toolPressedId = null
                                        }
                                    }
                                }
                            )
                        }
                        // 壳专属:回网页播放页(网页版工具卡无此项,原生需要这个出口)
                        // 3.96.0：数据模式下网页播放页不存在，此入口不显示
                        if (showWebBtn) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.width(cellW)
                                    .clip(RoundedCornerShape(12.dp))
                                    .aqClickable { if (!toolArranging) onOpenWeb() }
                                    .padding(vertical = 5.dp)
                            ) {
                                SvgIcon(P_GRID, 24.dp, toolFg)
                                Spacer(Modifier.height(3.dp))
                                Text("网页版", color = toolFg, fontSize = 11.sp, maxLines = 1, letterSpacing = (-0.11).sp)
                            }
                        }
                    }
                    // 完成：贴工具栏上方、右缘与工具栏对齐，字色同工具，
                    // 跟着一起抖（网页 #arrDone 原样）
                    if (toolArranging) {
                        Text(
                            "完成",
                            color = toolFg,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight(600),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 6.dp, y = (-28).dp)
                                .graphicsLayer {
                                    rotationZ = if (toolDraggingId == null) {
                                        val t = (toolJiggleState.value % 500L).toFloat() / 250f
                                        val tri = if (t <= 1f) t else 2f - t
                                        -1.7f + 3.4f * tri
                                    } else 0f
                                    transformOrigin = TransformOrigin(0.5f, 0.62f)
                                }
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { exitToolArrange() }
                                .padding(6.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(18.dp + safeBot))
        }
        // 全屏歌词层：盖在播放页上面的一整层，只剩歌词；点任意处
        // 瞬间退出（同侧边返回），上下留白对称（安全区+56）
        if (st.lyricsFull) {
            Box(
                Modifier.fillMaxSize()
                    .background(if (fullDarkUi) Color(0xFFFAFAFC) else Color.Black)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { st.lyricsFull = false }
            ) {
                AtmosphereBg(fullLayer = true)
                Box(
                    Modifier.fillMaxSize().padding(
                        top = safeTop + 56.dp, bottom = safeBot + 56.dp
                    )
                ) {
                    LyricsListContent(
                        shownPosState, st.lyrics, fullLyOn, fullWht, fullDarkUi, accent,
                        st.transOn, st.ktvOn, ktvPosState,
                        fullWht.copy(alpha = 0.5f),
                        fullWht.copy(alpha = if (fullDarkUi) 0.62f else 0.72f),
                        onSeek, onTool,
                        full = true,
                        onToggleFull = { st.lyricsFull = false }
                    )
                }
            }
        }
      }

        // 音质弹层（照网页 .q-pop：168 宽、圆角 14、选项 14px＋
        // 11px 副标、选中主题色＋✓，定位在音质按钮上方）
        if (qualityPopOpen) {
            Box(
                Modifier.fillMaxSize().clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { qualityPopOpen = false }
            )
            val qIdx = visibleToolOrder.indexOf("quality").coerceAtLeast(0)
            val anchorCenterPx = toolBarLeftPx + with(density) { 6.dp.toPx() } +
                qIdx * toolCellPx - toolScrollState.value + toolCellPx / 2f
            val popWPx = with(density) { 168.dp.toPx() }
            val screenWPx = with(density) { conf.screenWidthDp.dp.toPx() }
            val popLeftPx = (anchorCenterPx - popWPx / 2f).coerceIn(
                with(density) { 12.dp.toPx() },
                (screenWPx - popWPx - with(density) { 12.dp.toPx() })
                    .coerceAtLeast(with(density) { 12.dp.toPx() })
            )
            val popFg = if (darkUi) Color(0xFF1C1C1E) else Color.White
            Column(
                Modifier
                    .align(Alignment.BottomStart)
                    .offset(
                        x = with(density) { popLeftPx.toDp() },
                        y = -(18.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 65.dp)
                    )
                    .width(168.dp)
                    
                    .clip(RoundedCornerShape(14.dp))
            ) {
              Box {
                // 网页 .q-pop 毛玻璃：backdrop saturate(200%) blur(40px)
                // ＋白 0.72（深色 44,44,46 的 0.78）罩
                if (AqHazeEnabled) {
                    Box(
                        Modifier.matchParentSize().hazeBlur(
                            HazeInput.Sources(qualityHazeState),
                            style = HazeBlurStyle {
                                blurRadius(40.dp)
                                backgroundColor(Color(0xFFEDEDEF))
                                noiseFactor(0f)
                                colorEffects(
                                    listOf(
                                        HazeColorEffect.colorFilter(
                                            ColorFilter.colorMatrix(
                                                ColorMatrix().apply {
                                                    setToSaturation(2.0f)
                                                }
                                            )
                                        )
                                    )
                                )
                            },
                            expandLayerBounds = false
                        )
                    )
                }
                Box(
                    Modifier.matchParentSize().background(
                        if (darkUi) Color.White.copy(alpha = 0.72f)
                        else Color(0xFF2C2C2E).copy(alpha = 0.78f)
                    )
                )
                Column(Modifier.padding(6.dp)) {
                val qOpts = listOf(
                    Triple("128k", "标准", "128k"),
                    Triple("192k", "较高", "192k"),
                    Triple("320k", "高品", "320k MP3"),
                    Triple("flac", "无损", "FLAC"),
                    Triple("hires", "Hi-Res", "高解析"),
                    Triple("master", "母带", "Master")
                )
                qOpts.forEach { (q, name, sub) ->
                    val on = qualityCur == q
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (on) accent.copy(alpha = 0.10f)
                                else Color.Transparent
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                qualityCur = q
                                qualityPopOpen = false
                                NativeStorage.set("aq_q", q)
                                try { NativeSources.onStorageChanged("aq_q") } catch (_: Exception) {}
                                try { NativeSetEngine.onStorageChanged("aq_q") } catch (_: Exception) {}
                                try {
                                    Toast.makeText(
                                        toolContext, "已设为$name",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } catch (_: Exception) {}
                                onQuality(q)
                            }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                name,
                                color = if (on) accent else popFg,
                                fontSize = 14.sp,
                                fontWeight = if (on) FontWeight(600) else FontWeight.Normal,
                                maxLines = 1
                            )
                            Text(
                                sub,
                                color = popFg.copy(alpha = 0.45f),
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                        if (on) {
                            Text("✓", color = accent, fontSize = 14.sp)
                        }
                    }
                }
                }
              }
            }
        }

        // 定时弹层（照网页 openSleepSheet：180 宽、标题「定时关闭」、
        // 关闭/15/30/45/60 分钟/播完本首，样式同音质卡）
        if (sleepPopOpen) {
            Box(
                Modifier.fillMaxSize().clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { sleepPopOpen = false }
            )
            val sIdx = visibleToolOrder.indexOf("sleep").coerceAtLeast(0)
            val sAnchorCenterPx = toolBarLeftPx + with(density) { 6.dp.toPx() } +
                sIdx * toolCellPx - toolScrollState.value + toolCellPx / 2f
            val sPopWPx = with(density) { 180.dp.toPx() }
            val sScreenWPx = with(density) { conf.screenWidthDp.dp.toPx() }
            val sPopLeftPx = (sAnchorCenterPx - sPopWPx / 2f).coerceIn(
                with(density) { 12.dp.toPx() },
                (sScreenWPx - sPopWPx - with(density) { 12.dp.toPx() })
                    .coerceAtLeast(with(density) { 12.dp.toPx() })
            )
            val sPopFg = if (darkUi) Color(0xFF1C1C1E) else Color.White
            Column(
                Modifier
                    .align(Alignment.BottomStart)
                    .offset(
                        x = with(density) { sPopLeftPx.toDp() },
                        y = -(18.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 65.dp)
                    )
                    .width(180.dp)
                    .clip(RoundedCornerShape(14.dp))
            ) {
              Box {
                if (AqHazeEnabled) {
                    Box(
                        Modifier.matchParentSize().hazeBlur(
                            HazeInput.Sources(qualityHazeState),
                            style = HazeBlurStyle {
                                blurRadius(40.dp)
                                backgroundColor(Color(0xFFEDEDEF))
                                noiseFactor(0f)
                                colorEffects(
                                    listOf(
                                        HazeColorEffect.colorFilter(
                                            ColorFilter.colorMatrix(
                                                ColorMatrix().apply {
                                                    setToSaturation(2.0f)
                                                }
                                            )
                                        )
                                    )
                                )
                            },
                            expandLayerBounds = false
                        )
                    )
                }
                Box(
                    Modifier.matchParentSize().background(
                        if (darkUi) Color.White.copy(alpha = 0.72f)
                        else Color(0xFF2C2C2E).copy(alpha = 0.78f)
                    )
                )
                Column(Modifier.padding(6.dp)) {
                Text(
                    "定时关闭",
                    color = sPopFg.copy(alpha = 0.45f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight(600),
                    modifier = Modifier.padding(start = 12.dp, top = 6.dp, bottom = 4.dp)
                )
                val sOptsAll = listOf(
                    Triple(0, false, "关闭定时" to "取消倒计时"),
                    Triple(15, false, "15 分钟" to ""),
                    Triple(30, false, "30 分钟" to ""),
                    Triple(45, false, "45 分钟" to ""),
                    Triple(60, false, "60 分钟" to ""),
                    Triple(0, true, "播完本首" to "本曲结束后停止")
                )
                val sOpts = if (isRadio) sOptsAll.filter { !it.second } else sOptsAll
                sOpts.forEach { (mins, after, nameSub) ->
                    val (name, sub) = nameSub
                    val label = when {
                        after -> "本首后"
                        mins > 0 -> mins.toString() + "分"
                        else -> "定时"
                    }
                    val on = st.sleepLabel == label
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (on) accent.copy(alpha = 0.10f)
                                else Color.Transparent
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                sleepPopOpen = false
                                onSleep(mins, after, label)
                                try {
                                    Toast.makeText(
                                        toolContext,
                                        when {
                                            after -> "播完本首后关闭"
                                            mins > 0 -> "定时 " + mins + " 分钟后关闭"
                                            else -> "已取消定时"
                                        },
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } catch (_: Exception) {}
                            }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                name,
                                color = if (on) accent else sPopFg,
                                fontSize = 14.sp,
                                fontWeight = if (on) FontWeight(600) else FontWeight.Normal,
                                maxLines = 1
                            )
                            if (sub.isNotEmpty()) {
                                Text(
                                    sub,
                                    color = sPopFg.copy(alpha = 0.45f),
                                    fontSize = 11.sp,
                                    maxLines = 1
                                )
                            }
                        }
                        if (on) {
                            Text("✓", color = accent, fontSize = 14.sp)
                        }
                    }
                }
                }
              }
            }
        }

        // 切源弹层（照网页 .np-more-pop：音源/平台/歌词三行，
        // 毛玻璃同音质卡，定位在切源按钮上方）
        if (morePopOpen) {
            Box(
                Modifier.fillMaxSize().clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { morePopOpen = false }
            )
            val mIdx = visibleToolOrder.indexOf("more").coerceAtLeast(0)
            val mAnchorPx = toolBarLeftPx + with(density) { 6.dp.toPx() } +
                mIdx * toolCellPx - toolScrollState.value + toolCellPx / 2f
            val mPopWPx = with(density) { 94.dp.toPx() }
            val mScreenWPx = with(density) { conf.screenWidthDp.dp.toPx() }
            // 照网页：卡中心对齐工具中心，左距随工具位置走，只钳边 10
            val mLeftPx = (mAnchorPx - mPopWPx / 2f).coerceIn(
                with(density) { 12.dp.toPx() },
                (mScreenWPx - mPopWPx - with(density) { 12.dp.toPx() })
                    .coerceAtLeast(with(density) { 12.dp.toPx() })
            )
            val mFg = if (darkUi) Color(0xFF1C1C1E) else Color.White
            Column(
                Modifier
                    .align(Alignment.BottomStart)
                    .offset(
                        x = with(density) { mLeftPx.toDp() },
                        y = -(18.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 65.dp)
                    )
                    .width(94.dp)
                    
                    .clip(RoundedCornerShape(14.dp))
            ) {
              Box {
                if (AqHazeEnabled) {
                    Box(
                        Modifier.matchParentSize().hazeBlur(
                            HazeInput.Sources(qualityHazeState),
                            style = HazeBlurStyle {
                                blurRadius(40.dp)
                                backgroundColor(Color(0xFFEDEDEF))
                                noiseFactor(0f)
                                colorEffects(
                                    listOf(
                                        HazeColorEffect.colorFilter(
                                            ColorFilter.colorMatrix(
                                                ColorMatrix().apply {
                                                    setToSaturation(2.0f)
                                                }
                                            )
                                        )
                                    )
                                )
                            },
                            expandLayerBounds = false
                        )
                    )
                }
                Box(
                    Modifier.matchParentSize().background(
                        if (darkUi) Color.White.copy(alpha = 0.72f)
                        else Color(0xFF2C2C2E).copy(alpha = 0.78f)
                    )
                )
                Column(Modifier.padding(6.dp)) {
                    val mOpts = listOf(
                        Triple("switchsrc", "音源", "M4 7h12M14 4l4 3-4 3M20 17H8M10 14l-4 3 4 3"),
                        Triple("switchplat", "平台", "M4.5 3h4A1.5 1.5 0 0 1 10 4.5v4A1.5 1.5 0 0 1 8.5 10h-4A1.5 1.5 0 0 1 3 8.5v-4A1.5 1.5 0 0 1 4.5 3zM15.5 3h4A1.5 1.5 0 0 1 21 4.5v4A1.5 1.5 0 0 1 19.5 10h-4A1.5 1.5 0 0 1 14 8.5v-4A1.5 1.5 0 0 1 15.5 3zM4.5 14h4A1.5 1.5 0 0 1 10 15.5v4A1.5 1.5 0 0 1 8.5 21h-4A1.5 1.5 0 0 1 3 19.5v-4A1.5 1.5 0 0 1 4.5 14zM15.5 14h4A1.5 1.5 0 0 1 21 15.5v4A1.5 1.5 0 0 1 19.5 21h-4A1.5 1.5 0 0 1 14 19.5v-4A1.5 1.5 0 0 1 15.5 14z"),
                        Triple("rematch", "歌词", "M4 5h12M4 10h16M4 15h10M4 20h14M19 3.5a1.5 1.5 0 1 0 0.001 0z")
                    )
                    mOpts.forEach { (act, name, path) ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    morePopOpen = false
                                    onTool(act)
                                }
                                .height(37.4.dp)
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            SvgIconStroke(path, 15.dp, accent, 1.25.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                name, color = mFg,
                                fontSize = 14.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
              }
            }
        }
        // 封面弹层(照网页 openCoverPop:180宽、标题「封面」、六项、
        // 点选不关卡逐项看变化,定位封面按钮上方)
        if (coverPopOpen) {
            Box(
                Modifier.fillMaxSize().clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { coverPopOpen = false }
            )
            val cIdx = toolOrder.indexOf("cover").coerceAtLeast(0)
            val cAnchorPx = toolBarLeftPx + with(density) { 6.dp.toPx() } +
                cIdx * toolCellPx - toolScrollState.value + toolCellPx / 2f
            val cPopWPx = with(density) { 180.dp.toPx() }
            val cScreenWPx = with(density) { conf.screenWidthDp.dp.toPx() }
            val cLeftPx = (cAnchorPx - cPopWPx / 2f).coerceIn(
                with(density) { 12.dp.toPx() },
                (cScreenWPx - cPopWPx - with(density) { 12.dp.toPx() })
                    .coerceAtLeast(with(density) { 12.dp.toPx() })
            )
            val cFg = if (darkUi) Color(0xFF1C1C1E) else Color.White
            Column(
                Modifier.align(Alignment.BottomStart)
                    .offset(
                        x = with(density) { cLeftPx.toDp() },
                        y = -(18.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 65.dp)
                    )
                    .width(180.dp).clip(RoundedCornerShape(14.dp))
            ) {
              Box {
                if (AqHazeEnabled) {
                    Box(
                        Modifier.matchParentSize().hazeBlur(
                            HazeInput.Sources(qualityHazeState),
                            style = HazeBlurStyle {
                                blurRadius(40.dp)
                                backgroundColor(Color(0xFFEDEDEF))
                                noiseFactor(0f)
                                colorEffects(listOf(HazeColorEffect.colorFilter(
                                    ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(2.0f) })
                                )))
                            },
                            expandLayerBounds = false
                        )
                    )
                }
                Box(Modifier.matchParentSize().background(
                    if (darkUi) Color.White.copy(alpha = 0.72f) else Color(0xFF2C2C2E).copy(alpha = 0.78f)
                ))
                Column(Modifier.padding(6.dp)) {
                    Text(
                        "封面", color = cFg.copy(alpha = 0.45f), fontSize = 12.sp,
                        fontWeight = FontWeight(600),
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 4.dp)
                    )
                    val cOpts = listOf(
                        "orig" to "原封面", "vinyl" to "黑胶唱片", "polaroid" to "拍立得",
                        "sleeve" to "唱片封套", "halo" to "光环", "holo" to "全息"
                    )
                    cOpts.forEach { (key, name) ->
                        val on = coverStyle == key
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(if (on) accent.copy(alpha = 0.10f) else Color.Transparent)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    coverStyle = key
                                    NativeStorage.set("aq_cover_style", key)
                                }
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                name, color = if (on) accent else cFg, fontSize = 14.sp,
                                fontWeight = if (on) FontWeight(600) else FontWeight.Normal,
                                maxLines = 1, modifier = Modifier.weight(1f)
                            )
                            if (on) Text("✓", color = accent, fontSize = 14.sp)
                        }
                    }
                }
              }
            }
        }
        // 音效弹层(照网页 openEqPop:180宽、标题「音效」、六预设、
        // 点选不关卡逐项试听,定位音效按钮上方)
        if (eqPopOpen) {
            Box(
                Modifier.fillMaxSize().clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { eqPopOpen = false }
            )
            val eIdx = visibleToolOrder.indexOf("eq").coerceAtLeast(0)
            val eAnchorPx = toolBarLeftPx + with(density) { 6.dp.toPx() } +
                eIdx * toolCellPx - toolScrollState.value + toolCellPx / 2f
            val ePopWPx = with(density) { 180.dp.toPx() }
            val eScreenWPx = with(density) { conf.screenWidthDp.dp.toPx() }
            val eLeftPx = (eAnchorPx - ePopWPx / 2f).coerceIn(
                with(density) { 12.dp.toPx() },
                (eScreenWPx - ePopWPx - with(density) { 12.dp.toPx() })
                    .coerceAtLeast(with(density) { 12.dp.toPx() })
            )
            val eFg = if (darkUi) Color(0xFF1C1C1E) else Color.White
            val eqState = remember(eqPopOpen) { eqReadState(toolContext) }
            Column(
                Modifier.align(Alignment.BottomStart)
                    .offset(
                        x = with(density) { eLeftPx.toDp() },
                        y = -(18.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 65.dp)
                    )
                    .width(180.dp).clip(RoundedCornerShape(14.dp))
            ) {
              Box {
                if (AqHazeEnabled) {
                    Box(
                        Modifier.matchParentSize().hazeBlur(
                            HazeInput.Sources(qualityHazeState),
                            style = HazeBlurStyle {
                                blurRadius(40.dp)
                                backgroundColor(Color(0xFFEDEDEF))
                                noiseFactor(0f)
                                colorEffects(listOf(HazeColorEffect.colorFilter(
                                    ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(2.0f) })
                                )))
                            },
                            expandLayerBounds = false
                        )
                    )
                }
                Box(Modifier.matchParentSize().background(
                    if (darkUi) Color.White.copy(alpha = 0.72f) else Color(0xFF2C2C2E).copy(alpha = 0.78f)
                ))
                Column(Modifier.padding(6.dp)) {
                    Text(
                        "音效", color = eFg.copy(alpha = 0.45f), fontSize = 12.sp,
                        fontWeight = FontWeight(600),
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 4.dp)
                    )
                    val eOpts = listOf(
                        Triple("normal", "默认", 0),
                        Triple("pop", "流行", 8),
                        Triple("rock", "摇滚", 9),
                        Triple("classical", "古典", 1),
                        Triple("dance", "舞曲", 2),
                        Triple("folk", "民谣", 4)
                    )
                    val eCurves = mapOf(
                        "pop" to listOf(750, 450, 300, 600, 900),
                        "rock" to listOf(1200, 600, -150, 750, 1200),
                        "classical" to listOf(450, 150, -150, 300, 600),
                        "dance" to listOf(1500, 900, 0, 300, 750),
                        "folk" to listOf(-300, 300, 750, 600, 150)
                    )
                    val eToks = mapOf("pop" to "pop", "rock" to "rock", "classical" to "class", "dance" to "danc", "folk" to "folk")
                    eOpts.forEach { (key, name, std) ->
                        val on = eqSel == key
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(if (on) accent.copy(alpha = 0.10f) else Color.Transparent)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    eqSel = key
                                    NativeStorage.set("aq_eq_sel", key)
                                    if (key == "normal") {
                                        eqSend(toolContext, "{\"enabled\":false}")
                                    } else {
                                        eqSend(toolContext, "{\"enabled\":true}")
                                        val curve = eCurves[key] ?: emptyList()
                                        val ba = eqState.optJSONArray("bands")
                                        for (bi in curve.indices) {
                                            var lvl = curve[bi]
                                            val band = ba?.optJSONObject(bi)
                                            if (band != null) {
                                                lvl = lvl.coerceIn(band.optInt("min", -1500), band.optInt("max", 1500))
                                            }
                                            eqSend(toolContext, "{\"band\":$bi,\"level\":$lvl}")
                                        }
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                name, color = if (on) accent else eFg, fontSize = 14.sp,
                                fontWeight = if (on) FontWeight(600) else FontWeight.Normal,
                                maxLines = 1, modifier = Modifier.weight(1f)
                            )
                            if (on) Text("✓", color = accent, fontSize = 14.sp)
                        }
                    }
                }
              }
            }
        }

        RoamSheet(st.pageDark, accent)
        CommentSheet(st.pageDark)
        StorySheet(st.pageDark)
    }
}
