package com.suantangyu.player

// 单树试点（路线一，cheng 2026-12-07 批准）：四个页签页＋标题行＋详情页＋Dock
// 同处一棵 Compose 树（同一个 ComposeView）。播放页/队列/歌曲卡/设置弹窗
// 仍留在总盖层视图（旧宿主），本文件不碰。
//
// 第二轮（3.108.42）：Dock 玻璃改走 Haze 同树采样——内容区挂 hazeSource、
// Dock 侧 hazeChild 直接采样身后内容，没有录图环节（第一轮只搬了树、
// 录图机制没换，cheng 裁定不够；实验室 3.108.39/40 已验此路满帧）。
// 旧共用录图 glassLayer 保留，仅供歌曲操作卡的玻璃底（各页只在操作卡
// 打开时才录底条，滚动逐帧录已退役）。
//
// 槽位显隐沿用旧独立视图的 INVISIBLE 语义：alpha 0＋吞触摸，组合不销毁，
// 滚动/输入状态不丢。显隐判定仍由 MainActivity 的 sync* 函数计算后写进
// 各 store 的 slotShown，本文件只读。

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

@Composable
fun ShellRoot(
    onHomeAction: (String, String) -> Unit,
    onSearchAction: (String, String, String) -> Unit,
    onLibAction: (String, String, String) -> Unit,
    onSetAction: (String, String, String) -> Unit,
    onDetailAction: (String, String) -> Unit,
    onDockTab: (String) -> Unit,
    onDockToggle: () -> Unit,
    onDockNext: () -> Unit,
    onDockOpenPlayer: () -> Unit,
    onDockQueue: () -> Unit,
    onGlassPublished: () -> Unit,
) {
    val hazeState = remember { HazeState() }
    SideEffect {
        if (NativeDockStore.hazeState !== hazeState) {
            NativeDockStore.hazeState = hazeState
        }
    }
    Box(Modifier.fillMaxSize()) {
        // 歌曲操作卡玻璃底的共用录图（配方不变：BlurEffect 75 Clamp＋
        // 饱和 1.85）——自第二轮起 Dock 不再吃这张图，只有操作卡用；
        // 各页也只在操作卡打开时才往里录底条
        val glassLayer = rememberGraphicsLayer()
        var glassFxSet by remember { mutableStateOf(false) }
        SideEffect {
            val firstPub = NativeDockStore.glassLayer !== glassLayer
            NativeDockStore.glassLayer = glassLayer
            if (!glassFxSet && Build.VERSION.SDK_INT >= 31) {
                glassFxSet = true
                try {
                    glassLayer.renderEffect = BlurEffect(
                        75f, 75f, TileMode.Clamp
                    )
                    val sat = 1.85f
                    glassLayer.colorFilter = ColorFilter.colorMatrix(
                        ColorMatrix(
                            floatArrayOf(
                                0.213f + 0.787f * sat, 0.715f - 0.715f * sat, 0.072f - 0.072f * sat, 0f, 0f,
                                0.213f - 0.213f * sat, 0.715f + 0.285f * sat, 0.072f - 0.072f * sat, 0f, 0f,
                                0.213f - 0.213f * sat, 0.715f - 0.715f * sat, 0.072f + 0.928f * sat, 0f, 0f,
                                0f, 0f, 0f, 1f, 0f
                            )
                        )
                    )
                } catch (_: Exception) {
                }
            }
            if (firstPub) onGlassPublished()
        }

        // 被 Dock 采样的内容区：四页签页＋标题行＋详情（Dock 本身不在内）
        Box(Modifier.fillMaxSize().hazeSource(hazeState)) {
            ShellSlot(shown = NativeHomeStore.slotShown) {
                // 主页槽位几何照旧视图的 LayoutParams：跟快照 rect 走，
                // 高截到窗口底（3.86.11：底边出屏会把视口垫到屏外）
                val hst = NativeHomeStore
                val density = LocalDensity.current
                val parentH = LocalContext.current.resources.displayMetrics.heightPixels
                val targetH = minOf(
                    hst.rectHeightPx,
                    (parentH - hst.rectTopPx).coerceAtLeast(0)
                )
                Box(
                    Modifier
                        .offset { IntOffset(hst.rectLeftPx, hst.rectTopPx) }
                        .size(
                            with(density) { hst.rectWidthPx.toDp() },
                            with(density) { targetH.toDp() }
                        )
                ) {
                    NativeHomeRoot(onAction = onHomeAction)
                }
            }
            ShellSlot(shown = NativeSearchStore.slotShown) {
                NativeSearchRoot(onAction = onSearchAction)
            }
            ShellSlot(shown = NativeLibStore.slotShown) {
                NativeLibRoot(onAction = onLibAction)
            }
            ShellSlot(shown = NativeSetStore.slotShown) {
                NativeSetRoot(onAction = onSetAction)
            }

            // 标题行：自带 headerNow() 门控，层序在页签页之上、详情之下
            Box(Modifier.fillMaxSize().zIndex(2f)) {
                HomeHeaderNative()
            }

            // 详情页：open 时在场、关完（onHidden）离场，层序在标题行之上、Dock 之下
            if (NativeDetailStore.viewShown) {
                Box(Modifier.fillMaxSize().zIndex(3f)) {
                    NativeDetailRoot(onAction = onDetailAction)
                }
            }
        }

        Box(Modifier.fillMaxSize().zIndex(4f)) {
            NativeDockRoot(
                onTab = onDockTab,
                onToggle = onDockToggle,
                onNext = onDockNext,
                onOpenPlayer = onDockOpenPlayer,
                onQueue = onDockQueue,
            )
        }
    }
}

/**
 * 页签页槽位：shown 时 zIndex 压过其它页签页；隐藏时 alpha 0 且吞掉
 * 落进本槽的触摸（对齐旧视图 INVISIBLE 保状态的语义）。
 */
@Composable
private fun ShellSlot(shown: Boolean, content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .zIndex(if (shown) 1f else 0f)
            .graphicsLayer { alpha = if (shown) 1f else 0f }
            .then(
                if (shown) Modifier else Modifier.pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent().changes.forEach { it.consume() }
                        }
                    }
                }
            )
    ) {
        content()
    }
}
