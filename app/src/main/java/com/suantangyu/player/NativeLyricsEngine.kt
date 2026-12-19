package com.suantangyu.player

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONObject

/**
 * 3.101.0：原生歌词引擎（数据本地化第四批）——接管歌词的取词与推送：
 * 当前歌变化（MainActivity.refreshNativePlayer 的 uiKey 钩子）时走
 * AqLyrics 取词管线，结果直写 NativePlayerStore.lyrics（形状与网页
 * __aqPlayerPush 的 lyrics 字段一致：{t 毫秒, x, w 逐字帧, tr}）。
 * 译文开关由引擎持有（网页推送的 transOn 在接管时被忽略，见
 * MainActivity.onPlayerData）；跟唱开关仍是网页设置，经推送转发进来，
 * 只决定要不要跑逐字升级。歌词为空时 2.5 秒后自动跨站重匹配一次
 * （照网页 scheduleAutoRematchLyric，每首只试一次）。
 */
object NativeLyricsEngine {

    fun owns(): Boolean = MainActivity.instance?.webDataMode == true

    /** 3.108.21：按进度取当前行（迷你条/锁屏用，原网页 postLyric 断供后接棒）；键不对或无词返回空 */
    fun currentLine(key: String, posMs: Long): String {
        if (key.isEmpty() || key != curKey) return ""
        val ls = lines
        if (ls.isEmpty()) return ""
        var txt = ""
        for (L in ls) {
            if (L.t * 1000.0 <= posMs) txt = L.text
        }
        return txt
    }

    private val main = Handler(Looper.getMainLooper())

    @Volatile private var gen = 0
    @Volatile private var curKey = ""
    @Volatile private var curSong: JSONObject? = null
    @Volatile private var lines: List<AqLyrics.Line> = emptyList()
    @Volatile private var platTrans: List<String> = emptyList()
    @Volatile private var curRes: AqLyrics.Res? = null
    @Volatile var transOn = false
        private set
    @Volatile private var ktvOn = false

    private val autoRematchTried = HashSet<String>()
    private var rematchCacheKey = ""
    private var rematchPool: List<AqLyrics.Cand> = emptyList()
    private var rematchIdx = -1

    fun onSongChanged(song: JSONObject?) {
        if (!owns()) return
        if (song == null) return
        val key = AqData.keyOf(song)
        if (key.isEmpty()) return
        if (key == curKey && lines.isNotEmpty()) return
        val myGen = ++gen
        curKey = key
        curSong = song
        transOn = false
        lines = emptyList()
        platTrans = emptyList()
        curRes = null
        main.post {
            NativePlayerStore.lyrics = emptyList()
            NativePlayerStore.transOn = false
        }
        // AI 创作作品自带实际歌词：直接用，不按歌名去平台匹配
        // （同名真歌的词会配进来，cheng 2026-12-19 实锤歌词不对）。
        // 无时间轴，按总时长把行均匀铺开，滚动大致跟唱。
        val ownLrc = song.optString("lrc").trim()
        if (ownLrc.isNotEmpty()) {
            val parsed = AqLyrics.parseLrc(ownLrc)
            if (parsed.size >= 2) {
                lines = parsed
                emit()
                return
            }
        }
        val ownLyrics = song.optString("lyrics").trim()
        if (ownLyrics.isNotEmpty()) {
            val rawLines = ownLyrics.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !(it.startsWith("[") && it.endsWith("]")) }
            if (rawLines.isNotEmpty()) {
                val dur = AqData.songDurationSec(song).toDouble()
                val step = if (dur > 10) dur / rawLines.size else 4.0
                lines = rawLines.mapIndexed { i, t -> AqLyrics.Line(i * step, t) }
                emit()
                return
            }
        }
        if (song.optString("source") == "suno") {
            // 创作作品没拿到歌词时宁可空着，也不配同名真歌的词
            return
        }
        AqData.io.execute {
            val out = try {
                AqLyrics.fetchForSong(song) { myGen != gen }
            } catch (_: Exception) {
                null
            }
            if (out == null || myGen != gen) return@execute
            lines = out.lines
            platTrans = out.platTrans
            curRes = out.res
            emit()
            if (lines.isEmpty()) {
                scheduleAutoRematch(key, song, myGen)
            } else if (ktvOn && !AqLyrics.isWordedLyricRes(out.res)) {
                upgradeInBackground(song, out.res, myGen)
            }
        }
    }

    fun setKtvOn(on: Boolean) {
        val was = ktvOn
        ktvOn = on
        if (on && !was) {
            val song = curSong ?: return
            val res = curRes ?: return
            if (lines.isNotEmpty() && !AqLyrics.isWordedLyricRes(res)) {
                upgradeInBackground(song, res, gen)
            }
        }
    }

    private fun upgradeInBackground(song: JSONObject, res: AqLyrics.Res, myGen: Int) {
        AqData.io.execute {
            val up = try {
                AqLyrics.upgradeWorded(song, res) { myGen != gen }
            } catch (_: Exception) {
                null
            }
            if (up == null || myGen != gen) return@execute
            if (!AqLyrics.isWordedLyricRes(up)) return@execute
            val newLines = AqLyrics.parseLrc(up.lyric)
            if (newLines.size < 2) return@execute
            lines = newLines
            curRes = up
            if (up.trans.isNotEmpty()) {
                try {
                    val aligned = AqLyrics.alignTrans(newLines, up.trans)
                    if (aligned.isNotEmpty()) platTrans = aligned
                } catch (_: Exception) {
                }
            }
            emit()
        }
    }

    private fun scheduleAutoRematch(key: String, song: JSONObject, myGen: Int) {
        if (autoRematchTried.contains(key)) return
        main.postDelayed({
            if (myGen != gen) return@postDelayed
            if (lines.size > 2) return@postDelayed
            if (!autoRematchTried.add(key)) return@postDelayed
            AqData.io.execute { runRematch(song, myGen) }
        }, 2500)
    }

    private fun runRematch(song: JSONObject, myGen: Int, manual: Boolean = false) {
        try {
            val songKey = AqData.keyOf(song)
            if (rematchCacheKey != songKey || rematchPool.isEmpty()) {
                rematchPool = AqLyrics.buildRematchPool(song)
                rematchCacheKey = songKey
                rematchIdx = -1
            }
            if (myGen != gen) return
            val pool = rematchPool
            if (pool.isEmpty()) return
            // 网页首点跳过自己（idx=-1 时从 1 起），不然换了个寂寞
            var idx = if (rematchIdx < 0) 1 % pool.size
            else (rematchIdx + 1) % pool.size
            var tried = 0
            while (tried < pool.size) {
                val cand = pool[idx]
                rematchIdx = idx
                val res = try {
                    AqLyrics.lyricForCand(cand)
                } catch (_: Exception) {
                    null
                }
                if (myGen != gen) return
                if (res != null) {
                    val norm = try {
                        AqLyrics.normalizeLyricPayload(res)
                    } catch (_: Exception) {
                        res
                    }
                    if (AqLyrics.lrcQuality(norm.lyric) > 0) {
                        val newLines = AqLyrics.parseLrc(norm.lyric)
                        if (newLines.isNotEmpty()) {
                            lines = newLines
                            curRes = norm
                            platTrans = if (norm.trans.isNotEmpty()) {
                                try {
                                    AqLyrics.alignTrans(newLines, norm.trans)
                                } catch (_: Exception) {
                                    List(newLines.size) { "" }
                                }
                            } else {
                                List(newLines.size) { "" }
                            }
                            emit()
                            if (manual) main.post {
                                try {
                                    Toast.makeText(
                                        MainActivity.instance,
                                        "已切换歌词（" + (idx + 1) + "/" + pool.size + "）",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } catch (_: Exception) {}
                            }
                            if (ktvOn && !AqLyrics.isWordedLyricRes(norm)) {
                                upgradeInBackground(song, norm, myGen)
                            }
                        }
                        return
                    }
                }
                idx = (idx + 1) % pool.size
                tried++
            }
        } catch (_: Exception) {
        }
    }

    /** 切源卡「歌词」：手动跨站重匹配，连点换候选池下一首 */
    fun rematchNow() {
        val song = curSong ?: return
        AqData.io.execute { runRematch(song, gen, manual = true) }
    }

    fun toggleTrans() {
        if (transOn) {
            transOn = false
            emit()
            return
        }
        val has = platTrans.any { it.trim().isNotEmpty() }
        if (!has) {
            val act = MainActivity.instance ?: return
            try {
                Toast.makeText(act, "暂无译文", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
            }
            return
        }
        transOn = true
        emit()
    }

    private fun emit() {
        val ls = lines
        val tr = platTrans
        val on = transOn
        val out = ArrayList<PlayerLine>(ls.size)
        for (i in ls.indices) {
            val L = ls[i]
            val wl = ArrayList<PlayerWord>()
            val ws = L.words
            if (ws != null) {
                for (w in ws) {
                    if (w.text.isEmpty()) continue
                    val e = w.end ?: w.t
                    wl.add(PlayerWord(Math.round(w.t * 1000), Math.round(e * 1000), w.text))
                }
            }
            out.add(
                PlayerLine(
                    Math.round(L.t * 1000),
                    L.text,
                    if (on && i < tr.size) tr[i] else "",
                    wl
                )
            )
        }
        main.post {
            NativePlayerStore.lyrics = out
            NativePlayerStore.transOn = transOn
        }
    }
}
