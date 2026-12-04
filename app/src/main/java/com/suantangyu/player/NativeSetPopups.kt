package com.suantangyu.player

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

/* 3.93.0：设置页六弹窗原生化（网页 1_208 起快照带 pop 状态）。
 * 分工照搜索页成例：原生只画与点，逻辑全留网页——表单动作经
 * __aqSetAction 的填值＋真点击回线（aiSave/aiTest/…/srcSave），
 * 网页弹窗退化为被盖住的状态机；日志显示行由网页算好推送（脚本
 * 日志的清洗规矩只此一份、不在壳里重写），复制的全文由壳直读
 * 自己的日志文件（与 BaoBus.getScriptLog/getEngineLog 同源）。
 * 几何照网页实测：.lxlog-box 宽=屏宽−32、圆角 12、最高 80vh；
 * 头 14/16＋16sp/600＋底线；脚 14/16＋钮高 45；.field 高 38.57。 */

/** 设置页弹窗总入口（挂在盖层 ComposeView 最末，自带全屏罩） */
@Composable
fun NativeSetPopups(onAction: (String, String, String) -> Unit) {
    val st = NativeSetStore
    if (!st.popReady || NativeDockStore.page != "set") return
    val dark = NativeDockStore.dark
    val pal = remember(dark) { SetPal(dark) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cardMaxH = maxHeight * 0.8f
        when (st.overlay) {
            "aiConfig", "aiModel" -> {
                AiConfigPopup(pal, cardMaxH, onAction)
                if (st.overlay == "aiModel") {
                    AiModelPopup(pal, cardMaxH, onAction)
                }
            }
            "srcEditor" -> SrcEditorPopup(pal, maxHeight, onAction)
            "update" -> UpdatePopup(pal, onAction)
            "bgLog" -> LogPopup(pal, cardMaxH, onAction)
        }
    }
}

/** 全屏罩（黑 0.45，同网页 .lxlog-mask）：点罩关闭仅限网页本身
 * 有此行为的弹窗（AI 配置/模型/音源编辑）；日志与更新弹窗点罩不动 */
@Composable
private fun PopMask(
    dismissible: Boolean,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .then(
                    if (dismissible) Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onDismiss() } else Modifier
                )
        )
        Box(
            Modifier.fillMaxSize().imePadding()
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center
        ) { content() }
    }
}

/** .lxlog-box 骨架：头（标题＋✕＋底线）＋中段（弹性）＋脚 */
@Composable
private fun LxCard(
    pal: SetPal, title: String, maxH: Dp, onClose: () -> Unit,
    foot: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
    content: @Composable () -> Unit
) {
    Column(
        Modifier.fillMaxWidth().heightIn(max = maxH)
            .clip(RoundedCornerShape(12.dp)).background(pal.card)
    ) {
        Row(
            Modifier.fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title,
                style = searchTextStyle(16f, 21.14f, pal.label)
                    .copy(fontWeight = FontWeight(600)),
                modifier = Modifier.weight(1f)
            )
            Box(
                Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onClose() }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    "✕",
                    style = searchTextStyle(16f, 20f, pal.label),
                    modifier = Modifier.alpha(0.6f)
                )
            }
        }
        PopHairline(pal)
        Column(Modifier.weight(1f, fill = false)) { content() }
        PopHairline(pal)
        Row(
            Modifier.fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 14.dp)
        ) { foot() }
    }
}

@Composable
private fun PopHairline(pal: SetPal) {
    Box(
        Modifier.fillMaxWidth().height(1.dp)
            .background(pal.separator)
    )
}

/** .btn-ghost：fill 底、圆角 10、高 45、15sp */
@Composable
private fun PopGhostBtn(
    text: String, pal: SetPal, modifier: Modifier = Modifier,
    enabled: Boolean = true, onClick: () -> Unit
) {
    Box(
        modifier.height(45.dp)
            .clip(RoundedCornerShape(10.dp)).background(pal.fill)
            .then(
                if (enabled) Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onClick() } else Modifier
            )
            .then(if (enabled) Modifier else Modifier.alpha(0.5f)),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = searchTextStyle(15f, 20f, pal.label))
    }
}

/** .btn-pink：主题色底白字、圆角 10 */
@Composable
private fun PopPinkBtn(
    // 默认高 45：网页 .btn-pink 无固定高＝padding 12×2＋16px 字
    // 行高（他机 WebView 约 1.21 倍）≈44–45；3.93.0 按 48 写，
    // cheng 双图量测粉钮 App 恒比网页高约 2.7 CSS px
    text: String, modifier: Modifier = Modifier, height: Dp = 45.dp,
    fontSize: Float = 16f, bold: Boolean = true, enabled: Boolean = true,
    padH: Dp = 0.dp,
    onClick: () -> Unit
) {
    val accent = NativeDockStore.accent
    Box(
        modifier.height(height)
            .clip(RoundedCornerShape(10.dp)).background(accent)
            .padding(horizontal = padH)
            .then(
                if (enabled) Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onClick() } else Modifier
            )
            .then(if (enabled) Modifier else Modifier.alpha(0.5f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = searchTextStyle(
                fontSize, fontSize * 1.32f, Color.White
            ).copy(fontWeight = if (bold) FontWeight(600) else FontWeight(400))
        )
    }
}

/** .field：fill 底、圆角 8、高 38.57、14sp（与添加表单同款量值） */
@Composable
private fun PopField(
    value: String, onChange: (String) -> Unit, placeholder: String,
    pal: SetPal, modifier: Modifier = Modifier
) {
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = TextStyle(
            color = pal.label, fontSize = 14.sp,
            letterSpacing = (-0.14).sp
        ),
        cursorBrush = SolidColor(NativeDockStore.accent),
        modifier = modifier.height(38.57.dp)
            .clip(RoundedCornerShape(8.dp)).background(pal.fill),
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxSize()
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) {
                    Text(
                        placeholder, maxLines = 1,
                        style = searchTextStyle(14f, 18f, pal.label3)
                    )
                }
                inner()
            }
        }
    )
}

/** .seg 轨道（照 SetSegRow 几何：高 36、轨圆角 8、钮圆角 6＋选中主题色阴影） */
@Composable
private fun PopSeg(
    opts: List<Pair<String, String>>, cur: String, pal: SetPal,
    onPick: (String) -> Unit
) {
    val accent = NativeDockStore.accent
    Row(
        Modifier.fillMaxWidth().height(36.dp)
            .background(pal.fill, RoundedCornerShape(8.dp))
            .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for ((v, t) in opts) {
            val on = cur == v
            Box(
                Modifier.weight(1f).height(32.dp)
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
                    ) { onPick(v) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    t, maxLines = 1, textAlign = TextAlign.Center,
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

/** AI 通用配置（表单本地态：开卡时以快照初始化，模型选择往返后
 * 网页已落盘、回卡时按快照对齐一次；打字途中快照不回灌） */
@Composable
private fun AiConfigPopup(
    pal: SetPal, maxH: Dp, onAction: (String, String, String) -> Unit
) {
    val st = NativeSetStore
    var fProto by remember { mutableStateOf(st.popProto) }
    var fUrl by remember { mutableStateOf(st.popUrl) }
    var fKey by remember { mutableStateOf(st.popKey) }
    var fModel by remember { mutableStateOf(st.popModel) }
    LaunchedEffect(st.overlay) {
        if (st.overlay == "aiConfig") {
            fProto = st.popProto
            fUrl = st.popUrl
            fKey = st.popKey
            fModel = st.popModel
        }
    }
    fun payload(): String = JSONObject()
        .put("url", fUrl).put("key", fKey).put("model", fModel)
        .toString()
    PopMask(dismissible = true, onDismiss = { onAction("aiClose", "", "") }) {
        LxCard(
            pal, "AI通用配置", maxH,
            onClose = { onAction("aiClose", "", "") },
            foot = {
                PopGhostBtn(
                    "保存", pal, Modifier.weight(1f)
                ) { onAction("aiSave", payload(), "") }
                Spacer(Modifier.width(10.dp))
                PopGhostBtn(
                    "关闭", pal, Modifier.weight(1f)
                ) { onAction("aiClose", "", "") }
            }
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 14.dp)
            ) {
                Text("接口协议", style = searchTextStyle(16f, 21.14f, pal.label))
                Spacer(Modifier.height(6.dp))
                PopSeg(
                    listOf(
                        "openai" to "OpenAI兼容",
                        "anthropic" to "Anthropic",
                        "gemini" to "Gemini"
                    ),
                    fProto, pal
                ) { v ->
                    fProto = v
                    onAction("aiProto", v, "")
                }
                // 网页此处是 seg 的 margin-bottom 8 ＋ .field 类自带
                // margin-top 8 ＝ 16（.field { margin-top: 8px } 全局
                // 规矩，3.93.0 漏算了类自带那 8，卡矮一截）
                Spacer(Modifier.height(16.dp))
                PopField(
                    fUrl, { fUrl = it },
                    st.popUrlPh.ifEmpty { "API地址" }, pal,
                    Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                PopField(
                    fKey, { fKey = it }, "API Key", pal,
                    Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PopField(
                        fModel, { fModel = it },
                        "模型名称，如：deepseek-chat", pal,
                        Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    PopPinkBtn(
                        "获取模型", height = 38.57.dp, fontSize = 14f,
                        bold = false, enabled = !st.popBusy, padH = 14.dp
                    ) { onAction("aiModels", payload(), "") }
                }
                // 网页粉钮行：外层 div margin-top 12 ＋ .btn-pink 类
                // 自带 margin-top 10（按钮在 flex 行内再下沉 10）＝
                // 视觉间距 22。3.93.0 只算了 div 的 12——cheng
                // 2026-12-04 逐元素量测：唯独此缝 App 比网页小约
                // 10 CSS px，其余元素位置全对齐（更新弹窗的粉钮有
                // 行内 margin:0，不受此类规矩影响）
                Spacer(Modifier.height(22.dp))
                Row {
                    PopPinkBtn(
                        "测试连接", Modifier.weight(1f)
                    ) { onAction("aiTest", payload(), "") }
                    Spacer(Modifier.width(8.dp))
                    PopPinkBtn(
                        "启用AI服务", Modifier.weight(1f)
                    ) { onAction("aiGen", payload(), "") }
                }
                // 网页 #aiStatusHint 是常在的空 div：margin-top 8 恒
                // 占位、空时高 0。此前原生「有字才渲染整块」，空态少
                // 8dp，卡再矮一截（与上条合计约 16 CSS px，cheng
                // 2026-12-04 双图量测 App 卡比网页矮约 21 CSS px、
                // 中心其实同为 -1px，是矮了显得没居中）
                Spacer(Modifier.height(8.dp))
                if (st.popHint.isNotEmpty()) {
                    Text(
                        st.popHint,
                        style = searchTextStyle(12f, 16f, pal.label3)
                    )
                }
            }
        }
    }
}

/** 选择模型（叠在 AI 配置之上，同网页双罩层序） */
@Composable
private fun AiModelPopup(
    pal: SetPal, maxH: Dp, onAction: (String, String, String) -> Unit
) {
    val st = NativeSetStore
    PopMask(
        dismissible = true,
        onDismiss = { onAction("aiModelClose", "", "") }
    ) {
        LxCard(
            pal, "选择模型", maxH,
            onClose = { onAction("aiModelClose", "", "") },
            foot = {
                PopGhostBtn(
                    "关闭", pal, Modifier.weight(1f)
                ) { onAction("aiModelClose", "", "") }
            }
        ) {
            LazyColumn(
                Modifier.padding(
                    start = 14.dp, end = 14.dp, top = 6.dp, bottom = 6.dp
                )
            ) {
                items(st.popModels) { m ->
                    Column(
                        Modifier.fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onAction("aiPick", m, "") }
                    ) {
                        Text(
                            m,
                            style = searchTextStyle(14f, 19f, pal.label),
                            modifier = Modifier.padding(
                                start = 2.dp, end = 2.dp,
                                top = 11.dp, bottom = 11.dp
                            )
                        )
                        Box(
                            Modifier.fillMaxWidth().height(0.5.dp)
                                .background(pal.separator)
                        )
                    }
                }
            }
        }
    }
}

/** 编辑音源／导入音源共用此卡（3.93.9 起标题随 pop.mode 切；
 * 网页是毛玻璃卡：底色 0.72 白＋糊；原生页是平底
 * 灰＋白卡，0.94 实底的观感差最小，先用它） */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SrcEditorPopup(
    pal: SetPal, maxH: Dp, onAction: (String, String, String) -> Unit
) {
    val st = NativeSetStore
    val ctx = LocalContext.current
    var fName by remember { mutableStateOf(st.popSrcName) }
    var fUrl by remember { mutableStateOf(st.popSrcUrl) }
    var fPlats by remember { mutableStateOf(st.popSrcPlats.toSet()) }
    val platOpts = listOf(
        "qq" to "QQ", "netease" to "网易", "kugou" to "酷狗",
        "kuwo" to "酷我", "migu" to "咪咕"
    )
    PopMask(dismissible = true, onDismiss = { onAction("srcCancel", "", "") }) {
        // 3.93.10（cheng 拍板）：卡底改真毛玻璃——网页原卡就是玻璃
        // （白/深灰 0.72＋blur 40＋饱和 200/180），0.94 平透会让底下
        // 的字透上来。料是设置页整页半尺寸录层（popBlurActive），
        // 画法照换源菜单的 setLayer 支；料不可用时回落不透明实底
        val glass = st.popBlurActive()
        val darkNow = NativeDockStore.dark
        Box(
            Modifier.widthIn(max = 340.dp).fillMaxWidth()
                .heightIn(max = maxH - 32.dp)
                .clip(RoundedCornerShape(12.dp))
                .then(
                    if (glass) Modifier
                    else Modifier.background(pal.card)
                )
                .border(
                    0.5.dp,
                    if (darkNow) Color.White.copy(alpha = 0.12f)
                    else Color.White.copy(alpha = 0.55f),
                    RoundedCornerShape(12.dp)
                )
        ) {
            if (glass) {
                val popLayer = st.setPopLayer
                if (popLayer != null) {
                    var cWinPos by remember { mutableStateOf(Offset.Zero) }
                    Box(
                        Modifier.matchParentSize()
                            .onGloballyPositioned {
                                cWinPos = it.positionInWindow()
                            }
                            .drawWithContent {
                                translate(
                                    left = (NativeSetStore.winLeftPx - cWinPos.x),
                                    top = (NativeSetStore.winTopPx - cWinPos.y)
                                ) {
                                    scale(2f, 2f, Offset.Zero) {
                                        drawLayer(popLayer)
                                    }
                                }
                                drawRect(
                                    if (darkNow) {
                                        Color(44, 44, 46).copy(alpha = 0.72f)
                                    } else {
                                        Color.White.copy(alpha = 0.72f)
                                    }
                                )
                            }
                    )
                }
            }
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 14.dp)
        ) {
            Text(
                if (st.popSrcMode == "import") "导入音源" else "编辑音源", textAlign = TextAlign.Center,
                style = searchTextStyle(17f, 23f, pal.label)
                    .copy(fontWeight = FontWeight(700)),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            Text("名称", style = searchTextStyle(12f, 16f, pal.label3))
            Spacer(Modifier.height(4.dp))
            PopField(fName, { fName = it }, "", pal, Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            Text(
                "对接平台（可多选）",
                style = searchTextStyle(12f, 16f, pal.label3)
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
            ) {
                for ((v, t) in platOpts) {
                    val on = v in fPlats
                    Row(
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            fPlats = if (on) fPlats - v else fPlats + v
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(16.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(
                                    if (on) NativeDockStore.accent
                                    else Color.Transparent
                                )
                                .border(
                                    1.dp,
                                    if (on) NativeDockStore.accent else pal.label3,
                                    RoundedCornerShape(3.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (on) {
                                Canvas(Modifier.size(10.dp)) {
                                    val p = Path()
                                    p.moveTo(size.width * 0.15f, size.height * 0.55f)
                                    p.lineTo(size.width * 0.42f, size.height * 0.82f)
                                    p.lineTo(size.width * 0.88f, size.height * 0.22f)
                                    drawPath(
                                        p, Color.White,
                                        style = Stroke(width = 1.6.dp.toPx())
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(5.dp))
                        Text(t, style = searchTextStyle(13f, 17f, pal.label))
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "接口 / JS 地址",
                style = searchTextStyle(12f, 16f, pal.label3)
            )
            Spacer(Modifier.height(4.dp))
            PopField(
                fUrl, { fUrl = it }, "https://…", pal,
                Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(16.dp))
            Row {
                PopGhostBtn(
                    "取消", pal, Modifier.weight(1f).height(48.dp)
                ) { onAction("srcCancel", "", "") }
                Spacer(Modifier.width(10.dp))
                PopPinkBtn(
                    "保存", Modifier.weight(1f)
                ) {
                    val name = fName.trim()
                    when {
                        name.isEmpty() -> Toast.makeText(
                            ctx, "请填写名称", Toast.LENGTH_SHORT
                        ).show()
                        fPlats.isEmpty() -> Toast.makeText(
                            ctx, "请至少选一个平台", Toast.LENGTH_SHORT
                        ).show()
                        else -> {
                            val arr = JSONArray()
                            for ((v, _) in platOpts) {
                                if (v in fPlats) arr.put(v)
                            }
                            val payload = JSONObject()
                                .put("name", name)
                                .put("url", fUrl.trim())
                                .put("plats", arr)
                                .toString()
                            onAction("srcSave", payload, "")
                        }
                    }
                }
            }
        }
        }
    }
}

/** 发现新版本（独立小卡：最大宽 340、内距 20/16、文案居中） */
@Composable
private fun UpdatePopup(
    pal: SetPal, onAction: (String, String, String) -> Unit
) {
    val st = NativeSetStore
    PopMask(dismissible = false, onDismiss = {}) {
        Column(
            Modifier.widthIn(max = 340.dp).fillMaxWidth()
                .clip(RoundedCornerShape(12.dp)).background(pal.card)
                .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "发现新版本", textAlign = TextAlign.Center,
                style = searchTextStyle(16f, 21.14f, pal.label)
                    .copy(fontWeight = FontWeight(600))
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "新版本 ${st.popUpdVer} 已发布，是否立即下载？",
                textAlign = TextAlign.Center,
                style = searchTextStyle(14f, 22.4f, pal.label2)
            )
            Spacer(Modifier.height(18.dp))
            Row {
                PopGhostBtn(
                    "取消", pal, Modifier.weight(1f)
                ) { onAction("updCancel", "", "") }
                Spacer(Modifier.width(10.dp))
                PopPinkBtn(
                    "下载", Modifier.weight(1f), height = 45.dp
                ) { onAction("updGo", "", "") }
            }
        }
    }
}

/** 日志查看器（cheng 2026-12-04 定：脚本日志并入后台日志，统一叫「日志」）：
 * 分段 全部/关键行/脚本行——全部/关键行是引擎日志（网页过滤后推送），
 * 脚本行是网页清洗后的脚本分段行（显示规矩仍由网页 cleanScriptLogLines 单源，
 * 行首时间戳灰显同旧脚本日志）；显示行统一经 popBgLines 推送、按 seg 切换。
 * 复制全部跟随页签所属的那份日志、永远给原文：壳直读对应文件尾 600 行，
 * 反馈照网页规矩——按钮变「已复制」3 秒回弹、期间禁用 */
@Composable
private fun LogPopup(
    pal: SetPal, maxH: Dp,
    onAction: (String, String, String) -> Unit
) {
    val st = NativeSetStore
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            kotlinx.coroutines.delay(3000)
            copied = false
        }
    }
    var segOpt by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(st.popBgSeg) { segOpt = null }
    val seg = segOpt ?: st.popBgSeg
    val isScript = seg == "script"
    val lines = st.popBgLines
    val listState = rememberLazyListState()
    LaunchedEffect(lines.size, seg) {
        if (!isScript && lines.isNotEmpty()) {
            listState.scrollToItem(lines.size - 1)
        }
    }
    PopMask(dismissible = false, onDismiss = {}) {
        LxCard(
            pal, "日志", maxH,
            onClose = { onAction("bgClose", "", "") },
            foot = {
                PopGhostBtn(
                    if (copied) "已复制" else "复制全部", pal,
                    Modifier.weight(1f), enabled = !copied
                ) {
                    val text = try {
                        val f = java.io.File(
                            ctx.filesDir,
                            if (isScript) "lx_script.log" else "lx_engine.log"
                        )
                        if (f.exists()) {
                            f.readLines(Charsets.UTF_8)
                                .takeLast(600).joinToString("\n")
                        } else ""
                    } catch (_: Exception) {
                        ""
                    }
                    clipboard.setText(AnnotatedString(text))
                    copied = true
                }
                Spacer(Modifier.width(10.dp))
                PopGhostBtn(
                    "关闭", pal, Modifier.weight(1f)
                ) { onAction("bgClose", "", "") }
            }
        ) {
            Box(
                Modifier.padding(
                    start = 14.dp, end = 14.dp, top = 10.dp
                )
            ) {
                PopSeg(
                    listOf(
                        "all" to "全部", "key" to "关键行",
                        "script" to "脚本行"
                    ),
                    seg, pal
                ) { v ->
                    segOpt = v
                    onAction("bgSeg", v, "")
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.padding(
                    start = 14.dp, end = 14.dp, top = 10.dp, bottom = 10.dp
                )
            ) {
                items(lines) { line ->
                    if (isScript) {
                        LxLogLine(line, pal)
                    } else {
                        Text(
                            line,
                            style = searchTextStyle(12f, 20.4f, pal.label)
                        )
                    }
                }
            }
        }
    }
}

/** 脚本日志行：段头的时间戳灰显（.lt #888），其余正文色 */
@Composable
private fun LxLogLine(line: String, pal: SetPal) {
    val ts = remember(line) {
        if (line.length > 9 &&
            line[2] == ':' && line[5] == ':' &&
            line[0].isDigit() && line[8] == ' '
        ) line.substring(0, 8) else ""
    }
    if (ts.isEmpty()) {
        Text(line, style = searchTextStyle(12f, 20.4f, pal.label))
    } else {
        Text(
            buildAnnotatedStringTs(ts, line.substring(9)),
            style = searchTextStyle(12f, 20.4f, pal.label)
        )
    }
}

private fun buildAnnotatedStringTs(
    ts: String, rest: String
): AnnotatedString {
    val b = androidx.compose.ui.text.AnnotatedString.Builder()
    b.pushStyle(
        androidx.compose.ui.text.SpanStyle(color = Color(0xFF888888))
    )
    b.append(ts)
    b.append(" ")
    b.pop()
    b.append(rest)
    return b.toAnnotatedString()
}
