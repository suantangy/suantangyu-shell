package com.suantangyu.player

// 二十二期：红心动效四套原生重画（cheng 定全部做、再修改）。
// 照网页 aqLikeFx 的位置/时序/配色搬：金鱼抱红心＋小红心上飘、
// 笨鸟左上滑入扇翅眨眼张嘴羽毛飘落、彩团五团爆开果冻回弹＋
// 彩纸、青蛙左侧吹泡泡眨眼瞟眼。只在点亮喜欢那一两秒跑一层
// Canvas，平时零开销；单组规则同网页，新触发先清旧组。
// 锚点取最后一次按下坐标（MainActivity.dispatchTouchEvent 记），
// 播放页与列表行红心都覆盖；歌单收藏不放（togglePlaylist 不触发）。

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

object NativeLikeFxStore {
    var kind by mutableStateOf("")
    var anchorX = 0f
    var anchorY = 0f
    var touchX = 0f
    var touchY = 0f
    var startMs by mutableLongStateOf(0L)
    var gen by mutableStateOf(0)

    // 红心按钮中心登记表：锚点固定在按钮中心，不跟手指飘
    // （照网页 getBoundingClientRect 中心，cheng 定固定）
    val anchors = HashMap<Int, Offset>()
    private var nextId = 1
    fun newAnchorId(): Int = nextId++
    // 按下时由红心自己报身份，锚点认准这颗，不再靠距离猜
    // （隐藏页红心位置重叠，猜会猜错行，高度飘）
    var pendingId = -1
    var pendingAt = 0L

    fun play() {
        val fx = NativeStorage.get("aq_like_fx") ?: "fish"
        if (fx == "off") return
        kind = if (fx in setOf("fish", "duck", "blobs", "frog2")) fx else "fish"
        val exact = if (System.currentTimeMillis() - pendingAt < 2000) anchors[pendingId] else null
        if (exact != null) {
            anchorX = exact.x
            anchorY = exact.y
            startMs = System.currentTimeMillis()
            gen++
            return
        }
        // 离按下点最近的红心中心当锚点；找不到才退回按下点
        var best: Offset? = null
        var bestD = Float.MAX_VALUE
        for (o in anchors.values) {
            val dx = o.x - touchX
            val dy = o.y - touchY
            val dd = dx * dx + dy * dy
            if (dd < bestD) { bestD = dd; best = o }
        }
        // 阈值收紧到约 40dp：各页红心都在登记表里（含隐藏页），
        // 阈值太宽会挑到相邻行/别页的红心，左右对、高度飘
        // （cheng 实测左右固定、高度不固定）
        if (best != null && bestD < 140f * 140f) {
            anchorX = best.x
            anchorY = best.y
        } else {
            anchorX = touchX
            anchorY = touchY
        }
        startMs = System.currentTimeMillis()
        gen++
    }
}

private fun easeOut(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return 1f - (1f - x) * (1f - x) * (1f - x)
}

private fun seg(t: Float, a: Float, b: Float): Float =
    ((t - a) / (b - a)).coerceIn(0f, 1f)

@Composable
fun NativeLikeFxLayer() {
    val st = NativeLikeFxStore
    if (st.kind.isEmpty()) return
    // 必须 remember：不记的话每次重组 now 都重置成当前时刻，
    // t 恒约 0，动效冻在第一帧（透明）根本看不见（-696 实锤）
    var now by remember(st.gen) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(st.gen) {
        val dur = when (st.kind) {
            "blobs" -> 1800L
            "fish" -> 1550L
            else -> 1680L
        }
        while (System.currentTimeMillis() - st.startMs < dur) {
            withFrameMillis { now = System.currentTimeMillis() }
        }
        if (st.gen == st.gen) st.kind = ""
    }
    val t = (now - st.startMs) / 1000f
    Canvas(Modifier.fillMaxSize()) {
        val d = density
        // 锚点是屏幕原始像素，Canvas 同坐标系；网页 px 按 dp 换算
        val cx = st.anchorX
        val cy = st.anchorY
        val flip = cx < (if (st.kind == "fish") 100f else 110f) * d
        translate(cx, cy) {
            scale(if (flip) -1f else 1f, 1f, Offset.Zero) {
                when (st.kind) {
                    "fish" -> drawFishFx(t, d)
                    "duck" -> drawDuckFx(t, d)
                    "blobs" -> drawBlobsFx(t, d)
                    "frog2" -> drawFrogFx(t, d)
                }
            }
        }
    }
}

private fun DrawScope.heart(cx: Float, cy: Float, size: Float, alpha: Float, rot: Float) {
    rotate(rot, Offset(cx, cy)) {
        val s = size / 64f
        val p = Path().apply {
            moveTo(cx, cy + 26f * s)
            cubicTo(cx - 22f * s, cy + 8f * s, cx - 28f * s, cy - 4f * s, cx - 28f * s, cy - 13f * s)
            cubicTo(cx - 28f * s, cy - 23f * s, cx - 20f * s, cy - 29f * s, cx - 12f * s, cy - 29f * s)
            cubicTo(cx - 6f * s, cy - 29f * s, cx - 2f * s, cy - 26f * s, cx, cy - 22f * s)
            cubicTo(cx + 2f * s, cy - 26f * s, cx + 6f * s, cy - 29f * s, cx + 12f * s, cy - 29f * s)
            cubicTo(cx + 20f * s, cy - 29f * s, cx + 28f * s, cy - 23f * s, cx + 28f * s, cy - 13f * s)
            cubicTo(cx + 28f * s, cy - 4f * s, cx + 22f * s, cy + 8f * s, cx, cy + 26f * s)
            close()
        }
        drawPath(
            p,
            Brush.verticalGradient(
                listOf(Color(0xFFFF5B74), Color(0xFFFA2D48)),
                cy - 29f * s, cy + 26f * s
            ),
            alpha = alpha
        )
        drawOval(
            Color.White.copy(alpha = 0.35f * alpha),
            Offset(cx - 20f * s, cy - 23f * s),
            Size(16f * s, 9f * s)
        )
    }
}

private fun DrawScope.gloss(cx: Float, cy: Float, rx: Float, ry: Float, alpha: Float) {
    drawOval(
        Brush.radialGradient(
            listOf(Color.White.copy(alpha = 0.5f * alpha), Color.White.copy(alpha = 0f)),
            Offset(cx, cy), rx
        ),
        Offset(cx - rx, cy - ry), Size(rx * 2, ry * 2)
    )
}

private fun DrawScope.drawFishFx(t: Float, d: Float) {
    val outA = if (t > 1.18f) 1f - seg(t, 1.18f, 1.48f) else 1f
    // 大红心：left -29 top -78 58px，pop .45s
    val pop = seg(t, 0f, 0.45f)
    val popScale = when {
        pop < 0.55f -> easeOut(pop / 0.55f) * 1.18f
        else -> 1.18f - easeOut((pop - 0.55f) / 0.45f) * 0.18f
    }
    val popRot = if (pop < 0.55f) -16f + easeOut(pop / 0.55f) * 19f
    else 3f - easeOut((pop - 0.55f) / 0.45f) * 3f
    heart(0f, -49f * d, 58f * d * popScale, outA, popRot)
    // 鱼：left -90 top -62 宽 104，rise .5s；bob .45s 起两次
    val rise = easeOut(seg(t, 0f, 0.5f))
    val bob = if (t in 0.45f..1.45f) {
        val ph = ((t - 0.45f) % 0.5f) / 0.5f
        -sin(ph * PI).toFloat() * 4f
    } else 0f
    val fx = -38f * d
    val fy = (-24.5f + (1f - rise) * 32f + bob) * d
    val u = 104f * d / 120f
    translate(fx, fy) {
        rotate((1f - rise) * -9f, Offset.Zero) {
            scale(1f, 1f, Offset.Zero) {
                // 尾巴 wag .34s 循环，绕 88% 50%
                val wag = sin(t / 0.34f * 2f * PI).toFloat() * 12f
                rotate(wag, Offset(-24f * u, 0f)) {
                    val tail = Path().apply {
                        moveTo(-24f * u, 0f)
                        lineTo(-47f * u, -20f * u)
                        quadraticBezierTo(-55f * u, 0f, -47f * u, 20f * u)
                        close()
                    }
                    drawPath(tail, Color(0xFFFF8A3D), alpha = outA)
                }
                val fin = Path().apply {
                    moveTo(-12f * u, -21f * u)
                    quadraticBezierTo(-2f * u, -36f * u, 12f * u, -24f * u)
                    quadraticBezierTo(-1f * u, -28f * u, -12f * u, -21f * u)
                    close()
                }
                drawPath(fin, Color(0xFFFF8A3D), alpha = outA)
                drawOval(
                    Brush.verticalGradient(
                        listOf(Color(0xFFFFB03A), Color(0xFFFF7A2F)),
                        -25f * u, 25f * u
                    ),
                    Offset(-31f * u, -25f * u), Size(62f * u, 50f * u), alpha = outA
                )
                drawOval(
                    Color(0xFFFFD9A8).copy(alpha = 0.85f * outA),
                    Offset(-15f * u, -3f * u), Size(40f * u, 26f * u)
                )
                gloss(-15f * u, -13f * u, 15f * u, 7.5f * u, outA)
                drawOval(
                    Color(0xFFFF6B81).copy(alpha = 0.55f * outA),
                    Offset(17.5f * u, 2.8f * u), Size(11f * u, 6.4f * u)
                )
                // 眼 blink 3.6s
                val blinkPh = (t % 3.6f) / 3.6f
                val eyeSy = if (blinkPh in 0.91f..1f) 0.12f else 1f
                scale(1f, eyeSy, Offset(14f * u, -7f * u)) {
                    drawCircle(Color.White, 7.2f * u, Offset(14f * u, -7f * u), alpha = outA)
                    drawCircle(Color(0xFF33302C), 3.7f * u, Offset(16f * u, -6.5f * u), alpha = outA)
                    drawCircle(Color.White, 1.4f * u, Offset(17.6f * u, -8.6f * u), alpha = outA)
                }
                drawArc(
                    Color(0xFFA03D0D), 20f, 110f, false,
                    Offset(22f * u, -3f * u), Size(10f * u, 8f * u),
                    alpha = outA, style = Stroke(2.2f * u, cap = StrokeCap.Round)
                )
            }
        }
    }
    // 小红心上飘
    val dx = floatArrayOf(-42f, -24f, -7f, 11f, 27f, 44f)
    val rot = floatArrayOf(-16f, -8f, 5f, 13f, 21f, -11f)
    val sz = floatArrayOf(11f, 15f, 12f, 17f, 13f, 15f)
    val dl = floatArrayOf(.30f, .37f, .33f, .43f, .39f, .47f)
    for (i in 0 until 6) {
        val dur = 0.8f + (i % 3) * 0.09f
        val p = seg(t, dl[i], dl[i] + dur)
        if (p <= 0f || p >= 1f) continue
        val e = easeOut(p)
        val a = (if (p < 0.18f) p / 0.18f else 1f - seg(p, 0.7f, 1f)) * outA
        val sc = 0.5f + e * 0.5f
        heart(
            dx[i] * e * d, (-52f - 88f * e) * d,
            sz[i] * d * sc, a, rot[i] * e
        )
    }
}

private fun DrawScope.drawDuckFx(t: Float, d: Float) {
    // 鸟：left -108 top -64 宽 104，duckin 1.6s
    val p = t / 1.6f
    val (ox, oy, rot, alpha) = when {
        p < 0.24f -> {
            val e = easeOut(p / 0.24f)
            listOf(-26f + e * 28f, -45f + e * 48.5f, -8f + e * 9.2f, seg(p, 0f, 0.12f))
        }
        p < 0.34f -> {
            val e = easeOut((p - 0.24f) / 0.10f)
            listOf(2f - e * 2f, 3.5f - e * 3.5f, 1.2f - e * 1.2f, 1f)
        }
        p < 0.80f -> listOf(0f, 0f, 0f, 1f)
        else -> {
            val e = easeOut((p - 0.80f) / 0.20f)
            listOf(-10f * e, -17f * e, -2f * e, 1f - e)
        }
    }
    val u = 104f * d / 110f
    translate((-56f + ox) * d, (-16.7f + oy) * d) {
        rotate(rot, Offset.Zero) {
            // 翅膀 flap 三下
            val flap = when {
                p < 0.05f -> p / 0.05f * 20f
                p < 0.10f -> 20f - (p - 0.05f) / 0.05f * 27f
                p < 0.15f -> -7f + (p - 0.10f) / 0.05f * 27f
                p < 0.20f -> 20f - (p - 0.15f) / 0.05f * 27f
                p < 0.26f -> -7f + (p - 0.20f) / 0.06f * 20f
                p < 0.34f -> 13f - (p - 0.26f) / 0.08f * 13f
                else -> 0f
            }
            rotate(flap, Offset(-36f * u, -12f * u)) {
                rotate(17f, Offset(-36f * u, 8f * u)) {
                    drawOval(
                        Color(0xFFF5C133), Offset(-44f * u, -7.5f * u),
                        Size(16f * u, 31f * u), alpha = alpha
                    )
                }
            }
            rotate(-flap, Offset(36f * u, -12f * u)) {
                rotate(-17f, Offset(36f * u, 8f * u)) {
                    drawOval(
                        Color(0xFFF5C133), Offset(28f * u, -7.5f * u),
                        Size(16f * u, 31f * u), alpha = alpha
                    )
                }
            }
            drawCircle(
                Brush.verticalGradient(
                    listOf(Color(0xFFFFE066), Color(0xFFFFCF3D)),
                    -28f * u, 40f * u
                ),
                34f * u, Offset(0f, 6f * u), alpha = alpha
            )
            drawOval(
                Color(0xFFFFE98F), Offset(-18f * u, 20.5f * u),
                Size(36f * u, 19f * u), alpha = alpha
            )
            gloss(-15f * u, -13f * u, 14f * u, 7.5f * u, alpha)
            // 呆毛弹
            val tuft = when {
                p < 0.24f -> 0f
                p < 0.32f -> -(p - 0.24f) / 0.08f * 6f
                p < 0.42f -> -6f + (p - 0.32f) / 0.10f * 10f
                p < 0.54f -> 4f - (p - 0.42f) / 0.12f * 4f
                else -> 0f
            }
            rotate(tuft, Offset(1f * u, -23f * u)) {
                val tp = Path().apply {
                    moveTo(-6f * u, -26f * u)
                    quadraticBezierTo(-5f * u, -35f * u, 1f * u, -33.5f * u)
                    quadraticBezierTo(-1.5f * u, -29.5f * u, 0f, -26.5f * u)
                    quadraticBezierTo(3.5f * u, -32.5f * u, 7f * u, -30f * u)
                    quadraticBezierTo(3f * u, -25f * u, 1.5f * u, -23f * u)
                }
                drawPath(
                    tp, Color(0xFFFFCF3D), alpha = alpha,
                    style = Stroke(3.2f * u, cap = StrokeCap.Round)
                )
            }
            // 眼眨
            val eyeSy = if (p in 0.43f..0.51f) {
                if (p < 0.47f) 1f - (p - 0.43f) / 0.04f * 0.88f
                else 0.12f + (p - 0.47f) / 0.04f * 0.88f
            } else 1f
            scale(1f, eyeSy, Offset(0f, 0f)) {
                drawCircle(Color(0xFF3A2C22), 3.9f * u, Offset(-12f * u, 0f), alpha = alpha)
                drawCircle(Color(0xFF3A2C22), 3.9f * u, Offset(12f * u, 0f), alpha = alpha)
                drawCircle(Color.White, 1.3f * u, Offset(-10.7f * u, -1.3f * u), alpha = alpha)
                drawCircle(Color.White, 1.3f * u, Offset(13.3f * u, -1.3f * u), alpha = alpha)
            }
            // 嘴：上喙固定，下喙张合两下
            drawOval(
                Color(0xFFFF9F2E), Offset(-8.8f * u, 3.7f * u),
                Size(17.6f * u, 9.6f * u), alpha = alpha
            )
            val quack = when {
                p in 0.50f..0.62f -> seg(p, 0.50f, 0.56f) * 1.9f
                p in 0.62f..0.74f -> (1f - seg(p, 0.62f, 0.68f)) * 1.9f
                p in 0.74f..0.84f -> seg(p, 0.74f, 0.78f) * 1.9f
                p in 0.84f..0.90f -> (1f - seg(p, 0.84f, 0.90f)) * 1.9f
                else -> 0f
            }
            drawOval(
                Color(0xFFFF8A1E), Offset(-6.6f * u, (9.4f + quack) * u),
                Size(13.2f * u, 6.8f * u), alpha = alpha
            )
            drawOval(
                Color(0xFFFFB3C2).copy(alpha = 0.75f * alpha),
                Offset(-26.9f * u, 5.8f * u), Size(10.8f * u, 6.4f * u)
            )
            drawOval(
                Color(0xFFFFB3C2).copy(alpha = 0.75f * alpha),
                Offset(16.1f * u, 5.8f * u), Size(10.8f * u, 6.4f * u)
            )
        }
    }
    // 羽毛三根飘落
    val ft = arrayOf(
        floatArrayOf(-76f, 2f, 11f, -24f, 30f, -38f, .55f),
        floatArrayOf(-64f, 8f, 9f, -36f, 22f, 30f, .78f),
        floatArrayOf(-84f, -4f, 8f, -14f, 36f, -18f, 1f)
    )
    for (f in ft) {
        val fp = seg(t, f[6], f[6] + 1.05f)
        if (fp <= 0f || fp >= 1f) continue
        val a = if (fp < 0.14f) fp / 0.14f * 0.95f else 0.95f * (1f - seg(fp, 0.6f, 1f))
        val e = easeOut(fp)
        val cx = (f[0] + f[3] * e) * d
        val cy = (f[1] + f[4] * e) * d
        rotate(f[5] * e, Offset(cx, cy)) {
            val w = f[2] * d
            val h = w * 1.2f
            val fp2 = Path().apply {
                moveTo(cx, cy - h / 2)
                cubicTo(cx + w * 0.55f, cy - h * 0.3f, cx + w * 0.5f, cy + h * 0.2f, cx, cy + h / 2)
                cubicTo(cx - w * 0.5f, cy + h * 0.2f, cx - w * 0.55f, cy - h * 0.3f, cx, cy - h / 2)
                close()
            }
            drawPath(fp2, Color.White, alpha = a)
            drawLine(
                Color(0xFFDDD5C2), Offset(cx, cy - h * 0.42f),
                Offset(cx, cy + h * 0.42f), 1f * d, alpha = a
            )
        }
    }
}

private fun DrawScope.blobFace(kind: Int, cx: Float, cy: Float, r: Float, alpha: Float, blink: Float) {
    val u = r / 18.5f
    val dark = Color(0xFF33302C)
    fun eyes(ey: Float, er: Float, color: Color) {
        scale(1f, blink, Offset(cx, cy + ey * u)) {
            drawCircle(color, er * u, Offset(cx - 6.5f * u, cy + ey * u), alpha = alpha)
            drawCircle(color, er * u, Offset(cx + 6.5f * u, cy + ey * u), alpha = alpha)
        }
    }
    when (kind) {
        0 -> { // wow 粉
            eyes(-3.5f, 3f, dark)
            drawCircle(Color.White, 1.2f * u, Offset(cx - 5.6f * u, cy - 4.6f * u), alpha = alpha)
            drawCircle(Color.White, 1.2f * u, Offset(cx + 7.4f * u, cy - 4.6f * u), alpha = alpha)
            drawArc(
                Color(0xFFA03D5C), 200f, 140f, false,
                Offset(cx - 4.5f * u, cy + 3.5f * u), Size(9f * u, 6f * u),
                alpha = alpha, style = Stroke(1.8f * u, cap = StrokeCap.Round)
            )
            drawOval(Color(0xFFFF8FA8).copy(alpha = .7f * alpha), Offset(cx - 14.6f * u, cy + .4f * u), Size(6.4f * u, 4.2f * u))
            drawOval(Color(0xFFFF8FA8).copy(alpha = .7f * alpha), Offset(cx + 8.2f * u, cy + .4f * u), Size(6.4f * u, 4.2f * u))
        }
        1 -> { // oh 黄
            eyes(-3.5f, 2.1f, dark)
            drawCircle(Color(0xFF8A5A13), 3.4f * u, Offset(cx, cy + 5f * u), alpha = alpha)
            drawOval(Color(0xFFFF9FB2).copy(alpha = .55f * alpha), Offset(cx - 14f * u, cy + .5f * u), Size(6f * u, 4f * u))
            drawOval(Color(0xFFFF9FB2).copy(alpha = .55f * alpha), Offset(cx + 8f * u, cy + .5f * u), Size(6f * u, 4f * u))
        }
        2 -> { // grin 红
            eyes(-3f, 2.1f, dark)
            val m = Path().apply {
                moveTo(cx - 7.5f * u, cy + 2.5f * u)
                quadraticBezierTo(cx, cy + 10.5f * u, cx + 7.5f * u, cy + 2.5f * u)
                quadraticBezierTo(cx, cy + 6f * u, cx - 7.5f * u, cy + 2.5f * u)
                close()
            }
            drawPath(m, Color(0xFF7A2E1D), alpha = alpha)
            val teeth = Path().apply {
                moveTo(cx - 5.5f * u, cy + 3.6f * u)
                quadraticBezierTo(cx, cy + 6.4f * u, cx + 5.5f * u, cy + 3.6f * u)
                lineTo(cx + 4f * u, cy + 6.2f * u)
                quadraticBezierTo(cx, cy + 7.6f * u, cx - 4f * u, cy + 6.2f * u)
                close()
            }
            drawPath(teeth, Color.White, alpha = alpha)
        }
        3 -> { // happy 蓝，弯眼咧嘴
            drawArc(
                Color(0xFF20344D), 200f, 140f, false,
                Offset(cx - 9.2f * u, cy - 5.5f * u), Size(5.4f * u, 6f * u),
                alpha = alpha, style = Stroke(2f * u, cap = StrokeCap.Round)
            )
            drawArc(
                Color(0xFF20344D), 200f, 140f, false,
                Offset(cx + 3.8f * u, cy - 5.5f * u), Size(5.4f * u, 6f * u),
                alpha = alpha, style = Stroke(2f * u, cap = StrokeCap.Round)
            )
            val m = Path().apply {
                moveTo(cx - 6f * u, cy + 2.5f * u)
                quadraticBezierTo(cx, cy + 8.5f * u, cx + 6f * u, cy + 2.5f * u)
                quadraticBezierTo(cx, cy + 5.4f * u, cx - 6f * u, cy + 2.5f * u)
                close()
            }
            drawPath(m, Color(0xFF20344D), alpha = alpha)
            drawOval(Color(0xFF7EC3FF).copy(alpha = .6f * alpha), Offset(cx - 14f * u, cy + .5f * u), Size(6f * u, 4f * u))
            drawOval(Color(0xFF7EC3FF).copy(alpha = .6f * alpha), Offset(cx + 8f * u, cy + .5f * u), Size(6f * u, 4f * u))
        }
        else -> { // calm 绿，带叶
            eyes(-3f, 2f, Color(0xFF1E4626))
            drawArc(
                Color(0xFF1E4626), 30f, 120f, false,
                Offset(cx - 4f * u, cy + 1.5f * u), Size(8f * u, 6f * u),
                alpha = alpha, style = Stroke(1.8f * u, cap = StrokeCap.Round)
            )
            val leaf = Path().apply {
                moveTo(cx, cy - 17.2f * u)
                quadraticBezierTo(cx + 1.5f * u, cy - 21.5f * u, cx + 5.5f * u, cy - 20.8f * u)
                quadraticBezierTo(cx + 4.8f * u, cy - 17f * u, cx + 1.5f * u, cy - 16.4f * u)
                quadraticBezierTo(cx - 0.2f * u, cy - 16.6f * u, cx, cy - 17.2f * u)
                close()
            }
            drawPath(leaf, Color(0xFF3FAF54), alpha = alpha)
        }
    }
}

private fun DrawScope.drawBlobsFx(t: Float, d: Float) {
    val bl = arrayOf(
        floatArrayOf(-64f, -64f, 37f, 0f),
        floatArrayOf(-96f, -32f, 31f, .06f),
        floatArrayOf(-32f, -96f, 31f, .10f),
        floatArrayOf(-106f, -80f, 28f, .14f),
        floatArrayOf(-28f, -38f, 27f, .18f)
    )
    val colors = listOf(
        Color(0xFFFF7AD9), Color(0xFFFFC93C), Color(0xFFFF5A5A),
        Color(0xFF4DABFF), Color(0xFF51CF66)
    )
    for (i in bl.indices) {
        val b = bl[i]
        val p = seg(t, b[3], b[3] + 1.55f)
        if (p <= 0f || p >= 1f) continue
        val e = easeOut(p)
        val over = when {
            p < 0.52f -> easeOut(p / 0.52f) * 1.06f
            p < 0.74f -> 1.06f - easeOut((p - 0.52f) / 0.22f) * 0.06f
            else -> 1f + easeOut((p - 0.74f) / 0.26f) * 0.03f
        }
        val cx = b[0] * over * d
        val cy = (b[1] * over - if (p > 0.74f) (p - 0.74f) / 0.26f * 5f else 0f) * d
        val sc = when {
            p < 0.52f -> 0.3f + easeOut(p / 0.52f) * 0.77f
            p < 0.74f -> 1.07f - easeOut((p - 0.52f) / 0.22f) * 0.07f
            else -> 1f - easeOut((p - 0.74f) / 0.26f) * 0.04f
        }
        val alpha = if (p < 0.16f) p / 0.16f else 1f - seg(p, 0.8f, 1f)
        // 果冻 jelly
        val (jx, jy) = when {
            p < 0.14f -> Pair(1.16f - p / 0.14f * 0.26f, 0.8f + p / 0.14f * 0.33f)
            p < 0.30f -> Pair(0.9f + (p - 0.14f) / 0.16f * 0.15f, 1.13f - (p - 0.14f) / 0.16f * 0.19f)
            p < 0.46f -> Pair(1.05f - (p - 0.30f) / 0.16f * 0.08f, 0.94f + (p - 0.30f) / 0.16f * 0.10f)
            p < 0.60f -> Pair(0.97f + (p - 0.46f) / 0.14f * 0.04f, 1.04f - (p - 0.46f) / 0.14f * 0.05f)
            else -> Pair(1f, 1f)
        }
        val r = b[2] / 2f * d * sc
        scale(jx, jy, Offset(cx, cy + r * 0.76f)) {
            drawCircle(colors[i], r, Offset(cx, cy), alpha = alpha)
            gloss(cx - r * 0.38f, cy - r * 0.49f, r * 0.46f, r * 0.26f, alpha)
            val blink = if (p in 0.57f..0.69f) {
                if (p < 0.63f) 1f - (p - 0.57f) / 0.06f * 0.9f
                else 0.1f + (p - 0.63f) / 0.06f * 0.9f
            } else 1f
            blobFace(i, cx, cy, r, alpha, blink)
        }
    }
    val cf = arrayOf(
        floatArrayOf(-118f, -52f), floatArrayOf(-84f, -108f),
        floatArrayOf(-128f, -104f), floatArrayOf(-52f, -124f),
        floatArrayOf(-108f, -16f), floatArrayOf(-44f, -70f),
        floatArrayOf(-132f, -66f), floatArrayOf(-70f, -34f)
    )
    val cfColors = listOf(
        Color(0xFFFF5A5A), Color(0xFFFFC93C), Color(0xFFFF7AD9),
        Color(0xFF4DABFF), Color(0xFF51CF66), Color(0xFFB197FC),
        Color(0xFFFFA940), Color(0xFF22C1C3)
    )
    for (i in cf.indices) {
        val p = seg(t, 0.08f + i * 0.035f, 0.08f + i * 0.035f + 1.05f)
        if (p <= 0f || p >= 1f) continue
        val e = easeOut(p)
        val a = if (p < 0.22f) p / 0.22f * 0.95f else 0.95f * (1f - seg(p, 0.65f, 1f))
        val cs = (5f + (i % 3) * 1.5f) * d * (0.4f + e * 0.6f)
        drawRoundRect(
            cfColors[i],
            Offset(cf[i][0] * e * d - cs / 2, cf[i][1] * e * d - cs / 2),
            Size(cs, cs), CornerRadius(cs / 2, cs / 2), alpha = a
        )
    }
}

private fun DrawScope.drawFrogFx(t: Float, d: Float) {
    val p = t / 1.5f
    val (ox, alpha) = when {
        p < 0.24f -> Pair(-20f + easeOut(p / 0.24f) * 20f, seg(p, 0f, 0.24f))
        p < 0.78f -> Pair(0f, 1f)
        else -> Pair(-6f * easeOut((p - 0.78f) / 0.22f), 1f - seg(p, 0.78f, 1f))
    }
    // puff 鼓头
    val (px, py) = when {
        p < 0.22f -> Pair(1f, 1f)
        p < 0.30f -> Pair(1f + (p - 0.22f) / 0.08f * 0.055f, 1f - (p - 0.22f) / 0.08f * 0.05f)
        p < 0.38f -> Pair(1.055f - (p - 0.30f) / 0.08f * 0.055f, 0.95f + (p - 0.30f) / 0.08f * 0.05f)
        p < 0.52f -> Pair(1f, 1f)
        p < 0.59f -> Pair(1f + (p - 0.52f) / 0.07f * 0.032f, 1f - (p - 0.52f) / 0.07f * 0.028f)
        p < 0.67f -> Pair(1.032f - (p - 0.59f) / 0.08f * 0.032f, 0.972f + (p - 0.59f) / 0.08f * 0.028f)
        else -> Pair(1f, 1f)
    }
    val u = 110f * d / 112f
    translate((-49f + ox) * d, -15.7f * d) {
        scale(px, py, Offset(0f, 28f * u)) {
            val grad = Brush.verticalGradient(
                listOf(Color(0xFF6FD67E), Color(0xFF3FAF54)),
                -40f * u, 28f * u
            )
            drawCircle(grad, 13.5f * u, Offset(-20f * u, -18f * u), alpha = alpha)
            drawCircle(grad, 13.5f * u, Offset(20f * u, -18f * u), alpha = alpha)
            drawOval(grad, Offset(-40f * u, -19f * u), Size(80f * u, 56f * u), alpha = alpha)
            gloss(-18f * u, -6f * u, 16f * u, 7f * u, alpha)
            // 眼眨＋瞳孔瞟
            val eyeSy = if (p in 0.34f..0.46f) {
                if (p < 0.40f) 1f - (p - 0.34f) / 0.06f * 0.88f
                else 0.12f + (p - 0.40f) / 0.06f * 0.88f
            } else 1f
            val glance = when {
                p < 0.56f -> Pair(0f, 0f)
                p < 0.64f -> Pair(-2.2f * seg(p, 0.56f, 0.64f), -1.5f * seg(p, 0.56f, 0.64f))
                p < 0.80f -> Pair(-2.2f, -1.5f)
                p < 0.90f -> Pair(-2.2f * (1f - seg(p, 0.80f, 0.90f)), -1.5f * (1f - seg(p, 0.80f, 0.90f)))
                else -> Pair(0f, 0f)
            }
            scale(1f, eyeSy, Offset(0f, -19f * u)) {
                drawCircle(Color.White, 8.2f * u, Offset(-20f * u, -19f * u), alpha = alpha)
                drawCircle(Color.White, 8.2f * u, Offset(20f * u, -19f * u), alpha = alpha)
                drawCircle(
                    Color(0xFF2C2C2E), 4f * u,
                    Offset((-18.5f + glance.first) * u, (-18f + glance.second) * u), alpha = alpha
                )
                drawCircle(
                    Color(0xFF2C2C2E), 4f * u,
                    Offset((21.5f + glance.first) * u, (-18f + glance.second) * u), alpha = alpha
                )
                drawCircle(Color.White, 1.4f * u, Offset((-17f + glance.first) * u, (-19.6f + glance.second) * u), alpha = alpha)
                drawCircle(Color.White, 1.4f * u, Offset((23f + glance.first) * u, (-19.6f + glance.second) * u), alpha = alpha)
            }
            drawOval(
                Color(0xFFFF9FB2).copy(alpha = 0.6f * alpha),
                Offset(-36f * u, 10.6f * u), Size(14f * u, 8.8f * u)
            )
            val mouth = Path().apply {
                moveTo(-25f * u, 9f * u)
                quadraticBezierTo(-9f * u, 20f * u, 9f * u, 14f * u)
            }
            drawPath(
                mouth, Color(0xFF1F7A35), alpha = alpha,
                style = Stroke(2.5f * u, cap = StrokeCap.Round)
            )
            drawCircle(Color(0xFF2E8F42), 4.6f * u, Offset(35f * u, 14f * u), alpha = alpha)
            drawCircle(Color(0xFF7ED491), 1.5f * u, Offset(33.8f * u, 12.8f * u), alpha = alpha)
        }
    }
    // 泡泡四颗
    val bb = arrayOf(
        floatArrayOf(-16f, -34f, 15f, .38f, -26f),
        floatArrayOf(-30f, -52f, 11f, .50f, -40f),
        floatArrayOf(-8f, -58f, 9f, .60f, -52f),
        floatArrayOf(-40f, -76f, 13f, .70f, -58f)
    )
    for (b in bb) {
        val bp = seg(t, b[3], b[3] + 1f)
        if (bp <= 0f || bp >= 1f) continue
        val e = easeOut(bp)
        val a = if (bp < 0.18f) bp / 0.18f else 1f - seg(bp, 0.7f, 1f)
        val cx = (b[0] + b[4] * e) * d
        val cy = (b[1] - 46f * e) * d
        val r = b[2] / 2f * d * (0.5f + e * 0.5f)
        drawCircle(Color(0xFFB2E2F8).copy(alpha = 0.30f * a), r, Offset(cx, cy))
        drawCircle(
            Color(0xFF8CCDF0).copy(alpha = 0.95f * a), r, Offset(cx, cy),
            style = Stroke(2.2f * d * r / (b[2] / 2f * d))
        )
        drawOval(
            Color.White.copy(alpha = 0.85f * a),
            Offset(cx - r * 0.55f, cy - r * 0.62f), Size(r * 0.6f, r * 0.38f)
        )
    }
}


/** 挂在红心图标上：登记它的窗口中心，动效锚点固定于此 */
@Composable
fun Modifier.likeFxAnchor(): Modifier {
    val id = remember { NativeLikeFxStore.newAnchorId() }
    DisposableEffect(id) {
        onDispose { NativeLikeFxStore.anchors.remove(id) }
    }
    return this.pointerInput(id) {
        awaitPointerEventScope {
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                if (ev.changes.any { it.pressed }) {
                    NativeLikeFxStore.pendingId = id
                    NativeLikeFxStore.pendingAt = System.currentTimeMillis()
                }
            }
        }
    }.onGloballyPositioned { c ->
        val pos = c.positionInWindow()
        NativeLikeFxStore.anchors[id] = Offset(
            pos.x + c.size.width / 2f,
            pos.y + c.size.height / 2f
        )
    }
}
