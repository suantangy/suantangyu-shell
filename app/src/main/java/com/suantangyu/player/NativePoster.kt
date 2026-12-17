package com.suantangyu.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 海报墙原生化一期（照网页 #posterWall 样子与规矩，原生手势）。
 * 布局：pwBuildLayout 移植——瀑布流大小瓷砖 + 3×3 重复铺贴，当前歌放中心块。
 * 规矩：点瓷砖预览（不切歌）、点播放才播、再点同一张收卡、返回先收卡再关墙、
 * 开墙只淡墙、关墙淡出 200ms、捏合 0.75~1.45 松手回弹。
 */
object NativePosterStore {
    var visible by mutableStateOf(false)
    var closing by mutableStateOf(false)
    var focusPlace by mutableIntStateOf(-1)
    var focusIdx by mutableIntStateOf(-1)
    var openSeq by mutableIntStateOf(0)
    /** 八期：墙淡入完成、完全不透明。下层（播放页/Dock/主页）在此期间
     *  整层跳过绘制+逐帧动画挂起，只停画面不暂停音乐；淡入/淡出
     *  期间为 false，下层照常画（透过半透明墙看得见，不能停） */
    var opaque by mutableStateOf(false)

    fun open() {
        opaque = false
        closing = false
        focusPlace = -1
        focusIdx = -1
        openSeq++
        visible = true
    }

    fun requestClose() {
        opaque = false
        if (visible && !closing) closing = true
    }

    /** 返回键：一次直接关墙回播放页（cheng 四期定版，不分收卡/关墙两步；
     *  点卡身收卡规矩不变）。返回是否消费。 */
    fun handleBack(): Boolean {
        if (!visible) return false
        requestClose()
        return true
    }
}

/** 八期下层动画门：墙完全不透明期间挂起逐帧循环（封面旋转/波形/跟唱/
 *  粒子/迷你旋转/弹幕时钟），关墙淡出开始即恢复。返回是否等过，
 *  调用方据此重置时间基准，角度/进度接着走不跳变。音乐与引擎不受影响 */
suspend fun awaitPosterUnderVisible(): Boolean {
    if (!NativePosterStore.opaque) return false
    while (NativePosterStore.opaque) delay(200)
    return true
}

private data class PwTile(
    val i: Int, val x: Float, val y: Float, val w: Float, val h: Float,
    val place: Int, val rad: Float, val block: Int
)

private data class PwLayout(
    val tiles: List<PwTile>, val width: Float, val height: Float,
    val cell: Float, val centerPlace: Int, val baseW: Float, val baseH: Float
)

/** 七期镜头 holder：offset/scale/锚点只在图层/摆放阶段与手势/动画里读，
 *  组合阶段不读，滑动只平移图层不重组（照 myMusic TileAnim.layerBlock 读法）。 */
private class PwCamera {
    var offX by mutableFloatStateOf(0f)
    var offY by mutableFloatStateOf(0f)
    var scale by mutableFloatStateOf(1f)
    var anchorX by mutableFloatStateOf(0f)
    var anchorY by mutableFloatStateOf(0f)
}

/** 静态 Local 传镜头：读它不订阅，卡/瓷砖参数保持可跳过。 */
private val LocalPwCamera = staticCompositionLocalOf<PwCamera> { error("no camera") }

/** 量化后的视口墙面范围：跨格才变，瓷砖集合粗粒度更新。 */
private data class PwVis(val l: Float, val t: Float, val r: Float, val b: Float)

/** 九期瓷砖摆放条目（照 myMusic TileAnim）：墙面坐标 + 预建 layerBlock
 *  经 layoutId 交给测量策略；equals 只比位置/藏露，layerBlock 不参与，
 *  父级重组时瓷砖可跳过。layerBlock 里设圆角裁剪，焦点锚定拷贝
 *  另在图层阶段读镜头算藏露 alpha。
 *  十期条目 remember 复用：跨格重组时条目同实例/相等，
 *  强跳过下瓷砖本体可跳过。 */
private class PwPlace(
    val place: Int, val bx: Int, val by: Int,
    val x: Float, val y: Float, val w: Float, val h: Float,
    val rad: Float, val hide: Boolean,
    val layerBlock: androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit
) {
    override fun equals(other: Any?): Boolean =
        other is PwPlace && place == other.place && bx == other.bx &&
            by == other.by && x == other.x && y == other.y &&
            w == other.w && h == other.h && rad == other.rad &&
            hide == other.hide
    override fun hashCode(): Int {
        var r = place; r = r * 31 + bx; r = r * 31 + by
        r = r * 31 + hide.hashCode(); return r
    }
}

/** 九期墙面测量策略（照 myMusic WallMeasurePolicy）：瓷砖按墙面矩形
 *  整像素量、摆；镜头 offset 只在摆放阶段读，滑动只重新摆放，
 *  不重组、不重测（宽高由墙面坐标定，整像素平移不改尺寸）。
 *  缓冲区复用，摆放阶段零分配。捏合缩放仍走外层一层 graphicsLayer，
 *  避免缩放逐帧重测全部瓷砖（myMusic wallZoomLayer 同理）。 */
private class PwWallPolicy(private val cam: PwCamera) : MeasurePolicy {
    private val placeables = ArrayList<Placeable>()
    private val entries = ArrayList<PwPlace>()
    private var xs = IntArray(64)
    private var ys = IntArray(64)

    override fun MeasureScope.measure(
        measurables: List<Measurable>, constraints: Constraints
    ): MeasureResult {
        val d = density
        placeables.clear()
        entries.clear()
        if (xs.size < measurables.size) {
            xs = IntArray(measurables.size * 2)
            ys = IntArray(measurables.size * 2)
        }
        for (m in measurables) {
            val e = m.layoutId as? PwPlace ?: continue
            val l = (e.x * d).roundToInt()
            val t = (e.y * d).roundToInt()
            val w = max(0, ((e.x + e.w) * d).roundToInt() - l)
            val h = max(0, ((e.y + e.h) * d).roundToInt() - t)
            xs[entries.size] = l
            ys[entries.size] = t
            placeables += m.measure(Constraints.fixed(w, h))
            entries += e
        }
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth
            else constraints.minWidth
        val height = if (constraints.hasBoundedHeight) constraints.maxHeight
            else constraints.minHeight
        return layout(width, height) {
            // 外层缩放图层原点在左上：屏幕=(墙面)*scale+off，
            // 摆放平移除以 scale 补偿（scale=1 时即整像素平移）
            val ox = (cam.offX / cam.scale * d).roundToInt()
            val oy = (cam.offY / cam.scale * d).roundToInt()
            for (i in placeables.indices) {
                placeables[i].placeWithLayer(
                    xs[i] + ox, ys[i] + oy, 0f, entries[i].layerBlock
                )
            }
        }
    }
}

private fun pwHash(i: Int, salt: Int): Double {
    val x = ((i + 1).toLong() * 2654435761L) xor ((salt.toLong()) * 40503L)
    return ((x and 0xFFFFFFFFL) % 10000) / 10000.0
}

/** 网页 pwBuildLayout 移植（单位 dp≈px）。简化：省逐列补洞扫描，保留双宽填洞+底边抹平。 */
private fun pwBuildLayout(realCountIn: Int, vw: Float, vh: Float, curIdxIn: Int): PwLayout {
    val realCount = max(1, realCountIn)
    val isLand = vw > vh * 1.15f
    val gap = if (isLand) 5f else 4f
    val pad = if (isLand) 6f else 4f
    val viewCols = if (isLand) when {
        vw >= 1200 -> 10; vw >= 1000 -> 9; vw >= 800 -> 8; vw >= 640 -> 7; else -> 6
    } else when {
        vw >= 900 -> 7; vw >= 700 -> 6; vw >= 420 -> 5; else -> 4
    }
    var cell = ((vw - pad * 2 - gap * (viewCols - 1)) / viewCols).toInt().toFloat()
    cell = if (isLand) cell.coerceIn(72f, 140f) else cell.coerceIn(58f, 96f)
    val totalCols = (viewCols + 2).coerceIn(viewCols + 1, if (isLand) 14 else 9)
    val targetH = ceil(vh * (if (isLand) 1.35f else 1.7f))
    val sizeTypes = arrayOf(
        1 to 0.72f, 1 to 0.88f, 1 to 1.00f, 1 to 1.18f,
        1 to 1.42f, 2 to 0.78f, 2 to 1.00f, 2 to 1.28f
    )
    val order = (0 until realCount).toMutableList()
    for (sh in order.size - 1 downTo 1) {
        val rj = (pwHash(sh, 404) * (sh + 1)).toInt()
        val tmp = order[sh]; order[sh] = order[rj]; order[rj] = tmp
    }
    val curIdx = curIdxIn.coerceIn(0, realCount - 1)
    order.remove(curIdx)
    if (order.isEmpty()) order.add(curIdx)
    else order.add(min(order.size, (totalCols * 0.7).toInt()), curIdx)

    val colH = FloatArray(totalCols) { pad + (pwHash(it, 7) * gap * 3).toInt() }
    val tiles = ArrayList<PwTile>()
    var place = 0
    val maxPlace = min(
        if (isLand) 72 else 54,
        max(realCount, ceil((totalCols * targetH) / (cell * 1.05f)).toInt())
    )
    while (place < maxPlace) {
        var col = 0
        for (k in 1 until totalCols) if (colH[k] < colH[col]) col = k
        if (colH.all { it >= targetH } && tiles.size >= realCount) break
        var idx = order[place % order.size]
        val sz = sizeTypes[(pwHash(place, 17) * sizeTypes.size).toInt() % sizeTypes.size]
        var span = sz.first
        var hMul = sz.second
        if (span == 2 && (col >= totalCols - 1 || abs(colH[col] - colH[col + 1]) > cell * 0.7f)) {
            span = 1
            hMul = 0.9f + (pwHash(place, 3) * 0.35).toFloat()
        }
        val w = cell * span + gap * (span - 1)
        var h = (cell * hMul).roundToInt().toFloat()
        h = h.coerceIn((cell * 0.65f).roundToInt().toFloat(), (cell * 1.55f).roundToInt().toFloat())
        val x = pad + col * (cell + gap)
        var y = colH[col]
        if (span == 2) {
            y = max(colH[col], colH[col + 1])
            val shortC = if (colH[col] < colH[col + 1]) col else col + 1
            val gapH = y - colH[shortC]
            if (gapH >= 8f) {
                tiles.add(PwTile(idx, pad + shortC * (cell + gap), colH[shortC], cell, gapH, place, 11f, 4))
                place++
                idx = order[place % order.size]
                colH[shortC] = y
            }
        }
        val rad = if (span == 2) 12f else if (hMul > 1.25f) 10f else 11f
        tiles.add(PwTile(idx, x, y, w, h, place, rad, 4))
        val ny = y + h + gap
        colH[col] = ny
        if (span == 2) colH[col + 1] = ny
        place++
    }
    // 底边抹平：逐列补到最高列
    val topH = colH.max()
    for (fc in 0 until totalCols) {
        while (topH - colH[fc] > gap) {
            val rem = topH - colH[fc] - gap
            val fh = min(rem, cell)
            if (fh < 8f) break
            tiles.add(
                PwTile(order[place % order.size], pad + fc * (cell + gap), colH[fc], cell, fh, place, 11f, 4)
            )
            place++
            colH[fc] += fh + gap
        }
    }
    if (tiles.isEmpty()) {
        return PwLayout(emptyList(), vw, vh, cell, -1, vw, vh)
    }
    var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
    var maxX = 0f; var maxY = 0f
    for (t in tiles) {
        minX = min(minX, t.x); minY = min(minY, t.y)
        maxX = max(maxX, t.x + t.w); maxY = max(maxY, t.y + t.h)
    }
    val base = tiles.map { it.copy(x = it.x - minX, y = it.y - minY) }
    val baseW = ceil(maxX - minX + gap)
    val baseH = ceil(maxY - minY + gap)
    // 当前歌换到靠近中心的格子
    val cx0 = baseW * 0.5f; val cy0 = baseH * 0.42f
    var best = 0; var bestD = Float.MAX_VALUE
    for (ti in base.indices) {
        val t = base[ti]
        val dx = t.x + t.w / 2 - cx0; val dy = t.y + t.h / 2 - cy0
        val d = dx * dx + dy * dy
        if (d < bestD) { bestD = d; best = ti }
    }
    val centerLocal = base[best].place
    val prevI = base[best].i
    val swapped = base.toMutableList()
    swapped[best] = swapped[best].copy(i = curIdx)
    if (prevI != curIdx) {
        for (tj in swapped.indices) {
            if (tj != best && swapped[tj].i == curIdx) {
                swapped[tj] = swapped[tj].copy(i = prevI)
                break
            }
        }
    }
    // 二期：只留一个基础块，渲染时按 baseW/baseH 周期取模无限铺贴（myMusic 循环做法）
    return PwLayout(swapped, baseW, baseH, cell, centerLocal, baseW, baseH)
}

@Composable
fun NativePosterRoot(
    onToggle: () -> Unit,
    onSeek: (Long) -> Unit,
    onPlayKey: (String) -> Unit,
) {
    val st = NativePosterStore
    if (!st.visible) return
    val accent = NativeDockStore.accent
    val items = NativeQueueStore.items
    val curKey = NativeQueueStore.curKey
    val curIdx = items.indexOfFirst { it.key == curKey }.coerceAtLeast(0)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    // 开墙淡入 / 关墙淡出 200ms（只淡墙，播放页在底下不露主页）
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(st.openSeq) {
        alpha.snapTo(0f)
        alpha.animateTo(1f, tween(200))
        if (st.visible && !st.closing) st.opaque = true
    }
    LaunchedEffect(st.closing) {
        if (st.closing) {
            alpha.animateTo(0f, tween(200))
            st.visible = false
            st.closing = false
            st.focusPlace = -1
            st.focusIdx = -1
        }
    }

    BoxWithConstraints(
        // 十五期：alpha 图层必须包住黑底（graphicsLayer 在 background 外层），
        // 旧顺序黑底不淡：开墙黑底一帧盖满、关墙黑底最后一下消失，闪进闪出
        Modifier.fillMaxSize()
            .then(if (st.opaque) Modifier
                  else Modifier.graphicsLayer { this.alpha = alpha.value })
            .background(Color(0xFF050608))
    ) {
        val vw = maxWidth.value
        val vh = maxHeight.value
        // 氛围底（八期合并）：预合成压暗图（不再逐帧套 ColorMatrix）+
        // 径向罩同一 Canvas 一层画完，整屏少两遍；观感/亮度不变
        val curCover = items.getOrNull(curIdx)?.cover ?: NativePlayerStore.cover
        val ambBmp = CoverBitmap(curCover, posterAmb = true)
        val ambBrush = remember(vw, vh, density) {
            Brush.radialGradient(
                colors = listOf(
                    Color(0x26050608), Color(0x8C050608), Color(0xC7050608)
                ),
                center = Offset(vw * density.density * 0.5f, vh * density.density * 0.4f),
                radius = max(vw, vh) * density.density * 0.75f
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            if (ambBmp != null) {
                val img = ambBmp.asImageBitmap()
                // 照旧 Image Crop + 1.4 倍缩放居中
                val sc = max(size.width / img.width, size.height / img.height) * 1.4f
                val dw = (img.width * sc).roundToInt()
                val dh = (img.height * sc).roundToInt()
                drawImage(
                    image = img,
                    dstOffset = IntOffset(
                        ((size.width - dw) / 2).roundToInt(),
                        ((size.height - dh) / 2).roundToInt()
                    ),
                    dstSize = androidx.compose.ui.unit.IntSize(dw, dh),
                    filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium
                )
            }
            drawRect(ambBrush)
        }

        if (items.isEmpty()) {
            Text(
                "队列为空", color = Color.White.copy(alpha = 0.5f), fontSize = 15.sp,
                modifier = Modifier.align(Alignment.Center)
            )
        } else {
            PosterWallBody(
                vw = vw, vh = vh, items = items, curIdx = curIdx, accent = accent,
                onToggle = onToggle, onSeek = onSeek, onPlayKey = onPlayKey
            )
        }

        // 顶栏：返回 + 播放队列胶囊（网页 .pw-top）
        val safeTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        Row(
            Modifier.align(Alignment.TopStart)
                .padding(start = 12.dp, top = safeTop + 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(40.dp).clip(CircleShape)
                    .background(Color(0xD11C1C1E))
                    .border(0.5.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { st.requestClose() },
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.size(20.dp)) {
                    val p = Path().apply {
                        moveTo(size.width * 0.625f, size.height * 0.75f)
                        lineTo(size.width * 0.375f, size.height * 0.5f)
                        lineTo(size.width * 0.625f, size.height * 0.25f)
                    }
                    drawPath(
                        p, Color.White,
                        style = Stroke(width = 2.2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round,
                            join = androidx.compose.ui.graphics.StrokeJoin.Round)
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(
                Modifier.height(40.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xD11C1C1E))
                    .border(0.5.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center
            ) {
                Text(
                    "播放队列", color = Color(0xFFF5F5F7), fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold, lineHeight = 15.5.sp, maxLines = 1
                )
                Text(
                    "${items.size} 首 · 正在播放第 ${if (items.isEmpty()) 0 else curIdx + 1} 首",
                    color = Color.White.copy(alpha = 0.62f), fontSize = 10.5.sp,
                    lineHeight = 12.sp, maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun PosterWallBody(
    vw: Float, vh: Float, items: List<QItem>, curIdx: Int, accent: Color,
    onToggle: () -> Unit, onSeek: (Long) -> Unit, onPlayKey: (String) -> Unit,
) {
    val st = NativePosterStore
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val layout = remember(items.size, items.firstOrNull()?.key, vw, vh, st.openSeq) {
        pwBuildLayout(items.size, vw, vh, curIdx)
    }
    // 镜头：offset(dp) + scale + 卡锚点，收进 holder（七期：组合不读）
    val cam = remember(st.openSeq) { PwCamera() }
    var animJob by remember { mutableStateOf<Job?>(null) }
    // 用户正在拖墙/滑行/捏合：预览回当前歌不抢（cheng 三期定版）
    var userSliding by remember(st.openSeq) { mutableStateOf(false) }
    // 焦点卡锚在它那张瓷砖的墙面坐标上（选离屏幕中心最近的周期拷贝），
    // 墙滑卡跟着走、可滑出屏幕，卡保持放大不收（cheng 纠正定版，照 myMusic）
    fun setFocus(tile: PwTile) {
        val wx = (vw / 2 - cam.offX) / cam.scale
        val wy = (vh * 0.48f - cam.offY) / cam.scale
        cam.anchorX = tile.x + tile.w / 2 +
            kotlin.math.round((wx - (tile.x + tile.w / 2)) / layout.baseW) * layout.baseW
        cam.anchorY = tile.y + tile.h / 2 +
            kotlin.math.round((wy - (tile.y + tile.h / 2)) / layout.baseH) * layout.baseH
        st.focusPlace = tile.place
        st.focusIdx = tile.i
    }

    // 无限滑动：offset 不钳制；静止时按整周期归一化防浮点漂移（画面不变）
    fun normalizeOff() {
        if (cam.scale != 1f) return
        val shX = kotlin.math.round(cam.offX / layout.baseW) * layout.baseW
        val shY = kotlin.math.round(cam.offY / layout.baseH) * layout.baseH
        cam.offX -= shX; cam.offY -= shY
        // 锚点同步平移，卡屏幕位置不变
        cam.anchorX += shX; cam.anchorY += shY
    }

    fun centerOn(tile: PwTile, animate: Boolean) {
        normalizeOff()
        // 把锚定那份拷贝送到中间（setFocus 已选最近拷贝，动画走最短路）
        val cx = vw / 2 - cam.anchorX
        val cy = vh * 0.48f - cam.anchorY
        animJob?.cancel()
        if (!animate) {
            cam.offX = cx; cam.offY = cy; cam.scale = 1f
        } else {
            val sx = cam.offX; val sy = cam.offY; val ss = cam.scale
            animJob = scope.launch {
                val a = Animatable(0f)
                a.animateTo(1f, spring(dampingRatio = 0.9f, stiffness = 220f)) {
                    val f = value
                    cam.offX = sx + (cx - sx) * f
                    cam.offY = sy + (cy - sy) * f
                    cam.scale = ss + (1f - ss) * f
                }
            }
        }
    }

    // 开墙：定位当前歌并展开焦点卡（网页 openPosterWall reveal）
    LaunchedEffect(layout, st.openSeq) {
        val center = layout.tiles.firstOrNull { it.place == layout.centerPlace }
        if (center != null) {
            setFocus(center)
            centerOn(center, animate = false)
        }
    }
    // 切歌时焦点若在旧当前歌上，跟随到新当前（网页 pwSyncTop/氛围更新的简化）
    var lastCur by remember(st.openSeq) { mutableIntStateOf(curIdx) }
    LaunchedEffect(curIdx) {
        if (curIdx != lastCur) {
            val wasLive = st.focusIdx == lastCur
            lastCur = curIdx
            if (wasLive) {
                val t = layout.tiles
                    .filter { it.i == curIdx }
                    .minByOrNull {
                        var dx = it.x + it.w / 2 + cam.offX - vw / 2
                        var dy = it.y + it.h / 2 + cam.offY - vh / 2
                        dx -= kotlin.math.round(dx / layout.baseW) * layout.baseW
                        dy -= kotlin.math.round(dy / layout.baseH) * layout.baseH
                        dx * dx + dy * dy
                    }
                if (t != null) {
                    // 四期：切歌只换卡到新歌瓷砖，墙 offset 不动、不居中拽墙；
                    // 逛墙时不被拽回去，滑回去找卡还在新歌原位置
                    setFocus(t)
                }
            }
        }
    }

    // 预取（六期优先级）：先当前歌（瓷砖/氛围模糊/卡大图）和屏幕内
    // 瓷砖，再按离中心瓷砖的周期距离补队列其余；5 路工人按序取活，
    // 眼前的图不跟队列前排的图抢。滑时只显示不等待
    LaunchedEffect(st.openSeq, items, layout) {
        // 闪烁修复：预取前先按队列去重封面数定瓷砖缓存容量，
        // 预取全量装得下，跨格 remount 同步命中不黑一帧
        CoverCache.resizeTileCacheForQueue(
            items.map { it.cover }.filter { it.isNotEmpty() }.distinct().size
        )
        val center = layout.tiles.firstOrNull { it.place == layout.centerPlace }
        val cx = center?.let { it.x + it.w / 2 } ?: layout.baseW / 2
        val cy = center?.let { it.y + it.h / 2 } ?: layout.baseH / 2
        val orderedUrls = layout.tiles
            .sortedBy { t ->
                var dx = t.x + t.w / 2 - cx
                var dy = t.y + t.h / 2 - cy
                dx -= kotlin.math.round(dx / layout.baseW) * layout.baseW
                dy -= kotlin.math.round(dy / layout.baseH) * layout.baseH
                dx * dx + dy * dy
            }
            .mapNotNull { items.getOrNull(it.i)?.cover }
            .filter { it.isNotEmpty() }
            .distinct()
        val curCover = items.getOrNull(curIdx)?.cover ?: ""
        val ops = mutableListOf<suspend () -> Unit>()
        if (curCover.isNotEmpty()) {
            ops += { CoverCache.loadTile(curCover) }
            ops += { CoverCache.loadPosterBlurred(curCover) }
            ops += { CoverCache.loadPosterAmb(curCover) }
            ops += { CoverCache.loadCard(curCover) }
        }
        for (u in orderedUrls) {
            if (u != curCover) ops += { CoverCache.loadTile(u) }
        }
        if (ops.isNotEmpty()) {
            val next = java.util.concurrent.atomic.AtomicInteger(0)
            coroutineScope {
                List(5) {
                    async {
                        while (true) {
                            val i = next.getAndIncrement()
                            if (i >= ops.size) break
                            ops[i]()
                        }
                    }
                }.awaitAll()
            }
        }
    }

    // 预览态 3 秒无操作自动回当前播放（网页 pwScheduleReturnToPlaying）
    LaunchedEffect(st.focusIdx, curIdx) {
        if (st.focusIdx >= 0 && st.focusIdx != curIdx) {
            delay(3000)
            while (userSliding) delay(200)
            if (st.focusIdx >= 0 && st.focusIdx != curIdx) {
                val t = layout.tiles
                    .filter { it.i == curIdx }
                    .minByOrNull {
                        var dx = it.x + it.w / 2 + cam.offX - vw / 2
                        var dy = it.y + it.h / 2 + cam.offY - vh / 2
                        dx -= kotlin.math.round(dx / layout.baseW) * layout.baseW
                        dy -= kotlin.math.round(dy / layout.baseH) * layout.baseH
                        dx * dx + dy * dy
                    }
                if (t != null) {
                    setFocus(t)
                    centerOn(t, animate = true)
                }
            }
        }
    }

    val focusTile = layout.tiles.firstOrNull { it.place == st.focusPlace }
    val focusItem = items.getOrNull(st.focusIdx)
    val cardTarget = if (vw > vh * 1.15f) {
        min(280f, max(200f, min(vw * 0.26f, vh * 0.5f)))
    } else {
        min(250f, max(190f, min(vw * 0.58f, vh * 0.32f)))
    }

    CompositionLocalProvider(LocalPwCamera provides cam) {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .pointerInput(layout) {
                    // 十期跟手：手写手势，起拖死区 8dp→2.5dp，按按下点
                    // 绝对定位（offset=按下时 offset+手指总位移），死区
                    // 那段位移补回，墙不落后手指；点按仍按松手总位移
                    // ≤10dp 且 ≤500ms 判定（规矩不变）
                    val dragSlopPx = 2.5.dp.toPx()
                    val tapSlopPx = 10.dp.toPx()
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            animJob?.cancel()
                            val tracker = VelocityTracker()
                            tracker.addPosition(down.uptimeMillis, down.position)
                            var pinching = false
                            var pinchActive = false
                            var up: PointerInputChange? = null
                            val downTime = down.uptimeMillis
                            // 焦点卡区域：点按归卡片控件，墙面不判定；底控制带拖动也不拖墙
                            val downDpX = down.position.x / density.density
                            val downDpY = down.position.y / density.density
                            val ccx = cam.anchorX * cam.scale + cam.offX
                            val ccy = cam.anchorY * cam.scale + cam.offY
                            val inCard = st.focusPlace >= 0 &&
                                abs(downDpX - ccx) <= cardTarget / 2 &&
                                abs(downDpY - ccy) <= cardTarget / 2
                            val inCardCtrl = inCard &&
                                downDpY > ccy + cardTarget / 2 - 64f
                            var lastCentroid = down.position
                            // 单指绝对定位基：按下点 + 按下时 offset
                            var basePos = down.position
                            var baseOffX = cam.offX
                            var baseOffY = cam.offY
                            var dragging = false
                            var primaryId = down.id
                            // 双指绝对定位基：起始中点/指距/scale/offset
                            var pinchBaseDist = 0f
                            var pinchBaseScale = cam.scale
                            var pinchBaseCentroid = Offset.Zero
                            var pinchBaseOffX = cam.offX
                            var pinchBaseOffY = cam.offY
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) {
                                    up = event.changes.firstOrNull { it.id == primaryId }
                                        ?: event.changes.firstOrNull()
                                    break
                                }
                                if (pressed.size >= 2) {
                                    val p0 = pressed[0].position
                                    val p1 = pressed[1].position
                                    val centroid = Offset(
                                        (p0.x + p1.x) / 2f, (p0.y + p1.y) / 2f
                                    )
                                    val dist = (p1 - p0).getDistance()
                                    if (!pinchActive) {
                                        pinchActive = true
                                        pinching = true
                                        userSliding = true
                                        pinchBaseDist = dist
                                        pinchBaseScale = cam.scale
                                        pinchBaseCentroid = centroid
                                        pinchBaseOffX = cam.offX
                                        pinchBaseOffY = cam.offY
                                    } else if (pinchBaseDist > 0f) {
                                        val newS = (pinchBaseScale * dist / pinchBaseDist)
                                            .coerceIn(0.75f, 1.45f)
                                        val ratio = newS / pinchBaseScale
                                        // 起始中点下的墙面点钉到当前中点下
                                        val bcx = pinchBaseCentroid.x / density.density
                                        val bcy = pinchBaseCentroid.y / density.density
                                        val mcx = centroid.x / density.density
                                        val mcy = centroid.y / density.density
                                        cam.offX = mcx - (bcx - pinchBaseOffX) * ratio
                                        cam.offY = mcy - (bcy - pinchBaseOffY) * ratio
                                        cam.scale = newS
                                    }
                                    lastCentroid = centroid
                                    event.changes.forEach { it.consume() }
                                    up = pressed[0]
                                } else {
                                    val change = pressed[0]
                                    if (pinchActive) {
                                        // 一指抬起剩一指：以剩余指重定基接着拖，不跳位
                                        pinchActive = false
                                        primaryId = change.id
                                        basePos = change.position
                                        baseOffX = cam.offX
                                        baseOffY = cam.offY
                                        dragging = true
                                        tracker.resetTracking()
                                    }
                                    tracker.addPosition(change.uptimeMillis, change.position)
                                    if (inCardCtrl) {
                                        // 底控制带单指不拖墙（捏合后剩一指同规）
                                        change.consume()
                                    } else {
                                        val d = change.position - basePos
                                        if (!dragging && d.getDistance() > dragSlopPx) {
                                            dragging = true
                                            userSliding = true
                                        }
                                        if (dragging) {
                                            // 绝对定位：死区位移一并补回，墙贴手指
                                            cam.offX = baseOffX + d.x / density.density
                                            cam.offY = baseOffY + d.y / density.density
                                            change.consume()
                                        }
                                    }
                                    up = change
                                }
                            }
                            val moved = if (pinching || inCardCtrl) 0f
                                else ((up?.position ?: down.position) - down.position)
                                    .getDistance()
                            val dt = (up?.uptimeMillis ?: downTime) - downTime
                            if (!pinching && moved <= tapSlopPx) userSliding = false
                            if (pinching) {
                                // 松手回弹到 1（网页 pwResetZoomHard 180ms）
                                val sx = cam.offX; val sy = cam.offY; val ss = cam.scale
                                val cxDp = lastCentroid.x / density.density
                                val cyDp = lastCentroid.y / density.density
                                val clx = cxDp - (cxDp - sx) / ss
                                val cly = cyDp - (cyDp - sy) / ss
                                animJob = scope.launch {
                                    val a = Animatable(0f)
                                    a.animateTo(1f, tween(180)) {
                                        cam.offX = sx + (clx - sx) * value
                                        cam.offY = sy + (cly - sy) * value
                                        cam.scale = ss + (1f - ss) * value
                                    }
                                    userSliding = false
                                }
                            } else if (inCardCtrl) {
                                // 底控制带：按钮/进度归卡片，墙面不判定不惯性
                                userSliding = false
                            } else if (moved <= tapSlopPx && dt <= 500 && inCard) {
                                // 点焦点卡身收卡（照网页）；底控制带按钮/进度不误伤
                                st.focusPlace = -1
                                st.focusIdx = -1
                            } else if (moved <= tapSlopPx && dt <= 500 && !inCard) {
                                // 点按：命中瓷砖（循环坐标取模）
                                val px = ((down.position.x / density.density - cam.offX) / cam.scale)
                                    .mod(layout.baseW)
                                val py = ((down.position.y / density.density - cam.offY) / cam.scale)
                                    .mod(layout.baseH)
                                val hit = layout.tiles
                                    .filter { px >= it.x && px <= it.x + it.w && py >= it.y && py <= it.y + it.h }
                                    .maxByOrNull { it.place }
                                if (hit != null) {
                                    if (st.focusPlace == hit.place) {
                                        st.focusPlace = -1
                                        st.focusIdx = -1
                                    } else {
                                        setFocus(hit)
                                        centerOn(hit, animate = true)
                                    }
                                }
                            } else {
                                // 惯性滑行
                                val v = tracker.calculateVelocity()
                                var vx = v.x / density.density
                                var vy = v.y / density.density
                                // 四期对齐 myMusic WallCamera.fling：速度 e^(-4.2t)
                                // 衰减、解析解位移 v(1-e^(-kt))/k、低于 8dp/s 停；
                                // 旧版衰减率约 6.3 且 24dp/s 硬停，滑行短而顿
                                if (sqrt(vx * vx + vy * vy) > 8f) {
                                    animJob = scope.launch {
                                        // 十期：基准用松手时刻，第一帧就走，
                                        // 不再白等一帧记基准
                                        var last = up?.uptimeMillis ?: downTime
                                        while (true) {
                                            val now = withFrameMillisSafe()
                                            val dtSec = ((now - last) / 1000.0)
                                                .coerceIn(0.001, 0.05)
                                            last = now
                                            val speed = sqrt(vx * vx + vy * vy)
                                            if (speed < 8f) break
                                            val untilStop = kotlin.math.ln(speed / 8.0) / 4.2
                                            val hh = minOf(dtSec, untilStop)
                                            val k = kotlin.math.exp(-4.2 * hh)
                                            val travel = ((1 - k) / 4.2).toFloat()
                                            cam.offX += vx * travel
                                            cam.offY += vy * travel
                                            vx = (vx * k).toFloat()
                                            vy = (vy * k).toFloat()
                                            if (hh >= untilStop) break
                                        }
                                        normalizeOff()
                                        userSliding = false
                                    }
                                } else {
                                    userSliding = false
                                }
                            }
                        }
                    }
                }
        ) {
            // 九期：缩放一层图层（捏合/回弹/居中动画），平移交给
            // Layout 摆放阶段读镜头（照 myMusic WallTiles+wallZoomLayer）
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = cam.scale
                        scaleY = cam.scale
                    }
            ) {
                // 十期：vis 读取下沉 PosterTiles，跨格只重组瓷砖层，
                // 卡/顶栏/定位钮不跟重组
                PosterTiles(
                    layout = layout, items = items, vw = vw, vh = vh,
                    cam = cam, focusTile = focusTile, cardTarget = cardTarget
                )
            }
            // 四角暗角恒定（cheng 四期定版）：打开墙时什么亮度一直那个亮度，
            // 中心钉屏幕中间、强度恒定，不随卡位置/收卡/滑动变化
            val vignette = remember(vw, vh, density) {
                Brush.radialGradient(
                    colors = listOf(
                        Color.Transparent, Color.Transparent,
                        Color.Black.copy(alpha = 0.12f),
                        Color.Black.copy(alpha = 0.38f),
                        Color.Black.copy(alpha = 0.62f)
                    ),
                    center = Offset(vw * density.density * 0.5f, vh * density.density * 0.48f),
                    radius = max(vw, vh) * density.density * 0.72f
                )
            }
            Box(Modifier.fillMaxSize().background(vignette))
        }

        // 焦点卡（居中 overlay，展开动画）
        if (focusTile != null && focusItem != null) {
            val playThis = remember(focusItem.key, onPlayKey) { { onPlayKey(focusItem.key) } }
            val goPlayer = remember(st) { { st.requestClose() } }
            PosterFocusCard(
                vw = vw, vh = vh,
                item = focusItem, idx = st.focusIdx,
                isLive = st.focusIdx == curIdx, accent = accent,
                tileW = focusTile.w,
                onToggle = onToggle, onSeek = onSeek,
                onPlayThis = playThis,
                onGoPlayer = goPlayer
            )
        }

        // 右下定位按钮（网页 .pw-fab-locate）
        val safeBot = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        Box(
            Modifier.align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = safeBot + 28.dp)
                .size(38.dp).clip(CircleShape)
                .background(Color(0xEB1C1C1E))
                .border(1.dp, accent.copy(alpha = 0.5f), CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    val t = layout.tiles
                        .filter { it.i == curIdx }
                        .minByOrNull {
                            var dx = it.x + it.w / 2 + cam.offX - vw / 2
                            var dy = it.y + it.h / 2 + cam.offY - vh / 2
                            dx -= kotlin.math.round(dx / layout.baseW) * layout.baseW
                            dy -= kotlin.math.round(dy / layout.baseH) * layout.baseH
                            dx * dx + dy * dy
                        }
                    if (t != null) {
                        setFocus(t)
                        centerOn(t, animate = true)
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.size(17.dp)) {
                val c = accent.copy(alpha = 0.85f)
                val sw = 2.1.dp.toPx()
                drawCircle(c, radius = size.minDimension * 0.1f, style = Stroke(sw))
                drawCircle(c, radius = size.minDimension * 0.26f, style = Stroke(sw))
                val cx = size.width / 2; val cy = size.height / 2
                val r1 = size.minDimension * 0.5f
                val r2 = size.minDimension * 0.38f
                drawLine(c, Offset(cx, cy - r1), Offset(cx, cy - r2), sw)
                drawLine(c, Offset(cx, cy + r2), Offset(cx, cy + r1), sw)
                drawLine(c, Offset(cx - r1, cy), Offset(cx - r2, cy), sw)
                drawLine(c, Offset(cx + r2, cy), Offset(cx + r1, cy), sw)
            }
        }
    }
    }
}

private suspend fun withFrameMillisSafe(): Long =
    androidx.compose.runtime.withFrameMillis { it }

/** 十期瓷砖层：vis（量化视口）只在这里读，跨格重组只波及瓷砖层，
 *  焦点卡/顶栏/定位钮不跟。条目与圆角 Shape 按 key remember 复用，
 *  PwPlace equals 只比位置/藏露——跨格时未变的瓷砖本体可跳过，
 *  不再整墙重组（跨格顿挫治理）。 */
@Composable
private fun PosterTiles(
    layout: PwLayout, items: List<QItem>, vw: Float, vh: Float,
    cam: PwCamera, focusTile: PwTile?, cardTarget: Float,
) {
    val st = NativePosterStore
    // 视口范围量化到格，derivedStateOf 跨格才变——滑动逐帧只平移
    // 图层/重新摆放，瓷砖集合跨格才换
    val vis by remember(layout, vw, vh, cam) {
        derivedStateOf {
            val margin = layout.cell * 0.2f // 十二期极限试验：余量0.6→0.2 cell（组合数约45→38，代码算得；量化取整另有0~1cell余量；cheng猛甩视频判露黑，露黑退回0.6）
            val step = layout.cell
            PwVis(
                kotlin.math.floor(((-cam.offX) / cam.scale - margin) / step) * step,
                kotlin.math.floor(((-cam.offY) / cam.scale - margin) / step) * step,
                kotlin.math.ceil(((vw - cam.offX) / cam.scale + margin) / step) * step,
                kotlin.math.ceil(((vh - cam.offY) / cam.scale + margin) / step) * step
            )
        }
    }
    // 焦点瓷砖锚定那份拷贝的周期下标（锚点只在 setFocus/归一化时变，不随滑动变）
    val focusBx = if (focusTile != null)
        kotlin.math.round((cam.anchorX - (focusTile.x + focusTile.w / 2)) / layout.baseW)
        else Int.MIN_VALUE
    val focusBy = if (focusTile != null)
        kotlin.math.round((cam.anchorY - (focusTile.y + focusTile.h / 2)) / layout.baseH)
        else Int.MIN_VALUE
    val wallPolicy = remember(cam) { PwWallPolicy(cam) }
    Layout(
        content = {
            // 无限铺贴：只组合覆盖视口的周期块（裁剪保持）
            val bx0 = kotlin.math.floor(vis.l / layout.baseW).toInt()
            val bx1 = kotlin.math.floor(vis.r / layout.baseW).toInt()
            val by0 = kotlin.math.floor(vis.t / layout.baseH).toInt()
            val by1 = kotlin.math.floor(vis.b / layout.baseH).toInt()
            for (by in by0..by1) for (bx in bx0..bx1) {
                val ox = bx * layout.baseW
                val oy = by * layout.baseH
                for (tile in layout.tiles) {
                    val tx = tile.x + ox
                    val ty = tile.y + oy
                    if (tx + tile.w < vis.l || tx > vis.r ||
                        ty + tile.h < vis.t || ty > vis.b
                    ) continue
                    val item = items.getOrNull(tile.i) ?: continue
                    key(tile.place, bx, by) {
                        // 焦点锚定拷贝：完全被卡盖住才藏（图层
                        // 阶段算 alpha，滑出卡边正常显示）
                        val hide = tile.place == st.focusPlace &&
                            bx == focusBx && by == focusBy
                        val shape = remember(tile.rad) {
                            RoundedCornerShape(tile.rad.dp)
                        }
                        val entry = remember(layout, tile.place, bx, by, hide, cardTarget) {
                            PwPlace(
                                tile.place, bx, by, tx, ty,
                                tile.w, tile.h, tile.rad, hide
                            ) {
                                clip = true
                                this.shape = shape
                                alpha = if (!hide) 1f else {
                                    val ccx = cam.anchorX * cam.scale + cam.offX
                                    val ccy = cam.anchorY * cam.scale + cam.offY
                                    val sl = tx * cam.scale + cam.offX
                                    val stp = ty * cam.scale + cam.offY
                                    val sr = (tx + tile.w) * cam.scale + cam.offX
                                    val sb = (ty + tile.h) * cam.scale + cam.offY
                                    if (sl >= ccx - cardTarget / 2 &&
                                        sr <= ccx + cardTarget / 2 &&
                                        stp >= ccy - cardTarget / 2 &&
                                        sb <= ccy + cardTarget / 2
                                    ) 0f else 1f
                                }
                            }
                        }
                        PosterTile(item.cover, entry)
                    }
                }
            }
        },
        measurePolicy = wallPolicy,
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun PosterTile(cover: String, entry: PwPlace) {
    val bmp = CoverBitmap(cover, tile = true)
    // 尺寸/位置/圆角裁剪全由 Layout 摆放 + layerBlock 定。
    // 十一期：有图只画 Image 不再垫底色层（少画一遍）；无图/加载中
    // 仍显底色占位。Crop 填满瓷砖，图下无底色不露边。
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(), contentDescription = null,
            modifier = Modifier.layoutId(entry).fillMaxSize(),
            contentScale = ContentScale.Crop
        )
    } else {
        Box(
            Modifier.layoutId(entry).fillMaxSize()
                .background(Color(0xFF1A1A1E))
        )
    }
}

/** 九期进度 tick holder：卡只写不读，歌词/进度叶子读——
 *  tick 只重组叶子，不重组整卡。十三期 400→200ms 对齐播放页。 */
private class PwPosHolder {
    var posMs by mutableLongStateOf(0L)
}

@Composable
private fun PosterFocusCard(
    vw: Float, vh: Float,
    item: QItem, idx: Int, isLive: Boolean, accent: Color,
    tileW: Float,
    onToggle: () -> Unit, onSeek: (Long) -> Unit,
    onPlayThis: () -> Unit, onGoPlayer: () -> Unit,
) {
    val isLand = vw > vh * 1.15f
    // 网页 target：竖版 min(250, max(190, min(vw*.58, vh*.32)))，正方形
    val target = if (isLand) {
        min(280f, max(200f, min(vw * 0.26f, vh * 0.5f)))
    } else {
        min(250f, max(190f, min(vw * 0.58f, vh * 0.32f)))
    }
    var shown by remember(idx, item.key) { mutableStateOf(false) }
    LaunchedEffect(idx, item.key) { shown = true }
    val cardScale by animateFloatAsState(
        targetValue = if (shown) 1f else (tileW / target).coerceIn(0.2f, 1f),
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 380f),
        label = "pwCardScale"
    )
    val cam = LocalPwCamera.current
    val playing = NativePlayerStore.playing
    val showLive = isLive && playing // 暂停/预览：清晰封面、无歌词无进度（网页 is-paused/is-preview）

    // 十四期离屏停转：卡中心滑出屏幕超一屏（任一方向）时，三处逐帧动画
    // （EQ/跟唱扫字/进度动画）停转省帧，滑回来接着走。derivedStateOf
    // 只在布尔翻转时通知读它的叶子，镜头逐帧变化不重组整卡；卡本身不读。
    // 可见/近屏时恒 false，一点不动——不是滑墙冻结（cheng 否过冻结）
    val farOffState = remember(cam, vw, vh) {
        derivedStateOf {
            val cx = cam.anchorX * cam.scale + cam.offX
            val cy = cam.anchorY * cam.scale + cam.offY
            cx < -vw || cx > vw * 2f || cy < -vh || cy > vh * 2f
        }
    }

    // 进度 tick（九期下沉）：只写 holder，卡本身不读，
    // tick 只重组读它的歌词/进度叶子。离屏超一屏时跳过写入，
    // 歌词/进度叶子也不再每 200ms 空重组，回来下一拍即对齐
    val posHolder = remember { PwPosHolder() }
    LaunchedEffect(isLive) {
        while (true) {
            if (!farOffState.value) posHolder.posMs = NativePlayerStore.livePosMs()
            delay(200)
        }
    }

    Box(
        Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                // 摆放阶段读镜头：卡锚瓷砖随墙走，滑动不重组卡内容
                .offset {
                    IntOffset(
                        (cam.anchorX * cam.scale + cam.offX - vw * 0.5f).dp.roundToPx(),
                        (cam.anchorY * cam.scale + cam.offY - vh * 0.5f).dp.roundToPx()
                    )
                }
                .size(target.dp)
                .graphicsLayer { scaleX = cardScale; scaleY = cardScale }
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF1A1A1E))
                .border(2.dp, accent.copy(alpha = 0.9f), RoundedCornerShape(14.dp))
        ) {
            // 底：live 模糊封面，预览/暂停清晰封面
            val bmp = CoverBitmap(item.cover, posterBlur = true, enabled = showLive)
            val clearBmp = CoverBitmap(item.cover, card = true)
            val bgBmp = if (showLive) bmp ?: clearBmp else clearBmp
            if (bgBmp != null) {
                Image(
                    bitmap = bgBmp.asImageBitmap(), contentDescription = null,
                    modifier = Modifier.fillMaxSize()
                        .graphicsLayer { if (showLive) { scaleX = 1.12f; scaleY = 1.12f } },
                    contentScale = ContentScale.Crop,
                    colorFilter = if (showLive) remember {
                        androidx.compose.ui.graphics.ColorFilter.colorMatrix(
                            androidx.compose.ui.graphics.ColorMatrix().apply {
                                setToSaturation(1.12f)
                                val m = floatArrayOf(
                                    0.82f, 0f, 0f, 0f, 0f,
                                    0f, 0.82f, 0f, 0f, 0f,
                                    0f, 0f, 0.82f, 0f, 0f,
                                    0f, 0f, 0f, 1f, 0f
                                )
                                timesAssign(androidx.compose.ui.graphics.ColorMatrix(m))
                            }
                        )
                    } else null
                )
            }
            val cardShade = remember(showLive) {
                Brush.verticalGradient(
                    if (showLive) listOf(
                        Color(0x47080C12), Color(0x380A0C10), Color(0x6B080A0E)
                    ) else listOf(
                        Color(0x26000000), Color(0x14000000), Color(0xB8000000)
                    )
                )
            }
            Box(Modifier.fillMaxSize().background(cardShade))
            Column(
                Modifier.fillMaxSize().padding(12.dp)
            ) {
                // 徽标右上
                Row(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.weight(1f))
                    Row(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .background(accent.copy(alpha = 0.42f))
                            .border(0.5.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isLive) {
                            // 十三期：EQ 三柱跳动（播放跳、暂停停住压低）
                            PosterEqBars(playing, farOffState)
                            Spacer(Modifier.width(5.dp))
                        }
                        Text(
                            if (isLive) "正在播放 · ${idx + 1}" else "预览 · ${idx + 1}",
                            color = Color.White, fontSize = 11.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    item.name, color = Color.White, fontSize = 17.sp,
                    fontWeight = FontWeight(750), lineHeight = 21.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(
                    item.artist, color = Color.White.copy(alpha = 0.82f),
                    fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (item.album.isNotEmpty()) {
                    Text(
                        "专辑：${item.album}",
                        color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp,
                        lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                if (showLive) {
                    Spacer(Modifier.height(2.dp))
                    PosterLyrics3(posHolder, accent, farOffState)
                }
                Spacer(Modifier.weight(1f))
                // 控制行：播放 / 进度 / 展开
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        Modifier.size(40.dp).clip(CircleShape)
                            .background(accent.copy(alpha = 0.95f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { if (isLive) onToggle() else onPlayThis() },
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(Modifier.size(18.dp)) {
                            if (isLive && playing) {
                                val w = size.width * 0.16f
                                val h = size.height * 0.58f
                                val y = (size.height - h) / 2
                                drawRect(Color.White, Offset(size.width * 0.28f, y),
                                    androidx.compose.ui.geometry.Size(w, h))
                                drawRect(Color.White, Offset(size.width * 0.56f, y),
                                    androidx.compose.ui.geometry.Size(w, h))
                            } else {
                                val p = Path().apply {
                                    moveTo(size.width * 0.33f, size.height * 0.21f)
                                    lineTo(size.width * 0.33f, size.height * 0.79f)
                                    lineTo(size.width * 0.79f, size.height * 0.5f)
                                    close()
                                }
                                drawPath(p, Color.White)
                            }
                        }
                    }
                    if (showLive) { // 暂停/预览藏进度（照网页）
                        PosterSeek(
                            posHolder = posHolder, accent = accent,
                            farOffState = farOffState,
                            modifier = Modifier.weight(1f),
                            onSeek = onSeek
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    Box(
                        Modifier.size(40.dp).clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f))
                            .border(0.5.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onGoPlayer() },
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(Modifier.size(18.dp)) {
                            val sw = 2.dp.toPx()
                            val cap = androidx.compose.ui.graphics.StrokeCap.Round
                            drawLine(Color.White, Offset(size.width * 0.29f, size.height * 0.71f),
                                Offset(size.width * 0.71f, size.height * 0.29f), sw, cap)
                            drawLine(Color.White, Offset(size.width * 0.29f, size.height * 0.29f),
                                Offset(size.width * 0.71f, size.height * 0.29f), sw, cap)
                            drawLine(Color.White, Offset(size.width * 0.71f, size.height * 0.29f),
                                Offset(size.width * 0.71f, size.height * 0.71f), sw, cap)
                        }
                    }
                }
            }
        }
    }
}

/** 十三期徽标 EQ 三柱：播放时逐帧跳动（三柱不同频率/相位，节奏不整齐），
 *  暂停停住压到 3dp。逐帧 state 收在本叶子内，只重组三根柱子。
 *  不冻结滑墙（cheng 否了冻结：轻滑看得出）；十四期卡离屏超一屏停转，
 *  tSec 保留、回来接着跳。频率十四期约减半（cheng：跳太快）。 */
@Composable
private fun PosterEqBars(playing: Boolean, farOffState: State<Boolean>) {
    val farOff = farOffState.value
    var tSec by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing, farOff) {
        if (!playing || farOff) return@LaunchedEffect
        var last = 0L
        while (true) {
            val ts = withFrameMillisSafe()
            if (last == 0L) last = ts
            var dt = (ts - last) / 1000f
            last = ts
            if (dt < 0f) dt = 0f
            if (dt > 0.05f) dt = 0.05f
            tSec += dt
        }
    }
    Row(
        Modifier.height(10.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(1.5.dp)
    ) {
        // 频率/相位错开；双正弦叠加避免机械感，高度约 3~10dp
        val freqs = floatArrayOf(1.3f, 1.8f, 1.5f)
        val phases = floatArrayOf(0f, 1.9f, 3.8f)
        for (i in 0..2) {
            val h = if (!playing) 3f else {
                val s = kotlin.math.sin(tSec * freqs[i] * 6.2832f + phases[i]) * 0.65f +
                    kotlin.math.sin(tSec * freqs[i] * 2.33f * 6.2832f + phases[i] * 1.7f) * 0.35f
                6.5f + s * 3.5f
            }
            Box(
                Modifier.width(2.dp)
                    .height(h.coerceIn(2.5f, 10f).dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(Color.White.copy(alpha = 0.85f))
            )
        }
    }
}

@Composable
private fun PosterLyrics3(posHolder: PwPosHolder, accent: Color, farOffState: State<Boolean>) {
    val posMs = posHolder.posMs
    val lines = NativePlayerStore.lyrics
    if (lines.isEmpty()) return
    // 十三期跟唱联动：读同一个 ktvOn 开关（切换只重组三行歌词）
    val ktvOn = NativePlayerStore.ktvOn
    var cur = -1
    for (i in lines.indices) {
        if (lines[i].t <= posMs) cur = i else break
    }
    Column {
        for (d in -1..1) {
            val i = cur + d
            if (d == 0 && ktvOn && i in lines.indices) {
                Box(Modifier.padding(vertical = 2.dp)) {
                    PosterKtvLine(
                        line = lines[i],
                        nextT = lines.getOrNull(i + 1)?.t ?: NativePlayerStore.durMs,
                        accent = accent,
                        farOffState = farOffState
                    )
                }
            } else {
                val text = if (i in lines.indices) lines[i].x else ""
                Text(
                    text.ifEmpty { " " },
                    color = when (d) {
                        0 -> accent
                        -1 -> Color.White.copy(alpha = 0.28f)
                        else -> Color.White.copy(alpha = 0.5f)
                    },
                    fontSize = if (d == 0) 16.sp else 13.sp,
                    fontWeight = if (d == 0) FontWeight.Bold else FontWeight.Medium,
                    lineHeight = if (d == 0) 22.sp else 18.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(vertical = 2.dp)
                )
            }
        }
    }
}

/** 十三期卡里跟唱当前行：自起逐帧位置驱动（不带 awaitPosterUnderVisible
 *  下层门控——卡在墙上，带了会被自己的墙冻住），逐帧 state 只喂本行。
 *  只在 showLive（live 播放）时组合，暂停/预览整块歌词本就不显示。
 *  不冻结滑墙（cheng 否了冻结）；十四期卡离屏超一屏停转，
 *  回来逐帧位置按实时播放位置立刻对齐。 */
@Composable
private fun PosterKtvLine(line: PlayerLine, nextT: Long, accent: Color, farOffState: State<Boolean>) {
    val farOff = farOffState.value
    var ktvPos by remember { mutableLongStateOf(NativePlayerStore.livePosMs()) }
    LaunchedEffect(farOff) {
        if (farOff) return@LaunchedEffect
        while (true) {
            withFrameMillisSafe()
            ktvPos = NativePlayerStore.livePosMs()
        }
    }
    val dim = Color.White.copy(alpha = 0.30f)
    if (line.w.isNotEmpty()) {
        KtvWordsText(
            line, ktvPos, 16f, accent, dim,
            alignLeft = true, maxLines = 1
        )
    } else {
        KtvSweepText(
            line, nextT, ktvPos, 16f, accent, dim,
            alignLeft = true, maxLines = 1
        )
    }
}

@Composable
private fun PosterSeek(
    posHolder: PwPosHolder, accent: Color,
    farOffState: State<Boolean>,
    modifier: Modifier = Modifier, onSeek: (Long) -> Unit,
) {
    // 十四期离屏超一屏停进度动画（本叶子读，翻转只重组进度条）
    val farOff = farOffState.value
    val posMs = posHolder.posMs
    val durMs = NativePlayerStore.durMs
    // 十三期进度条联动设置 aq_np_seek 四套：读同一个 seekStyle state，
    // 切换只重组本叶子。compact 高度 heart 28 / 其余 24dp
    val style = NativePlayerStore.seekStyle
    var dragFrac by remember { mutableStateOf<Float?>(null) }
    val frac = dragFrac ?: if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f
    Column(modifier) {
        Box(
            Modifier.fillMaxWidth().height(if (style == "heart") 28.dp else 24.dp)
                .pointerInput(durMs) {
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (durMs <= 0) continue
                            dragFrac = (down.position.x / size.width).coerceIn(0f, 1f)
                            drag(down.id) { change ->
                                dragFrac = (change.position.x / size.width).coerceIn(0f, 1f)
                                change.consume()
                            }
                            dragFrac?.let { onSeek((it * durMs).toLong()) }
                            dragFrac = null
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            // 复用播放页视觉；卡深底白字 darkUi=false、颜色 npAccent 跟播放页一致；
            // 显示时必然在播（showLive 才组合）playing=true；
            // gateUnderWall=false 绕下层停画门控，不冻结滑墙（cheng 否了冻结）
            AnimatedSeekVisual(
                style, frac, playing = true,
                darkUi = false, npAccent = NativePlayerStore.npAccent, fg = Color.White,
                gateUnderWall = false, compact = true,
                animateEnabled = !farOff
            )
        }
        Row(Modifier.fillMaxWidth()) {
            Text(fmtMs((frac * durMs).toLong()), color = Color.White.copy(alpha = 0.55f), fontSize = 9.5.sp)
            Spacer(Modifier.weight(1f))
            Text(fmtMs(durMs), color = Color.White.copy(alpha = 0.55f), fontSize = 9.5.sp)
        }
    }
}

private fun fmtMs(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}
