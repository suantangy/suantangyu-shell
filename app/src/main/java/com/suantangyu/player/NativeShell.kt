package com.suantangyu.player

// 单树（路线一，cheng 2026-12-07 批准重开）：四个页签页＋标题行＋详情页＋
// Dock＋站源菜单＋播放页＋队列＋歌曲操作卡＋设置弹窗同处一棵 Compose 树
// （同一个 ComposeView、一次 setContent）。3.108.41 只搬了树、机制没换，
// cheng 裁定不够；3.108.42 把 Dock 玻璃换成 Haze 1.3.1 同树采样后仍不
// 够，整树退回 .30。3.108.51 重开：Haze 用 .42 同款 1.3.1（hazeSource/
// hazeChild；2.0.1 的 Kotlin 元数据是 2.4.0，壳工具链 2.0.20 读不了），
// 逐帧录图（glassLayer/underLayer/各页 record 块）整套退役；播放页/队列/操作卡/弹窗也进树（.42 仍留旧总盖层）。
// 3.108.52（路线一最后一轮）：Kotlin 升 2.4.0，Haze 升 2.0.1（hazeSource/
// hazeBlur），饱和 1.85 经 colorEffects 的 ColorMatrix 滤镜恢复；琉璃光
// 收展动画期间 Dock 背板改画半透明实底、停稳再恢复采样。
//
// 槽位显隐沿用旧独立视图的 INVISIBLE 语义：alpha 0＋吞触摸，组合不销毁，
// 滚动/输入状态不丢。显隐判定仍由 MainActivity 的 sync* 函数计算后写进
// 各 store 的 slotShown，本文件只读。

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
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
    onPlatMenuSelect: (String) -> Unit,
    onPlatMenuDismiss: () -> Unit,
    onPlayerClose: () -> Unit,
    onPlayerToggle: () -> Unit,
    onPlayerPrev: () -> Unit,
    onPlayerNext: () -> Unit,
    onPlayerSeek: (Long) -> Unit,
    onPlayerMode: () -> Unit,
    onPlayerFav: () -> Unit,
    onPlayerRate: (Float) -> Unit,
    onPlayerSleep: (Int, Boolean, String) -> Unit,
    onPlayerQuality: (String) -> Unit,
    onPlayerQueue: () -> Unit,
    onPlayerOpenWeb: () -> Unit,
    onPlayerTool: (String) -> Unit,
    onQueuePlay: (String) -> Unit,
    onQueueRemove: (String) -> Unit,
    onQueueMove: (String, Int) -> Unit,
    onQueueLoadMore: () -> Unit,
    onQueueHidden: () -> Unit,
    onSetPopupAction: (String, String, String) -> Unit,
    onPosterToggle: () -> Unit,
    onPosterSeek: (Long) -> Unit,
    onPosterPlayKey: (String) -> Unit,
    showWebBtn: Boolean,
) {
    val hazeState = remember { HazeState() }
    SideEffect {
        if (NativeDockStore.hazeState !== hazeState) {
            NativeDockStore.hazeState = hazeState
        }
    }
    Box(Modifier.fillMaxSize()) {
      // 八期：海报墙完全不透明期间下层整层不绘制（播放页/Dock/主页/
      // 队列/弹窗全被不透明墙盖住，画了也看不见）；组合与状态保留，
      // 关墙淡出开始（opaque=false）即恢复绘制，不闪。只停画面，
      // 音乐/媒体会话/歌词引擎数据更新不受影响。Dock 玻璃采样随之
      // 停——此前否决的是播放页打开时 Dock 可见会透明，此处 Dock
      // 被墙完全盖住不可见，无可见影响
      Box(
        Modifier.fillMaxSize().drawWithContent {
            if (!NativePosterStore.opaque) drawContent()
        }
      ) {
        // 被 Dock/操作卡/菜单采样的内容区：四页签页＋标题行＋详情（Dock 本身不在内）
        Box(Modifier.fillMaxSize().then(if (AqHazeEnabled) Modifier.hazeSource(hazeState) else Modifier)) {
            ShellSlot(shown = NativeHomeStore.slotShown) {
                // 主页槽位几何照旧视图的 LayoutParams：跟快照 rect 走，
                // -542：-541 仍差约 85px（tileflush3 已装、滑到底实证）——displayMetrics.heightPixels 在这台机上给的是可用高（扣了导航栏约 160px），不是整屏高；改用 BoxWithConstraints 量的父容器实高（外层 fillMaxSize、边到边，含导航栏区），槽底才真贴屏底边；底边恰贴窗口底、不出屏，3.86.11 的出屏垫视口不触发
                val hst = NativeHomeStore
                val density = LocalDensity.current
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val parentH = with(density) { maxHeight.toPx() }.toInt()
                    val targetH = (parentH - hst.rectTopPx).coerceAtLeast(0)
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
            ShellSlot(shown = NativeCreateStore.slotShown) {
                NativeCreateRoot()
            }
            ShellSlot(shown = NativeRadioStore.slotShown) {
                NativeRadioRoot()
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

        // 站源菜单：内容区之上、Dock 之下（旧总盖层同位）
        if (NativeHomeStore.platMenuShown &&
            (NativeDockStore.page == "home" || NativeDockStore.page == "search" ||
                NativeDockStore.page == "lib" || NativeDockStore.page == "set" ||
                NativeDockStore.page == "create" ||
                NativeDockStore.page == "radio")
        ) {
            HomePlatMenu(
                onSelect = onPlatMenuSelect,
                onDismiss = onPlatMenuDismiss
            )
        }

        // AI创作配置卡：盖住 Dock，迷你条导航栏一起变灰点不了
        Box(Modifier.fillMaxSize().zIndex(5f)) {
            NativeCreateKeyDialog()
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

        // 播放页／队列：各带 visible 门，旧总盖层同位（Dock 之上）。
        // -564：Dock 带 zIndex(4)，盖层没写 zIndex 时排后面也被 Dock
        // 盖住（播放页底部露出 Dock、操作卡下半截被盖，cheng 截图实锤），
        // 盖层统一 zIndex(5)，同层内按组合顺序分上下。
        Box(Modifier.fillMaxSize().zIndex(5f)) {
        NativePlayerRoot(
            onClose = onPlayerClose,
            onToggle = onPlayerToggle,
            onPrev = onPlayerPrev,
            onNext = onPlayerNext,
            onSeek = onPlayerSeek,
            onMode = onPlayerMode,
            onFav = onPlayerFav,
            onRate = onPlayerRate,
            onSleep = onPlayerSleep,
            onQuality = onPlayerQuality,
            onQueue = onPlayerQueue,
            onOpenWeb = onPlayerOpenWeb,
            onTool = onPlayerTool,
            showWebBtn = showWebBtn,
        )
        NativeQueueRoot(
            onPlay = onQueuePlay,
            onRemove = onQueueRemove,
            onMove = onQueueMove,
            onLoadMore = onQueueLoadMore,
            onHidden = onQueueHidden,
        )
        }


        // 3.89.0：全 App 共用歌曲操作卡——盖层最末，压住 Dock 与标题行，同网页遮罩语义
        NativeSongSheet()
        // 3.93.0：设置页六弹窗原生层——盖层最末，自带全屏罩压住 Dock 与标题行，设置页不再让位
        Box(Modifier.fillMaxSize().zIndex(5f)) {
            NativeSetPopups(onAction = onSetPopupAction)
        }
      }

        // 海报墙：盖在播放页之上（网页 z-index 12000 同规），只淡墙不露主页
        Box(Modifier.fillMaxSize().zIndex(6f)) {
            NativePosterRoot(
                onToggle = onPosterToggle,
                onSeek = onPosterSeek,
                onPlayKey = onPosterPlayKey,
            )
        }

        // 红心动效层：盖最上、不吃触摸（网页 .aqfx-layer z9999 同规）
        Box(Modifier.fillMaxSize().zIndex(7f)) {
            NativeLikeFxLayer()
        }

    }
}

/**
 * 页签页槽位：shown 时 zIndex 压过其它页签页；隐藏时 alpha 0 且吞掉
 * 落进本槽的触摸（对齐旧视图 INVISIBLE 保状态的语义）。
 *
 * -534 A/B 已撤回（2026-12-07 18:26 实测）：隐藏页不组合，稳态均值
 * 省 0ms（主页约 12.2ms、设置约 10.8ms，与 -533 打平），恢复常驻组合。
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
