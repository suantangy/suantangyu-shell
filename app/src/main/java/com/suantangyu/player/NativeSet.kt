@file:OptIn(
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class
)

package com.suantangyu.player

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONObject

/* 3.92.0：原生设置页（1_206 交接，逐面原生化最后一面）。网页照常
 * 跑全部设置逻辑，状态经 postSettings 推来绘制；点击经
 * __aqSetAction 转发网页真实 DOM。表单弹窗（AI配置/模型/编辑
 * 音源/更新/日志卡）仍归网页：快照 overlay 非空时本层让出。
 * 几何照 cheng 真机真值表（1_206 测量模式，vw=411/dpr=3.5）：
 * 卡 left 20/宽 371.43/内距 16、段行 顶14+标21.14+2+提16+10+
 * 段条+底14.29、段条高 36（音质 34.57/进度条 32.57 单独钉）。
 * 音源卡头行（日志钮）浏览器量不到（钮只在壳内显示），行高按
 * CSS 推算约 100，待真机核。 */

data class SetOpt(val v: String, val t: String)

data class SetSeg(
    val id: String, val label: String, val hint: String,
    val opts: List<SetOpt>, val value: String
)

data class SetChip(val t: String, val st: String)

data class SetSource(
    val name: String, val enabled: Boolean, val builtin: Boolean,
    val testing: Boolean, val plats: List<SetChip>,
    val quals: List<SetChip>, val sideText: String
)

data class SetPlatOpt(val v: String, val t: String, val on: Boolean)

object NativeSetStore {
    var received by mutableStateOf(false)
    var segs by mutableStateOf<List<SetSeg>>(emptyList())
    var aiConfig by mutableStateOf("")
    var aiRec by mutableStateOf("")
    var aiStory by mutableStateOf("")
    var aiSearch by mutableStateOf("")
    var sources by mutableStateOf<List<SetSource>>(emptyList())
    var ver by mutableStateOf("")
    var disclaimer by mutableStateOf("")
    var overlay by mutableStateOf("")
    var bgLog by mutableStateOf(false)
    var dataVersion by mutableStateOf(0)
    var setLayer by mutableStateOf<GraphicsLayer?>(null)
    var setLayerTop by mutableStateOf<GraphicsLayer?>(null)
    var winLeftPx by mutableStateOf(0)
    var winTopPx by mutableStateOf(0)
    var rootShown by mutableStateOf(false)
    // 原生滚动位置（设备 px）：弹窗让出时网页页滚到同一位置垫底
    var scrollPx by mutableStateOf(0)

    // 3.93.0：弹窗原生化（网页 1_208 起快照带 pop 实时状态）——
    // popReady 为真时弹窗由壳原生画、设置页不再让位；旧网页无 pop
    // 时 popReady 恒假、走原让位路径（双向部署顺序都安全）
    var popReady by mutableStateOf(false)
    // 3.93.1：popCapable 是「网页会发 pop」的能力闩——快照里只要
    // 出现过 pop 键（哪怕值是 null）就永久置真。让位/回位延迟/
    // 对齐/压暗这套旧交接机器必须按能力关停，不能按 popReady
    // （弹窗开着才真）：关弹窗的那份快照 pop=null、popReady 必
    // 然翻假，3.93.0 因此每次关弹窗都误触 300ms 回位延迟、把
    // 原生页藏起来露了网页版的顶（cheng 两段录屏实锤）
    var popCapable by mutableStateOf(false)
    var popProto by mutableStateOf("")
    var popUrl by mutableStateOf("")
    var popKey by mutableStateOf("")
    var popModel by mutableStateOf("")
    var popUrlPh by mutableStateOf("")
    var popHint by mutableStateOf("")
    var popBusy by mutableStateOf(false)
    var popModels by mutableStateOf<List<String>>(emptyList())
    var popSrcName by mutableStateOf("")
    var popSrcUrl by mutableStateOf("")
    var popSrcPlats by mutableStateOf<List<String>>(emptyList())
    var popUpdVer by mutableStateOf("")
    var popLines by mutableStateOf<List<String>>(emptyList())
    var popBgSeg by mutableStateOf("all")
    var popBgLines by mutableStateOf<List<String>>(emptyList())

    fun active(): Boolean =
        received && NativeDockStore.page == "set" && overlay.isEmpty()

    // 3.93.2：Dock 糊底的在供判定改看 rootShown，不再经 active()
    // 的 overlay 条款——那是让位时代的残留：弹窗开着时设置页明明
    // 还在屏上，糊底却被判不在供，Dock 掉到旧截图位图兜底（位图
    // 还会被弹窗期间的新截取刷成压暗后的页面），开弹窗约 1.7 秒
    // 后 Dock 独自再暗一档（cheng 录屏＋逐帧亮度实测）。录制本身
    // 仍按 active() 冻结（弹窗下页面静止，冻帧即正解）；旧网页
    // 让位时 rootShown=false，本判定同为假、回退行为不变
    fun blurActive(): Boolean =
        received && NativeDockStore.page == "set" && rootShown &&
            setLayer != null && Build.VERSION.SDK_INT >= 31

    fun topBlurActive(): Boolean =
        active() && setLayerTop != null && Build.VERSION.SDK_INT >= 31

    // 分段/音源开关本地预演（照资料库 3.91.2 成例）：点击当场先
    // 翻本地态、动画立即起步，快照回来对齐（同值确认；异值且预
    // 演超 600ms 让位快照；1500ms 未确认读时回落）。AI 四钮有网
    // 页拦截（未配置先拦），不预演、等快照
    var optSeg by mutableStateOf<Pair<String, String>?>(null)
    var optSegAt by mutableStateOf(0L)
    var optSrc by mutableStateOf<Pair<Int, Boolean>?>(null)
    var optSrcAt by mutableStateOf(0L)

    fun segValue(seg: SetSeg): String {
        val o = optSeg
        if (o != null && o.first == seg.id) {
            if (System.currentTimeMillis() - optSegAt > 1500) return seg.value
            return o.second
        }
        return seg.value
    }

    fun srcEnabled(index: Int, src: SetSource): Boolean {
        val o = optSrc
        if (o != null && o.first == index) {
            if (System.currentTimeMillis() - optSrcAt > 1500) return src.enabled
            return o.second
        }
        return src.enabled
    }

    var addPlatOpts by mutableStateOf<List<SetPlatOpt>>(emptyList())

    // 添加音源表单：原生自理，首份快照初始化一次，之后不被快照覆盖
    var formInit by mutableStateOf(false)
    var formName by mutableStateOf("")
    var formUrl by mutableStateOf("")
    var formPlats by mutableStateOf<Set<String>>(setOf("qq"))

    fun parse(json: String) {
        try {
            val o = JSONObject(json)
            val segArr = o.optJSONArray("segs")
            val segList = ArrayList<SetSeg>()
            if (segArr != null) for (i in 0 until segArr.length()) {
                val g = segArr.optJSONObject(i) ?: continue
                val opts = ArrayList<SetOpt>()
                val oa = g.optJSONArray("opts")
                if (oa != null) for (j in 0 until oa.length()) {
                    val oo = oa.optJSONObject(j) ?: continue
                    opts.add(SetOpt(oo.optString("v", ""), oo.optString("t", "")))
                }
                segList.add(
                    SetSeg(
                        g.optString("id", ""), g.optString("label", ""),
                        g.optString("hint", ""), opts, g.optString("val", "")
                    )
                )
            }
            segs = segList
            val os = optSeg
            if (os != null) {
                val cur = segList.firstOrNull { it.id == os.first }
                if ((cur != null && cur.value == os.second) ||
                    System.currentTimeMillis() - optSegAt > 600
                ) optSeg = null
            }
            val ai = o.optJSONObject("ai")
            if (ai != null) {
                aiConfig = ai.optString("config", "")
                aiRec = ai.optString("rec", "")
                aiStory = ai.optString("story", "")
                aiSearch = ai.optString("search", "")
            }
            val srcArr = o.optJSONArray("sources")
            val srcList = ArrayList<SetSource>()
            if (srcArr != null) for (i in 0 until srcArr.length()) {
                val sc = srcArr.optJSONObject(i) ?: continue
                fun chips(key: String): List<SetChip> {
                    val out = ArrayList<SetChip>()
                    val ca = sc.optJSONArray(key)
                    if (ca != null) for (j in 0 until ca.length()) {
                        val cc = ca.optJSONObject(j) ?: continue
                        out.add(SetChip(cc.optString("t", ""), cc.optString("st", "")))
                    }
                    return out
                }
                srcList.add(
                    SetSource(
                        sc.optString("name", ""), sc.optBoolean("enabled", false),
                        sc.optBoolean("builtin", true), sc.optBoolean("testing", false),
                        chips("plats"), chips("quals"), sc.optString("sideText", "")
                    )
                )
            }
            sources = srcList
            val osp = optSrc
            if (osp != null) {
                val cur = srcList.getOrNull(osp.first)
                if ((cur != null && cur.enabled == osp.second) ||
                    System.currentTimeMillis() - optSrcAt > 600
                ) optSrc = null
            }
            val pa = o.optJSONArray("addPlats")
            val optsList = ArrayList<SetPlatOpt>()
            if (pa != null) for (i in 0 until pa.length()) {
                val p = pa.optJSONObject(i) ?: continue
                optsList.add(
                    SetPlatOpt(
                        p.optString("v", ""), p.optString("t", ""),
                        p.optBoolean("on", false)
                    )
                )
            }
            addPlatOpts = optsList
            if (!formInit) {
                formName = o.optString("addName", "")
                formUrl = o.optString("addUrl", "")
                val set = HashSet<String>()
                for (p in optsList) if (p.on) set.add(p.v)
                formPlats = set
                formInit = true
            }
            ver = o.optString("ver", "")
            disclaimer = o.optString("disclaimer", "")
            overlay = o.optString("overlay", "")
            bgLog = o.optBoolean("bgLog", false)
            if (o.has("pop")) popCapable = true
            val pop = if (o.isNull("pop")) null else o.optJSONObject("pop")
            popReady = pop != null && overlay.isNotEmpty()
            if (pop != null) {
                popProto = pop.optString("proto", "")
                popUrl = pop.optString("url", "")
                popKey = pop.optString("key", "")
                popModel = pop.optString("model", "")
                popUrlPh = pop.optString("urlPh", "")
                popHint = pop.optString("hint", "")
                popBusy = pop.optBoolean("busy", false)
                val ma = pop.optJSONArray("models")
                val mList = ArrayList<String>()
                if (ma != null) for (i in 0 until ma.length()) {
                    mList.add(ma.optString(i, ""))
                }
                popModels = mList
                popSrcName = pop.optString("name", "")
                popSrcUrl = pop.optString("url", "")
                val pl = pop.optJSONArray("plats")
                val pList = ArrayList<String>()
                if (pl != null) for (i in 0 until pl.length()) {
                    pList.add(pl.optString(i, ""))
                }
                popSrcPlats = pList
                popUpdVer = pop.optString("ver", "")
                val la = pop.optJSONArray("lines")
                val lList = ArrayList<String>()
                if (la != null) for (i in 0 until la.length()) {
                    lList.add(la.optString(i, ""))
                }
                if (overlay == "bgLog") {
                    popBgSeg = pop.optString("seg", "all")
                    popBgLines = lList
                } else {
                    popLines = lList
                }
            }
            received = true
            dataVersion++
        } catch (_: Exception) {
        }
    }
}

class SetPal(private val dark: Boolean) {
    val bg = if (dark) Color(0xFF000000) else Color(0xFFF3F3F6)
    val card = if (dark) Color(0xFF1C1C1E) else Color(0xFFFAFAFC)
    val label = if (dark) Color(0xFFF5F5F7) else Color(0xFF1C1C1E)
    val label2 = if (dark) Color(0x99EBEBF5) else Color(0xB83C3C43)
    val label3 = if (dark) Color(0x73EBEBF5) else Color(0x8C3C3C43)
    val separator = if (dark) Color(0x26FFFFFF) else Color(0x2E3C3C43)
    val fill = Color(120, 120, 128).copy(alpha = if (dark) 0.32f else 0.12f)
    val switchOff = Color(120, 120, 128).copy(alpha = if (dark) 0.40f else 0.28f)
    val switchOn = if (dark) Color(0xFF30D158) else Color(0xFF34C759)
    val localBtnBg = Color(120, 120, 128).copy(alpha = 0.12f)

    fun chipBg(st: String): Color = when (st) {
        "ok" -> Color(52, 199, 89).copy(alpha = if (dark) 0.22f else 0.16f)
        "fail" -> Color(255, 59, 48).copy(alpha = if (dark) 0.22f else 0.12f)
        "testing" -> if (dark) Color(10, 132, 255).copy(alpha = 0.22f)
        else Color(0, 122, 255).copy(alpha = 0.12f)
        else -> fill
    }

    fun chipFg(st: String, dark: Boolean): Color = when (st) {
        "ok" -> if (dark) Color(0xFF30D158) else Color(0xFF1A9E42)
        "fail" -> if (dark) Color(0xFFFF6961) else Color(0xFFD70015)
        "testing" -> if (dark) Color(0xFF64D2FF) else Color(0xFF007AFF)
        else -> label2
    }
}

@Composable
private fun SetHairline(pal: SetPal) {
    HorizontalDivider(
        thickness = with(LocalDensity.current) { 1.toDp() },
        color = pal.separator
    )
}

/* 网页 box-shadow: 0 1px 3px rgba(0,0,0,0.04) 手绘版（照主页 homeShadow
 * 手法：BlurMaskFilter 软边、画在 clip 之前不被裁）。3.92.0 用
 * shadow(1.dp) 是均匀描边、四周一圈深线（左缘实测 222 vs 网页 238），
 * cheng 指出四个大卡片都有此毛病——共用此容器，一处改四处齐 */
private fun Modifier.setCardShadow(): Modifier = this.drawBehind {
    val r = 14.dp.toPx()
    val oy = 1.dp.toPx()
    val paint = android.graphics.Paint().apply {
        color = android.graphics.Color.argb((0.04f * 255).toInt(), 0, 0, 0)
        maskFilter = android.graphics.BlurMaskFilter(
            3.dp.toPx() / 2f, android.graphics.BlurMaskFilter.Blur.NORMAL
        )
    }
    drawContext.canvas.nativeCanvas.drawRoundRect(
        0f, oy, size.width, size.height + oy, r, r, paint
    )
}

/* 网页 .seg button.on 的 box-shadow: 0 2px 8px accent 35% 手绘版。
 * 3.92.1 用 Modifier.shadow(4.dp, ambient/spot=accent 0.35)——cheng
 * 2026-12-04 双图实测证伪：App 选中钮四周轨道像素 R-B≈0、无一点
 * 粉晕，网页钮下 4px 处 R-B=+29、左侧 10px 内 +9..+14。高程彩色
 * 阴影在他这台机上不落色，改走 setCardShadow 同款 BlurMaskFilter
 * 手绘（该手法卡片阴影已验过）。画在 background 之前、不被裁 */
internal fun Modifier.segOnShadow(accent: Color): Modifier = this.drawBehind {
    val r = 6.dp.toPx()
    val oy = 2.dp.toPx()
    val paint = android.graphics.Paint().apply {
        color = android.graphics.Color.argb(
            (0.35f * 255).toInt(),
            (accent.red * 255).toInt(),
            (accent.green * 255).toInt(),
            (accent.blue * 255).toInt()
        )
        maskFilter = android.graphics.BlurMaskFilter(
            8.dp.toPx() / 2f, android.graphics.BlurMaskFilter.Blur.NORMAL
        )
    }
    drawContext.canvas.nativeCanvas.drawRoundRect(
        0f, oy, size.width, size.height + oy, r, r, paint
    )
}

/* 卡片容器：网页 .set-block（bg-pure、圆角 14、淡阴影） */
@Composable
private fun SetCard(pal: SetPal, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .setCardShadow()
            .clip(RoundedCornerShape(14.dp))
            .background(pal.card)
    ) { content() }
}

private val SetSwitchEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/* 分段行：顶 14＋标 21.14＋2＋提 16＋10＋段条＋底 14.29（真值表） */
@Composable
private fun SetSegRow(
    seg: SetSeg, pal: SetPal, onAction: (String, String, String) -> Unit
) {
    val st = NativeSetStore
    val accent = NativeDockStore.accent
    val segH = when (seg.id) {
        "segQ" -> 34.57f
        "segNpSeek" -> 32.57f
        else -> 36f
    }
    val cur = st.segValue(seg)
    Column(
        Modifier.fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 14.29.dp)
    ) {
        Text(seg.label, style = searchTextStyle(16f, 21.14f, pal.label))
        if (seg.hint.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text(seg.hint, style = searchTextStyle(12f, 16f, pal.label3))
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth().height(segH.dp)
                // 3.92.1：轨道不再 clip——3.92.0 轨道与钮自身的 clip 把
                // 选中钮的主题色阴影裁没了（网页 .seg button.on 有
                // 0 2px 8px accent 35% 阴影）；轨道底色用 background
                // 自带形状即可，分体钮仍无阴影
                .background(pal.fill, RoundedCornerShape(8.dp))
                .padding(2.dp)
        ) {
            for (opt in seg.opts) {
                val on = cur == opt.v
                Box(
                    Modifier.weight(1f).height((segH - 4f).dp)
                        .then(
                            if (on) Modifier.segOnShadow(accent) else Modifier
                        )
                        .background(
                            if (on) accent else Color.Transparent,
                            RoundedCornerShape(6.dp)
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            st.optSeg = seg.id to opt.v
                            st.optSegAt = System.currentTimeMillis()
                            onAction("seg", seg.id, opt.v)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        opt.t, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        style = searchTextStyle(
                            12f, 16f, if (on) Color.White else pal.label2
                        ).copy(
                            fontWeight = if (on) FontWeight(700) else FontWeight(600)
                        ),
                        modifier = if (on) Modifier else Modifier.alpha(0.72f)
                    )
                }
            }
        }
    }
}

/* 卡头行：标＋提。下内边距 10——标题到线 49.14，与分段行标题到轨道顶同距
   （cheng 2026-12-04 定）。日志钮已移出卡头、放到源列表下方。 */
@Composable
private fun SetHeadRow(
    label: String, hint: String, pal: SetPal, divider: Boolean
) {
    Column {
        Column(
            Modifier.fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp)
        ) {
            Text(label, style = searchTextStyle(16f, 21.14f, pal.label))
            if (hint.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(hint, style = searchTextStyle(12f, 16f, pal.label3))
            }
        }
        if (divider) SetHairline(pal)
    }
}

@Composable
private fun SetLogBtn(text: String, pal: SetPal, onClick: () -> Unit) {
    Box(
        Modifier.height(26.57.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(NativeDockStore.accent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null, onClick = onClick
            )
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text, maxLines = 1,
            style = searchTextStyle(12f, 16f, Color.White)
        )
    }
}

/* AI 行：左标（label2 .72）＋右 76×32 主题色钮（按下 .8） */
@Composable
private fun SetAiRow(
    label: String, btnText: String, topPad: Float, botPad: Float,
    pal: SetPal, onClick: () -> Unit
) {
    Box(
        Modifier.fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = topPad.dp, bottom = botPad.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().height(36.dp)
                .clip(RoundedCornerShape(8.dp)).background(pal.fill)
                .padding(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = searchTextStyle(12f, 16f, pal.label2)
                    .copy(fontWeight = FontWeight(600)),
                modifier = Modifier.weight(1f).padding(start = 10.dp).alpha(0.72f)
            )
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            Box(
                Modifier.width(76.dp).height(32.dp)
                    .alpha(if (pressed) 0.8f else 1f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(NativeDockStore.accent)
                    .clickable(
                        interactionSource = interaction, indication = null,
                        onClick = onClick
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    btnText, maxLines = 1,
                    style = searchTextStyle(12f, 16f, Color.White)
                        .copy(fontWeight = FontWeight(600))
                )
            }
        }
    }
}

@Composable
private fun SetSwitch(on: Boolean, pal: SetPal, onClick: () -> Unit) {
    val knob by animateFloatAsState(
        targetValue = if (on) 16f else 0f,
        animationSpec = tween(220, easing = SetSwitchEase), label = "setSwKnob"
    )
    val bg by animateColorAsState(
        targetValue = if (on) pal.switchOn else pal.switchOff,
        animationSpec = tween(220), label = "setSwBg"
    )
    Box(
        Modifier.width(42.dp).height(26.dp)
            .clip(RoundedCornerShape(13.dp)).background(bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null, onClick = onClick
            )
    ) {
        Box(
            Modifier.offset(x = (2f + knob).dp, y = 2.dp).size(22.dp)
                .shadow(2.dp, RoundedCornerShape(11.dp))
                .background(Color.White, RoundedCornerShape(11.dp))
        )
    }
}

@Composable
private fun SetChipView(chip: SetChip, pal: SetPal, dark: Boolean, plat: Boolean) {
    val h = if (plat) 19.2f else 18f
    Box(
        Modifier.height(h.dp)
            .clip(RoundedCornerShape(if (plat) 8.dp else 6.dp))
            .background(pal.chipBg(chip.st))
            .padding(horizontal = if (plat) 9.dp else 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            chip.t, maxLines = 1,
            style = searchTextStyle(
                if (plat) 11f else 10f, if (plat) 13.2f else 12f,
                if (chip.st.isEmpty()) {
                    if (plat) pal.label2 else pal.label3
                } else pal.chipFg(chip.st, dark)
            ).copy(fontWeight = FontWeight(600))
        )
    }
}

@Composable
private fun SetActBtn(
    text: String, pal: SetPal, primary: Boolean = false,
    danger: Boolean = false, disabled: Boolean = false, onClick: () -> Unit
) {
    Box(
        Modifier.width(60.dp).height(28.dp)
            .alpha(if (disabled) 0.55f else 1f)
            .clip(RoundedCornerShape(8.dp))
            .background(if (primary) NativeDockStore.accent else pal.fill)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null, enabled = !disabled, onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text, maxLines = 1,
            style = searchTextStyle(
                12f, 16f,
                when {
                    primary -> Color.White
                    danger -> NativeDockStore.accent
                    else -> pal.label
                }
            )
        )
    }
}

@Composable
private fun SetSourceCard(
    index: Int, src: SetSource, pal: SetPal, dark: Boolean, last: Boolean,
    onAction: (String, String, String) -> Unit
) {
    val st = NativeSetStore
    val enabled = st.srcEnabled(index, src)
    Column(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.48f)
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 14.29.dp)
    ) {
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SetSwitch(enabled, pal) {
                        st.optSrc = index to !enabled
                        st.optSrcAt = System.currentTimeMillis()
                        onAction("src", index.toString(), "switch")
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        src.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = searchTextStyle(
                            16f, 21.14f, if (enabled) pal.label else pal.label3
                        ).copy(fontWeight = FontWeight(600))
                    )
                }
                if (src.plats.isNotEmpty()) {
                    FlowRow(
                        Modifier.padding(top = 6.dp),
                        horizontalArrangement =
                            androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                        verticalArrangement =
                            androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)
                    ) {
                        for (chip in src.plats) SetChipView(chip, pal, dark, plat = true)
                    }
                }
                Row(
                    Modifier.padding(top = 10.dp),
                    horizontalArrangement =
                        androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)
                ) {
                    SetActBtn("编辑", pal) { onAction("src", index.toString(), "edit") }
                    SetActBtn(
                        if (src.testing) "测试中" else "测试", pal,
                        primary = true, disabled = src.testing
                    ) { onAction("src", index.toString(), "test") }
                    if (!src.builtin) {
                        SetActBtn("删除", pal, danger = true) {
                            onAction("src", index.toString(), "del")
                        }
                    }
                    SetActBtn("上移", pal) { onAction("src", index.toString(), "up") }
                }
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.width(128.98.dp)) {
                if (src.quals.isNotEmpty()) {
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement =
                            androidx.compose.foundation.layout.Arrangement.spacedBy(
                                4.dp, Alignment.End
                            ),
                        verticalArrangement =
                            androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)
                    ) {
                        for (chip in src.quals) SetChipView(chip, pal, dark, plat = false)
                    }
                } else if (src.sideText.isNotEmpty()) {
                    Text(
                        src.sideText,
                        Modifier.align(Alignment.TopEnd).padding(top = 4.dp),
                        style = searchTextStyle(11f, 13.2f, pal.label3)
                    )
                }
            }
        }
    }
    if (!last) SetHairline(pal)
}

@Composable
private fun SetField(
    value: String, placeholder: String, pal: SetPal, onValue: (String) -> Unit
) {
    val bivr = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    Box(
        Modifier.fillMaxWidth().height(38.57.dp)
            .clip(RoundedCornerShape(8.dp)).background(pal.fill)
            .bringIntoViewRequester(bivr)
            .onFocusChanged {
                if (it.isFocused) scope.launch { bivr.bringIntoView() }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        BasicTextField(
            value = value, onValueChange = onValue, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            textStyle = searchTextStyle(14f, 16.9f, pal.label),
            cursorBrush = SolidColor(pal.label),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) {
                        Text(
                            placeholder, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = searchTextStyle(14f, 16.9f, pal.label3)
                        )
                    }
                    inner()
                }
            }
        )
    }
}

@Composable
private fun SetBigBtn(
    text: String, primary: Boolean, pal: SetPal,
    modifier: Modifier, onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier.height(45.14.dp)
            .graphicsLayer {
                val s = if (pressed) 0.97f else 1f
                scaleX = s; scaleY = s
                alpha = if (pressed) 0.88f else 1f
            }
            .clip(RoundedCornerShape(10.dp))
            .background(if (primary) NativeDockStore.accent else pal.localBtnBg)
            .clickable(
                interactionSource = interaction, indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text, maxLines = 1,
            style = searchTextStyle(
                16f, 21.14f, if (primary) Color.White else pal.label
            ).copy(fontWeight = FontWeight(600))
        )
    }
}

@Composable
private fun SetAddPanel(
    pal: SetPal, onAction: (String, String, String) -> Unit
) {
    val st = NativeSetStore
    val accent = NativeDockStore.accent
    Column {
        SetHairline(pal)
        Column(
            Modifier.fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 14.dp)
        ) {
            Text("添加音源", style = searchTextStyle(16f, 21.14f, pal.label))
            Spacer(Modifier.height(8.dp))
            SetField(st.formName, "名称，如：星河入梦 / 松间听雨 / 我的源", pal) {
                st.formName = it
            }
            Text(
                "对接平台（可多选）",
                Modifier.padding(top = 10.dp, bottom = 4.dp),
                style = searchTextStyle(12f, 14.5f, pal.label3)
            )
            Row(
                Modifier.fillMaxWidth().height(29.43.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement =
                    androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp)
            ) {
                for (opt in st.addPlatOpts) {
                    val on = st.formPlats.contains(opt.v)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            st.formPlats =
                                if (on) st.formPlats - opt.v else st.formPlats + opt.v
                        }
                    ) {
                        Box(
                            Modifier.size(18.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (on) accent else Color.Transparent)
                                .then(
                                    if (on) Modifier else Modifier.border(
                                        1.dp, pal.label3, RoundedCornerShape(4.dp)
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (on) {
                                Canvas(Modifier.size(11.dp)) {
                                    drawLine(
                                        Color.White,
                                        Offset(size.width * 0.15f, size.height * 0.52f),
                                        Offset(size.width * 0.40f, size.height * 0.78f),
                                        strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round
                                    )
                                    drawLine(
                                        Color.White,
                                        Offset(size.width * 0.40f, size.height * 0.78f),
                                        Offset(size.width * 0.86f, size.height * 0.24f),
                                        strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(opt.t, style = searchTextStyle(14f, 17f, pal.label))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            SetField(st.formUrl, "JS 在线地址 https://…/xxx.js", pal) {
                st.formUrl = it
            }
            Text(
                "在线 URL 拉取，或从本地选择 .js 音源文件",
                Modifier.padding(top = 6.dp),
                style = searchTextStyle(12f, 16f, pal.label3)
            )
            Row(
                Modifier.padding(top = 20.dp),
                horizontalArrangement =
                    androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
            ) {
                SetBigBtn("在线导入", true, pal, Modifier.weight(177.71f)) {
                    val plats = st.addPlatOpts
                        .filter { st.formPlats.contains(it.v) }
                        .joinToString(",") { it.v }
                    onAction(
                        "srcAddOnline",
                        st.formName + "\n" + st.formUrl + "\n" + plats, ""
                    )
                }
                SetBigBtn("本地文件", false, pal, Modifier.weight(153.71f)) {
                    onAction("srcAddLocal", "", "")
                }
            }
        }
    }
}

@Composable
fun NativeSetRoot(onAction: (String, String, String) -> Unit) {
    val st = NativeSetStore
    val dark = NativeDockStore.dark
    val pal = remember(dark) { SetPal(dark) }
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    var recordFrame by remember { mutableStateOf(0) }
    var lastRecordedFrame by remember { mutableStateOf(-1) }

    // Dock 玻璃图层：与主页/搜索/资料库同配方（半尺寸录、BlurEffect 75 Clamp、饱和 1.85）
    val layer = rememberGraphicsLayer()
    val layerTop = rememberGraphicsLayer()
    var layerFxSet by remember { mutableStateOf(false) }
    var topFxSet by remember { mutableStateOf(false) }
    SideEffect {
        st.setLayer = layer
        st.setLayerTop = layerTop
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
    // 主页/搜索/资料库同一套）；同时给图层录制打帧并记滚动位置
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
            if (NativeSetStore.active()) {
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
                st.scrollPx = absYpx.toInt().coerceAtLeast(0)
            } else {
                lastIndex = -1
            }
            recordFrame++
        }
    }
    LaunchedEffect(st.dataVersion) { recordFrame++ }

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
                        } catch (_: Exception) {
                        }
                    }
                    // 换源菜单打开时录顶部 320dp 条（菜单玻璃底，同搜索/资料库成例）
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
            Column(Modifier.fillMaxSize()) {
                Spacer(Modifier.height(topInset))
                if (st.received) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(
                            start = 20.dp, end = 20.dp,
                            top = 0.dp, bottom = bottomInset
                        )
                    ) {
                        item(key = "set-b0") {
                            SetCard(pal) {
                                // 3.92.1：网页 .set-row 每行底有 0.5px 分隔线
                                // （末行除外）——3.92.0 误读 CSS 漏画，cheng 指出。
                                // 线叠在行盒底边（同 CSS 边框位置），不占布局高，
                                // 已对齐的行高几何不动
                                // 3.92.2：首页全屏行不渲染——网页在壳内本就隐藏它
                                // （1_85 syncHomeFullRow：BaoBus 在场即 display:none，
                                // 只给纯浏览器/FongMi）；快照仍带其值、网页侧不受
                                // 影响。此前原生多画这一行，两边滚动结构差一行高，
                                // 正是弹窗垫底对齐多滚 128.5 CSS px 的根源
                                val shownSegs = st.segs.filter { it.id != "segHomeFull" }
                                shownSegs.forEachIndexed { i, seg ->
                                    Box {
                                        SetSegRow(seg, pal, onAction)
                                        if (i < shownSegs.lastIndex) {
                                            Box(
                                                Modifier.align(Alignment.BottomCenter)
                                                    .fillMaxWidth()
                                            ) { SetHairline(pal) }
                                        }
                                    }
                                }
                            }
                        }
                        item(key = "set-gap1") { Spacer(Modifier.height(20.dp)) }
                        item(key = "set-b1") {
                            SetCard(pal) {
                                SetHeadRow(
                                    "AI服务",
                                    "使用自己的 API Key 接入大模型，驱动智能推荐等功能",
                                    pal, divider = true
                                )
                                SetAiRow("AI通用配置", st.aiConfig, 14f, 4f, pal) {
                                    onAction("ai", "config", "")
                                }
                                SetAiRow("智能推荐", st.aiRec, 4f, 4f, pal) {
                                    onAction("ai", "rec", "")
                                }
                                SetAiRow("歌曲故事", st.aiStory, 4f, 4f, pal) {
                                    onAction("ai", "story", "")
                                }
                                SetAiRow("AI搜索", st.aiSearch, 4f, 14f, pal) {
                                    onAction("ai", "search", "")
                                }
                            }
                        }
                        item(key = "set-gap2") { Spacer(Modifier.height(20.dp)) }
                        item(key = "set-b2") {
                            SetCard(pal) {
                                SetHeadRow(
                                    "音源管理",
                                    "导入 LX Music 自定义音源脚本；关闭的音源不会参与解析",
                                    pal, divider = true
                                )
                                st.sources.forEachIndexed { i, src ->
                                    SetSourceCard(
                                        i, src, pal, dark,
                                        last = i == st.sources.lastIndex, onAction
                                    )
                                }
                                /* 日志钮行（cheng 2026-12-04 定）：从卡头移到源列表
                                   下方、添加音源之上；上下间距照源卡行规矩 14/14.29 */
                                Row(
                                    Modifier.fillMaxWidth()
                                        .padding(
                                            start = 16.dp, end = 16.dp,
                                            top = 14.dp, bottom = 14.29.dp
                                        ),
                                    horizontalArrangement =
                                        androidx.compose.foundation.layout
                                            .Arrangement.spacedBy(8.dp)
                                ) {
                                    SetLogBtn("脚本日志", pal) {
                                        onAction("lxLog", "", "")
                                    }
                                    if (st.bgLog) {
                                        SetLogBtn("后台日志", pal) {
                                            onAction("bgLog", "", "")
                                        }
                                    }
                                }
                                SetAddPanel(pal, onAction)
                            }
                        }
                        item(key = "set-gap3") { Spacer(Modifier.height(20.dp)) }
                        item(key = "set-b3") {
                            SetCard(pal) {
                                Row(
                                    Modifier.fillMaxWidth()
                                        .padding(
                                            start = 16.dp, end = 16.dp,
                                            top = 14.dp, bottom = 14.29.dp
                                        ),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "元数据",
                                        style = searchTextStyle(16f, 21.14f, pal.label)
                                    )
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        "Suantangyu",
                                        style = searchTextStyle(14f, 16.9f, pal.label2)
                                    )
                                }
                                SetHairline(pal)
                                Row(
                                    Modifier.fillMaxWidth()
                                        .padding(
                                            start = 16.dp, end = 16.dp,
                                            top = 14.dp, bottom = 14.29.dp
                                        ),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "版本",
                                        style = searchTextStyle(16f, 21.14f, pal.label)
                                    )
                                    Spacer(Modifier.weight(1f))
                                    if (st.ver.isNotEmpty()) {
                                        Text(
                                            st.ver,
                                            style = searchTextStyle(
                                                14f, 16.9f, pal.label2
                                            )
                                        )
                                        Spacer(Modifier.width(10.dp))
                                    }
                                    Text(
                                        "检查更新",
                                        style = searchTextStyle(14f, 16.9f, pal.label2),
                                        modifier = Modifier.clickable(
                                            interactionSource =
                                                remember { MutableInteractionSource() },
                                            indication = null
                                        ) { onAction("checkUpdate", "", "") }
                                    )
                                }
                                // 网页关于卡末行后也有线：块内尾随 script 元素，
                                // 版本行不是 :last-child、边框照画（沙盒实测）
                                SetHairline(pal)
                            }
                        }
                        if (st.disclaimer.isNotEmpty()) {
                            item(key = "set-gap4") { Spacer(Modifier.height(20.dp)) }
                            item(key = "set-tg") {
                                Box(
                                    Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(pal.card)
                                        .border(
                                            0.5.dp, pal.separator,
                                            RoundedCornerShape(16.dp)
                                        )
                                        .padding(16.dp)
                                ) {
                                    Text(
                                        st.disclaimer,
                                        style = searchTextStyle(
                                            14f, 23.8f, pal.label3
                                        ).copy(
                                            textIndent =
                                                androidx.compose.ui.text.style.TextIndent(
                                                    firstLine = 28.sp
                                                )
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
