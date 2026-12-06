package com.suantangyu.player

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp

/** 3.89.0：全 App 共用歌曲操作卡（播放/喜欢/下载）——搜索（3.88.7 首建）、
 * 主页热门、详情页三处长按共用一张。调用方打开时把三个动作以闭包交进来，
 * 卡内不关心来自哪一面。req 在关卡动画期间保留（visible 只管显隐）。 */
object NativeSongSheetStore {
    class Req(
        val liked: Boolean,
        val onPlay: () -> Unit,
        val onLike: () -> Unit,
        val onDownload: () -> Unit
    )

    var req by mutableStateOf<Req?>(null)
    var visible by mutableStateOf(false)

    fun show(
        liked: Boolean,
        onPlay: () -> Unit,
        onLike: () -> Unit,
        onDownload: () -> Unit
    ) {
        req = Req(liked, onPlay, onLike, onDownload)
        visible = true
    }

    fun close() {
        visible = false
    }

    // 真糊的第二层来源：总盖层在卡打开期间，把卡以下的内容（Dock/播放页/
    // 队列）录成的糊图层（MainActivity 盖层包一层录制，Dock 玻璃同配方）。
    // 第一层是当前页面自己的录制图层（详情 > 搜索 > 主页，DockBackdropSlice
    // 同优先级）。两层都无时回落 0.94 罩（3.88.7 的旧观感）
    var underLayer by mutableStateOf<GraphicsLayer?>(null)
    var underLeftPx by mutableStateOf(0)
    var underTopPx by mutableStateOf(0)
}

/** 网页 .sheet 的同构栈：遮罩 rgba(0,0,0,0.45) 淡入 .36s；卡 margin 12、
 * 底 16＋safe-b、圆角 18、边框 0.5 白 .55（暗 .12）；底色不是平涂——网页是
 * backdrop-filter saturate(200%) blur(48px) 糊住身后再压 rgba(255,255,255,
 * 0.94)（暗 44,44,46 0.94）。原生照此叠：页面糊图层切片 + 盖层自录糊图层
 * 切片 + 0.45 黑（网页遮罩在糊的采样之内，顺序等价）+ 0.94 罩。
 * 三钮各高 55、字 17 居中、发丝线分隔；滑 .45s cubic-bezier(0.32,0.72,0,1)。
 * 点钮先关卡再执行（网页 openSheet 的顺序）。 */
@Composable
fun NativeSongSheet() {
    val st = NativeSongSheetStore
    val dark = NativeDockStore.dark
    val pal = remember(dark) { SearchPal(dark) }
    val req = st.req
    val open = st.visible && req != null
    val ease = remember { CubicBezierEasing(0.32f, 0.72f, 0f, 1f) }
    val safeB = if (NativeHomeStore.safeBWeb > 0) {
        NativeHomeStore.safeBWeb
    } else {
        NativeHomeStore.safeBottomDp
    }
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = open,
            enter = fadeIn(tween(360)),
            exit = fadeOut(tween(360))
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { st.close() }
            )
        }
        AnimatedVisibility(
            visible = open,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(450, easing = ease)) { it } +
                fadeIn(tween(360)),
            exit = slideOutVertically(tween(450, easing = ease)) { it } +
                fadeOut(tween(360))
        ) {
            if (req != null) {
                Box(
                    Modifier.fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = (16 + safeB).dp)
                        .clip(RoundedCornerShape(18.dp))
                        .border(
                            0.5.dp,
                            if (dark) Color.White.copy(alpha = 0.12f)
                            else Color.White.copy(alpha = 0.55f),
                            RoundedCornerShape(18.dp)
                        )
                ) {
                    SongSheetFrost(dark, Modifier.matchParentSize())
                    Column(Modifier.fillMaxWidth()) {
                        SongSheetButton("播放", pal) {
                            st.close()
                            req.onPlay()
                        }
                        SearchHairline(pal)
                        SongSheetButton(if (req.liked) "取消喜欢" else "喜欢", pal) {
                            st.close()
                            req.onLike()
                        }
                        SearchHairline(pal)
                        SongSheetButton("下载", pal) {
                            st.close()
                            req.onDownload()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SongSheetFrost(dark: Boolean, modifier: Modifier) {
    var winPos by remember { mutableStateOf(Offset.Zero) }
    val (pageLayer, pageLeft, pageTop) = when {
        NativeDetailStore.blurActive() -> Triple(
            NativeDetailStore.detailLayer as GraphicsLayer?,
            NativeDetailStore.winLeftPx, NativeDetailStore.winTopPx
        )
        NativeSearchStore.blurActive() -> Triple(
            NativeSearchStore.searchLayer as GraphicsLayer?,
            NativeSearchStore.winLeftPx, NativeSearchStore.winTopPx
        )
        NativeLibStore.blurActive() -> Triple(
            NativeLibStore.libLayer as GraphicsLayer?,
            NativeLibStore.winLeftPx, NativeLibStore.winTopPx
        )
        NativeHomeStore.blurActive() -> Triple(
            NativeHomeStore.homeLayer as GraphicsLayer?,
            NativeHomeStore.rectLeftPx, NativeHomeStore.rectTopPx
        )
        else -> Triple(null as GraphicsLayer?, 0, 0)
    }
    // 3.108.35：pageLayer 里详情图层仍是半尺寸（scale 2），搜索/资料库/
    // 主页三支是 Dock 共用录图的别名、已降四分之一尺寸（scale 4），
    // 按图层本体分开取倍率；under 是歌曲卡自己的图层，不在此列
    val pageScale = if (pageLayer != null &&
        pageLayer === NativeDetailStore.detailLayer
    ) 2f else 4f
    val under = NativeSongSheetStore.underLayer
    val wash = if (dark) Color(44, 44, 46).copy(alpha = 0.94f)
    else Color.White.copy(alpha = 0.94f)
    Box(
        modifier
            .onGloballyPositioned { winPos = it.positionInWindow() }
            .drawWithContent {
                var any = false
                if (pageLayer != null && Build.VERSION.SDK_INT >= 31) {
                    translate(
                        left = (pageLeft - winPos.x),
                        top = (pageTop - winPos.y)
                    ) {
                        scale(pageScale, pageScale, Offset.Zero) { drawLayer(pageLayer) }
                    }
                    any = true
                }
                if (under != null && Build.VERSION.SDK_INT >= 31) {
                    translate(
                        left = (NativeSongSheetStore.underLeftPx - winPos.x),
                        top = (NativeSongSheetStore.underTopPx - winPos.y)
                    ) {
                        scale(2f, 2f, Offset.Zero) { drawLayer(under) }
                    }
                    any = true
                }
                // 网页里遮罩在卡的 backdrop 采样之内（先罩后糊）；糊是
                // 近似线性的，先糊后罩结果等价
                if (any) drawRect(Color.Black.copy(alpha = 0.45f), size = size)
                drawRect(wash, size = size)
            }
    )
}

@Composable
private fun SongSheetButton(
    label: String, pal: SearchPal, onClick: () -> Unit
) {
    Box(
        Modifier.fillMaxWidth().height(55.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, style = searchTextStyle(17f, 22.57f, pal.label))
    }
}
