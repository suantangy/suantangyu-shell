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

    // 3.108.21 临时诊断：歌词全灭定位用，定位后撤
    private fun diag(msg: String) {
        try {
            KeepAliveService.instance?.lyricDiag(msg)
        } catch (_: Exception) {
        }
    }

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
        if (!owns()) {
            diag("跳过：owns=false")
            return
        }
        if (song == null) {
            diag("跳过：song=null")
            return
        }
        val key = AqData.keyOf(song)
        if (key.isEmpty()) {
            diag("跳过：key 为空 song=$song")
            return
        }
        if (key == curKey && lines.isNotEmpty()) return
        diag("开始取词 key=$key src=${song.optString("source")} id=${song.optString("id")} mid=${song.optString("songmid")}")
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
        AqData.io.execute {
            val out = try {
                AqLyrics.fetchForSong(song) { myGen != gen }
            } catch (_: Exception) {
                null
            }
            if (out == null || myGen != gen) {
                diag("取词作废 key=$key out=${if (out == null) "null" else "有"} gen=$myGen/$gen")
                return@execute
            }
            diag("取词完成 key=$key 行数=${out.lines.size}")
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

    private fun runRematch(song: JSONObject, myGen: Int) {
        try {
            val songKey = AqData.keyOf(song)
            if (rematchCacheKey != songKey || rematchPool.isEmpty()) {
                rematchPool = AqLyrics.buildRematchPool(song)
                rematchCacheKey = songKey
                rematchIdx = -1
            }
            if (myGen != gen) return
            val pool = rematchPool
            if (pool.isEmpty()) {
                diag("重匹配池为空 key=$songKey")
                return
            }
            var idx = (rematchIdx + 1) % pool.size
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
                            diag("重匹配命中 行数=${newLines.size}")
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
