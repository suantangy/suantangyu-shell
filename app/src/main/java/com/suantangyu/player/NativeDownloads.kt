package com.suantangyu.player

import android.widget.Toast
import org.json.JSONObject

/**
 * 3.103.0：下载取址原生化（LX 残余第二件）——取址改走脑子解析链
 * （KeepAliveService.resolveForDownloadNative），拿到地址后经网页
 * __aqDownloadDone 做记账（文件名/已下载名单/壳原生下载递交），
 * 页面自己的 LX 取址（resolveForDownload）不再被数据模式调用。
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
            val act = MainActivity.instance ?: return@execute
            act.runJsOnPage(
                "window.__aqDownloadDone&&window.__aqDownloadDone(" +
                    JSONObject.quote(songJson) + "," +
                    JSONObject.quote(got.first) + "," +
                    (if (got.second) "true" else "false") + ")"
            )
        }
        return true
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
