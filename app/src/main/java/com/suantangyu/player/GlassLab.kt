package com.suantangyu.player

// 玻璃实验页（路线一验证，2026-12-07 cheng 批准）：独立 Activity，与主 App 互不干扰。
// 主页内容与 Dock 同处一棵 Compose 树，Dock 玻璃用 Haze 同树采样（hazeSource/hazeChild），
// 不录图、不跨视图传位图。内容重量按主页仿制：大横幅卡＋横滑封面行＋带封面的列表行。
// 封面是本地程序生成的位图（无网络解码账，绘制/合成账与真封面同级）。
// 右上角浮层：帧间隔均值＋超 8.3ms 占比；「同树玻璃」开关关掉后 Dock 变普通半透明，
// 用来单独感受模糊本身的成本。

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import android.view.Choreographer
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeDefaults
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild
import dev.chrisbanes.haze.hazeSource
import kotlin.random.Random

class GlassLabActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cv = ComposeView(this)
        cv.setContent { GlassLabScreen() }
        setContentView(cv)
    }
}

private val labGlassStyle: HazeStyle = HazeDefaults.style(
    backgroundColor = Color(0xFFEDEDEF),
    tint = HazeTint(Color.White.copy(alpha = 0.55f)),
    blurRadius = 24.dp,
    noiseFactor = 0f,
)

private val labSongs = listOf(
    "晴天", "稻香", "夜曲", "青花瓷", "告白气球", "七里香", "简单爱", "东风破",
    "一路向北", "珊瑚海", "枫", "暗号", "搁浅", "退后", "白色风车", "菊花台",
    "千里之外", "听妈妈的话", "本草纲目", "龙卷风", "爱在西元前", "双截棍", "以父之名", "止战之殇",
)

private fun makeCover(seed: Int, w: Int, h: Int): ImageBitmap {
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val rnd = Random(seed * 7919 + 13)
    val hue1 = rnd.nextInt(360).toFloat()
    val hue2 = (hue1 + 40 + rnd.nextInt(80)) % 360f
    val col1 = android.graphics.Color.HSVToColor(floatArrayOf(hue1, 0.55f, 0.85f))
    val col2 = android.graphics.Color.HSVToColor(floatArrayOf(hue2, 0.65f, 0.6f))
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), col1, col2, Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
    paint.shader = null
    repeat(5) {
        paint.color = android.graphics.Color.argb(50, 255, 255, 255)
        val r = (0.08f + rnd.nextFloat() * 0.22f) * w
        c.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h, r, paint)
    }
    paint.color = android.graphics.Color.argb(210, 255, 255, 255)
    paint.textSize = h * 0.38f
    paint.textAlign = Paint.Align.CENTER
    c.drawText("♪", w / 2f, h * 0.64f, paint)
    return bmp.asImageBitmap()
}

private class LabFrameStats {
    var avgIntervalMs by mutableStateOf(0f)
    var overPct by mutableStateOf(0f)
    private var lastNanos = 0L
    private var frames = 0
    private var sumMs = 0.0
    private var over = 0
    private val choreographer = Choreographer.getInstance()
    private val callback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (lastNanos != 0L) {
                val ms = (frameTimeNanos - lastNanos) / 1_000_000.0
                if (ms < 250) {
                    frames++
                    sumMs += ms
                    if (ms > 8.35) over++
                    if (frames >= 30) {
                        avgIntervalMs = (sumMs / frames).toFloat()
                        overPct = over * 100f / frames
                        frames = 0
                        sumMs = 0.0
                        over = 0
                    }
                }
            }
            lastNanos = frameTimeNanos
            choreographer.postFrameCallback(this)
        }
    }

    fun start() {
        lastNanos = 0L
        choreographer.postFrameCallback(callback)
    }

    fun stop() {
        choreographer.removeFrameCallback(callback)
    }
}

@Composable
private fun GlassLabScreen() {
    val hazeState = remember { HazeState() }
    var glassOn by remember { mutableStateOf(true) }
    val stats = remember { LabFrameStats() }
    DisposableEffect(Unit) {
        stats.start()
        onDispose { stats.stop() }
    }
    val covers = remember { (0 until 18).map { makeCover(100 + it, 480, 480) } }
    val banner = remember { makeCover(7, 960, 480) }

    Box(Modifier.fillMaxSize().background(Color(0xFFF2F2F5))) {
        LazyColumn(
            Modifier.fillMaxSize().hazeSource(hazeState),
            contentPadding = PaddingValues(bottom = 180.dp),
        ) {
            item {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 52.dp, bottom = 10.dp)) {
                    Text("首页", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1A1C))
                    Text("早上好，今天想听点什么", fontSize = 13.sp, color = Color(0xFF8A8A8E))
                }
            }
            item {
                Box(
                    Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(168.dp)
                        .clip(RoundedCornerShape(16.dp)),
                ) {
                    Image(banner, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
            item { LabSectionTitle("推荐歌单") }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(covers.take(6)) { bmp ->
                        Column {
                            Image(
                                bmp, null, Modifier.size(112.dp).clip(RoundedCornerShape(12.dp)),
                                contentScale = ContentScale.Crop,
                            )
                            Text(
                                "每日推荐", fontSize = 12.sp, color = Color(0xFF3A3A3E),
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    }
                }
            }
            item { LabSectionTitle("热门单曲") }
            items(labSongs) { title ->
                val bmp = covers[(title.hashCode() and 0x7fffffff) % covers.size]
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(
                        bmp, null, Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)),
                        contentScale = ContentScale.Crop,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, fontSize = 15.sp, color = Color(0xFF1A1A1C), maxLines = 1)
                        Text(
                            "实验歌手 · 实验专辑", fontSize = 12.sp, color = Color(0xFF8A8A8E),
                            maxLines = 1, modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    Text("04:12", fontSize = 12.sp, color = Color(0xFFB0B0B5))
                }
            }
            item { LabSectionTitle("新歌速递") }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(covers.drop(6).take(6)) { bmp ->
                        Column {
                            Image(
                                bmp, null, Modifier.size(96.dp).clip(RoundedCornerShape(12.dp)),
                                contentScale = ContentScale.Crop,
                            )
                            Text(
                                "新歌推荐", fontSize = 12.sp, color = Color(0xFF3A3A3E),
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    }
                }
            }
        }

        Column(
            Modifier.align(Alignment.TopEnd).padding(top = 44.dp, end = 12.dp),
            horizontalAlignment = Alignment.End,
        ) {
            Box(
                Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xB3000000))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    "帧间隔 ${"%.1f".format(stats.avgIntervalMs)} ms · 超预算 ${stats.overPct.toInt()}%",
                    color = Color.White, fontSize = 12.sp,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 8.dp).clip(RoundedCornerShape(10.dp))
                    .background(Color(0xB3000000)).padding(start = 10.dp, end = 4.dp),
            ) {
                Text("同树玻璃", color = Color.White, fontSize = 12.sp)
                Switch(checked = glassOn, onCheckedChange = { glassOn = it })
            }
        }

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .padding(horizontal = 12.dp).padding(bottom = 10.dp),
        ) {
            LabBar(hazeState, glassOn) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        covers[3], null, Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Crop,
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("晴天", fontSize = 14.sp, color = Color(0xFF1A1A1C), maxLines = 1)
                        Text("实验歌手", fontSize = 12.sp, color = Color(0xFF8A8A8E), maxLines = 1)
                    }
                    LabPlayButton()
                    Spacer(Modifier.width(14.dp))
                    LabNextButton()
                }
            }
            Spacer(Modifier.height(4.dp))
            LabBar(hazeState, glassOn) {
                Row(Modifier.fillMaxWidth()) {
                    listOf("主页", "搜索", "资料库", "设置").forEachIndexed { idx, label ->
                        Column(
                            Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                Modifier.size(7.dp).clip(CircleShape)
                                    .background(if (idx == 0) Color(0xFFE8452C) else Color(0xFFC9C9CE)),
                            )
                            Text(
                                label, fontSize = 11.sp,
                                color = if (idx == 0) Color(0xFF1A1A1C) else Color(0xFF8A8A8E),
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LabSectionTitle(text: String) {
    Text(
        text, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1A1C),
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 12.dp),
    )
}

@Composable
private fun LabBar(hazeState: HazeState, glassOn: Boolean, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    Box(Modifier.fillMaxWidth().height(56.dp).clip(shape)) {
        if (glassOn) {
            // inputScale=None 是关键：Haze 默认 Auto 会把采样缩到 1/3、糊半径也乘 1/3，
            // 安卓上出来的糊度严重不足（第一版实验页的字透过 Dock 还能看清，就是它）。
            Box(
                Modifier.fillMaxSize().hazeChild(state = hazeState, style = labGlassStyle) {
                    inputScale = HazeInputScale.None
                },
            )
        } else {
            Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.85f)))
        }
        Box(
            Modifier.fillMaxSize().padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

@Composable
private fun LabPlayButton() {
    ComposeCanvas(Modifier.size(36.dp)) {
        drawCircle(color = Color(0xFF1A1A1C), style = Stroke(width = 1.5.dp.toPx()))
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension * 0.22f
        val path = Path().apply {
            moveTo(cx - r * 0.7f, cy - r)
            lineTo(cx - r * 0.7f, cy + r)
            lineTo(cx + r, cy)
            close()
        }
        drawPath(path, color = Color(0xFF1A1A1C), style = Fill)
    }
}

@Composable
private fun LabNextButton() {
    ComposeCanvas(Modifier.size(24.dp)) {
        val cy = size.height / 2f
        val r = size.minDimension * 0.30f
        val path = Path().apply {
            moveTo(size.width * 0.18f, cy - r)
            lineTo(size.width * 0.18f, cy + r)
            lineTo(size.width * 0.18f + r * 1.5f, cy)
            close()
        }
        drawPath(path, color = Color(0xFF1A1A1C), style = Fill)
        drawLine(
            color = Color(0xFF1A1A1C),
            start = Offset(size.width * 0.78f, cy - r),
            end = Offset(size.width * 0.78f, cy + r),
            strokeWidth = 2.dp.toPx(),
        )
    }
}
