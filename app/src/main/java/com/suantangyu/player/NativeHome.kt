package com.suantangyu.player

import android.os.Build
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import kotlin.math.min
import kotlin.math.roundToInt

// 3.86.0 原生主页：网页（1_184）把主页六区算好推快照，壳只渲染＋把点击
// 转发回网页隐藏 DOM 的真实 click（播歌上下文/开详情/换一批全走网页原逻辑）。
// 主页内容同时录入 GraphicsLayer，Dock 在主页上方时改画该层＋RenderEffect
// 模糊＝真毛玻璃第一步（其余页面仍走 WebView 截图糊）。

data class HomePlat(val id: String, val name: String, val tail: String, val on: Boolean)

data class HomeDuo(val show: Boolean, val title: String, val sub: String, val cover: String)
data class HomeCard(val cover: String, val name: String, val sub: String)
data class HomeChannel(val name: String, val mark: String, val g1: String, val g2: String)
data class HomeNsRow(val cover: String, val name: String, val sub: String)
data class HomeHot(
    val cover: String, val name: String, val sub: String, val dur: String,
    val src: String, val srcPlat: String, val fav: Boolean
)

object NativeHomeStore {
    var enabled by mutableStateOf(false)
    var rectLeftPx by mutableStateOf(0)
    var rectTopPx by mutableStateOf(0)
    var rectWidthPx by mutableStateOf(0)
    var rectHeightPx by mutableStateOf(0)
    var plat by mutableStateOf("qq")
    var dark by mutableStateOf(false)
    var duoPlat by mutableStateOf("")
    var duoGuess by mutableStateOf(HomeDuo(false, "", "", ""))
    var duoRadar by mutableStateOf(HomeDuo(false, "", "", ""))
    var duoAi by mutableStateOf(HomeDuo(false, "", "", ""))
    var rec by mutableStateOf<List<HomeCard>>(emptyList())
    var chView by mutableStateOf("channel")
    var channels by mutableStateOf<List<HomeChannel>>(emptyList())
    var playlists by mutableStateOf<List<HomeCard>>(emptyList())
    var nsMsg by mutableStateOf("")
    var nsCards by mutableStateOf<List<List<HomeNsRow>>>(emptyList())
    var hot by mutableStateOf<List<HomeHot>>(emptyList())
    var hotRefresh by mutableStateOf(false)
    var rankMsg by mutableStateOf("")
    var ranks by mutableStateOf<List<HomeCard>>(emptyList())
    // 3.86.2 ⑥：站源菜单数据（快照 plats/platRect）与原生菜单开关（壳本地状态）
    var plats by mutableStateOf<List<HomePlat>>(emptyList())
    var platRectL by mutableStateOf(0)
    var platRectT by mutableStateOf(0)
    var platRectW by mutableStateOf(0)
    var platRectH by mutableStateOf(0)
    var platMenuShown by mutableStateOf(false)
    // 3.86.2 ⑦：底部安全区（dp），MainActivity 随 insets 灌入，与注入网页的值同源
    var safeBottomDp by mutableStateOf(0)
    // 3.86.3：网页实算 --safe-b（快照 safeB，CSS px）——底距公式优先用它
    var safeBWeb by mutableStateOf(0)
    // 3.86.10：毛玻璃换 3.86.8 的图层机制——NativeHomeRoot 录 GraphicsLayer
    // （RenderEffect 模糊+饱和），Dock 画层；不用 3.86.5 的截视图烘焙位图
    var homeLayer by mutableStateOf<GraphicsLayer?>(null)
    // 3.86.39：主页视图的真实（截高后）高度 px——网页 rect 高会多出窗口，
    // Dock 切片锚点必须用这个，不能用 rectHeightPx（3.86.38 用错、导航栏
    // 底部约 8dp 落在图层外只剩白罩）
    var viewHeightPx by mutableStateOf(0)
    // 3.86.40：主页视图在窗口里的真实原点/高度（getLocationOnScreen 实测，
    // syncHomeView 布局后回写）。快照 rect 是网页视口坐标（相对内容框
    // 原点），切片的 winPos 是窗口坐标——两套原点差着内容框的窗口偏移
    // （他机约 28dp），3.86.39 前的锚点混用两套坐标：图层整体上移约
    // 28dp，导航栏下半截掉出图层、只剩白罩盖在锐利的频道名上（cheng
    // 12:20 实测栏下文字可读；同图量得糊层止于屏底上方约 28dp）。
    // 锚点一律用窗口实测值，快照 rect 只作首帧回落。
    var homeWinLeftPx by mutableStateOf(0)
    var homeWinTopPx by mutableStateOf(0)
    var homeWinHeightPx by mutableStateOf(0)
    // 3.86.41：视图改按窗口高截（见 syncHomeView）后比旧父框截法长出的 dp 数——
    // LazyColumn 视口同量变长，底部留白按此数扣回，滑到底末行位置不动。
    var homeGrownDp by mutableStateOf(0f)
    // 3.86.39：顶部条带图层（换源菜单的玻璃底；仅菜单打开时录）
    var homeLayerTop by mutableStateOf<GraphicsLayer?>(null)
    // 快照代次：parse 成功即 +1，烘焙以它为触发键之一
    var dataVersion by mutableStateOf(0)
    // 3.86.3 ⑥：站源菜单锚点（tap 当场 rect，设备 px；-1=无，用快照 platRect 兜底）
    var menuAnchorL by mutableStateOf(-1)
    var menuAnchorT by mutableStateOf(-1)
    var menuAnchorW by mutableStateOf(0)
    var menuAnchorH by mutableStateOf(0)
    // 3.86.1：站源菜单开着时原生主页让位（菜单挂在网页 header 下、垂进主页区，
    // 不让位会被原生层盖住点不了）
    var platMenuOpen by mutableStateOf(false)

    fun visibleNow(): Boolean =
        enabled && NativeDockStore.page == "home" && !NativeDockStore.detail &&
            rectWidthPx > 0 && rectHeightPx > 0

    fun blurActive(): Boolean =
        visibleNow() && homeLayer != null && Build.VERSION.SDK_INT >= 31

    // 3.86.42：主页在场时 Dock 的玻璃底改由主页画面内自画——照网页的做法：
    // 内容与玻璃在同一个画面、同一坐标系里合成（网页 backdrop-filter 即
    // 如此，构造上不可能错位）。此前图层录好后跨视图贴到 Dock 底下，锚点
    // 三版（rect 高→窗口原点→视图截窗口高）都没根治导航栏/迷你条透字。
    // 黑胶盘玻璃几何未镜像、仍走旧切片；visibleNow 已含 home 页/非详情。
    fun dockGlassUnderlay(): Boolean =
        visibleNow() && NativeDockStore.enabled && !NativeDockStore.imeOpen &&
            NativeDockStore.style != "heijiao" &&
            Build.VERSION.SDK_INT >= 31

    fun parse(json: String) {
        try {
            val o = JSONObject(json)
            val r = o.optJSONArray("rect")
            if (r != null && r.length() == 4) {
                rectLeftPx = r.optInt(0); rectTopPx = r.optInt(1)
                rectWidthPx = r.optInt(2); rectHeightPx = r.optInt(3)
            }
            plat = o.optString("plat", "qq")
            dark = o.optBoolean("dark")
            duoPlat = o.optString("duoPlat", "")
            platMenuOpen = o.optBoolean("platMenu", false)
            val plts = o.optJSONArray("plats")
            plats = List(plts?.length() ?: 0) { i ->
                val c = plts!!.optJSONObject(i) ?: JSONObject()
                HomePlat(
                    c.optString("id"), c.optString("name"),
                    c.optString("tail"), c.optBoolean("on")
                )
            }
            val prc = o.optJSONArray("platRect")
            if (prc != null && prc.length() == 4) {
                platRectL = prc.optInt(0); platRectT = prc.optInt(1)
                platRectW = prc.optInt(2); platRectH = prc.optInt(3)
            }
            safeBWeb = o.optDouble("safeB", 0.0).toInt()
            val duo = o.optJSONObject("duo")
            if (duo != null) {
                duoGuess = duoOf(duo.optJSONObject("guess"), duoGuess)
                duoRadar = duoOf(duo.optJSONObject("radar"), duoRadar)
                duoAi = duoOf(duo.optJSONObject("ai"), duoAi)
            }
            val recArr = o.optJSONArray("rec")
            rec = List(recArr?.length() ?: 0) { i ->
                val c = recArr!!.optJSONObject(i) ?: JSONObject()
                HomeCard(c.optString("cover"), c.optString("name"), c.optString("artist"))
            }
            chView = o.optString("chView", "channel")
            val chArr = o.optJSONArray("channels")
            channels = List(chArr?.length() ?: 0) { i ->
                val c = chArr!!.optJSONObject(i) ?: JSONObject()
                HomeChannel(
                    c.optString("name"), c.optString("mark"),
                    c.optString("g1"), c.optString("g2")
                )
            }
            val plArr = o.optJSONArray("playlists")
            playlists = List(plArr?.length() ?: 0) { i ->
                val c = plArr!!.optJSONObject(i) ?: JSONObject()
                HomeCard(c.optString("cover"), c.optString("name"), c.optString("src"))
            }
            hotRefresh = o.optBoolean("hotRefresh", false)
            nsMsg = o.optString("nsMsg", "")
            val nsArr = o.optJSONArray("nsCards")
            nsCards = List(nsArr?.length() ?: 0) { ci ->
                val card = nsArr!!.optJSONArray(ci)
                List(card?.length() ?: 0) { ri ->
                    val c = card!!.optJSONObject(ri) ?: JSONObject()
                    HomeNsRow(c.optString("cover"), c.optString("name"), c.optString("sub"))
                }
            }
            val hotArr = o.optJSONArray("hot")
            hot = List(hotArr?.length() ?: 0) { i ->
                val c = hotArr!!.optJSONObject(i) ?: JSONObject()
                HomeHot(
                    c.optString("cover"), c.optString("name"), c.optString("sub"),
                    c.optString("dur"), c.optString("src"), c.optString("srcPlat"),
                    c.optBoolean("fav")
                )
            }
            rankMsg = o.optString("rankMsg", "")
            val rkArr = o.optJSONArray("ranks")
            ranks = List(rkArr?.length() ?: 0) { i ->
                val c = rkArr!!.optJSONObject(i) ?: JSONObject()
                HomeCard(c.optString("cover"), c.optString("name"), "")
            }
            dataVersion++
        } catch (_: Exception) {
        }
    }

    private fun duoOf(o: JSONObject?, prev: HomeDuo): HomeDuo {
        if (o == null) return prev
        return HomeDuo(
            o.optBoolean("show", true), o.optString("title"),
            o.optString("sub"), o.optString("cover")
        )
    }
}

private class HomePal(dark: Boolean) {
    val bg = if (dark) Color(0xFF000000) else Color(0xFFF3F3F6)
    val surface = if (dark) Color(0xFF1C1C1E) else Color(0xFFFAFAFC)
    val surface2 = if (dark) Color(0xFF2C2C2E) else Color(0xFFEEEEEF)
    val label = if (dark) Color(0xFFF5F5F7) else Color(0xFF1C1C1E)
    val label2 = if (dark) Color(0x99EBEBF5) else Color(0xB83C3C43)
    val label3 = if (dark) Color(0x73EBEBF5) else Color(0x8C3C3C43)
    val separator = if (dark) Color(0x26FFFFFF) else Color(0x2E3C3C43)
    val nsBg = if (dark) Color(0x1A767680) else Color(0x8CFFFFFF)
    val nsBorder = if (dark) Color(0x24767680) else Color(0x14502814)
}

private fun hexColor(hex: String, fallback: Color): Color {
    if (hex.isEmpty()) return fallback
    return try {
        Color(android.graphics.Color.parseColor(hex))
    } catch (_: Exception) {
        fallback
    }
}

private val DUO_ACCENTS = mapOf(
    "qq" to listOf(0xFF31C27C, 0xFF0A84FF, 0xFFA855F7),
    "netease" to listOf(0xFFEC4141, 0xFF0A84FF, 0xFFFF9F0A),
    "kuwo" to listOf(0xFFFF6A00, 0xFF0A84FF, 0xFFA855F7),
    "kugou" to listOf(0xFF2CA2F9, 0xFF30D158, 0xFFA855F7),
    "migu" to listOf(0xFFED4141, 0xFF0A84FF, 0xFFFF9F0A)
)
private val SRC_COLORS = mapOf(
    "qq" to Color(0xFF31C27C), "netease" to Color(0xFFEC4141),
    "kuwo" to Color(0xFFFF6A00), "kugou" to Color(0xFF2CA2F9),
    "migu" to Color(0xFFED4141)
)
private const val HEART_PATH =
    "M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35z"

@Composable
private fun Modifier.homePress(scaleTo: Float = 0.97f, onClick: () -> Unit): Modifier {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val sc by animateFloatAsState(if (pressed) scaleTo else 1f, label = "homePress")
    return this
        .graphicsLayer { scaleX = sc; scaleY = sc }
        .clickable(interactionSource = src, indication = null, onClick = onClick)
}

@Composable
private fun HomeCover(url: String, modifier: Modifier, radius: androidx.compose.ui.unit.Dp, bg: Color) {
    val bmp = CoverBitmap(url)
    Box(modifier.clip(RoundedCornerShape(radius)).background(bg)) {
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(), contentDescription = null,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop
            )
        }
    }
}

@Composable
fun NativeHomeRoot(onAction: (String, String) -> Unit) {
    val st = NativeHomeStore
    if (!st.enabled) return
    val vis = st.visibleNow()
    val pal = remember(st.dark) { HomePal(st.dark) }
    // 3.86.10：主页仍在独立 ComposeView（3.86.5 结构），毛玻璃改走 3.86.8 的
    // 图层机制——本组合内录 GraphicsLayer，挂 RenderEffect 模糊＋饱和 1.85，
    // Dock 侧 drawLayer 对位画出
    // 3.86.38：实时跟随——图层改每帧录（滚动不停录），且只录底部 240dp 条、
    // 按 0.5 缩小录进小尺寸图层（糊是低频信息，缩小看不出差别）；模糊半径
    // 随之减半（75 层内 px＝150 设备 px），Dock 侧放大 2 倍画回。开销约为旧法 1/4
    val layer = rememberGraphicsLayer()
    // 3.86.39：顶部条带图层（换源菜单玻璃底）——网页 .plat-menu 是
    // saturate(200%) blur(40px)：40 CSS px≈140 设备 px，半尺寸录制下半径 70、
    // 饱和 2.0，与 Dock 图层（网页 dock 玻璃 saturate 220% 的实测落点 1.85）分开
    val layerTop = rememberGraphicsLayer()
    var layerFxSet by remember { mutableStateOf(false) }
    SideEffect {
        st.homeLayer = layer
        st.homeLayerTop = layerTop
        if (!layerFxSet && Build.VERSION.SDK_INT >= 31) {
            layerFxSet = true
            try {
                layer.renderEffect = androidx.compose.ui.graphics.BlurEffect(
                    75f, 75f, TileMode.Decal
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
                layerTop.renderEffect = androidx.compose.ui.graphics.BlurEffect(
                    70f, 70f, TileMode.Decal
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
    }
    val listState = rememberLazyListState()
    // 3.86.38：滚动停录已废除——图层每帧录（见下方 drawWithContent），糊实时跟随
    // 原生主页滚动驱动 Dock 收起（网页主页没在滚、它的收起值已过期）：
    // 下滚收起、上滚展开、回顶必展开
    LaunchedEffect(listState) {
        var lastTotal = -1
        snapshotFlow {
            listState.firstVisibleItemIndex * 100000 + listState.firstVisibleItemScrollOffset
        }.collect { total ->
            if (NativeHomeStore.visibleNow()) {
                if (listState.firstVisibleItemIndex == 0 &&
                    listState.firstVisibleItemScrollOffset <= 4
                ) {
                    NativeDockStore.collapsed = false
                } else if (lastTotal >= 0) {
                    val d = total - lastTotal
                    if (d > 28) NativeDockStore.collapsed = true
                    else if (d < -28) NativeDockStore.collapsed = false
                }
            }
            lastTotal = total
        }
    }
    LaunchedEffect(vis) {
        if (vis && listState.firstVisibleItemIndex == 0 &&
            listState.firstVisibleItemScrollOffset <= 4
        ) {
            NativeDockStore.collapsed = false
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .drawWithContent {
                    // 3.86.38：每帧录底部 240dp 条进半尺寸图层——内容坐标先平移
                    // 到条带原点再缩 0.5；图层纹理只有条带大小，模糊开销随之骤降，
                    // 滚动中照常录，Dock 的糊实时跟随（旧停录机制糊会冻在旧画面）
                    if (vis) {
                        try {
                            val cds = this
                            val strip = 240.dp.toPx()
                            val fullH = size.height
                            layer.record(
                                IntSize(
                                    (size.width / 2f).toInt(),
                                    (strip / 2f).toInt()
                                )
                            ) {
                                scale(0.5f, 0.5f, Offset.Zero) {
                                    translate(0f, -(fullH - strip)) {
                                        with(cds) { drawContent() }
                                    }
                                }
                            }
                        } catch (_: Exception) {
                        }
                    }
                    // 3.86.39：换源菜单打开时才录顶部 320dp 条（菜单玻璃底），
                    // 平时不录、零开销；坐标从页顶起、只需缩 0.5 不用平移
                    if (vis && st.platMenuShown) {
                        try {
                            val cds2 = this
                            val topStrip = 320.dp.toPx()
                            layerTop.record(
                                IntSize(
                                    (size.width / 2f).toInt(),
                                    (topStrip / 2f).toInt()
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
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp,
                    bottom = (157 + (if (st.safeBWeb > 0) st.safeBWeb else st.safeBottomDp) - st.homeGrownDp).dp) // 3.86.12：基数 130->148——cheng 双图实测 App 末行瓷砖→屏底比网页少约 18dp：壳窗口 systemBars bottom 只报约 4dp（手势栏细），浏览器 env(safe-area) 约 22，差额在此补齐。3.86.41：视图按窗口高截长出的量（homeGrownDp）从留白扣回，末行位置不变
            ) {
                // —— 双卡 ——
                item(key = "duo") {
                    val accents = DUO_ACCENTS[st.duoPlat.ifEmpty { st.plat }]
                        ?: DUO_ACCENTS["qq"]!!
                    val cards = mutableListOf<Triple<HomeDuo, String, Int>>()
                    cards.add(Triple(st.duoGuess, "猜你喜欢", 0))
                    cards.add(Triple(st.duoRadar, "听歌雷达", 1))
                    if (st.duoAi.show) cards.add(Triple(st.duoAi, "智能推荐", 2))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)
                    ) {
                        cards.forEach { (duo, kicker, ai) ->
                            DuoCard(
                                duo, kicker, Color(accents[ai]), pal,
                                Modifier.weight(1f)
                            ) {
                                onAction(
                                    "duo",
                                    when (ai) {
                                        1 -> "radar"; 2 -> "ai"; else -> "guess"
                                    }
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                }
                // —— 为你推荐 ——
                item(key = "recHead") {
                    SecHead("为你推荐", "换一批", pal) { onAction("recRefresh", "") }
                }
                item(key = "recRow") {
                    if (st.rec.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp),
                            contentPadding = PaddingValues(bottom = 4.dp)
                        ) {
                            itemsIndexed(st.rec, key = { i, c -> "rec$i${c.name}" }) { i, c ->
                                Column(
                                    Modifier
                                        .width(164.dp)
                                        .homePress { onAction("rec", i.toString()) }
                                ) {
                                    HomeCover(
                                        c.cover, Modifier.size(164.dp), 10.dp, pal.surface2
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    androidx.compose.material3.Text(
                                        c.name, color = pal.label, fontSize = 13.sp,
                                        fontWeight = FontWeight(500), maxLines = 1,
                                        // 3.86.18:网页 .album-name 无显式行高,按榜单实测的手机自然行高比 1.21 改 15.5(原桌面值 19)
                                        lineHeight = 15.5.sp,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (c.sub.isNotEmpty()) {
                                        androidx.compose.material3.Text(
                                            c.sub, color = pal.label2, fontSize = 13.sp,
                                            // 3.86.18:同上,.album-artist 自然行高改 15.5(原 18)
                                            lineHeight = 15.5.sp,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                    // 3.86.37:网页真机双图实测频道整段比网页高 3 截图px(约1.34dp),差在此区间
                    // (原生歌手行盒底比网页 17.43 行盒离字形底更近),间距 28→29.34 补回
                    Spacer(Modifier.height(29.34.dp))
                }
                // —— 频道/歌单 ——
                item(key = "chHead") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                            // 3.86.32:盒高对齐网页真值 32.86,子项底对齐(网页页签底与头底齐)
                            .height(32.86.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween
                    ) {
                        androidx.compose.material3.Text(
                            if (st.chView == "playlist") "热门歌单" else "频道",
                            color = pal.label, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                            // 3.86.33:标题单独顶对齐(底对齐时字比网页低 8 截图px;页签簇仍底对齐)
                            modifier = Modifier.align(Alignment.Top),
                            letterSpacing = (-0.66).sp, lineHeight = 29.14.sp,
                            style = androidx.compose.ui.text.TextStyle(
                                platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                                lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                                    alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                                    trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.Both
                                )
                            ),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Text(
                                "换一批", color = NativeDockStore.accent, fontSize = 17.sp,
                                fontWeight = FontWeight(600),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onAction("chRefresh", "") }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(120, 120, 128).copy(alpha = 0.12f))
                                    .padding(2.dp)
                            ) {
                                ChTab("频道", st.chView == "channel", pal) {
                                    onAction("chTab", "channel")
                                }
                                ChTab("歌单", st.chView == "playlist", pal) {
                                    onAction("chTab", "playlist")
                                }
                            }
                        }
                    }
                }
                item(key = "chGrid") {
                    if (st.chView == "playlist") {
                        Grid3(st.playlists.size) { i ->
                            val c = st.playlists[i]
                            Column(
                                Modifier.homePress {
                                    onAction("playlist", i.toString())
                                }
                            ) {
                                HomeCover(
                                    c.cover,
                                    Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f),
                                    12.dp, pal.surface2
                                )
                                Spacer(Modifier.height(6.dp))
                                androidx.compose.material3.Text(
                                    c.name, color = pal.label, fontSize = 12.sp,
                                    fontWeight = FontWeight(600), maxLines = 2,
                                    lineHeight = 15.6.sp, overflow = TextOverflow.Ellipsis
                                )
                                if (c.sub.isNotEmpty()) {
                                    Spacer(Modifier.height(2.dp))
                                    androidx.compose.material3.Text(
                                        c.sub, color = pal.label3, fontSize = 10.sp,
                                        lineHeight = 14.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    } else {
                        Grid3(st.channels.size) { i ->
                            val ch = st.channels[i]
                            Column(
                                Modifier.homePress {
                                    onAction("channel", i.toString())
                                }
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(
                                            Brush.linearGradient(
                                                listOf(
                                                    hexColor(ch.g1, pal.surface2),
                                                    hexColor(ch.g2, pal.surface2)
                                                )
                                            )
                                        )
                                ) {
                                    Box(
                                        Modifier
                                            .fillMaxSize(0.48f)
                                            .align(Alignment.TopStart)
                                            .offset(x = (-14).dp, y = (-16).dp)
                                            .border(
                                                1.5.dp, Color.White.copy(alpha = 0.12f),
                                                CircleShape
                                            )
                                    )
                                    Box(
                                        Modifier
                                            .fillMaxSize(0.7f)
                                            .align(Alignment.BottomEnd)
                                            .offset(x = 20.dp, y = 24.dp)
                                            .border(
                                                1.5.dp, Color.White.copy(alpha = 0.18f),
                                                CircleShape
                                            )
                                    )
                                    Column(
                                        Modifier.align(Alignment.Center),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        androidx.compose.material3.Text(
                                            ch.mark, color = Color.White, fontSize = 22.sp,
                                            fontWeight = FontWeight(800),
                                            letterSpacing = (-0.44).sp
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        androidx.compose.material3.Text(
                                            "CHANNEL", color = Color.White.copy(alpha = 0.72f),
                                            fontSize = 10.sp, fontWeight = FontWeight(600),
                                            letterSpacing = 1.2.sp
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                androidx.compose.material3.Text(
                                    ch.name, color = pal.label, fontSize = 12.sp,
                                    fontWeight = FontWeight(600), maxLines = 1,
                                    // 3.86.18:网页 .ch-name 无显式行高,同榜单名锚点 12px 自然行高约 14.5(原桌面值 17)
                                    lineHeight = 14.5.sp,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                    // 网页边距折叠:max(频道区 mb 28, 新歌区 mt 30) = 30
                    Spacer(Modifier.height(30.dp))
                }
                // —— 新歌首发 ——
                item(key = "nsHead") {
                    androidx.compose.material3.Text(
                        "新歌首发", color = pal.label, fontSize = 22.sp,
                        fontWeight = FontWeight.Bold, letterSpacing = (-0.66).sp,
                        lineHeight = 26.4.sp,
                        style = androidx.compose.ui.text.TextStyle(
                            platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                            lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                                // 3.86.34:Proportional 对此字体≈Center(3.86.33 实测没动),回 Center,落点靠下面 offset 校准
                                alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                                trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.Both
                            )
                        ),
                        // 3.86.34:字比网页低约 1.8(两组双图实测 +4 截图px),offset 上移校准(不占布局、盒不动)
                        // 3.86.36:字上移后「字→盒底」比网页多约 4.0(offset 1.8 + Trim 字落点约 2.2),卡片随之低 9 截图px;
                        // 底距 14→10 按实测补回,字不动、卡与以下整体上移对齐网页(标题字→卡顶 94→85 截图px)
                        modifier = Modifier.padding(bottom = 10.dp).offset(y = (-1.8).dp)
                    )
                }
                item(key = "nsGrid") {
                    if (st.nsMsg.isNotEmpty() && st.nsCards.isEmpty()) {
                        androidx.compose.material3.Text(
                            st.nsMsg, color = pal.label3, fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 16.dp)
                        )
                    } else if (st.nsCards.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)
                        ) {
                            var base = 0
                            st.nsCards.forEach { rows ->
                                val myBase = base
                                base += rows.size
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(pal.nsBg)
                                        .border(1.dp, pal.nsBorder, RoundedCornerShape(14.dp))
                                        // 3.86.32:卡总高对齐网页 223.71(原 222),首行同步下移 0.86
                                        .padding(top = 0.86.dp, bottom = 0.85.dp)
                                ) {
                                    rows.forEachIndexed { ri, row ->
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    onAction("ns", (myBase + ri).toString())
                                                }
                                                .padding(horizontal = 14.dp, vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            HomeCover(
                                                row.cover, Modifier.size(52.dp), 8.dp,
                                                pal.surface
                                            )
                                            Spacer(Modifier.width(12.dp))
                                            Column(Modifier.weight(1f)) {
                                                NsNameText(row.name, pal.label)
                                                Spacer(Modifier.height(4.dp))
                                                androidx.compose.material3.Text(
                                                    row.sub, color = pal.label2,
                                                    fontSize = 12.sp, maxLines = 1,
                                                    lineHeight = 15.sp,
                                                    // 3.86.35:同歌名,关内边距 + Trim 让 15 真落
                                                    style = androidx.compose.ui.text.TextStyle(
                                                        platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                                                        lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                                                            alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                                                            trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.Both
                                                        )
                                                    ),
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            if (st.nsCards.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    Spacer(Modifier.height(28.dp))
                }
                // —— 热门歌曲 ——
                item(key = "hotHead") {
                    SecHead("热门歌曲", if (st.hotRefresh) "换一批" else null, pal) { onAction("hotRefresh", "") }
                }
                item(key = "hotList") {
                    Column {
                        st.hot.forEachIndexed { i, s ->
                            HotRow(s, pal, i == st.hot.lastIndex,
                                onClick = { onAction("hot", i.toString()) },
                                onLike = { onAction("hotLike", i.toString()) })
                        }
                    }
                    Spacer(Modifier.height(28.dp))
                }
                // —— 精品榜单 ——
                item(key = "rankHead") {
                    SecHead("精品榜单", "换一批", pal) { onAction("rankRefresh", "") }
                }
                item(key = "rankGrid") {
                    if (st.rankMsg.isNotEmpty() && st.ranks.isEmpty()) {
                        androidx.compose.material3.Text(
                            st.rankMsg, color = pal.label3, fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 16.dp)
                        )
                    } else {
                        Box(Modifier.padding(horizontal = 2.dp)) {
                            Grid3(st.ranks.size) { i ->
                                val c = st.ranks[i]
                                Column(
                                    Modifier.homePress {
                                        onAction("rank", i.toString())
                                    }
                                ) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f)
                                    ) {
                                        HomeCover(
                                            c.cover, Modifier.fillMaxSize(), 14.dp,
                                            pal.surface2
                                        )
                                        Box(
                                            Modifier
                                                .fillMaxSize()
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(
                                                    Brush.verticalGradient(
                                                        0.58f to Color.Transparent,
                                                        1f to Color.Black.copy(alpha = 0.18f)
                                                    )
                                                )
                                        )
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    androidx.compose.material3.Text(
                                        c.name, color = pal.label, fontSize = 12.sp,
                                        fontWeight = FontWeight(600), maxLines = 1,
                                        // 3.86.17:网页 .rank-name 无显式行高、手机字体自然行高约 14.5;
                                        // 原生原按桌面沙盒 17 写死、每排多约 1dp 越往上累积越高,按双图实测差改 16
                                        lineHeight = 16.sp,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                    // 3.86.11 照源码:.rank-sec padding-bottom 12
                    Spacer(Modifier.height(12.dp))
                }
            }
            // 3.86.44：Dock 玻璃底改由独立盖层视图自画（见 HomeDockGlassRoot）；
            // 3.86.42 在本画面内 drawLayer 录制中的图层点主页即闪退（原生层
            // 死亡、无 Java 堆栈），3.86.43 二分坐实：拿掉 drawLayer 即不崩
        }
    }
}

/** 3.86.44：Dock 玻璃盖层入口（挂在独立 ComposeView 上，垫在主页视图之上、
 * 主盖层之下，位置/尺寸由 MainActivity.syncHomeView 与主页视图逐像素同值）：
 * 跨视图 drawLayer 主页录制的图层——与 Dock 切片、站源菜单同一条验过的路；
 * 坐标仍按同源 LayoutParams 构造对齐，不再靠快照 rect 在绘制时换算。 */
@Composable
fun HomeDockGlassRoot() {
    if (!NativeHomeStore.dockGlassUnderlay()) return
    val l = NativeHomeStore.homeLayer ?: return
    HomeDockGlass(l, dark = NativeHomeStore.dark)
}

private val HomeDockEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

private fun hgLerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

/** 3.86.42：Dock 玻璃底（迷你条＋导航栏＋收起侧钮）——在主页画面内照
 * Dock 的几何/动画镜像自画：同画面 positionInWindow 相对量对位图层条带，
 * 再压与 Dock 切片同值的罩。Dock 侧（主视图）只剩前景与边框/阴影。 */
@Composable
private fun HomeDockGlass(layer: androidx.compose.ui.graphics.layer.GraphicsLayer, dark: Boolean) {
    val dst = NativeDockStore
    val isNetease = dst.style == "netease"
    val colActive = dst.collapsed && !isNetease
    val tabGrow = remember { Animatable(1f) }
    LaunchedEffect(colActive) {
        if (colActive) tabGrow.snapTo(0f)
        else tabGrow.animateTo(1f, tween(800, easing = HomeDockEase))
    }
    val screenWDp = androidx.compose.ui.platform.LocalConfiguration.current
        .screenWidthDp.toFloat()
    val miniW = remember { Animatable(0f) }
    var colMode by remember { mutableStateOf(false) }
    LaunchedEffect(colActive) {
        if (colActive) {
            colMode = true
            miniW.snapTo(120f)
            miniW.animateTo(
                (screenWDp - 146f).coerceAtLeast(120f),
                tween(800, easing = HomeDockEase)
            )
        } else colMode = false
    }
    val tSideA = remember { Animatable(0f) }
    LaunchedEffect(colActive) {
        if (colActive) tSideA.animateTo(1f, tween(750, easing = HomeDockEase))
        else tSideA.snapTo(0f)
    }
    val miniH by animateFloatAsState(
        when {
            !dst.hasTrack -> 0f
            colActive -> 52f
            else -> 56f
        },
        tween(if (isNetease) 600 else 800, easing = HomeDockEase),
        label = "hgMiniH"
    )
    val navInset = WindowInsets.navigationBars.asPaddingValues()
        .calculateBottomPadding().value.coerceAtMost(10f)
    val tabBase = if (isNetease) 60f + navInset else 56f
    val tabHFrac = min(1f, tabGrow.value * (64f / tabBase))
    val tabH = tabBase * tabHFrac
    val gapH = if (dst.hasTrack) 4f * tabHFrac else 0f
    val bottomPad = if (isNetease) 0f else 4f + navInset
    val tabStart = if (isNetease) 0f else 13f
    val tabEnd = if (isNetease) 0f else 13f
    val tabScale = hgLerp(0.88f, 1f, tabGrow.value)
    val tabTyDp = hgLerp(18f, 0f, tabGrow.value)
    val dens = androidx.compose.ui.platform.LocalDensity.current.density
    var rootWin by remember { mutableStateOf(Offset.Zero) }
    var rootHPx by remember { mutableStateOf(0) }
    Box(
        Modifier.fillMaxSize()
            .onGloballyPositioned {
                rootWin = it.positionInWindow(); rootHPx = it.size.height
            }
    ) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .padding(bottom = bottomPad.dp)
        ) {
            Box(Modifier.fillMaxWidth().height(miniH.dp)) {
                if (miniH > 0.5f) {
                    HomeGlassCapsule(
                        layer,
                        if (isNetease) RoundedCornerShape(18.dp)
                        else RoundedCornerShape(percent = 50),
                        shown = true, dark = dark,
                        rootWin = rootWin, rootHPx = rootHPx,
                        modifier = if (colMode) Modifier.width(miniW.value.dp)
                            .height(miniH.dp).align(Alignment.Center)
                        else Modifier.fillMaxWidth()
                            .padding(horizontal = 13.dp).height(miniH.dp)
                            .align(Alignment.Center)
                    )
                }
                val tSide = tSideA.value
                if (!isNetease && tSide > 0.01f) {
                    val sc = 0.72f + 0.28f * tSide
                    HomeGlassCapsule(
                        layer, RoundedCornerShape(percent = 50),
                        shown = false, dark = dark,
                        rootWin = rootWin, rootHPx = rootHPx,
                        modifier = Modifier.size(52.dp)
                            .align(Alignment.CenterStart)
                            .offset(x = 13.dp)
                            .graphicsLayer {
                                scaleX = sc; scaleY = sc; alpha = tSide
                            }
                    )
                    HomeGlassCapsule(
                        layer, RoundedCornerShape(percent = 50),
                        shown = false, dark = dark,
                        rootWin = rootWin, rootHPx = rootHPx,
                        modifier = Modifier.size(52.dp)
                            .align(Alignment.CenterEnd)
                            .offset(x = (-13).dp)
                            .graphicsLayer {
                                scaleX = sc; scaleY = sc; alpha = tSide
                            }
                    )
                }
            }
            if (gapH > 0.1f) Spacer(Modifier.height(gapH.dp))
            if (tabH > 0.5f) {
                Box(
                    Modifier.fillMaxWidth()
                        .padding(
                            start = tabStart.dp,
                            end = (tabEnd + (screenWDp - tabStart - tabEnd) *
                                (1f - tabGrow.value)).dp
                        )
                        .alpha(tabGrow.value)
                        .graphicsLayer {
                            scaleX = tabScale; scaleY = tabScale
                            translationY = tabTyDp * dens
                            transformOrigin =
                                androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                        }
                ) {
                    HomeGlassCapsule(
                        layer,
                        when {
                            isNetease -> RoundedCornerShape(0.dp)
                            else -> RoundedCornerShape(28.dp)
                        },
                        shown = false, dark = dark,
                        rootWin = rootWin, rootHPx = rootHPx,
                        modifier = Modifier.fillMaxWidth().height(tabH.dp)
                    )
                }
            }
        }
    }
}

/** 玻璃胶囊：裁形内画图层条带（同画面相对坐标对位）＋同 Dock 切片的罩 */
@Composable
private fun HomeGlassCapsule(
    layer: androidx.compose.ui.graphics.layer.GraphicsLayer,
    shape: RoundedCornerShape, shown: Boolean, dark: Boolean,
    rootWin: Offset, rootHPx: Int, modifier: Modifier
) {
    var capWin by remember { mutableStateOf(Offset.Zero) }
    val stripPx = with(androidx.compose.ui.platform.LocalDensity.current) {
        240.dp.toPx()
    }
    val wash = if (dark) {
        val c = if (shown) Color(0xC72C2C2E) else Color(0xD11C1C1E)
        Brush.verticalGradient(listOf(c, c))
    } else {
        Brush.verticalGradient(
            listOf(Color.White.copy(0.78f), Color.White.copy(0.62f))
        )
    }
    Box(
        modifier
            .onGloballyPositioned { capWin = it.positionInWindow() }
            .clip(shape)
            .drawWithContent {
                // 3.86.45：条带录在主页视图底部，条带顶按主页视图高
                // （viewHeightPx）算；盖层根高已直达窗口底、比主页视图高
                val stripTop = (if (NativeHomeStore.viewHeightPx > 0)
                    NativeHomeStore.viewHeightPx else rootHPx) - stripPx
                translate(
                    left = (rootWin.x - capWin.x),
                    top = (rootWin.y + stripTop - capWin.y)
                ) {
                    scale(2f, 2f, Offset.Zero) { drawLayer(layer) }
                }
                drawRect(wash, size = size)
            }
    )
}

@Composable
private fun Grid3(count: Int, cell: @Composable (Int) -> Unit) {
    Column {
        var i = 0
        while (i < count) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)
            ) {
                for (k in 0 until 3) {
                    Box(Modifier.weight(1f)) {
                        if (i + k < count) cell(i + k)
                    }
                }
            }
            if (i + 3 < count) Spacer(Modifier.height(12.dp))
            i += 3
        }
    }
}

// 3.86.1 新歌名跑马灯：照网页 newSongMarquee——溢出才滚、双份复制无缝循环、
// 约 30px/秒、时长 max(5s, (文宽+60)/30)
@Composable
private fun NsNameText(name: String, color: Color) {
    // 3.86.35:关字体内边距 + Trim,行高对齐网页真值 17.5(原带内边距约 19-20,整列在卡里坐得低约 2 截图px)
    val style = TextStyle(
        color = color, fontSize = 14.sp, lineHeight = 17.5.sp,
        platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
        lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
            alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
            trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.Both
        )
    )
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth().clipToBounds()) {
        val boxW = constraints.maxWidth
        val textW = remember(name, boxW) {
            try {
                measurer.measure(name, style).size.width
            } catch (e: Exception) {
                0
            }
        }
        if (textW <= boxW || textW == 0) {
            androidx.compose.material3.Text(
                name, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        } else {
            val cyclePx = textW + with(density) { 30.dp.toPx() }
            val durMs = maxOf(
                5000,
                ((textW + with(density) { 60.dp.toPx() }) /
                    with(density) { 30.dp.toPx() } * 1000).toInt()
            )
            val anim = remember(name) { Animatable(0f) }
            LaunchedEffect(name, textW) {
                while (true) {
                    anim.snapTo(0f)
                    anim.animateTo(-cyclePx, tween(durMs, easing = LinearEasing))
                }
            }
            Row(
                Modifier
                    .wrapContentWidth(unbounded = true)
                    .offset { IntOffset(anim.value.roundToInt(), 0) }
            ) {
                val wDp = with(density) { textW.toDp() }
                androidx.compose.material3.Text(
                    name, style = style, maxLines = 1, modifier = Modifier.width(wDp)
                )
                Spacer(Modifier.width(30.dp))
                androidx.compose.material3.Text(
                    name, style = style, maxLines = 1, modifier = Modifier.width(wDp)
                )
                Spacer(Modifier.width(30.dp))
            }
        }
    }
}

@Composable
private fun ChTab(text: String, on: Boolean, pal: HomePal, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (on) {
                    if (pal.bg == Color.Black) Color(0xFF5A5A5E) else Color.White
                } else Color.Transparent
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp)
    ) {
        androidx.compose.material3.Text(
            text, fontSize = 13.sp, fontWeight = FontWeight(600),
            lineHeight = 17.43.sp,
            style = androidx.compose.ui.text.TextStyle(
                platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                    alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                    trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.Both
                )
            ),
            color = if (on) pal.label else pal.label3
        )
    }
}

@Composable
private fun SecHead(
    title: String, linkText: String?, pal: HomePal, onLink: (() -> Unit)?
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween
    ) {
        androidx.compose.material3.Text(
            title, color = pal.label, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            letterSpacing = (-0.66).sp, lineHeight = 29.14.sp,
            style = androidx.compose.ui.text.TextStyle(
                platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                    alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                    trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.Both
                )
            ),
        )
        if (linkText != null && onLink != null) {
            androidx.compose.material3.Text(
                linkText, color = NativeDockStore.accent, fontSize = 17.sp,
                fontWeight = FontWeight(600),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onLink)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun DuoCard(
    duo: HomeDuo, kicker: String, barColor: Color, pal: HomePal,
    modifier: Modifier, onClick: () -> Unit
) {
    Box(
        modifier
            .height(176.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (pal.bg == Color.Black) Color(0xFF2C2C2E) else Color(0xFFE8E8ED))
            .homePress { onClick() }
    ) {
        HomeCover(duo.cover, Modifier.fillMaxSize(), 0.dp, Color.Transparent)
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.45f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.34f)
                    )
                )
        )
        Row(
            Modifier
                .padding(start = 12.dp, top = 12.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color.White.copy(alpha = 0.22f))
                .border(0.5.dp, Color.White.copy(alpha = 0.32f), RoundedCornerShape(999.dp))
                .padding(start = 8.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(width = 3.dp, height = 11.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(barColor)
            )
            Spacer(Modifier.width(6.dp))
            androidx.compose.material3.Text(
                kicker, color = Color.White.copy(alpha = 0.98f), fontSize = 11.sp,
                fontWeight = FontWeight(680)
            )
        }
        androidx.compose.material3.Text(
            duo.title, color = Color.White,
            style = TextStyle(
                fontSize = 16.sp, fontWeight = FontWeight.Bold,
                shadow = Shadow(Color.Black.copy(alpha = 0.4f), Offset(0f, 2f), 6f),
                lineHeight = 19.5.sp
            ),
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 14.dp, end = 14.dp, bottom = 30.dp)
        )
        androidx.compose.material3.Text(
            duo.sub, color = Color.White.copy(alpha = 0.84f),
            style = TextStyle(
                fontSize = 12.sp, fontWeight = FontWeight(500),
                shadow = Shadow(Color.Black.copy(alpha = 0.35f), Offset(0f, 2f), 5f)
            ),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 14.dp, end = 14.dp, bottom = 12.dp)
        )
    }
}

@Composable
private fun HotRow(
    s: HomeHot, pal: HomePal, isLast: Boolean,
    onClick: () -> Unit, onLike: () -> Unit
) {
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HomeCover(s.cover, Modifier.size(56.dp), 8.dp, pal.surface)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                androidx.compose.material3.Text(
                    s.name, color = pal.label, fontSize = 16.sp, maxLines = 1,
                    lineHeight = 20.8.sp,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    Modifier.padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (s.src.isNotEmpty()) {
                        val sc = SRC_COLORS[s.srcPlat] ?: NativeDockStore.accent
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(sc.copy(alpha = 0.14f))
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        ) {
                            androidx.compose.material3.Text(
                                s.src, color = sc, fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    androidx.compose.material3.Text(
                        s.sub, color = pal.label2, fontSize = 13.sp, maxLines = 1,
                        lineHeight = 18.sp,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (s.dur.isNotEmpty()) {
                androidx.compose.material3.Text(
                    s.dur, color = pal.label3, fontSize = 12.sp,
                    textAlign = TextAlign.Right,
                    modifier = Modifier
                        .width(36.dp)
                        .padding(horizontal = 2.dp)
                )
            }
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onLike),
                contentAlignment = Alignment.Center
            ) {
                val heartPath = remember { PathParser().parsePathString(HEART_PATH).toPath() }
                Canvas(Modifier.size(20.dp)) {
                    val scale = size.minDimension / 24f
                    val path = Path().apply {
                        addPath(heartPath)
                        transform(androidx.compose.ui.graphics.Matrix().apply {
                            scale(scale, scale, 1f)
                        })
                    }
                    if (s.fav) {
                        drawPath(path, color = Color(0xFFFA2D48))
                    } else {
                        drawPath(path, color = pal.label3, style = Stroke(width = 2.15f * scale))
                    }
                }
            }
        }
        if (!isLast) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(pal.separator)
            )
        }
    }
}

/**
 * 3.86.2 ⑥ 原生站源菜单：照网页 .plat-menu 样式（白玻璃卡、圆角 14、内距 6，
 * 行：站名 14/500 左、源数 11 号 label3 右；当前站粉字 700＋8% 粉底、行圆角 10）。
 * 锚点＝网页胶囊 rect（快照 platRect，设备 px），菜单在其下 6dp、右缘与胶囊齐。
 */
@Composable
fun HomePlatMenu(onSelect: (String) -> Unit, onDismiss: () -> Unit) {
    val st = NativeHomeStore
    val pal = remember(st.dark) { HomePal(st.dark) }
    val density = LocalDensity.current
    // 3.86.3 ⑥：锚点优先用 tap 当场 rect（桥带回），快照 platRect 只兜底
    val aL = if (st.menuAnchorW > 0) st.menuAnchorL else st.platRectL
    val aT = if (st.menuAnchorW > 0) st.menuAnchorT else st.platRectT
    val aW = if (st.menuAnchorW > 0) st.menuAnchorW else st.platRectW
    val aH = if (st.menuAnchorW > 0) st.menuAnchorH else st.platRectH
    // 右内距 = 屏宽(px) − 胶囊右缘(px)，换回 dp
    val screenWPx = with(density) {
        androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp.toPx()
    }
    val endDp = with(density) {
        (screenWPx - (aL + aW)).toDp()
    }
    val topDp = with(density) { (aT + aH).toDp() } + 6.dp
    if (st.plats.isEmpty() || aW <= 0) return
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null
                ) { onDismiss() }
        )
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = topDp, end = endDp)
                .width(160.dp)
                .shadow(16.dp, RoundedCornerShape(14.dp))
                .clip(RoundedCornerShape(14.dp))
        ) {
            // 3.86.39：菜单底改真毛玻璃——网页 .plat-menu 是 backdrop 糊＋
            // rgba(255,255,255,.72) 罩（深色 rgba(44,44,46,.72)）；画顶部条带
            // 图层切片对位再压同值罩，图层不可用时回落实底（旧观感）
            val topLayer = st.homeLayerTop
            if (topLayer != null && Build.VERSION.SDK_INT >= 31) {
                var mWinPos by remember { mutableStateOf(Offset.Zero) }
                Box(
                    Modifier.matchParentSize()
                        .onGloballyPositioned { mWinPos = it.positionInWindow() }
                        .drawWithContent {
                            // 3.86.40：同 Dock 切片——锚点用视图窗口实测原点，
                            // rect（内容框坐标）与 mWinPos（窗口坐标）混用会
                            // 让菜单糊图整体上移约 28dp，rect 只作首帧回落
                            translate(
                                left = ((if (st.homeWinHeightPx > 0)
                                    st.homeWinLeftPx else st.rectLeftPx) - mWinPos.x),
                                top = ((if (st.homeWinHeightPx > 0)
                                    st.homeWinTopPx else st.rectTopPx) - mWinPos.y)
                            ) {
                                scale(2f, 2f, Offset.Zero) { drawLayer(topLayer) }
                            }
                            drawRect(
                                if (st.dark) Color(44, 44, 46).copy(alpha = 0.72f)
                                else Color.White.copy(alpha = 0.72f)
                            )
                        }
                )
            } else {
                Box(
                    Modifier.matchParentSize()
                        .background(if (st.dark) Color(0xE62C2C2E) else Color(0xF7FFFFFF))
                )
            }
            Column(Modifier.padding(6.dp)) {
            st.plats.forEach { p ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (p.on) Color(0x14FA2D48) else Color.Transparent
                        )
                        .clickable { onSelect(p.id) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween
                ) {
                    androidx.compose.material3.Text(
                        p.name,
                        color = if (p.on) Color(0xFFFA2D48) else pal.label,
                        fontSize = 14.sp,
                        fontWeight = if (p.on) FontWeight(700) else FontWeight(500)
                    )
                    androidx.compose.material3.Text(
                        // 网页真相（renderPlatMenu 源码）：尾标是 button 里的
                        // 裸文本节点、根本没套 .plat-src-hint 类（那条 11px/
                        // label-3 的 CSS 是死规则）——它就是按钮正文，与行名
                        // 同字号同色同字重。3.86.39/40 两度照死 CSS 修错，
                        // cheng 双图实测尾标色 [71,63,55]≈行名而非灰。
                        p.tail,
                        color = if (p.on) Color(0xFFFA2D48) else pal.label,
                        fontSize = 14.sp,
                        fontWeight = if (p.on) FontWeight(700) else FontWeight(500)
                    )
                }
            }
            }
        }
    }
}

