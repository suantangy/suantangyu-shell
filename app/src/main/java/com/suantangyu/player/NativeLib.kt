package com.suantangyu.player

import android.os.Build
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/* 3.91.0：原生资料库（1_205 交接）。网页照常跑五段手风琴/填充/
 * 本地桥，状态经 postLib 推来绘制；点击经 __aqLibAction 转发网页
 * 真实逻辑。几何照 cheng 真机真值表（1_205 测量模式，vw=411）：
 * 列表左右 20、段头 56、图标 28（字形 22）、标签 17/22.57、
 * 歌曲行 80.29（与搜索行同构）、面板底多 8（padding-bottom 实测）。 */

data class LibRow(
    val name: String, val sub: String, val cover: String,
    val dur: String, val src: String, val plat: String,
    val liked: Boolean, val rm: Boolean
)

data class LibBlock(
    val key: String, val label: String, val count: String,
    val open: Boolean, val hidden: Boolean
)

data class LibPanelData(
    val rows: List<LibRow> = emptyList(),
    val emptyText: String = "",
    val removeMode: Boolean = false,
    val tail: String = ""
)

object NativeLibStore {
    var received by mutableStateOf(false)
    var blocks by mutableStateOf<List<LibBlock>>(emptyList())
    var openKey by mutableStateOf("")
    var panels by mutableStateOf<Map<String, LibPanelData>>(emptyMap())
    var removeMode by mutableStateOf(false)
    var dataVersion by mutableStateOf(0)
    var libLayer by mutableStateOf<GraphicsLayer?>(null)
    // 3.108.26：玻璃补录信号与录制计数（同主页成例）
    var glassTick by mutableStateOf(0)
    var layerRecords = 0
    var libLayerTop by mutableStateOf<GraphicsLayer?>(null)
    var winLeftPx by mutableStateOf(0)
    var winTopPx by mutableStateOf(0)
    var rootShown by mutableStateOf(false)

    fun active(): Boolean = received && NativeDockStore.page == "lib"

    // 3.91.2：展开/收起本地预演——旧链路点击先转发网页、等快照回
    // 推（桥去抖 150ms）才开动，起步晚一拍。点击当场先翻本地开合
    // 态立即开动，快照回来再对齐（值同即确认；值不同且预演已超
    // 600ms 以快照为准，防网页侧异常时挂死在预演态）
    var optimisticOpen by mutableStateOf<String?>(null)
    var optimisticAt by mutableStateOf(0L)

    fun displayOpenKey(): String {
        val o = optimisticOpen
        if (o != null && System.currentTimeMillis() - optimisticAt > 1500) return openKey
        return o ?: openKey
    }

    // 3.91.1：糊底闸去掉 rootShown 中间闩、直判 active（收到快照且
    // 当前页签是资料库）——3.90.17 Dock 无故消失的教训：单发闩锁死
    // 没有自愈路径。视图显隐本身由 syncLibView 按同一条件管，两边
    // 不再互相等对方先动
    fun blurActive(): Boolean =
        active() && libLayer != null && Build.VERSION.SDK_INT >= 31

    fun topBlurActive(): Boolean =
        active() && libLayerTop != null && Build.VERSION.SDK_INT >= 31

    fun panelOf(key: String): LibPanelData = panels[key] ?: LibPanelData()

    fun parse(json: String) {
        try {
            val o = JSONObject(json)
            val arr = o.optJSONArray("blocks")
            val list = ArrayList<LibBlock>()
            if (arr != null) for (i in 0 until arr.length()) {
                val b = arr.optJSONObject(i) ?: continue
                list.add(
                    LibBlock(
                        b.optString("key", ""), b.optString("label", ""),
                        b.optString("count", ""), b.optBoolean("open", false),
                        b.optBoolean("hidden", false)
                    )
                )
            }
            blocks = list
            openKey = o.optString("openKey", "")
            val optOpen = optimisticOpen
            if (optOpen != null &&
                (openKey == optOpen || System.currentTimeMillis() - optimisticAt > 600)
            ) {
                optimisticOpen = null
            }
            removeMode = o.optBoolean("removeMode", false)
            if (openKey.isNotEmpty()) {
                val rowsArr = o.optJSONArray("rows")
                val rows = ArrayList<LibRow>()
                if (rowsArr != null) for (i in 0 until rowsArr.length()) {
                    val r = rowsArr.optJSONObject(i) ?: continue
                    rows.add(
                        LibRow(
                            r.optString("name", ""), r.optString("sub", ""),
                            r.optString("cover", ""), r.optString("dur", ""),
                            r.optString("src", ""), r.optString("plat", ""),
                            r.optBoolean("liked", false), r.optBoolean("rm", false)
                        )
                    )
                }
                panels = panels + (openKey to LibPanelData(
                    rows, o.optString("emptyText", ""),
                    removeMode, o.optString("tail", "")
                ))
            }
            received = true
            dataVersion++
        } catch (_: Exception) {
        }
    }
}

class LibPal(dark: Boolean) {
    val bg = if (dark) Color(0xFF000000) else Color(0xFFF3F3F6)
    val surface2 = if (dark) Color(0xFF2C2C2E) else Color(0xFFEEEEEF)
    val label = if (dark) Color(0xFFF5F5F7) else Color(0xFF1C1C1E)
    val label2 = if (dark) Color(0x99EBEBF5) else Color(0xB83C3C43)
    val label3 = if (dark) Color(0x73EBEBF5) else Color(0x8C3C3C43)
    val separator = if (dark) Color(0x26FFFFFF) else Color(0x2E3C3C43)
}

private val LIB_PINK = Color(0xFFFA2D48)

private fun libSrcColorOf(plat: String, dark: Boolean): Color = when (plat) {
    "qq" -> if (dark) Color(0xFF3DD68C) else Color(0xFF31C27C)
    "netease" -> if (dark) Color(0xFFFF6B6B) else Color(0xFFEC4141)
    "kuwo" -> if (dark) Color(0xFFFF8A3D) else Color(0xFFFF6A00)
    "kugou" -> if (dark) Color(0xFF5BB8FF) else Color(0xFF2CA2F9)
    "migu" -> if (dark) Color(0xFFFF6B6B) else Color(0xFFED4141)
    else -> LIB_PINK
}

@Composable
private fun LibHairline(pal: LibPal) {
    HorizontalDivider(
        thickness = with(LocalDensity.current) { 1.toDp() },
        color = pal.separator
    )
}

private const val LIB_HEART_PATH =
    "M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.6l-1-1a5.5 5.5 0 0 0-7.8 7.8l1 1L12 21l7.8-7.6 1-1a5.5 5.5 0 0 0 0-7.8z"

@Composable
private fun LibHeart(size: androidx.compose.ui.unit.Dp, liked: Boolean, pal: LibPal) {
    Canvas(Modifier.size(size)) {
        val path = PathParser().parsePathString(LIB_HEART_PATH).toPath()
        val k = size.toPx() / 24f
        withTransform({ scale(k, k, Offset.Zero) }) {
            if (liked) drawPath(path, LIB_PINK)
            drawPath(
                path, if (liked) LIB_PINK else pal.label3,
                style = Stroke(
                    width = 2.15f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }
    }
}

@Composable
private fun LibArt(url: String, pal: LibPal) {
    val bmp by produceState<android.graphics.Bitmap?>(
        initialValue = CoverCache.get(url), url
    ) { value = CoverCache.load(url) }
    Box(
        Modifier.size(56.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(pal.surface2)
    ) {
        val b = bmp
        if (b != null) {
            Image(
                bitmap = b.asImageBitmap(), contentDescription = null,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop
            )
        }
    }
}

/* 段头图标：网页 .lib-icon 28 盒、内 svg 22（24 单位空间），
 * 颜色 var(--pink)＝主题 accent。fav 实心，其余 2 单位描边 */
private const val LIB_ICON_HEART =
    "M12 21l-1.5-1.3C5.4 15.2 2 12.2 2 8.5 2 5.4 4.4 3 7.5 3c1.7 0 3.4.8 4.5 2.1C13.1 3.8 14.8 3 16.5 3 19.6 3 22 5.4 22 8.5c0 3.7-3.4 6.7-8.5 11.2L12 21z"
private const val LIB_ICON_FOLDER =
    "M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7z"

@Composable
private fun LibBlockIcon(key: String, accent: Color) {
    Canvas(Modifier.size(28.dp)) {
        val k = size.width * (22f / 28f) / 24f
        val off = (size.width - 24f * k) / 2f
        fun pathOf(str: String) = PathParser().parsePathString(str).toPath()
        val stroke = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        withTransform({ translate(off, off); scale(k, k, Offset.Zero) }) {
            when (key) {
                "fav" -> drawPath(pathOf(LIB_ICON_HEART), accent)
                "favPl" -> {
                    drawPath(pathOf("M9 18V5l12-2v13"), accent, style = stroke)
                    drawCircle(accent, radius = 3f, center = Offset(6f, 18f), style = Stroke(2f))
                    drawCircle(accent, radius = 3f, center = Offset(18f, 16f), style = Stroke(2f))
                }
                "recent" -> {
                    drawCircle(accent, radius = 9f, center = Offset(12f, 12f), style = Stroke(2f))
                    drawPath(pathOf("M12 7v5l3 2"), accent, style = stroke)
                }
                "local" -> drawPath(pathOf(LIB_ICON_FOLDER), accent, style = stroke)
                "dl" -> drawPath(pathOf("M12 3v12M7 10l5 5 5-5M5 21h14"), accent, style = stroke)
            }
        }
    }
}

@Composable
private fun LibChevron(color: Color, rot: androidx.compose.runtime.State<Float>) {
    // 3.91.2：占位盒改回网页字形的盒（4.94 宽 × 16 高）——旧版用
    // 16×16 盒实占位，把计数往左顶了约 11；墨迹按网页字形实测
    // 墨迹画（宽 3.6/高 5.8/笔画约 1.1，右贴盒右、垂直居中），
    // 展开旋转绕盒中心，墨迹自然溢出盒外，与网页 transform 一致
    Canvas(
        Modifier.width(4.94.dp).height(16.dp)
            // 3.91.4：角度在绘制阶段读状态，动画不惊动组合
            .graphicsLayer { rotationZ = rot.value }
    ) {
        val cy = size.height / 2f
        val apexX = 3.8.dp.toPx()
        val endX = 1.3.dp.toPx()
        val dy = 2.9.dp.toPx()
        val w = 1.1.dp.toPx()
        drawLine(color, Offset(endX, cy - dy), Offset(apexX, cy), strokeWidth = w, cap = StrokeCap.Round)
        drawLine(color, Offset(apexX, cy), Offset(endX, cy + dy), strokeWidth = w, cap = StrokeCap.Round)
    }
}

private val LibEase = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
private const val LIB_ROW_H = 80.29f

private fun libPanelContentH(key: String, d: LibPanelData): Float {
    var h = 8f
    if (d.rows.isNotEmpty()) {
        h += d.rows.size * LIB_ROW_H
    } else if (d.emptyText.isNotEmpty()) {
        h += if (key == "favPl") 47.79f else 50.21f
    }
    if (key == "local" && d.tail.isNotEmpty()) h += 50.21f
    return h
}

@Composable
private fun LibSongRow(
    row: LibRow, simple: Boolean, pal: LibPal, dark: Boolean,
    onRow: () -> Unit, onLike: () -> Unit, onLong: () -> Unit, onRm: () -> Unit,
    showLine: Boolean = true
) {
    var lastHeartAt by remember { mutableStateOf(0L) }
    // 按压反馈照网页 .song:active：整行瞬间 0.72、无过渡（全 App 统一）
    var pressed by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .graphicsLayer { alpha = if (pressed) 0.72f else 1f }
                .pointerInput(row) {
                    detectTapGestures(
                        onPress = {
                            pressed = true
                            tryAwaitRelease()
                            pressed = false
                        },
                        onTap = {
                            if (System.currentTimeMillis() - lastHeartAt > 60) onRow()
                        },
                        onLongPress = {
                            if (System.currentTimeMillis() - lastHeartAt > 600) onLong()
                        }
                    )
                }
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LibArt(row.cover, pal)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    row.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = searchTextStyle(16f, 20.8f, pal.label)
                )
                if (simple) {
                    Text(
                        row.sub, Modifier.padding(top = 4.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = searchTextStyle(13f, 17.43f, pal.label2)
                    )
                } else {
                    Row(
                        Modifier.padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)
                    ) {
                        if (row.src.isNotEmpty()) {
                            val c = libSrcColorOf(row.plat, dark)
                            Box(
                                Modifier.clip(RoundedCornerShape(4.dp))
                                    .background(c.copy(alpha = if (dark) 0.22f else 0.14f))
                                    .padding(horizontal = 6.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    row.src,
                                    style = searchTextStyle(10f, 14f, c, FontWeight.W700)
                                )
                            }
                        }
                        Text(
                            row.sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = searchTextStyle(13f, 17.43f, pal.label2)
                        )
                    }
                }
            }
            if (!simple) {
                Spacer(Modifier.width(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (row.dur.isNotEmpty()) {
                        Text(
                            row.dur,
                            // 3.91.2：右内距 2→4——时间墨迹左移约 2，
                            // 与心的间距补到网页的 12.1（心位置实测无差）
                            modifier = Modifier.widthIn(min = 36.dp)
                                .padding(start = 2.dp, end = 4.dp),
                            textAlign = TextAlign.Right,
                            style = searchTextStyle(12f, 16.1f, pal.label3)
                        )
                    } else {
                        Spacer(Modifier.width(36.dp))
                    }
                    Box(
                        Modifier.size(34.dp)
                            .pointerInput(row) {
                                detectTapGestures(
                                    onPress = {
                                        lastHeartAt = System.currentTimeMillis()
                                        tryAwaitRelease()
                                    },
                                    onTap = { onLike() }
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        LibHeart(20.dp, row.liked, pal)
                    }
                }
                if (row.rm) {
                    Text(
                        "移除",
                        // 3.91.2：网页 .local-rm-btn 无 :active 回馈，去灰块
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onRm() }
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        style = searchTextStyle(
                            13f, 17f, NativeDockStore.accent, FontWeight.W600
                        )
                    )
                }
            }
        }
        // 3.91.2：网页 .song:last-child 无底线——面板最后一行不画，
        // 只留段块自己的底边（旧版每行都画，展开时末行下成双线）
        if (showLine) LibHairline(pal)
    }
}

@Composable
private fun LibTailRow(tail: String, pal: LibPal, onAction: (String, String, String) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            // 3.91.2：网页尾行无 :active 回馈，去灰块
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onAction("tail", "", "") }
            .padding(vertical = 16.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (tail == "import") {
            Canvas(Modifier.size(22.dp)) {
                val k = size.width / 24f
                withTransform({ scale(k, k, Offset.Zero) }) {
                    drawRoundRect(
                        pal.label3,
                        topLeft = Offset(4f, 4f),
                        size = androidx.compose.ui.geometry.Size(16f, 16f),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f, 3f),
                        style = Stroke(1.8f)
                    )
                    drawLine(pal.label3, Offset(12f, 8.5f), Offset(12f, 15.5f), strokeWidth = 1.8f, cap = StrokeCap.Round)
                    drawLine(pal.label3, Offset(8.5f, 12f), Offset(15.5f, 12f), strokeWidth = 1.8f, cap = StrokeCap.Round)
                }
            }
            Spacer(Modifier.width(7.dp))
            Text(
                "点击导入音乐",
                style = searchTextStyle(15f, 18.21f, pal.label3)
            )
        } else {
            Text(
                "完成",
                style = searchTextStyle(
                    15f, 18.21f, NativeDockStore.accent, FontWeight.W600
                )
            )
        }
    }
}

@Composable
private fun LibBlockSection(
    blk: LibBlock, pal: LibPal, dark: Boolean,
    onAction: (String, String, String) -> Unit
) {
    val st = NativeLibStore
    val data = st.panelOf(blk.key)
    val contentH = libPanelContentH(blk.key, data)
    val displayOpen = st.displayOpenKey() == blk.key
    // 3.91.4：动画值只保留 State 对象、组合阶段不读 .value——
    // 面板高度在 Layout 的布局阶段读、箭头角度在 graphicsLayer 的
    // 绘制阶段读。3.91.3 只治了逐帧重量，漏了逐帧重组：旧版在组
    // 合里读动画值，每帧整个段落（最近播放 80 行）全体重组一遍，
    // 帧预算照样爆。改后动画全程段落只组合一次，逐帧只剩布局
    // （子列钉死高度、测量走缓存）与绘制（裁剪外不画）
    val animH = animateFloatAsState(
        targetValue = if (displayOpen) contentH else 0f,
        animationSpec = tween(durationMillis = 350, easing = LibEase),
        label = "libPanelH"
    )
    val chevRot = animateFloatAsState(
        targetValue = if (displayOpen) 90f else 0f,
        animationSpec = tween(durationMillis = 280, easing = LibEase),
        label = "libChev"
    )
    val density = LocalDensity.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().height(56.dp)
                // 3.91.2：网页 .lib-item 无 :active 回馈，去灰块；
                // 点击当场先翻预演态（动画立即起步），再转发网页
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    st.optimisticOpen =
                        if (st.displayOpenKey() == blk.key) "" else blk.key
                    st.optimisticAt = System.currentTimeMillis()
                    onAction("toggle", blk.key, "")
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp)
        ) {
            LibBlockIcon(blk.key, NativeDockStore.accent)
            Text(
                blk.label, Modifier.weight(1f), maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = searchTextStyle(17f, 22.57f, pal.label)
            )
            Text(
                blk.count,
                style = searchTextStyle(15f, 20f, pal.label3)
            )
            LibChevron(pal.label3, chevRot)
        }
        Layout(
            content = {
                // 3.91.3：内列钉死内容高度，约束不变、行只量一次
                Column(Modifier.fillMaxWidth().height(contentH.dp)) {
                if (data.rows.isNotEmpty()) {
                    data.rows.forEachIndexed { i, row ->
                        val inRemove = blk.key == "local" && data.removeMode
                        LibSongRow(
                            showLine = !(i == data.rows.lastIndex && data.tail.isEmpty()),
                            row = row,
                            simple = blk.key == "favPl",
                            pal = pal, dark = dark,
                            onRow = {
                                if (!inRemove) onAction("row", i.toString(), "")
                            },
                            onLike = {
                                if (!inRemove) onAction("like", i.toString(), "")
                            },
                            onLong = {
                                if (blk.key == "local") {
                                    onAction("rowLong", i.toString(), "")
                                } else if (blk.key != "favPl") {
                                    NativeSongSheetStore.show(
                                        liked = row.liked,
                                        onPlay = { onAction("row", i.toString(), "") },
                                        onLike = { onAction("like", i.toString(), "") },
                                        onDownload = { onAction("download", i.toString(), "") }
                                    )
                                }
                            },
                            onRm = { onAction("rm", i.toString(), "") }
                        )
                    }
                } else if (data.emptyText.isNotEmpty()) {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 16.dp)
                    ) {
                        Text(
                            data.emptyText,
                            Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center,
                            style = searchTextStyle(
                                if (blk.key == "favPl") 13f else 15f,
                                if (blk.key == "favPl") 15.79f else 18.21f,
                                pal.label3
                            )
                        )
                    }
                }
                if (blk.key == "local" && data.tail.isNotEmpty()) {
                    LibTailRow(data.tail, pal, onAction)
                }
                    Spacer(Modifier.height(8.dp))
                }
            },
            modifier = Modifier.fillMaxWidth().clipToBounds()
        ) { measurables, constraints ->
            val contentHPx = with(density) { contentH.dp.roundToPx() }
            val child = measurables.first().measure(
                Constraints.fixed(constraints.maxWidth, contentHPx)
            )
            val hPx = with(density) { animH.value.dp.roundToPx() }
                .coerceIn(0, contentHPx)
            layout(constraints.maxWidth, hPx) {
                child.placeRelative(0, 0)
            }
        }
        LibHairline(pal)
    }
}

@Composable
fun NativeLibRoot(onAction: (String, String, String) -> Unit) {
    val st = NativeLibStore
    val dark = NativeDockStore.dark
    val pal = remember(dark) { LibPal(dark) }
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    var recordFrame by remember { mutableStateOf(0) }
    // 3.91.3：上次录制时的 recordFrame——录制只在帧号前进时做
    // （滚动/数据推送才推帧号）；面板动画逐帧重绘但不推帧号，
    // 自动跳过录制，不再陪着动画把整页重画一遍录进图层
    var lastRecordedFrame by remember { mutableStateOf(-1) }

    // Dock 玻璃图层：与主页/搜索同配方（半尺寸录、BlurEffect 75 Clamp、饱和 1.85）
    val layer = rememberGraphicsLayer()
    // 3.91.1：顶部条带图层（换源菜单在资料库页的玻璃底，照搜索
    // searchLayerTop 的成例：半径 70、饱和 2.0，菜单开时才录）
    val layerTop = rememberGraphicsLayer()
    var layerFxSet by remember { mutableStateOf(false) }
    var topFxSet by remember { mutableStateOf(false) }
    SideEffect {
        st.libLayer = layer
        st.libLayerTop = layerTop
        if (!topFxSet && Build.VERSION.SDK_INT >= 31) {
            topFxSet = true
            try {
                layerTop.renderEffect = androidx.compose.ui.graphics.BlurEffect(
                    70f, 70f, TileMode.Clamp
                )
                val s2 = 2.0f
                layerTop.colorFilter = ColorFilter.colorMatrix(
                    ColorMatrix(
                        floatArrayOf(
                            0.213f + 0.787f * s2, 0.715f - 0.715f * s2, 0.072f - 0.072f * s2, 0f, 0f,
                            0.213f - 0.213f * s2, 0.715f + 0.285f * s2, 0.072f - 0.072f * s2, 0f, 0f,
                            0.213f - 0.213f * s2, 0.715f - 0.715f * s2, 0.072f + 0.928f * s2, 0f, 0f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            } catch (_: Exception) {
            }
        }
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
    // 滚动驱动 Dock 收起：照网页 bindPageScroll 的衰减累积规则（与
    // 原生主页/搜索同一套）；同时给图层录制打帧
    val densityF = density.density
    LaunchedEffect(listState) {
        var lastIndex = -1
        var lastOffset = 0
        var lastFirstSize = 0
        var absYpx = 0f
        var acc = 0f
        var lastToggleAt = 0L
        snapshotFlow {
            listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }.collect { (index, offset) ->
            if (NativeLibStore.active()) {
                val firstSize = listState.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.index == index }?.size ?: lastFirstSize
                if (lastIndex < 0) {
                    if (index == 0) absYpx = offset.toFloat()
                } else {
                    val dyPx: Int? = when (index - lastIndex) {
                        0 -> offset - lastOffset
                        1 -> (lastFirstSize - lastOffset) + offset
                        -1 -> -(lastOffset + (firstSize - offset))
                        else -> null
                    }
                    if (index == 0) {
                        absYpx = offset.toFloat()
                    } else if (dyPx != null) {
                        absYpx += dyPx
                    }
                    if (absYpx / densityF < 48f) {
                        acc = 0f
                        if (NativeDockStore.collapsed) NativeDockStore.collapsed = false
                    } else if (dyPx == null) {
                        acc = 0f
                    } else {
                        val dyDp = dyPx / densityF
                        if (kotlin.math.abs(dyDp) >= 2f) {
                            acc = acc * 0.85f + dyDp
                            val now = android.os.SystemClock.uptimeMillis()
                            if (now - lastToggleAt >= 520) {
                                if (acc > 140f) {
                                    acc = 0f
                                    lastToggleAt = now
                                    if (!NativeDockStore.collapsed) NativeDockStore.collapsed = true
                                } else if (acc < -100f) {
                                    acc = 0f
                                    lastToggleAt = now
                                    if (NativeDockStore.collapsed) NativeDockStore.collapsed = false
                                }
                            }
                        }
                    }
                }
                lastIndex = index
                lastOffset = offset
                lastFirstSize = firstSize
            } else {
                lastIndex = -1
            }
            recordFrame++
        }
    }
    LaunchedEffect(st.dataVersion) { recordFrame++ }
    LaunchedEffect(st.glassTick) { if (st.glassTick > 0) recordFrame++ }

    val topInset = if (NativeHomeStore.rectTopPx > 0) {
        with(density) { NativeHomeStore.rectTopPx.toDp() }
    } else 51.dp
    val bottomInset = (157 + if (NativeHomeStore.safeBWeb > 0) {
        NativeHomeStore.safeBWeb
    } else {
        NativeHomeStore.safeBottomDp
    }).dp

    Box(
        Modifier.fillMaxSize().clipToBounds()
            .onGloballyPositioned {
                val p = it.positionInWindow()
                st.winLeftPx = p.x.toInt()
                st.winTopPx = p.y.toInt()
            }
    ) {
        Box(
            Modifier.fillMaxSize()
                .drawWithContent {
                    val frame = recordFrame
                    if (st.active() && frame >= 0 && frame != lastRecordedFrame) {
                        lastRecordedFrame = frame
                        try {
                            val cds = this
                            val strip = 240.dp.toPx()
                            val fw = size.width
                            val fh = size.height
                            layer.record(
                                androidx.compose.ui.unit.IntSize(
                                    (fw / 2f).toInt().coerceAtLeast(1),
                                    (fh / 2f).toInt().coerceAtLeast(1)
                                )
                            ) {
                                scale(0.5f, 0.5f, Offset.Zero) {
                                    clipRect(0f, fh - strip, fw, fh) {
                                        with(cds) { drawContent() }
                                    }
                                }
                            }
                            NativeLibStore.layerRecords++
                        } catch (_: Exception) {
                        }
                    }
                    // 3.91.1：换源菜单打开时录顶部 320dp 条（菜单玻璃
                    // 底，照搜索页同款门控，平时不录、零开销）
                    if (st.active() && NativeHomeStore.platMenuShown) {
                        try {
                            val cds2 = this
                            val topStrip = 320.dp.toPx()
                            layerTop.record(
                                androidx.compose.ui.unit.IntSize(
                                    (size.width / 2f).toInt().coerceAtLeast(1),
                                    (topStrip / 2f).toInt().coerceAtLeast(1)
                                )
                            ) {
                                scale(0.5f, 0.5f, Offset.Zero) {
                                    with(cds2) { drawContent() }
                                }
                            }
                        } catch (_: Exception) {
                        }
                    }
                    drawContent()
                }
                .background(pal.bg)
        ) {
            // 3.91.1：滚动视口照搜索页 3.88.6 的结构——视口从标题行
            // 下缘开始，内容滑到页顶就在标题区下方裁掉（原先
            // LazyColumn 占满全屏、topInset 只是首项内边距，滑动时
            // 内容一路钻进标题区/状态栏底下，与网页不符）
            Column(Modifier.fillMaxSize()) {
                Spacer(Modifier.height(topInset))
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(
                        start = 20.dp, end = 20.dp,
                        top = 0.dp, bottom = bottomInset
                    )
                ) {
                    for (blk in st.blocks) {
                        if (blk.hidden) continue
                        item(key = "lib-" + blk.key) {
                            LibBlockSection(blk, pal, dark, onAction)
                        }
                    }
                }
            }
        }
    }
}
