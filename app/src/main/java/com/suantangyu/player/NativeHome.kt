package com.suantangyu.player

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.blur.hazeBlur
import kotlin.math.roundToInt

// 3.86.0 原生主页：网页（1_184）把主页六区算好推快照，壳只渲染＋把点击
// 转发回网页隐藏 DOM 的真实 click（播歌上下文/开详情/换一批全走网页原逻辑）。
// 主页内容同时录入 GraphicsLayer，Dock 在主页上方时改画该层＋RenderEffect
// 模糊＝真毛玻璃第一步（其余页面仍走 WebView 截图糊）。

data class HomePlat(val id: String, val name: String, val tail: String, val on: Boolean)

data class HomeDuo(val show: Boolean, val title: String, val sub: String, val cover: String)
data class HomeCard(val cover: String, val name: String, val sub: String)
data class HomeChannel(val name: String, val mark: String, val g1: String, val g2: String)
data class HomeNsRow(val cover: String, val name: String, val sub: String, val fav: Boolean, val src: String = "", val srcPlat: String = "")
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
    var aiMusic by mutableStateOf<List<HomeNsRow>>(emptyList())
    var singers by mutableStateOf<List<HomeCard>>(emptyList())
    var aiRec by mutableStateOf<List<HomeCard>>(emptyList())
    var hotRefresh by mutableStateOf(false)
    var rankMsg by mutableStateOf("")
    // 3.90.0：热门歌单网格的空态文案（网页 #homePlGrid .empty，如
    // 「换一批…」「加载歌单…」）与换一批进行中标记（按钮变淡）
    var plMsg by mutableStateOf("")
    var plRefresh by mutableStateOf(false)
    var ranks by mutableStateOf<List<HomeCard>>(emptyList())
    // 3.86.2 ⑥：站源菜单数据（快照 plats/platRect）与原生菜单开关（壳本地状态）
    var plats by mutableStateOf<List<HomePlat>>(emptyList())
    var platRectL by mutableStateOf(0)
    var platRectT by mutableStateOf(0)
    var platRectW by mutableStateOf(0)
    var platRectH by mutableStateOf(0)
    var platMenuShown by mutableStateOf(false)
    // 3.90.0：菜单卡片的窗口矩形（设备 px，HomePlatMenu 布局时回写）——
    // MainActivity.dispatchTouchEvent 靠它区分卡内/卡外按下
    var menuCardL by mutableStateOf(0)
    var menuCardT by mutableStateOf(0)
    var menuCardW by mutableStateOf(0)
    var menuCardH by mutableStateOf(0)
    // 3.86.64: native header row (1_191 snapshot) - title rect/text and the
    // flag that the web hid its own header (shell draws only then)
    var titleRectL by mutableStateOf(0)
    var titleRectT by mutableStateOf(0)
    var titleRectW by mutableStateOf(0)
    var titleRectH by mutableStateOf(0)
    var titleText by mutableStateOf("现在就听")
    var hdrNative by mutableStateOf(false)
    // 3.86.2 ⑦：底部安全区（dp），MainActivity 随 insets 灌入，与注入网页的值同源
    var safeBottomDp by mutableStateOf(0)
    // 3.86.3：网页实算 --safe-b（快照 safeB，CSS px）——底距公式优先用它
    var safeBWeb by mutableStateOf(0)
    // 3.97.0：数据页（1_221）快照不再带几何 rect——壳按网页设计常量
    // 自合成（见 synthesizeRectsIfNeeded）。safeTopCss/dpr/屏尺寸由
    // MainActivity 随 insets 灌入（与注入网页的 --fm-safe-top 同源）
    var safeTopCss by mutableStateOf(0)
    var dprF by mutableStateOf(0f)
    var screenWPx by mutableStateOf(0)
    var screenHPx by mutableStateOf(0)
    // 当前 rect 是否为自合成（胶囊首帧实测回填只对合成态生效）
    var rectSynth by mutableStateOf(false)
    // 3.86.10：毛玻璃换 3.86.8 的图层机制——NativeHomeRoot 录 GraphicsLayer
    // （RenderEffect 模糊+饱和），Dock 画层；不用 3.86.5 的截视图烘焙位图
    var homeLayer by mutableStateOf<GraphicsLayer?>(null)
    // 3.108.26：玻璃补录信号（回前台/获焦/切到本页时 +1，页面收到即
    // 补录一帧）与录制计数（Dock 垫图接班判定用）
    var glassTick by mutableStateOf(0)
    var layerRecords = 0
    // 3.108.51 单树：槽位显隐（MainActivity.syncHomeView 计算后写入，
    // 语义同旧独立视图 INVISIBLE；ShellRoot 的 ShellSlot 只读）
    var slotShown by mutableStateOf(false)
    // 3.86.48（基线 3.86.37＋移植 3.86.39 已验好的换源卡片效果）：顶部条带
    // 图层（菜单玻璃底，NativeHomeRoot 录、HomePlatMenu 画）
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

    // 3.87.12：标题行的门——不再看 detail 标记。标题自 3.87.12 起画在
    // 主页视图里（详情视图之下），详情打开时由详情整层物理盖住、滑开
    // 自然露出；visibleNow 的 detail 条款只留给图层录制等内部逻辑
    fun headerNow(): Boolean =
        enabled && (NativeDockStore.page == "home" ||
            (NativeDockStore.page == "search" && NativeSearchStore.received) ||
            // 3.91.1：资料库页也归标题行管（网页的标题/胶囊在 App 里
            // 被 native-homehdr 全局藏掉，只有原生标题行这一份；
            // 3.91.0 漏了资料库，cheng 实锤没标题没胶囊）。门控只看
            // 页签、不等资料库快照——桥断了标题行也得在
            NativeDockStore.page == "lib" ||
            // 3.92.0：设置页同例（最后一面）
            NativeDockStore.page == "set" ||
            // AI 创作页同例：标题栏固定照其它页面（cheng 2026-12-19）
            NativeDockStore.page == "create" ||
            NativeDockStore.page == "radio") &&
            rectWidthPx > 0 && rectHeightPx > 0

    fun blurActive(): Boolean =
        visibleNow() && homeLayer != null && Build.VERSION.SDK_INT >= 31

    /**
     * 3.97.0：数据页快照的 rect/titleRect/platRect 恒为 0（无布局可量）。
     * 按网页 .header 的设计常量合成（CSS px × dpr）。safeTopCss 与注入
     * 网页的 --fm-safe-top 同源（状态栏 + 8 校准）。
     * 3.108.7：标题顶/内容区顶两常数各减 7（15→8、51→44）——原值出自
     * 沙盒实测（标题 [20,15,·,30]、内容区顶 = 安全区 + 51），沙盒环境
     * 比真机网页版系统性多出约 7px，焊进公式后真机上四页标题与内容
     * 顶统一下移约 7 CSS px（cheng 2026-12-06 双截图逐项实测：标题字
     * 高与各段间距皆一致，差全在标题上方）。网页公式：标题顶 = 安全
     * 区 + 8（.header padding-top = safe-t + 8）、内容区顶 = 安全区 +
     * 44（8 + 行高 29.9 + padding-bottom 6 ≈ 43.9）。
     * 胶囊宽按文案估算（.plat-btn 内距 8+10、点 8、两处 gap 6、
     * 三角 7+1；名宽上限 52），首帧由 HomePlatCapsule 实测回填修正。
     */
    private fun synthesizeRectsIfNeeded() {
        if (titleRectW > 0) { rectSynth = false; return }
        if (dprF <= 0f || screenWPx <= 0 || screenHPx <= 0) return
        val d = dprF.toDouble()
        val topCss = 8.0 + safeTopCss
        titleRectL = (16.0 * d).toInt()
        titleRectT = (topCss * d).toInt()
        titleRectW = (100.0 * d).toInt()
        titleRectH = (30.0 * d).toInt()
        // 胶囊 rect 已被首帧实测回填时保留实测值（后续快照别再用
        // 估算覆盖）；平台切换导致名字变长时实测会在下一帧再修正
        if (!(rectSynth && platRectW > 0)) {
            val name = plats.firstOrNull { it.on }?.name
                ?: plats.firstOrNull { it.id == plat }?.name ?: "QQ"
            var textW = 0.0
            for (ch in name) textW += if (ch.code > 0xFF) 14.5 else 10.0
            if (textW > 52.0) textW = 52.0
            val capW = 46.0 + textW
            platRectW = (capW * d).toInt()
            platRectH = (30.0 * d).toInt()
            platRectT = titleRectT
            platRectL = screenWPx - ((16.0 + capW) * d).toInt()
        }
        rectLeftPx = 0
        rectTopPx = ((44.0 + safeTopCss) * d).toInt()
        rectWidthPx = screenWPx
        rectHeightPx = (screenHPx - rectTopPx).coerceAtLeast(0)
        rectSynth = true
    }

    fun parse(json: String) {
        try {
            val o = JSONObject(json)
            val r = o.optJSONArray("rect")
            if (r != null && r.length() == 4) {
                rectLeftPx = r.optInt(0); rectTopPx = r.optInt(1)
                rectWidthPx = r.optInt(2); rectHeightPx = r.optInt(3)
            }
            val prevPlat = plat
            plat = o.optString("plat", "qq")
            if (prevPlat != plat) {
                // 3.98.0：站源切换后原生搜索按新站重搜（网页同款行为）
                try { NativeSearchEngine.onPlatformChanged() } catch (_: Exception) {}
            }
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
            val trc = o.optJSONArray("titleRect")
            if (trc != null && trc.length() == 4) {
                titleRectL = trc.optInt(0); titleRectT = trc.optInt(1)
                titleRectW = trc.optInt(2); titleRectH = trc.optInt(3)
            }
            val ttx = o.optString("titleText", "")
            if (ttx.isNotEmpty()) titleText = ttx
            hdrNative = o.optBoolean("hdrNative", false)
            safeBWeb = o.optDouble("safeB", 0.0).toInt()
            synthesizeRectsIfNeeded()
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
            plMsg = o.optString("plMsg", "")
            plRefresh = o.optBoolean("plRefresh", false)
            hotRefresh = o.optBoolean("hotRefresh", false)
            nsMsg = o.optString("nsMsg", "")
            val nsArr = o.optJSONArray("nsCards")
            nsCards = List(nsArr?.length() ?: 0) { ci ->
                val card = nsArr!!.optJSONArray(ci)
                List(card?.length() ?: 0) { ri ->
                    val c = card!!.optJSONObject(ri) ?: JSONObject()
                    HomeNsRow(c.optString("cover"), c.optString("name"), c.optString("sub"), c.optBoolean("fav"), c.optString("src"), c.optString("srcPlat"))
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
            val aiArr = o.optJSONArray("aiMusic")
            aiMusic = List(aiArr?.length() ?: 0) { i ->
                val c = aiArr!!.optJSONObject(i) ?: JSONObject()
                HomeNsRow(c.optString("cover"), c.optString("name"), c.optString("sub"), c.optBoolean("fav"), c.optString("src"), c.optString("srcPlat"))
            }
            val sgArr = o.optJSONArray("singers")
            singers = List(sgArr?.length() ?: 0) { i ->
                val c = sgArr!!.optJSONObject(i) ?: JSONObject()
                HomeCard(c.optString("cover"), c.optString("name"), "")
            }
            val arArr = o.optJSONArray("aiRec")
            aiRec = List(arArr?.length() ?: 0) { i ->
                val c = arArr!!.optJSONObject(i) ?: JSONObject()
                HomeCard(c.optString("cover"), c.optString("name"), c.optString("sub"))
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

/** 3.108.52-release-noshadow（诊断版）：主页手绘阴影总开关。false 时
 * homeShadow 全部不画（主页 6 处调用）。翻回 true 即恢复。诊断版专用，
 * 勿合进正式版。 */
internal const val AqHomeShadowEnabled: Boolean = false

/** 3.86.62: web box-shadow, hand-drawn like the Dock's DockHalo (approved
 * convention): main layer (offY, blur, alpha) + near layer (offY/5, blur/6,
 * alpha2), BlurMaskFilter at blur/2. Must sit BEFORE the element's clip in
 * the modifier chain so the shadow itself is not clipped. */
private fun Modifier.homeShadow(
    radiusDp: Float, offYDp: Float, blurDp: Float, alpha: Float, alpha2: Float = 0f
): Modifier {
    if (!AqHomeShadowEnabled) return this
    return this.drawBehind {
    val r = radiusDp.dp.toPx()
    val oy = offYDp.dp.toPx()
    val paint = android.graphics.Paint().apply {
        color = android.graphics.Color.argb(
            (alpha * 255).toInt().coerceIn(0, 255), 0, 0, 0
        )
        maskFilter = android.graphics.BlurMaskFilter(
            blurDp.dp.toPx() / 2f, android.graphics.BlurMaskFilter.Blur.NORMAL
        )
    }
    drawContext.canvas.nativeCanvas.drawRoundRect(0f, oy, size.width, size.height + oy, r, r, paint)
    if (alpha2 > 0f) {
        val p2 = android.graphics.Paint().apply {
            color = android.graphics.Color.argb(
                (alpha2 * 255).toInt().coerceIn(0, 255), 0, 0, 0
            )
            maskFilter = android.graphics.BlurMaskFilter(
                blurDp.dp.toPx() / 6f, android.graphics.BlurMaskFilter.Blur.NORMAL
            )
        }
        drawContext.canvas.nativeCanvas.drawRoundRect(0f, oy / 5f, size.width, size.height + oy / 5f, r, r, p2)
    }
    }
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NativeHomeRoot(onAction: (String, String) -> Unit) {
    val st = NativeHomeStore
    if (!st.enabled) return
    val vis = st.visibleNow()
    val pal = remember(st.dark) { HomePal(st.dark) }
    // 3.108.52-533 A/B：加宽预取窗口（落雪 windowSize 的 Compose 对应物）——
    // hotList 整块 640dp 进视口那一帧 32 个 Text 集中测量（最差帧 24ms）；
    // ahead 1.0 视口让整块提前备好、量尺寸的活分摊到前面帧里。
    // 止损线：最差帧没改善或均值变差就撤。
    // 注意：1.12.1 里 cacheWindow 只走 state 参数（LazyColumn 没有这参数），
    // LazyLayoutCacheWindow 在 foundation.lazy.layout 包。
    val listState = rememberLazyListState(
        cacheWindow = LazyLayoutCacheWindow(aheadFraction = 1.0f, behindFraction = 0.3f)
    )
    // 3.108.51：毛玻璃改走 Haze 同树采样（ShellRoot 挂 hazeSource、
    // Dock/菜单直接采样），本页不再录图层（3.86.58 的逐帧录制与
    // 3.86.48 的顶部条带图层整套删除）
    // 3.86.63: collapse rule ported from the web verbatim (bindPageScroll):
    // a decaying accumulator decides - acc = acc*0.85 + dyDp per sample,
    // collapse when acc > 140, expand when acc < -100, 520ms lockout after
    // a toggle, absolute scroll under 48dp always expands, |dy| < 2dp
    // ignored. Gentle scrolls saturate the accumulator far below the
    // threshold and never collapse; only sustained speed does. The old
    // rule (per-sample delta > 28 device px on an index*100000+offset
    // total) collapsed on any scroll and jumped at item boundaries; dy
    // is now integrated across boundaries from item sizes, and absolute
    // Y is calibrated whenever the first visible item is index 0.
    val densityF = LocalDensity.current.density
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
            if (NativeHomeStore.visibleNow()) {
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
                        if (NativeDockStore.collapsed) {
                            NativeDockStore.collapsed = false
                        }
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
                                    if (!NativeDockStore.collapsed) {
                                        NativeDockStore.collapsed = true
                                    }
                                } else if (acc < -100f) {
                                    acc = 0f
                                    lastToggleAt = now
                                    if (NativeDockStore.collapsed) {
                                        NativeDockStore.collapsed = false
                                    }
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
                .background(pal.bg)
        ) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp,
                    bottom = (157 + if (st.safeBWeb > 0) st.safeBWeb else st.safeBottomDp).dp) // 3.86.12：基数 130->148——cheng 双图实测 App 末行瓷砖→屏底比网页少约 18dp：壳窗口 systemBars bottom 只报约 4dp（手势栏细），浏览器 env(safe-area) 约 22，差额在此补齐
            ) {
                // —— 双卡 ——
                item(key = "duo") {
                    val accents = DUO_ACCENTS[st.duoPlat.ifEmpty { st.plat }]
                        ?: DUO_ACCENTS["qq"]!!
                    val cards = mutableListOf<Triple<HomeDuo, String, Int>>()
                    cards.add(Triple(st.duoGuess, "猜你喜欢", 0))
                    cards.add(Triple(st.duoRadar, "听歌雷达", 1))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement
                            .spacedBy(14.dp)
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
                    Spacer(Modifier.height(24.dp))
                }
                // —— 为你推荐 ——
                item(key = "recHead") {
                    SecHead("为你推荐", "换一批", pal) { onAction("recRefresh", "") }
                }
                item(key = "recRow") {
                    if (st.rec.isNotEmpty()) {
                        LazyRow(
                            modifier = Modifier.fullBleed(),
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 4.dp)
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
                                        c.name, color = pal.label, fontSize = 13.sp, letterSpacing = (-0.13).sp,
                                        fontWeight = FontWeight(500), maxLines = 1,
                                        // 3.86.18:网页 .album-name 无显式行高,按榜单实测的手机自然行高比 1.21 改 15.5(原桌面值 19)
                                        lineHeight = 15.5.sp,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (c.sub.isNotEmpty()) {
                                        androidx.compose.material3.Text(
                                            c.sub, color = pal.label2, fontSize = 13.sp, letterSpacing = (-0.13).sp,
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
                    Spacer(Modifier.height(17.dp))
                }
                // —— 频道/歌单 ——
                item(key = "chHead") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween
                    ) {
                        androidx.compose.material3.Text(
                            "频道",
                            color = pal.label, fontSize = 22.sp, fontWeight = FontWeight.Bold,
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
                                "换一批", color = NativeDockStore.accent, fontSize = 17.sp, letterSpacing = (-0.17).sp,
                                fontWeight = FontWeight(600),
                                modifier = Modifier
                                    .alpha(if (st.plRefresh) 0.55f else 1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) { onAction("chRefresh", "") }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                item(key = "chGrid") {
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
                                        .homeShadow(14f, 6f, 18f, 0.12f)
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
                                    ch.name, color = pal.label, fontSize = 12.sp, letterSpacing = (-0.12).sp,
                                    fontWeight = FontWeight(600), maxLines = 1,
                                    // 3.86.18:网页 .ch-name 无显式行高,同榜单名锚点 12px 自然行高约 14.5(原桌面值 17)
                                    lineHeight = 14.5.sp,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    // 网页边距折叠:max(频道区 mb 28, 新歌区 mt 30) = 30
                    Spacer(Modifier.height(22.dp))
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
                        modifier = Modifier.padding(bottom = 3.1.dp).offset(y = (-1.8).dp)
                    )
                }
                item(key = "nsGrid") {
                    if (st.nsMsg.isNotEmpty() && st.nsCards.isEmpty()) {
                        // 3.90.16：空态文案对齐网页——.empty 类默认居中、
                        // grid-column 1/-1 占满整行；原先漏了居中、靠左
                        // 显示（字号/上下 16 留白原本就对）
                        androidx.compose.material3.Text(
                            st.nsMsg, color = pal.label3, fontSize = 13.sp, letterSpacing = (-0.13).sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                                .padding(vertical = 16.dp)
                        )
                    } else if (st.nsCards.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp)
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
                                        val nsSrc = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                                        val nsPressed by nsSrc.collectIsPressedAsState()
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .graphicsLayer { alpha = if (nsPressed) 0.72f else 1f }
                                                // -564：新歌首发长按也弹下载卡片（cheng 令），同热门
                                                .combinedClickable(
                                                    interactionSource = nsSrc,
                                                    indication = null,
                                                    onClick = {
                                                        onAction("ns", (myBase + ri).toString())
                                                    },
                                                    onLongClick = {
                                                        NativeSongSheetStore.show(
                                                            liked = row.fav,
                                                            onPlay = { onAction("ns", (myBase + ri).toString()) },
                                                            onLike = { onAction("nsLike", (myBase + ri).toString()) },
                                                            onDownload = { onAction("nsDownload", (myBase + ri).toString()) }
                                                        )
                                                    }
                                                )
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
                                                    fontSize = 12.sp, letterSpacing = (-0.12).sp, maxLines = 1,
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
                    Spacer(Modifier.height(22.dp))
                }
                // —— 热门歌曲 ——
                item(key = "hotHead") {
                    SecHead("热门歌曲", if (st.hotRefresh) "换一批" else null, pal) { onAction("hotRefresh", "") }
                }
                item(key = "hotList") {
                    Column {
                        st.hot.forEachIndexed { i, s ->
                            HotRow(s, pal, i == st.hot.lastIndex, first = i == 0,
                                onClick = { onAction("hot", i.toString()) },
                                onLike = { onAction("hotLike", i.toString()) },
                                onLong = {
                                    NativeSongSheetStore.show(
                                        liked = s.fav,
                                        onPlay = { onAction("hot", i.toString()) },
                                        onLike = { onAction("hotLike", i.toString()) },
                                        onDownload = { onAction("hotDownload", i.toString()) }
                                    )
                                })
                        }
                    }
                    Spacer(Modifier.height(11.dp))
                }
                // —— 精品榜单 ——
                item(key = "rankHead") {
                    SecHead("精品榜单", "换一批", pal) { onAction("rankRefresh", "") }
                }
                item(key = "rankGrid") {
                    if (st.rankMsg.isNotEmpty() && st.ranks.isEmpty()) {
                        // 3.90.16：空态文案对齐网页——.empty 类默认居中、
                        // grid-column 1/-1 占满整行；原先漏了居中、靠左
                        // 显示（字号/上下 16 留白原本就对）
                        androidx.compose.material3.Text(
                            st.rankMsg, color = pal.label3, fontSize = 13.sp, letterSpacing = (-0.13).sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                                .padding(vertical = 16.dp)
                        )
                    } else {
                        Box {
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
                                            .homeShadow(14f, 8f, 22f, 0.08f, 0.04f)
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
                                        c.name, color = pal.label, fontSize = 12.sp, letterSpacing = (-0.12).sp,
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
                    Spacer(Modifier.height(20.dp))
                }
                // —— AI音乐（cheng 2026-12-23 定：新歌精选样式，每页4首共6页，右边红心） ——
                if (st.aiMusic.isNotEmpty()) {
                    item(key = "aiHead") {
                        SecHead("AI音乐", null, pal) {}
                    }
                    item(key = "aiGrid") {
                        val pages = (st.aiMusic.size + 3) / 4
                        val pagerState = androidx.compose.foundation.pager
                            .rememberPagerState(pageCount = { pages })
                        androidx.compose.foundation.pager.HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.fullBleed(),
                            contentPadding = androidx.compose.foundation.layout
                                .PaddingValues(start = 16.dp, end = 52.dp),
                            pageSpacing = 14.dp
                        ) { page ->
                            Column(
                                Modifier.clip(RoundedCornerShape(14.dp))
                                    .background(pal.nsBg)
                                    .border(1.dp, pal.nsBorder, RoundedCornerShape(14.dp))
                                    .padding(vertical = 4.dp)
                            ) {
                                for (ri in 0 until 4) {
                                    val idx = page * 4 + ri
                                    val row = st.aiMusic.getOrNull(idx) ?: break
                                    if (ri > 0) {
                                        Box(
                                            Modifier.fillMaxWidth()
                                                .padding(horizontal = 14.dp)
                                                .height(0.5.dp)
                                                .background(pal.separator)
                                        )
                                    }
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .homePress { onAction("aiMusic", idx.toString()) }
                                            .padding(horizontal = 14.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        HomeCover(row.cover, Modifier.size(52.dp), 8.dp, pal.surface)
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            NsNameText(row.name, pal.label)
                                            Spacer(Modifier.height(4.dp))
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                if (row.src.isNotEmpty()) {
                                                    val sc = SRC_COLORS[row.srcPlat] ?: NativeDockStore.accent
                                                    Box(
                                                        Modifier.clip(RoundedCornerShape(4.dp))
                                                            .background(sc.copy(alpha = 0.14f))
                                                            .padding(horizontal = 6.dp, vertical = 1.dp)
                                                    ) {
                                                        androidx.compose.material3.Text(
                                                            row.src, color = sc, fontSize = 10.sp,
                                                            letterSpacing = 0.2.sp, fontWeight = FontWeight.Bold
                                                        )
                                                    }
                                                    Spacer(Modifier.width(6.dp))
                                                }
                                                androidx.compose.material3.Text(
                                                    row.sub, color = pal.label2, fontSize = 12.sp,
                                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        Box(
                                            Modifier.size(34.dp).homePress {
                                                onAction("aiMusicLike", idx.toString())
                                                if (!row.fav) {
                                                    try { NativeLikeFxStore.play() } catch (_: Exception) {}
                                                }
                                            },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            val heartPath = remember {
                                                androidx.compose.ui.graphics.vector.PathParser()
                                                    .parsePathString(HEART_PATH).toPath()
                                            }
                                            androidx.compose.foundation.Canvas(
                                                Modifier.size(20.dp).likeFxAnchor()
                                            ) {
                                                val scale = size.minDimension / 24f
                                                val path = androidx.compose.ui.graphics.Path().apply {
                                                    addPath(heartPath)
                                                    transform(
                                                        androidx.compose.ui.graphics.Matrix().apply {
                                                            scale(scale, scale, 1f)
                                                        }
                                                    )
                                                }
                                                if (row.fav) {
                                                    drawPath(path, color = Color(0xFFFA2D48))
                                                } else {
                                                    drawPath(
                                                        path, color = pal.label3,
                                                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                                                            width = 2.15f * scale
                                                        )
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(28.dp))
                    }
                }
                // —— 心情选歌（cheng 2026-12-24 定：照参考 app，AI音乐下面） ——
                item(key = "moodHead") {
                    SecHead("心情选歌", null, pal) {}
                }
                item(key = "moodGrid") {
                    val moods = listOf(
                        "开心" to 0xFFFFB340, "emo" to 0xFF5E5CE6, "深夜" to 0xFF1C1C3A, "运动" to 0xFF30D158,
                        "专注" to 0xFF64D2FF, "怀旧" to 0xFFBF5AF2, "恋爱" to 0xFFFF6482, "治愈" to 0xFF66D4CF,
                        "孤独" to 0xFF8E8E93, "热血" to 0xFFFF453A, "清晨" to 0xFFFFD60A, "雨天" to 0xFF5AC8FA,
                        "派对" to 0xFFFF2D92, "失眠" to 0xFF3A3A5E, "旅行" to 0xFF32ADE6, "工作" to 0xFFA2845E
                    )
                    val shapes = listOf(
                        Triple(86, 44, 16), Triple(64, 36, 999), Triple(76, 52, 20),
                        Triple(68, 40, 12), Triple(92, 42, 999), Triple(72, 50, 16),
                        Triple(80, 38, 12)
                    )
                    val rots = listOf(-2f, 1f, 0f, -1f, 2f, -3f, 1f)
                    val pos = listOf(
                        4 to 2, 108 to 0, 188 to 6, 296 to 2,
                        6 to 68, 122 to 62, 208 to 72, 282 to 64,
                        104 to 132, 4 to 124, 196 to 122, 284 to 130,
                        58 to 96, 158 to 100, 248 to 94, 56 to 38
                    )
                    var tick by androidx.compose.runtime.remember {
                        androidx.compose.runtime.mutableStateOf(0f)
                    }
                    LaunchedEffect(Unit) {
                        val t0 = System.currentTimeMillis()
                        while (true) {
                            kotlinx.coroutines.delay(50)
                            tick = (System.currentTimeMillis() - t0) / 1000f
                        }
                    }
                    androidx.compose.foundation.layout.BoxWithConstraints(
                        Modifier.fillMaxWidth().height(190.dp)
                    ) {
                        val w = maxWidth.value
                        moods.forEachIndexed { idx, (label, col) ->
                            val base = Color(col)
                            val sh = shapes[idx % 7]
                            val dx = kotlin.math.sin(tick * (0.7f + idx % 5 * 0.23f) + idx * 1.7f) * 8f
                            val dy = kotlin.math.cos(tick * (0.9f + idx % 4 * 0.31f) + idx * 2.3f) * 6f
                            Box(
                                Modifier
                                    .offset(
                                        x = (pos[idx].first * w / 379f + dx).coerceIn(0f, w - sh.first).dp,
                                        y = (pos[idx].second + dy).coerceAtLeast(0f).dp
                                    )
                                    .width(sh.first.dp).height(sh.second.dp)
                                    .graphicsLayer { rotationZ = rots[idx % 7] }
                                    .clip(RoundedCornerShape(sh.third.dp))
                                    .background(
                                        androidx.compose.ui.graphics.Brush.horizontalGradient(
                                            listOf(base, base.copy(alpha = 0.65f))
                                        )
                                    )
                                    .homePress { onAction("mood", idx.toString()) },
                                contentAlignment = Alignment.Center
                            ) {
                                androidx.compose.material3.Text(
                                    label, color = Color.White,
                                    fontSize = if (sh.second < 40) 13.sp else 15.sp,
                                    fontWeight = FontWeight(600)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(28.dp))
                }
                item(key = "hotPlHead") {
                    SecHead("热门歌单", "换一批", pal) { onAction("chRefresh", "") }
                }
                item(key = "hotPlGrid") {
                    Grid3(minOf(9, st.playlists.size)) { i ->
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
                                    .aspectRatio(1f)
                                    .homeShadow(12f, 4f, 12f, 0.08f),
                                12.dp, pal.surface2
                            )
                            Spacer(Modifier.height(6.dp))
                            androidx.compose.material3.Text(
                                c.name, color = pal.label, fontSize = 12.sp,
                                letterSpacing = (-0.12).sp,
                                fontWeight = FontWeight(600), maxLines = 2,
                                lineHeight = 15.6.sp,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (c.sub.isNotEmpty()) {
                                Spacer(Modifier.height(2.dp))
                                androidx.compose.material3.Text(
                                    c.sub, color = pal.label3, fontSize = 10.sp,
                                    letterSpacing = (-0.1).sp, lineHeight = 14.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(28.dp))
                }
                if (st.singers.isNotEmpty()) {
                    item(key = "singerHead") {
                        SecHead("热门歌手", null, pal) {}
                    }
                    item(key = "singerRow") {
                        androidx.compose.foundation.lazy.LazyRow(
                            Modifier.fullBleed(),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp),
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp)
                        ) {
                            items(st.singers.size) { i ->
                                val c = st.singers[i]
                                Column(
                                    Modifier.width(66.dp).homePress { onAction("singer", i.toString()) },
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    HomeCover(
                                        c.cover,
                                        Modifier.size(76.dp),
                                        38.dp, pal.surface2
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    androidx.compose.material3.Text(
                                        c.name, color = pal.label, fontSize = 13.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(28.dp))
                    }
                }
                if (st.aiRec.isNotEmpty()) {
                    item(key = "aiRecHead") {
                        SecHead("智能推荐", null, pal) {}
                    }
                    item(key = "aiRecCard") {
                        val pagerState = androidx.compose.foundation.pager
                            .rememberPagerState(pageCount = { st.aiRec.size })
                        androidx.compose.runtime.LaunchedEffect(pagerState.settledPage) {
                            kotlinx.coroutines.delay(4500)
                            if (st.aiRec.size > 1) {
                                val nxt = pagerState.currentPage + 1
                                if (nxt >= st.aiRec.size) pagerState.scrollToPage(0)
                                else pagerState.animateScrollToPage(nxt)
                            }
                        }
                        Box(Modifier.fullBleed()) {
                        androidx.compose.foundation.pager.HorizontalPager(
                            state = pagerState,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp),
                            pageSpacing = 14.dp,
                            flingBehavior = androidx.compose.foundation.pager.PagerDefaults.flingBehavior(state = pagerState, snapAnimationSpec = androidx.compose.animation.core.tween(300))
                        ) { page ->
                            val c = st.aiRec[page]
                            Box(
                                Modifier.fillMaxWidth().height(190.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .homePress { onAction("aiRec", page.toString()) }
                            ) {
                                HomeCover(c.cover, Modifier.fillMaxSize(), 18.dp, pal.surface2)
                                Box(
                                    Modifier.fillMaxSize().background(
                                        Brush.verticalGradient(
                                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f))
                                        )
                                    )
                                )
                                Column(
                                    Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 16.dp, bottom = 34.dp)
                                ) {
                                    androidx.compose.material3.Text(
                                        c.name, color = Color.White, fontSize = 20.sp,
                                        fontWeight = FontWeight.Bold, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    androidx.compose.material3.Text(
                                        c.sub, color = Color.White.copy(alpha = 0.85f),
                                        fontSize = 14.sp, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Box(
                                    Modifier.align(Alignment.BottomEnd)
                                        .padding(end = 12.dp, bottom = 12.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color.White.copy(alpha = 0.92f))
                                        .padding(horizontal = 10.dp, vertical = 3.dp)
                                ) {
                                    androidx.compose.material3.Text(
                                        "智能推荐", color = Color(0xFF333333),
                                        fontSize = 12.sp, fontWeight = FontWeight(600)
                                    )
                                }
                            }
                        }
                        Row(
                            Modifier.align(Alignment.BottomStart)
                                .padding(start = 32.dp, bottom = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val pos = pagerState.currentPage + pagerState.currentPageOffsetFraction
                            val total = st.aiRec.size
                            val win = minOf(6, total)
                            val winStartState = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(0) }
                            var winStart = winStartState.value
                            val settled = pagerState.currentPage
                            if (settled > winStart + 3) { winStart = settled - 3; winStartState.value = winStart }
                            if (settled < winStart + 2) { winStart = maxOf(0, settled - 2); winStartState.value = winStart }
                            val startAnim = androidx.compose.animation.core.animateFloatAsState(winStart.toFloat(), androidx.compose.animation.core.tween(300), label = "dotStart")
                            val startF = startAnim.value.coerceIn(0f, maxOf(0, total - win).toFloat())
                            val start = kotlin.math.floor(startF).toInt()
                            val shift = (startF - start) * 11f + if (start > 0) 11f else 0f
                            Box(Modifier.width(66.dp).clip(androidx.compose.ui.graphics.RectangleShape)) {
                            Row(Modifier.offset(x = (-shift).dp), verticalAlignment = Alignment.CenterVertically) {
                            for (i in maxOf(0, start - 1) until minOf(total, start + win + 1)) {
                                val d = kotlin.math.abs(i - pos)
                                val slot = i - startF
                                val sz = (7f - kotlin.math.abs(slot - 2.5f) * 1.44f).dp
                                Box(Modifier.size(11.dp), contentAlignment = Alignment.Center) {
                                    Box(
                                        Modifier.size(sz)
                                            .clip(CircleShape)
                                            .background(Color.White.copy(alpha = if (d < 0.5f) 1f else 0.45f))
                                    )
                                }
                            }
                            }
                        }
                        }
                        }
                        Spacer(Modifier.height(28.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Grid3(count: Int, spacing: androidx.compose.ui.unit.Dp = 14.dp, cell: @Composable (Int) -> Unit) {
    Column {
        var i = 0
        while (i < count) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(spacing)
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
        letterSpacing = (-0.14).sp,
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
                // 十期：逐帧推进替代 animateTo，开海报墙（下层不可见）
                // 期间冻结在当前位置，关墙重置基准接着滚不跳
                while (true) {
                    awaitPosterUnderVisible()
                    anim.snapTo(0f)
                    var last = 0L
                    while (anim.value > -cyclePx) {
                        if (awaitPosterUnderVisible()) last = 0L
                        val now = withFrameMillis { it }
                        if (last != 0L) {
                            val dt = (now - last).coerceIn(0L, 50L)
                            anim.snapTo(
                                maxOf(-cyclePx, anim.value - cyclePx * dt / durMs)
                            )
                        }
                        last = now
                    }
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
        (if (on) Modifier.homeShadow(8f, 1f, 4f, 0.08f) else Modifier)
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
            text, fontSize = 13.sp, letterSpacing = (-0.13).sp, fontWeight = FontWeight(600),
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

private fun Modifier.fullBleed(): Modifier = this.layout { measurable, constraints ->
    val extra = 32.dp.roundToPx()
    val placeable = measurable.measure(constraints.copy(maxWidth = constraints.maxWidth + extra))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-16.dp.roundToPx(), 0) }
}

@Composable
private fun SecHead(
    title: String, linkText: String?, pal: HomePal, onLink: (() -> Unit)?
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 6.5.dp),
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
                linkText, color = NativeDockStore.accent, fontSize = 17.sp, letterSpacing = (-0.17).sp,
                fontWeight = FontWeight(600),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onLink
                    )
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
            .homeShadow(16f, 8f, 24f, 0.08f, 0.04f)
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
                // 网页 .duo-kicker 专项 +0.01em
                letterSpacing = 0.11.sp,
                fontWeight = FontWeight(680)
            )
        }
        androidx.compose.material3.Text(
            duo.title, color = Color.White,
            style = TextStyle(
                fontSize = 16.sp, fontWeight = FontWeight.Bold,
                // 网页 .duo-title/.feature-title 专项 -0.02em
                letterSpacing = (-0.32).sp,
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
                // 网页 .duo-src 专项 +0.02em
                letterSpacing = 0.24.sp,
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
    s: HomeHot, pal: HomePal, isLast: Boolean, first: Boolean = false,
    onClick: () -> Unit, onLike: () -> Unit, onLong: () -> Unit
) {
    // 3.89.0：按压整行瞬间淡到 0.72（网页 .song:active，全 App 歌曲行
    // 统一）；长按弹共用操作卡。手势分工照搜索/详情行：红心按下打点，
    // 行点击/长按按时间窗避开它。此前是默认 clickable 的水波纹＋无长按
    var lastHeartAt by remember { mutableStateOf(0L) }
    var pressed by remember { mutableStateOf(false) }
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = if (pressed) 0.72f else 1f }
                .pointerInput(s) {
                    detectTapGestures(
                        onPress = {
                            pressed = true
                            tryAwaitRelease()
                            pressed = false
                        },
                        onTap = {
                            if (System.currentTimeMillis() - lastHeartAt > 60) onClick()
                        },
                        onLongPress = {
                            if (System.currentTimeMillis() - lastHeartAt > 600) onLong()
                        }
                    )
                }
                .padding(top = if (first) 0.dp else 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HomeCover(s.cover, Modifier.size(56.dp), 8.dp, pal.surface)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                androidx.compose.material3.Text(
                    s.name, color = pal.label, fontSize = 16.sp, letterSpacing = (-0.16).sp, maxLines = 1,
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
                                // 网页 .song-src 专项 +0.02em（脚本 pass 误给负值，已正）
                                s.src, color = sc, fontSize = 10.sp, letterSpacing = 0.2.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    androidx.compose.material3.Text(
                        s.sub, color = pal.label2, fontSize = 13.sp, letterSpacing = (-0.13).sp, maxLines = 1,
                        lineHeight = 18.sp,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (s.dur.isNotEmpty()) {
                androidx.compose.material3.Text(
                    s.dur, color = pal.label3, fontSize = 12.sp, letterSpacing = (-0.12).sp,
                    textAlign = TextAlign.Right,
                    modifier = Modifier
                        .width(36.dp)
                        .padding(horizontal = 2.dp)
                )
            }
            Box(
                Modifier
                    .size(34.dp)
                    .pointerInput(s) {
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
                val heartPath = remember { PathParser().parsePathString(HEART_PATH).toPath() }
                Canvas(Modifier.size(20.dp).likeFxAnchor()) {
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
 * 行：站名 14/500 左、尾标与行名同字号同色同字重右；当前站粉字 700＋8% 粉底、行圆角 10）。
 * 锚点＝网页胶囊 rect（快照 platRect，设备 px），菜单在其下 6dp、右缘与胶囊齐。
 */

/** Platform accent colors for the capsule, from the web syncPlatBtn map. */
private fun platAccentOf(plat: String): Color = when (plat) {
    "qq" -> Color(0xFF31C27C)
    "netease" -> Color(0xFFEC4141)
    "kuwo" -> Color(0xFFFF6A00)
    "kugou" -> Color(0xFF2CA2F9)
    "migu" -> Color(0xFFED4141)
    else -> Color(0xFF8E8E93)
}

/** 3.86.64: the home header row drawn natively (pairs with web 1_191).
 * Geometry is the page's own measured rects (titleRect/platRect, device
 * px = window px in this layout); styling copied from .header h1 and
 * .plat-btn. Drawn in the main overlay, under the plat menu and Dock. */
@Composable
fun HomeHeaderNative() {
    val st = NativeHomeStore
    if (!st.hdrNative || !st.headerNow()) return
    val pal = remember(st.dark) { HomePal(st.dark) }
    val density = LocalDensity.current
    // 3.92.3：设置页网页弹窗在场时，标题行自身成图 ×0.55 压暗（与 Dock
    // 同一套图层色彩缩放，只压标题/胶囊画出的像素，不碰周围页面）；
    // 触摸由后面的透明带吃掉
    val setDimF by animateFloatAsState(
        if (NativeDockStore.page == "set" &&
            NativeSetStore.overlay.isNotEmpty() &&
            !NativeSetStore.popCapable
        ) 0.55f else 1f,
        tween(300), label = "hdrSetDim"
    )
    val setDimLayer = rememberGraphicsLayer()
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .drawWithContent {
                    if (setDimF >= 0.999f) {
                        drawContent()
                    } else {
                        setDimLayer.record {
                            this@drawWithContent.drawContent()
                        }
                        setDimLayer.colorFilter = ColorFilter.colorMatrix(
                            ColorMatrix().apply {
                                setToScale(setDimF, setDimF, setDimF, 1f)
                            }
                        )
                        drawLayer(setDimLayer)
                    }
                }
        ) {
        if (st.titleRectW > 0) {
            androidx.compose.material3.Text(
                // 3.88.0：搜索页共用这行标题，文案以搜索快照的为准
                // （搜索/AI搜索，网页 syncAiSearchUI 维护）
                text = if (NativeDockStore.page == "search" &&
                    NativeSearchStore.hdrTitle.isNotEmpty()
                ) {
                    NativeSearchStore.hdrTitle
                } else if (NativeDockStore.page == "lib") {
                    // 网页 TITLES.lib 是写死常量，壳照抄（搜索页标题会
                    // 随 AI 搜索变，才走快照；资料库不变）
                    "资料库"
                } else if (NativeDockStore.page == "set") {
                    // 网页 TITLES.set 同为写死常量
                    "设置"
                } else if (NativeDockStore.page == "create") {
                    "AI创作"
                } else if (NativeDockStore.page == "radio") {
                    "电台"
                } else {
                    st.titleText
                },
                maxLines = 1,
                style = TextStyle(
                    color = pal.label,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.W800,
                    letterSpacing = (-1.04).sp,
                    lineHeight = 29.9.sp,
                    platformStyle = androidx.compose.ui.text.PlatformTextStyle(
                        includeFontPadding = false
                    ),
                    lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                        alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                        trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.Both
                    )
                ),
                modifier = Modifier.offset(
                    x = with(density) { st.titleRectL.toDp() },
                    // glyph-landing calibration (2026-12-01 measurement):
                    // native text sat 2.7dp lower in the same rect
                    y = with(density) { st.titleRectT.toDp() } - 2.7.dp
                )
            )
        }
        if (st.platRectW > 0) {
            HomePlatCapsule(st, pal, density)
        }
        }
        // 设置页网页弹窗在场时，标题行带的触摸由这层透明盒吃掉
        if (NativeDockStore.page == "set" &&
            NativeSetStore.overlay.isNotEmpty() &&
            !NativeSetStore.popCapable
        ) {
            val bandPx = maxOf(
                st.titleRectT + st.titleRectH,
                st.platRectT + st.platRectH
            )
            Box(
                Modifier.fillMaxWidth()
                    .height(with(density) { bandPx.toDp() })
                    .clickable(
                        interactionSource = remember {
                            MutableInteractionSource()
                        },
                        indication = null
                    ) {}
            )
        }
    }
}

@Composable
private fun HomePlatCapsule(
    st: NativeHomeStore, pal: HomePal, density: androidx.compose.ui.unit.Density
) {
    val accent = platAccentOf(st.plat)
    val name = st.plats.firstOrNull { it.on }?.name
        ?: st.plats.firstOrNull { it.id == st.plat }?.name ?: "QQ"
    val interaction = remember {
        androidx.compose.foundation.interaction.MutableInteractionSource()
    }
    val pressed by interaction.collectIsPressedAsState()
    val caretRot by animateFloatAsState(
        targetValue = if (st.platMenuShown) 180f else 0f,
        animationSpec = androidx.compose.animation.core.tween(220),
        label = "platCaret"
    )
    Box(
        Modifier
            .offset(
                x = with(density) { st.platRectL.toDp() },
                // content center 70.1 -> 69.6dp to match the web
                // (cheng, 2026-12-01 paired-screenshot measurement)
                y = with(density) { st.platRectT.toDp() } - 0.5.dp
            )
            .size(
                with(density) { st.platRectW.toDp() },
                with(density) { st.platRectH.toDp() }
            )
            // 3.97.0：合成 rect 时首帧实测回填（菜单锚点随之变准）；
            // 网页实测 rect 在场时不碰（rectSynth=false）
            .onGloballyPositioned { coords ->
                if (st.rectSynth) {
                    val pos = coords.positionInWindow()
                    val w = coords.size.width
                    val h = coords.size.height
                    if (w > 0 && (kotlin.math.abs(pos.x - st.platRectL) > 2 ||
                            kotlin.math.abs(pos.y - st.platRectT) > 2 ||
                            kotlin.math.abs(w - st.platRectW) > 2 ||
                            kotlin.math.abs(h - st.platRectH) > 2)
                    ) {
                        st.platRectL = pos.x.toInt()
                        st.platRectT = pos.y.toInt()
                        st.platRectW = w
                        st.platRectH = h
                    }
                }
            }
            .graphicsLayer {
                scaleX = if (pressed) 0.94f else 1f
                scaleY = if (pressed) 0.94f else 1f
                alpha = if (pressed) 0.92f else 1f
            }
            .homeShadow(999f, 2f, 10f, 0.06f)
            .clip(RoundedCornerShape(percent = 50))
            .background(
                if (st.dark) Brush.verticalGradient(
                    listOf(
                        Color(44, 44, 46).copy(alpha = 0.85f),
                        Color(28, 28, 30).copy(alpha = 0.72f)
                    )
                ) else Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.72f),
                        Color.White.copy(alpha = 0.48f)
                    )
                )
            )
            .border(
                0.5.dp,
                if (st.dark) Color.White.copy(alpha = 0.12f)
                else Color.White.copy(alpha = 0.55f),
                RoundedCornerShape(percent = 50)
            )
            .clickable(interactionSource = interaction, indication = null) {
                // 3.90.1：胶囊必须是切换（网页 togglePlatMenu 同理）。
                // 此前只置 true 不关——3.90.0 之前关靠的是菜单遮罩抢先
                // 接住点在胶囊位置的那一下（dismiss），3.90.0 拆遮罩后
                // 这下真正落到胶囊上、只重开不关闭，菜单就关不掉了
                // （cheng 实测）。关时与其它关闭路径一致通知网页。
                if (st.platMenuShown) {
                    st.platMenuShown = false
                    try {
                        MainActivity.instance?.runJsOnPage(
                            "window.__aqPlatMenuClosed&&window.__aqPlatMenuClosed()"
                        )
                    } catch (_: Exception) {}
                } else {
                    st.menuAnchorL = st.platRectL; st.menuAnchorT = st.platRectT
                    st.menuAnchorW = st.platRectW; st.menuAnchorH = st.platRectH
                    st.platMenuShown = true
                }
            }
            .padding(start = 8.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)
        ) {
            // .plat-dot: 8dp accent disc; the ring/glow is the web's
            // box-shadow (0 0 0 2px accent 22% + 0 0 6px accent 35%),
            // painted behind the disc - takes no layout space, soft edge
            Box(
                Modifier.size(8.dp)
                    .drawBehind {
                        val paint = android.graphics.Paint().apply {
                            color = android.graphics.Color.argb(
                                (0.22f * 255).toInt(),
                                (accent.red * 255).toInt(),
                                (accent.green * 255).toInt(),
                                (accent.blue * 255).toInt()
                            )
                            maskFilter = android.graphics.BlurMaskFilter(
                                1.2.dp.toPx(),
                                android.graphics.BlurMaskFilter.Blur.NORMAL
                            )
                        }
                        drawContext.canvas.nativeCanvas.drawCircle(
                            size.width / 2f, size.height / 2f, 6.dp.toPx(), paint
                        )
                    }
                    .clip(RoundedCornerShape(percent = 50))
                    .background(accent)
            )
            androidx.compose.material3.Text(
                text = name,
                maxLines = 1,
                // glyph-landing calibration (2026-12-01): -0.4dp net
                // (with the capsule's -0.5dp shift; -0.9 overshot)
                modifier = Modifier.offset(y = (-0.4).dp),
                style = TextStyle(
                    color = pal.label,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight(650),
                    letterSpacing = (-0.125).sp,
                    lineHeight = 12.5.sp,
                    platformStyle = androidx.compose.ui.text.PlatformTextStyle(
                        includeFontPadding = false
                    ),
                    lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                        alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                        trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.Both
                    )
                )
            )
            // .plat-caret: CSS triangle 7 x 4.5dp in the accent color,
            // rotates 180 when the menu is open
            Box(
                Modifier.size(width = 7.dp, height = 4.5.dp)
                    .graphicsLayer { rotationZ = caretRot }
                    .drawBehind {
                        val path = androidx.compose.ui.graphics.Path().apply {
                            moveTo(0f, 0f)
                            lineTo(size.width, 0f)
                            lineTo(size.width / 2f, size.height)
                            close()
                        }
                        drawPath(path, accent.copy(alpha = 0.85f))
                    }
            )
        }
    }
}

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
    // 3.90.0：菜单离场时清卡片矩形（dispatchTouchEvent 的卡内判定靠它）
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            st.menuCardL = 0; st.menuCardT = 0
            st.menuCardW = 0; st.menuCardH = 0
        }
    }
    if (st.plats.isEmpty() || aW <= 0) return
    // 3.90.0：拆掉原来的全屏遮罩 Box——它带 clickable 吞掉一切卡外
    // 触摸（点外面只关菜单、按钮收不到、页面滑不动），与上游不符。
    // 上游菜单无遮罩：卡外手势归页面，关闭由 MainActivity 在分发
    // 入口看 ACTION_DOWN 代劳。根 Box 无任何手势处理，不消费事件。
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = topDp, end = endDp)
                .width(160.dp)
                .onGloballyPositioned {
                    val pos = it.positionInWindow()
                    st.menuCardL = pos.x.roundToInt()
                    st.menuCardT = pos.y.roundToInt()
                    st.menuCardW = it.size.width
                    st.menuCardH = it.size.height
                }
                .shadow(16.dp, RoundedCornerShape(14.dp))
                .clip(RoundedCornerShape(14.dp))
        ) {
            // 3.108.51：菜单底改 Haze 同树采样——网页 .plat-menu 是
            // backdrop 糊＋rgba(255,255,255,.72) 罩（深色 rgba(44,44,46,
            // .72)）；Haze 采样身后内容再压同值罩，图层不可用时回落实底
            // （旧观感）。旧四分支顶部条带图层切片（3.86.48/3.89.1/
            // 3.91.1/3.92.0）整套删除。
            val menuWash = if (st.dark) Color(44, 44, 46).copy(alpha = 0.72f)
            else Color.White.copy(alpha = 0.72f)
            val menuHaze = NativeDockStore.hazeState
            if (AqHazeEnabled && menuHaze != null && Build.VERSION.SDK_INT >= 31) {
                Box(Modifier.matchParentSize()) {
                    Box(
                        Modifier.matchParentSize().hazeBlur(
                            HazeInput.Sources(menuHaze),
                            style = AqHazeStyle
                        )
                    )
                    Box(Modifier.matchParentSize().background(menuWash))
                }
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
                            if (p.on) NativeDockStore.accent.copy(alpha = 0.08f) else Color.Transparent
                        )
                        .clickable { onSelect(p.id) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween
                ) {
                    androidx.compose.material3.Text(
                        p.name,
                        color = if (p.on) NativeDockStore.accent else pal.label,
                        fontSize = 14.sp, letterSpacing = (-0.14).sp,
                        fontWeight = if (p.on) FontWeight(700) else FontWeight(500)
                    )
                    androidx.compose.material3.Text(
                        // 3.90.0 尾标向上游看齐（cheng 拍板）：上游
                        // .plat-src-hint 是 11px/label-3 灰/400 的独立小字，
                        // 选中行也不变红。我们网页 renderPlatMenu 曾把尾标
                        // 写成裸文本节点、同名同色（自家那条同款 CSS 因此
                        // 成了死规则），原生照着错版抄成了同字号同色；
                        // 本版两边一并改正：网页补回 span 类，壳按上游值画
                        p.tail,
                        color = pal.label3,
                        fontSize = 11.sp, letterSpacing = (-0.11).sp,
                        fontWeight = FontWeight(400)
                    )
                }
            }
            }
        }
    }
}

