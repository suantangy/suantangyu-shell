package com.suantangyu.player

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

/** 3.88.0 原生搜索页，与网页 1_199 对接：
 * 搜索执行（平台搜索/AI 判定/防抖/缓存）全留在网页，网页推快照给壳绘制，
 * 壳把输入/点击经 __aqSearchAction 转发网页真实逻辑。输入框文字归壳本地
 * 管（快照不回写，拼音组字不被打断）。布局数值照 1_199 真机真值表
 * （vw=411/dpr=3.5）：搜索框 top 55 高 44.57、词条区高 56、页签行高
 * 47.43、计数行 30、歌曲行 80.29、歌手行 84.29、歌单行 92.29。
 * Dock 毛玻璃照搬主页/详情方案：本视图逐帧半尺寸录底部 240dp 条
 * GraphicsLayer（BlurEffect 75 Clamp＋饱和 1.85），DockBackdropSlice
 * 在搜索在场时切这一层（优先级：详情 > 搜索 > 主页）。 */
data class SearchTrack(
    val name: String, val sub: String, val dur: String, val liked: Boolean
)

data class SearchRow(
    val name: String, val sub: String, val cover: String,
    val dur: String, val src: String, val plat: String, val liked: Boolean,
    val open: Boolean, val exState: String, val exCount: String,
    val tracks: List<SearchTrack>
)

data class SearchSingerPage(
    val name: String, val sub: String, val cover: String,
    val songs: List<SearchRow>, val hasMore: Boolean, val moreText: String
)

object NativeSearchStore {
    var received by mutableStateOf(false)
    // 3.98.0：AI 搜索激活标记（网页快照 aiActive）——激活时原生
    // 搜索引擎不接管，动作原样转发网页
    var aiActive by mutableStateOf(false)
    var tab by mutableStateOf("song")
    var ph by mutableStateOf("歌曲、歌手、专辑、歌单")
    var hdrTitle by mutableStateOf("")
    var chips by mutableStateOf<List<String>>(emptyList())
    var count by mutableStateOf("")
    var emptyText by mutableStateOf("")
    var loading by mutableStateOf(false)
    var rows by mutableStateOf<List<SearchRow>>(emptyList())
    var singerPage by mutableStateOf<SearchSingerPage?>(null)
    // 长按操作卡 3.89.0 起走全 App 共用的 NativeSongSheetStore
    // （NativeSheet.kt），本 store 不再持有卡片状态
    var dataVersion by mutableStateOf(0)
    var searchLayer by mutableStateOf<GraphicsLayer?>(null)
    // 3.108.26：玻璃补录信号与录制计数（同主页成例）
    var glassTick by mutableStateOf(0)
    var layerRecords = 0

    // 3.89.1：顶部条带图层（换源菜单在搜索页的玻璃底）——searchLayer 只录
    // 底部 240dp 一条（Dock 用），菜单在页顶、切它必然切空（3.89.0 的
    // 误判：菜单只剩 0.72 白罩、字照样透出，cheng 截图实锤）。照主页
    // homeLayerTop 的成例单独录顶部 320dp
    var searchLayerTop by mutableStateOf<GraphicsLayer?>(null)
    var winLeftPx by mutableStateOf(0)
    var winTopPx by mutableStateOf(0)
    var rootShown by mutableStateOf(false)

    fun active(): Boolean = received && NativeDockStore.page == "search"

    fun blurActive(): Boolean =
        rootShown && searchLayer != null && Build.VERSION.SDK_INT >= 31

    fun topBlurActive(): Boolean =
        rootShown && searchLayerTop != null && Build.VERSION.SDK_INT >= 31

    private fun songOf(o: JSONObject): SearchRow = SearchRow(
        name = o.optString("name", ""),
        sub = o.optString("sub", ""),
        cover = o.optString("cover", ""),
        dur = o.optString("dur", ""),
        src = o.optString("src", ""),
        plat = o.optString("plat", ""),
        liked = o.optBoolean("liked", false),
        open = false, exState = "", exCount = "", tracks = emptyList()
    )

    fun parse(json: String) {
        try {
            val o = JSONObject(json)
            if (o.has("aiActive")) aiActive = o.optBoolean("aiActive", false)
            tab = o.optString("tab", "song")
            ph = o.optString("ph", ph)
            hdrTitle = o.optString("hdrTitle", "")
            val ch = o.optJSONArray("chips")
            chips = List(ch?.length() ?: 0) { i -> ch!!.optString(i, "") }
            count = o.optString("count", "")
            emptyText = o.optString("emptyText", "")
            loading = o.optBoolean("loading", false)
            val sp = o.optJSONObject("singerPage")
            singerPage = if (sp == null) null else SearchSingerPage(
                name = sp.optString("name", ""),
                sub = sp.optString("sub", ""),
                cover = sp.optString("cover", ""),
                songs = run {
                    val arr = sp.optJSONArray("songs")
                    List(arr?.length() ?: 0) { i -> songOf(arr!!.optJSONObject(i) ?: JSONObject()) }
                },
                hasMore = sp.optBoolean("hasMore", false),
                moreText = sp.optString("moreText", "")
            )
            val ra = o.optJSONArray("rows")
            rows = List(ra?.length() ?: 0) { i ->
                val r = ra!!.optJSONObject(i) ?: JSONObject()
                val base = songOf(r)
                val ta = r.optJSONArray("tracks")
                base.copy(
                    open = r.optBoolean("open", false),
                    exState = r.optString("exState", ""),
                    exCount = r.optString("exCount", ""),
                    tracks = List(ta?.length() ?: 0) { j ->
                        val t = ta!!.optJSONObject(j) ?: JSONObject()
                        SearchTrack(
                            t.optString("name", ""), t.optString("sub", ""),
                            t.optString("dur", ""), t.optBoolean("liked", false)
                        )
                    }
                )
            }
            received = true
            dataVersion++
        } catch (_: Exception) {
        }
    }
}

class SearchPal(dark: Boolean) {
    val bg = if (dark) Color(0xFF000000) else Color(0xFFF3F3F6)
    val surface = if (dark) Color(0xFF1C1C1E) else Color(0xFFFAFAFC)
    val surface2 = if (dark) Color(0xFF2C2C2E) else Color(0xFFEEEEEF)
    val label = if (dark) Color(0xFFF5F5F7) else Color(0xFF1C1C1E)
    val label2 = if (dark) Color(0x99EBEBF5) else Color(0xB83C3C43)
    val label3 = if (dark) Color(0x73EBEBF5) else Color(0x8C3C3C43)
    val separator = if (dark) Color(0x26FFFFFF) else Color(0x2E3C3C43)
    val fieldBg = Color(120, 120, 128).copy(alpha = if (dark) 0.28f else 0.16f)
}

private val SEARCH_PINK = Color(0xFFFA2D48)
private val SEARCH_GREEN = Color(0xFF31C27C)
private val SEARCH_GREEN_DARK = Color(0xFF3DD68C)

private fun srcColorOf(plat: String, dark: Boolean): Color = when (plat) {
    "qq" -> if (dark) Color(0xFF3DD68C) else Color(0xFF31C27C)
    "netease" -> if (dark) Color(0xFFFF6B6B) else Color(0xFFEC4141)
    "kuwo" -> if (dark) Color(0xFFFF8A3D) else Color(0xFFFF6A00)
    "kugou" -> if (dark) Color(0xFF5BB8FF) else Color(0xFF2CA2F9)
    "migu" -> if (dark) Color(0xFFFF6B6B) else Color(0xFFED4141)
    else -> SEARCH_PINK
}

/** 网页分隔线是 1 设备像素的发丝线（真值行高 80.29＝80＋0.29）；
 * 0.5dp 每行多 0.21、逐行累积成肉眼可见的漂移（3.88.4 双图实测） */
@Composable
fun SearchHairline(pal: SearchPal) {
    HorizontalDivider(
        thickness = with(LocalDensity.current) { 1.toDp() },
        color = pal.separator
    )
}

fun searchTextStyle(
    size: Float, lineHeight: Float, color: Color,
    weight: FontWeight = FontWeight.W400,
    clip: Boolean = false,
    lsEm: Float = -0.01f
): TextStyle = TextStyle(
    color = color,
    fontSize = size.sp,
    fontWeight = weight,
    // 3.92.1：网页全局 letter-spacing:-0.01em（3.92.0 漏，副标题长行
    // 行末累计多出约 2.7px 被 cheng 抓到）；专项元素以 lsEm 覆写
    letterSpacing = (lsEm * size).sp,
    lineHeight = lineHeight.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        // clip＝CSS 行盒语义：行高小于字体自然行高时照样裁到行高
        // （Trim.None 不裁、盒被撑大，见 3.88.3/3.88.4/3.88.5 实测）
        trim = if (clip) LineHeightStyle.Trim.Both else LineHeightStyle.Trim.None
    )
)

private const val SEARCH_HEART_PATH =
    "M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.6l-1-1a5.5 5.5 0 0 0-7.8 7.8l1 1L12 21l7.8-7.6 1-1a5.5 5.5 0 0 0 0-7.8z"

@Composable
private fun SearchHeart(size: androidx.compose.ui.unit.Dp, liked: Boolean, pal: SearchPal) {
    Canvas(Modifier.size(size)) {
        val path = PathParser().parsePathString(SEARCH_HEART_PATH).toPath()
        val k = size.toPx() / 24f
        withTransform({ scale(k, k, Offset.Zero) }) {
            if (liked) drawPath(path, SEARCH_PINK)
            drawPath(
                path, if (liked) SEARCH_PINK else pal.label3,
                style = Stroke(
                    width = 2.15f,
                    cap = StrokeCap.Round,
                    join = androidx.compose.ui.graphics.StrokeJoin.Round
                )
            )
        }
    }
}

@Composable
private fun SearchArt(url: String, size: androidx.compose.ui.unit.Dp, radius: androidx.compose.ui.unit.Dp, circle: Boolean, pal: SearchPal) {
    val bmp by produceState<android.graphics.Bitmap?>(initialValue = CoverCache.get(url), url) {
        value = CoverCache.load(url)
    }
    Box(
        Modifier.size(size)
            .clip(if (circle) CircleShape else RoundedCornerShape(radius))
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

@Composable
private fun SearchSongRow(
    row: SearchRow, last: Boolean, pal: SearchPal, dark: Boolean,
    onRow: () -> Unit, onLike: () -> Unit, onLong: () -> Unit
) {
    // 长按弹操作卡（3.88.1）：手势分工照详情页 DetailSongRow 已验的
    // 写法——红心的按下时刻打点，行点击/长按按时间窗避开它，防喜欢
    // 误触播放、长按误弹卡
    var lastHeartAt by remember { mutableStateOf(0L) }
    // 3.89.0：按压反馈向网页 .song:active 看齐——整行瞬间淡到 0.72、
    // 松手恢复，无过渡无波纹（全 App 歌曲行统一，cheng 定）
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
            SearchArt(row.cover, 56.dp, 8.dp, false, pal)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    row.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = searchTextStyle(16f, 20.8f, pal.label)
                )
                Row(
                    Modifier.padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)
                ) {
                    if (row.src.isNotEmpty()) {
                        val c = srcColorOf(row.plat, dark)
                        Box(
                            Modifier.clip(RoundedCornerShape(4.dp))
                                .background(c.copy(alpha = if (dark) 0.22f else 0.14f))
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        ) {
                            Text(
                                row.src,
                                // 网页 .song-src 是 +0.02em（反向），单独覆写
                                style = searchTextStyle(
                                    10f, 14f, c, FontWeight.W700, lsEm = 0.02f
                                )
                            )
                        }
                    }
                    Text(
                        row.sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = searchTextStyle(13f, 17.43f, pal.label2)
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (row.dur.isNotEmpty()) {
                    Text(
                        row.dur,
                        modifier = Modifier.widthIn(min = 36.dp).padding(horizontal = 2.dp),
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
                    SearchHeart(20.dp, row.liked, pal)
                }
            }
        }
        if (!last) SearchHairline(pal)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NativeSearchRoot(onAction: (String, String, String) -> Unit) {
    val st = NativeSearchStore
    val dark = NativeDockStore.dark
    val pal = remember(dark) { SearchPal(dark) }
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    var recordFrame by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // Dock 玻璃图层：与主页/详情同配方（半尺寸录、BlurEffect 75 Clamp、饱和 1.85）
    val layer = rememberGraphicsLayer()
    // 3.89.1：菜单玻璃图层（顶部条带；配方照主页 layerTop：半径 70、饱和 2.0）
    val layerTop = rememberGraphicsLayer()
    var layerFxSet by remember { mutableStateOf(false) }
    var topFxSet by remember { mutableStateOf(false) }
    SideEffect {
        st.searchLayer = layer
        st.searchLayerTop = layerTop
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
    // 滚动驱动 Dock 收起：照网页 bindPageScroll 的衰减累积规则（与原生
    // 主页同一套，3.86.63 已验）；同时给图层录制打帧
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
            if (NativeSearchStore.active()) {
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
                    if (st.rootShown && frame >= 0) {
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
                            NativeSearchStore.layerRecords++
                        } catch (_: Exception) {
                        }
                    }
                    // 3.89.1：换源菜单打开时录顶部 320dp 条（菜单玻璃底，
                    // 照主页同款门控，平时不录、零开销）
                    if (st.rootShown && NativeHomeStore.platMenuShown) {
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
            // 3.88.6：滚动视口从标题行下缘开始（同网页：.header 固定、
            // #p-search 的可视区在它下方，内容滑到页顶就被裁掉）。
            // 原先 LazyColumn 占满全屏、topInset 只是首项内边距，滑动时
            // 内容一路滑进标题区、钻到状态栏底下与标题重叠（cheng 录屏）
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
                // —— 搜索框（top 55 = 页顶 51 + margin 4；高 44.57） ——
                item(key = "field") {
                  Box(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp)) {
                    Row(
                        Modifier.fillMaxWidth()
                            .height(44.57.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(pal.fieldBg)
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Canvas(Modifier.size(16.dp)) {
                            val k = size.width / 24f
                            drawCircle(
                                color = pal.label3,
                                radius = 7f * k,
                                center = Offset(11f * k, 11f * k),
                                style = Stroke(width = 2f * k, cap = StrokeCap.Round)
                            )
                            drawLine(
                                color = pal.label3,
                                start = Offset(21f * k, 21f * k),
                                end = Offset(16.7f * k, 16.7f * k),
                                strokeWidth = 2f * k,
                                cap = StrokeCap.Round
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        BasicTextField(
                            value = query,
                            onValueChange = { v ->
                                query = v
                                onAction("input", v, "")
                            },
                            modifier = Modifier.weight(1f).focusRequester(focusRequester),
                            singleLine = true,
                            textStyle = searchTextStyle(17f, 22.57f, pal.label),
                            cursorBrush = SolidColor(pal.label),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                onAction("submit", "", "")
                                keyboard?.hide()
                            }),
                            decorationBox = { inner ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (query.isEmpty()) {
                                        Text(
                                            st.ph, maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = searchTextStyle(17f, 22.57f, pal.label3)
                                        )
                                    }
                                    inner()
                                }
                            }
                        )
                    }
                    // 3.91.5：清除钮——网页是 input[type=search] 自带的
                    // cancel 钮（有字才现、蓝灰小 ×），原生框没有这个
                    // 机制，照 cheng 网页截图实测补：墨迹约 6.2x6.7、
                    // 色 (51,59,75)（深色用 label3）、字形中心距框右缘
                    // 20.6、垂直居中；点按区放大到 36 但无任何回馈；
                    // 清空走与打字同一条 input 路（焦点/键盘不动）
                    if (query.isNotEmpty()) {
                        Box(
                            Modifier.align(Alignment.CenterEnd)
                                .padding(end = 2.6.dp)
                                .size(36.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    query = ""
                                    onAction("input", "", "")
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Canvas(Modifier.size(7.dp)) {
                                val cc = if (dark) pal.label3 else Color(51, 59, 75)
                                val sw = 1.3.dp.toPx()
                                drawLine(
                                    cc, Offset(0f, 0f),
                                    Offset(size.width, size.height),
                                    sw, StrokeCap.Round
                                )
                                drawLine(
                                    cc, Offset(size.width, 0f),
                                    Offset(0f, size.height),
                                    sw, StrokeCap.Round
                                )
                            }
                        }
                    }
                  }
                }
                // —— 热搜词条（两行高 56，盒高上限 64） ——
                if (st.chips.isNotEmpty()) {
                    item(key = "chips") {
                        FlowRow(
                            Modifier.fillMaxWidth().padding(bottom = 8.dp)
                                .heightIn(max = 64.dp),
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(
                                8.dp, Alignment.CenterHorizontally
                            ),
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)
                        ) {
                            st.chips.forEachIndexed { idx, word ->
                                Box(
                                    // 3.88.3：胶囊高写死 25——原先靠字行高 15＋上下
                                    // padding 5 拼，Compose 的 Trim.None 不裁行盒，
                                    // 12sp 字体自然行高 16.36 把胶囊撑到 26.36，
                                    // 两行累计 +2.7、页签以下整体低 3.13（cheng
                                    // 双图实测）；写死高＋居中后与网页一致
                                    Modifier.clip(RoundedCornerShape(14.dp))
                                        .background(pal.fieldBg)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) {
                                            query = word
                                            onAction("chip", idx.toString(), "")
                                        }
                                        .height(25.dp)
                                        .padding(horizontal = 11.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        word, maxLines = 1,
                                        style = searchTextStyle(12f, 15f, pal.label2)
                                    )
                                }
                            }
                        }
                    }
                }
                // —— 页签（行高 47.43，选中下划线 18×3 粉） ——
                item(key = "tabs") {
                    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 2.dp),
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(28.dp)
                        ) {
                            listOf(
                                "song" to "歌曲", "singer" to "歌手",
                                "album" to "专辑", "playlist" to "歌单"
                            ).forEach { (key, label) ->
                                // 歌手内页打开时网页侧 searchTab 也是 "singer"，直接比即可
                                val on = st.tab == key
                                Box(
                                    Modifier.clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) { onAction("tab", key, "") }
                                        .padding(horizontal = 4.dp)
                                ) {
                                    Text(
                                        label, maxLines = 1,
                                        modifier = Modifier.padding(top = 12.dp, bottom = 14.dp),
                                        style = searchTextStyle(
                                            16f, 21.14f,
                                            if (on) pal.label else pal.label3,
                                            if (on) FontWeight.W600 else FontWeight.W400
                                        )
                                    )
                                    if (on) {
                                        Box(
                                            Modifier.align(Alignment.BottomCenter)
                                                .width(18.dp).height(3.dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(SEARCH_PINK)
                                        )
                                    }
                                }
                            }
                        }
                        SearchHairline(pal)
                    }
                }
                // —— 内容 ——
                val sp = st.singerPage
                if (sp != null) {
                    item(key = "singerHead") {
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)
                        ) {
                            SearchArt(sp.cover, 48.dp, 0.dp, true, pal)
                            Column(Modifier.weight(1f)) {
                                Text(
                                    sp.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = searchTextStyle(16f, 21.14f, pal.label, FontWeight.W700)
                                )
                                Text(
                                    sp.sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                    style = searchTextStyle(12f, 16.1f, pal.label3)
                                )
                            }
                        }
                    }
                    items(sp.songs.size, key = { "sp$it" }) { i ->
                        SearchSongRow(
                            sp.songs[i], i == sp.songs.size - 1, pal, dark,
                            onRow = { onAction("row", i.toString(), "") },
                            onLike = { onAction("like", i.toString(), "") },
                            onLong = {
                                NativeSongSheetStore.show(
                                    liked = sp.songs[i].liked,
                                    onPlay = { onAction("row", i.toString(), "") },
                                    onLike = { onAction("like", i.toString(), "") },
                                    onDownload = { onAction("download", i.toString(), "") }
                                )
                            }
                        )
                    }
                    if (sp.moreText.isNotEmpty()) {
                        item(key = "more") {
                            Box(
                                Modifier.fillMaxWidth()
                                    .padding(top = 12.dp, bottom = 20.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(pal.surface)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        enabled = sp.hasMore
                                    ) { onAction("more", "", "") }
                                    .padding(vertical = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    sp.moreText, maxLines = 1,
                                    style = searchTextStyle(14f, 18.5f, SEARCH_PINK, FontWeight.W600)
                                )
                            }
                        }
                    }
                } else if (st.rows.isEmpty()) {
                    if (st.emptyText.isNotEmpty()) {
                        item(key = "empty") {
                            Box(
                                Modifier.fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 48.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    st.emptyText, textAlign = TextAlign.Center,
                                    style = searchTextStyle(15f, 19.8f, pal.label3)
                                )
                            }
                        }
                    }
                } else {
                    if (st.count.isNotEmpty()) {
                        item(key = "count") {
                            // 3.88.4：盒高写死 30（网页真值）——原先行高
                            // 16.1＜12sp 自然行高 16.36，Trim.None 不裁，
                            // 盒被撑到 30.36，歌曲行起点跟着低下去
                            Box(Modifier.fillMaxWidth().height(30.dp)) {
                                Text(
                                    st.count, maxLines = 1,
                                    modifier = Modifier.padding(top = 8.dp),
                                    style = searchTextStyle(12f, 16.1f, pal.label3)
                                )
                            }
                        }
                    }
                    when (st.tab) {
                        "singer" -> items(st.rows.size, key = { "sg$it" }) { i ->
                            val r = st.rows[i]
                            Column(Modifier.fillMaxWidth()) {
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) { onAction("row", i.toString(), "") }
                                        .padding(vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    SearchArt(r.cover, 60.dp, 0.dp, true, pal)
                                    Spacer(Modifier.width(14.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            r.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = searchTextStyle(16f, 21.14f, pal.label, FontWeight.W500)
                                        )
                                        Text(
                                            r.sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(top = 4.dp),
                                            style = searchTextStyle(13f, 17.43f, pal.label2)
                                        )
                                    }
                                    Text(
                                        "›",
                                        style = searchTextStyle(20f, 21.14f, pal.label3, FontWeight.W300)
                                    )
                                }
                                // 网页 .singer-row 无 :last-child 去线规则，每行都有
                                SearchHairline(pal)
                            }
                        }
                        "playlist" -> items(st.rows.size, key = { "pl$it" }) { i ->
                            val r = st.rows[i]
                            Column(Modifier.fillMaxWidth()) {
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) { onAction("row", i.toString(), "") }
                                        .padding(vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    SearchArt(r.cover, 68.dp, 8.dp, false, pal)
                                    Spacer(Modifier.width(14.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            r.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = searchTextStyle(16f, 21.14f, pal.label, FontWeight.W500)
                                        )
                                        Text(
                                            r.sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(top = 4.dp),
                                            style = searchTextStyle(13f, 17.43f, pal.label2)
                                        )
                                    }
                                }
                                // 网页 .pl-row 同样无 :last-child 去线规则
                                SearchHairline(pal)
                            }
                        }
                        "album" -> items(st.rows.size, key = { "al$it" }) { i ->
                            SearchAlbumBlock(st.rows[i], i, pal, dark, onAction)
                        }
                        else -> items(st.rows.size, key = { "so$it" }) { i ->
                            SearchSongRow(
                                st.rows[i], i == st.rows.size - 1, pal, dark,
                                onRow = { onAction("row", i.toString(), "") },
                                onLike = { onAction("like", i.toString(), "") },
                                onLong = {
                                    NativeSongSheetStore.show(
                                        liked = st.rows[i].liked,
                                        onPlay = { onAction("row", i.toString(), "") },
                                        onLike = { onAction("like", i.toString(), "") },
                                        onDownload = { onAction("download", i.toString(), "") }
                                    )
                                }
                            )
                        }
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun SearchAlbumBlock(
    row: SearchRow, idx: Int, pal: SearchPal, dark: Boolean,
    onAction: (String, String, String) -> Unit
) {
    val rot by animateFloatAsState(
        targetValue = if (row.open) 90f else 0f,
        animationSpec = tween(200), label = "albArrow"
    )
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onAction("albumHead", idx.toString(), "") }
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SearchArt(row.cover, 56.dp, 8.dp, false, pal)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    row.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = searchTextStyle(16f, 21.14f, pal.label, FontWeight.W500)
                )
                Text(
                    row.sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                    style = searchTextStyle(13f, 17.43f, pal.label2)
                )
            }
            Box(
                Modifier.width(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "›",
                    modifier = Modifier.graphicsLayer { rotationZ = rot },
                    style = searchTextStyle(18f, 21.14f, pal.label3, FontWeight.W300)
                )
            }
        }
        if (row.open) {
            val rail = (if (dark) SEARCH_GREEN_DARK else SEARCH_GREEN).copy(alpha = if (dark) 0.50f else 0.55f)
            Box(
                Modifier.fillMaxWidth()
                    .drawWithContent {
                        drawContent()
                        val x = 12.dp.toPx()
                        val top = 4.dp.toPx()
                        val h = (size.height - 16.dp.toPx()).coerceAtLeast(0f)
                        drawRoundRect(
                            color = rail,
                            topLeft = Offset(x, top),
                            size = Size(2.dp.toPx(), h),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.dp.toPx())
                        )
                    }
            ) {
                Column(
                    Modifier.fillMaxWidth()
                        .padding(start = 28.dp, bottom = 12.dp)
                ) {
                    when (row.exState) {
                        "loaded" -> {
                            Row(
                                Modifier.fillMaxWidth()
                                    .padding(top = 4.dp, bottom = 10.dp),
                                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    row.exCount, maxLines = 1,
                                    style = searchTextStyle(13f, 17.43f, pal.label3)
                                )
                                Text(
                                    "播放专辑", maxLines = 1,
                                    modifier = Modifier
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) { onAction("albumPlay", idx.toString(), "") }
                                        .padding(horizontal = 2.dp, vertical = 4.dp),
                                    style = searchTextStyle(
                                        13f, 17.43f,
                                        if (dark) SEARCH_GREEN_DARK else SEARCH_GREEN,
                                        FontWeight.W600
                                    )
                                )
                            }
                            row.tracks.forEachIndexed { ti, t ->
                                val trackSrc = remember { MutableInteractionSource() }
                                val trackPressed by trackSrc.collectIsPressedAsState()
                                Row(
                                    // 3.88.5：行高写死 58.9（网页 10＋19.8＋3＋
                                    // 16.1＋10）＋文字 clip 裁行盒——原先名行高
                                    // 19.8＜15sp 自然行高、副行高 16.1＜16.36，
                                    // Trim.None 不裁把每行撑高约 0.45，逐行
                                    // 累积（cheng 双图实测第 7 行低 3.13）
                                    // 3.89.0：按压整行淡到 0.72（网页
                                    // .album-track:active 同值）
                                    Modifier.fillMaxWidth()
                                        .graphicsLayer { alpha = if (trackPressed) 0.72f else 1f }
                                        .clickable(
                                            interactionSource = trackSrc,
                                            indication = null
                                        ) { onAction("albumTrack", idx.toString(), ti.toString()) }
                                        .height(58.9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            t.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = searchTextStyle(15f, 19.8f, pal.label, FontWeight.W500, clip = true)
                                        )
                                        Text(
                                            t.sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(top = 3.dp),
                                            style = searchTextStyle(12f, 16.1f, pal.label3, clip = true)
                                        )
                                    }
                                    if (t.dur.isNotEmpty()) {
                                        Text(
                                            t.dur, textAlign = TextAlign.Right,
                                            modifier = Modifier.width(36.dp),
                                            style = searchTextStyle(12f, 16.1f, pal.label3)
                                        )
                                    } else {
                                        Spacer(Modifier.width(36.dp))
                                    }
                                    Box(
                                        Modifier.size(32.dp)
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null
                                            ) { onAction("albumLike", idx.toString(), ti.toString()) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        SearchHeart(18.dp, t.liked, pal)
                                    }
                                }
                            }
                        }
                        "empty" -> Text(
                            row.exCount, maxLines = 1,
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                            style = searchTextStyle(13f, 17.43f, pal.label3)
                        )
                        else -> Text(
                            "加载中…", maxLines = 1,
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                            style = searchTextStyle(13f, 17.43f, pal.label3)
                        )
                    }
                }
            }
        }
        // 网页 .album-block 的 border-bottom 无 :last-child 例外，每块都有
        SearchHairline(pal)
    }
}

