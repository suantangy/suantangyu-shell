package com.suantangyu.player

/**
 * 3.108.14 帧探针（诊断版）：只计数、不改任何行为。
 * 背景：cheng 实证详情页粒子不如主页丝滑（静止时也犯、滑动更甚），
 * 3.108.13 录制节流只好了一半。录屏只有 24fps 量不到真机帧间隔，
 * 故在真机上直接量：
 * - Dock 粒子循环的帧间隔（受害者），按当时详情是否打开分桶，
 *   主页桶就是同会话对照组；
 * - 详情/主页根部的绘制次数（静止时若还在狂画，就是它在吃帧）；
 * - 详情玻璃录制的次数与总耗时。
 * 全部调用都在主线程（粒子循环、drawWithContent、服务 tick 都是
 * 主 looper），普通变量即可、无需同步。服务 1 秒 tick 每 2 秒把
 * 窗口汇总写进引擎日志（lx_engine.log）。定位完连钩子整删。
 */
object FrameProbe {
    // —— Dock 帧间隔（详情开 / 主页 两桶）——
    private var dFrames = 0
    private var dLong12 = 0
    private var dLong20 = 0
    private var dMax = 0L
    private var hFrames = 0
    private var hLong12 = 0
    private var hLong20 = 0
    private var hMax = 0L

    // —— 页面绘制 / 详情录制 ——
    private var detDraws = 0
    private var detRecs = 0
    private var detRecTotalMs = 0L
    private var detRecMaxMs = 0L
    private var homeDraws = 0

    private var tickN = 0

    fun onDockFrame(deltaMs: Long, detail: Boolean) {
        if (deltaMs <= 0 || deltaMs > 1000) return
        if (detail) {
            dFrames++
            if (deltaMs > 12) dLong12++
            if (deltaMs > 20) dLong20++
            if (deltaMs > dMax) dMax = deltaMs
        } else {
            hFrames++
            if (deltaMs > 12) hLong12++
            if (deltaMs > 20) hLong20++
            if (deltaMs > hMax) hMax = deltaMs
        }
    }

    fun onDetailDraw() {
        detDraws++
    }

    fun onHomeDraw() {
        homeDraws++
    }

    fun onDetailRecord(ms: Long) {
        detRecs++
        detRecTotalMs += ms
        if (ms > detRecMaxMs) detRecMaxMs = ms
    }

    /** 服务 1 秒 tick 调用：每 2 秒汇一条（有帧数据才写） */
    fun drain(log: (String) -> Unit) {
        tickN++
        if (tickN % 2 != 0) return
        if (dFrames > 0) {
            val scroll = if (NativeDetailStore.scrolling) " · 滑动中" else ""
            log(
                "帧探针[详情] dock帧 " + dFrames +
                    " 长>12ms " + dLong12 + " >20ms " + dLong20 + " 最长 " + dMax + "ms" +
                    " | 详情绘制 " + detDraws + " 录制 " + detRecs + "次/" + detRecTotalMs +
                    "ms 最长 " + detRecMaxMs + "ms" + scroll
            )
        }
        if (hFrames > 0) {
            log(
                "帧探针[主页] dock帧 " + hFrames +
                    " 长>12ms " + hLong12 + " >20ms " + hLong20 + " 最长 " + hMax + "ms" +
                    " | 主页绘制 " + homeDraws
            )
        }
        dFrames = 0; dLong12 = 0; dLong20 = 0; dMax = 0L
        hFrames = 0; hLong12 = 0; hLong20 = 0; hMax = 0L
        detDraws = 0; detRecs = 0; detRecTotalMs = 0L; detRecMaxMs = 0L
        homeDraws = 0
    }
}
