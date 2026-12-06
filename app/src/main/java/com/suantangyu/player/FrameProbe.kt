package com.suantangyu.player

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.Window

/**
 * 3.108.37 临时帧探针（滚动冻结录图 A/B 实验专用，实验完即撤；本文件
 * 即 3.108.33/34 那支探针的复装，采集口径与当时逐字一致，好与 .34 的
 * 基线对账）：按当前页签采集两组数——
 * ① FrameMetrics 的单帧工作耗时（总/绘制/布局/输入＋动画/同步/提交/
 * 换缓冲，ms）：活本身贵不贵；
 * ② Choreographer 帧间隔（节奏）：帧与帧之间隔多久，掉没掉 120Hz 的拍。
 * 每约 6 秒把有数据的页各汇一行进后台日志（帧探针开头），顺带
 * Dock 收展切换次数与录图执行/冻结跳过计数。采集只做加法，摘要才拼串。
 */
object FrameProbe {
    private var installed = false
    private var lastFrameNs = 0L
    private var lastSummaryMs = 0L
    private var lastCollapsed = false
    private var collapseToggles = 0
    // 3.108.47：分账——已生效（collapsedVisual）翻转次数＋滚动中帧的
    // 工作/节奏分开累计，判 .46 的滚停收展到底有没有在滚动期间生效
    private var lastVisual = false
    private var visualToggles = 0

    private class Acc {
        var n = 0
        var workSum = 0.0
        var workMax = 0.0
        var workOver = 0 // 工作 >8.3ms（120Hz 一帧的活钱）
        var drawSum = 0.0
        var layoutSum = 0.0
        var inputSum = 0.0
        // 3.108.34：补齐其余阶段——v1 实测总耗时 20–30ms 而绘制+布局+
        // 输入只有约 1.5ms，缺口必在动画/同步/命令提交/换缓冲里
        var animSum = 0.0
        var syncSum = 0.0
        var cmdSum = 0.0
        var swapSum = 0.0
        var deltaN = 0
        var deltaMiss = 0 // 间隔 >12.5ms（丢了 120Hz 的拍）
        var deltaBad = 0 // 间隔 >25ms
        var deltaMax = 0.0
        // 3.108.47：滚动中（NativeDockStore.scrolling 为真）的分账
        var scrN = 0
        var scrWorkSum = 0.0
        var scrDeltaN = 0
        var scrDeltaMiss = 0
        fun reset() {
            n = 0; workSum = 0.0; workMax = 0.0; workOver = 0
            drawSum = 0.0; layoutSum = 0.0; inputSum = 0.0
            animSum = 0.0; syncSum = 0.0; cmdSum = 0.0; swapSum = 0.0
            deltaN = 0; deltaMiss = 0; deltaBad = 0; deltaMax = 0.0
            scrN = 0; scrWorkSum = 0.0; scrDeltaN = 0; scrDeltaMiss = 0
        }
    }

    private val accs = HashMap<String, Acc>()
    private fun acc(page: String): Acc = accs.getOrPut(page) { Acc() }

    fun install(activity: Activity) {
        if (installed) return
        installed = true
        lastCollapsed = NativeDockStore.collapsed
        try {
            val rate = activity.display?.refreshRate ?: 0f
            KeepAliveService.instance?.diagLog("帧探针启动 刷新率=$rate")
        } catch (_: Exception) {
        }
        // ① 工作耗时：只在真有帧产出时回调
        try {
            val listener = Window.OnFrameMetricsAvailableListener { _, fm, _ ->
                try {
                    val a = acc(NativeDockStore.page)
                    val total = fm.getMetric(FrameMetrics.TOTAL_DURATION) / 1e6
                    if (total <= 0.0) return@OnFrameMetricsAvailableListener
                    a.n++
                    a.workSum += total
                    if (total > a.workMax) a.workMax = total
                    if (total > 8.3) a.workOver++
                    a.drawSum += fm.getMetric(FrameMetrics.DRAW_DURATION) / 1e6
                    a.layoutSum += fm.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) / 1e6
                    a.inputSum += fm.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) / 1e6
                    a.animSum += fm.getMetric(FrameMetrics.ANIMATION_DURATION) / 1e6
                    a.syncSum += fm.getMetric(FrameMetrics.SYNC_DURATION) / 1e6
                    a.cmdSum += fm.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) / 1e6
                    a.swapSum += fm.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION) / 1e6
                    if (NativeDockStore.scrolling) {
                        a.scrN++
                        a.scrWorkSum += total
                    }
                } catch (_: Exception) {
                }
            }
            activity.window.addOnFrameMetricsAvailableListener(
                listener, Handler(Looper.getMainLooper())
            )
        } catch (_: Exception) {
        }
        // ② 节奏：帧间隔＋摘要节拍＋收展计数都挂这条回调
        lastSummaryMs = android.os.SystemClock.uptimeMillis()
        val cb = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                try {
                    if (lastFrameNs > 0) {
                        val dMs = (frameTimeNanos - lastFrameNs) / 1e6
                        if (dMs > 0.0 && dMs < 1000.0) {
                            val a = acc(NativeDockStore.page)
                            a.deltaN++
                            if (dMs > 12.5) a.deltaMiss++
                            if (dMs > 25.0) a.deltaBad++
                            if (dMs > a.deltaMax) a.deltaMax = dMs
                            if (NativeDockStore.scrolling) {
                                a.scrDeltaN++
                                if (dMs > 12.5) a.scrDeltaMiss++
                            }
                        }
                    }
                    lastFrameNs = frameTimeNanos
                    val c = NativeDockStore.collapsed
                    if (c != lastCollapsed) {
                        lastCollapsed = c
                        collapseToggles++
                    }
                    val vis = NativeDockStore.collapsedVisual
                    if (vis != lastVisual) {
                        lastVisual = vis
                        visualToggles++
                    }
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastSummaryMs >= 6000) {
                        lastSummaryMs = now
                        summarize()
                    }
                } catch (_: Exception) {
                }
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
        Choreographer.getInstance().postFrameCallback(cb)
    }

    private fun summarize() {
        val svc = KeepAliveService.instance ?: return
        for ((page, a) in accs) {
            if (a.n < 30 && a.deltaN < 30) continue
            val workAvg = if (a.n > 0) a.workSum / a.n else 0.0
            val overPct = if (a.n > 0) a.workOver * 100 / a.n else 0
            val drawAvg = if (a.n > 0) a.drawSum / a.n else 0.0
            val layoutAvg = if (a.n > 0) a.layoutSum / a.n else 0.0
            val inputAvg = if (a.n > 0) a.inputSum / a.n else 0.0
            val animAvg = if (a.n > 0) a.animSum / a.n else 0.0
            val syncAvg = if (a.n > 0) a.syncSum / a.n else 0.0
            val cmdAvg = if (a.n > 0) a.cmdSum / a.n else 0.0
            val swapAvg = if (a.n > 0) a.swapSum / a.n else 0.0
            val missPct = if (a.deltaN > 0) a.deltaMiss * 100 / a.deltaN else 0
            val badPct = if (a.deltaN > 0) a.deltaBad * 100 / a.deltaN else 0
            val scrAvg = if (a.scrN > 0) a.scrWorkSum / a.scrN else 0.0
            val scrMissPct = if (a.scrDeltaN > 0) a.scrDeltaMiss * 100 / a.scrDeltaN else 0
            svc.diagLog(
                "帧探针 page=$page 工作帧=${a.n} 均=${fmt(workAvg)}ms 最大=${fmt(a.workMax)}ms " +
                    "超8.3占=$overPct% (绘制=${fmt(drawAvg)} 布局=${fmt(layoutAvg)} 输入=${fmt(inputAvg)} " +
                    "动画=${fmt(animAvg)} 同步=${fmt(syncAvg)} 提交=${fmt(cmdAvg)} 换缓冲=${fmt(swapAvg)}) " +
                    "节奏帧=${a.deltaN} 丢拍=$missPct% 大丢=$badPct% 间隔最大=${fmt(a.deltaMax)}ms " +
                    "滚动中: 工作帧=${a.scrN} 均=${fmt(scrAvg)}ms 节奏帧=${a.scrDeltaN} 丢拍=$scrMissPct%"
            )
            a.reset()
        }
        svc.diagLog(
            "帧探针汇总 收展切换=$collapseToggles 已生效切换=$visualToggles 录图执行=${NativeDockStore.recDone} 冻结跳过=${NativeDockStore.recFrozen}"
        )
        collapseToggles = 0
        visualToggles = 0
        NativeDockStore.recDone = 0
        NativeDockStore.recFrozen = 0
    }

    private fun fmt(v: Double): String = String.format(java.util.Locale.US, "%.1f", v)
}
