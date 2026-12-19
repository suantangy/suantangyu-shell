package com.suantangyu.player

import android.content.Intent
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/**
 * 3.103.0：下载取址原生化——取址走脑子解析链
 * （KeepAliveService.resolveForDownloadNative）。
 * 3.105.0：记账也原生化——原本经 __aqDownloadDone 回交数据页做的
 * 文件名/已下载名单/壳原生下载递交全搬进壳（逐条照网页
 * downloadWithUrl 的原生分支）；aq_dl 写 NativeStorage 后经
 * __aqSyncDl（网页 1_229）对齐页面镜像，防资料库旧名单覆写。
 */
object NativeDownloads {

    fun owns(): Boolean = MainActivity.instance?.webDataMode == true

    /** 返回 true 表示已接管（调用方不要再转发页面） */
    fun download(songJson: String): Boolean {
        if (!owns()) return false
        val svc = KeepAliveService.instance ?: return false
        val song = try {
            JSONObject(songJson)
        } catch (_: Exception) {
            return false
        }
        toast("正在获取音频…")
        AqData.io.execute {
            val got = try {
                svc.resolveForDownloadNative(song)
            } catch (_: Exception) {
                null
            }
            if (got == null) {
                toast("无下载地址")
                return@execute
            }
            bookkeeping(song, got.first)
        }
        return true
    }

    /** AI 创作：已有直链，跳过解析直接记账下载 */
    fun downloadDirect(song: JSONObject, url: String) {
        bookkeeping(song, url)
    }

    /** 照网页 downloadWithUrl 的壳原生分支：算文件名、递下载、记名单 */
    private fun bookkeeping(song: JSONObject, url: String) {
        val act = MainActivity.instance ?: return
        var ext = "mp3"
        if (Regex("\\.wav|wav", RegexOption.IGNORE_CASE).containsMatchIn(url)) ext = "wav"
        else if (Regex("flac", RegexOption.IGNORE_CASE).containsMatchIn(url)) ext = "flac"
        else if (Regex("m4a|mp4|aac", RegexOption.IGNORE_CASE).containsMatchIn(url)) ext = "m4a"
        val filename = safeFilename(song, ext)
        val key = AqData.keyOf(song)
        try {
            val payload = JSONObject()
            payload.put("key", key)
            payload.put("url", url)
            payload.put("name", song.optString("name"))
            payload.put("artist", song.optString("artist"))
            // 十八期：下载写标签用（封面+专辑随递交）
            payload.put("album", song.optString("album"))
            payload.put("cover", AqData.songCoverHi(song))
            // AI 创作：实际歌词随下载写进文件，本地播放不配同名真歌的词
            payload.put("lyrics", song.optString("lrc").ifEmpty { song.optString("lyrics") })
            payload.put("filename", filename)
            val intent = Intent(act, KeepAliveService::class.java).apply {
                action = KeepAliveService.ACTION_DOWNLOAD
                putExtra("json", payload.toString())
            }
            act.startService(intent)
        } catch (_: Exception) {
        }
        // 名单记账：[song].concat(去同 key).slice(0, 80) → aq_dl
        val out = JSONArray()
        out.put(song)
        try {
            val raw = NativeStorage.get("aq_dl")
            val old = if (raw != null) JSONArray(raw) else JSONArray()
            var n = 1
            for (i in 0 until old.length()) {
                if (n >= 80) break
                val x = old.optJSONObject(i) ?: continue
                if (AqData.keyOf(x) == key) continue
                out.put(x)
                n++
            }
        } catch (_: Exception) {
        }
        NativeStorage.set("aq_dl", out.toString())
        try {
            act.runJsOnPage(
                "window.__aqSyncDl&&window.__aqSyncDl(" + JSONObject.quote(out.toString()) + ")"
            )
        } catch (_: Exception) {
        }
        try { NativeLibEngine.push() } catch (_: Exception) {}
        toast("已开始下载，完成后会提示")
    }

    /** 照网页 safeFilename：name - artist、非法字符换 _、空白折叠、80 字截断 */
    private fun safeFilename(song: JSONObject, ext: String): String {
        var name = (song.optString("name").ifEmpty { "song" }) + " - " +
            (song.optString("artist").ifEmpty { "unknown" })
        name = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .replace(Regex("\\s+"), " ").trim()
        if (name.length > 80) name = name.substring(0, 80)
        return name + "." + ext.ifEmpty { "mp3" }
    }

    private fun toast(msg: String) {
        val act = MainActivity.instance ?: return
        act.runOnUiThread {
            try {
                Toast.makeText(act, msg, Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
            }
        }
    }
}
