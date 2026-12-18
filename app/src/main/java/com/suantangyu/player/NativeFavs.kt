package com.suantangyu.player

import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/**
 * 3.105.0：收藏写入原生化——原本搜索/主页/详情/播放器的喜欢动作都经
 * __aqToggleFavSong/__aqToggleFavPlaylist 回交数据页代写 aq_fav /
 * aq_fav_pl，本批起壳自己写 NativeStorage（语义逐条照网页 toggleFav /
 * toggleFavPlaylist：unshift 新收藏、按 keyOf 去重、toast 文案一致），
 * 再经 __aqSyncFav/__aqSyncFavPl（网页 1_229）把页面内存镜像对齐，
 * 防资料库（仍页面组装）拿旧名单覆写。数据页删除后同步调用自然失效。
 */
object NativeFavs {

    fun owns(): Boolean = MainActivity.instance?.webDataMode == true

    private fun readArr(key: String): JSONArray {
        val raw = NativeStorage.get(key) ?: return JSONArray()
        return try {
            JSONArray(raw)
        } catch (_: Exception) {
            JSONArray()
        }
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

    private fun runJs(js: String) {
        try {
            MainActivity.instance?.runJsOnPage(js)
        } catch (_: Exception) {
        }
    }

    /** 切换一首歌的喜欢状态（照网页 toggleFav）。返回切换后是否已喜欢。 */
    fun toggleSong(song: JSONObject): Boolean {
        val k = AqData.keyOf(song)
        val arr = readArr("aq_fav")
        val out = JSONArray()
        var found = false
        for (i in 0 until arr.length()) {
            val x = arr.optJSONObject(i) ?: continue
            if (AqData.keyOf(x) == k) {
                found = true
            } else {
                out.put(x)
            }
        }
        if (found) {
            NativeStorage.set("aq_fav", out.toString())
            syncFavKeys(out)
            runJs("window.__aqSyncFav&&window.__aqSyncFav(" + JSONObject.quote(out.toString()) + ")")
            toast("已取消喜欢")
            refreshSurfaces()
            NativeLikeFxStore.kind = ""
            return false
        }
        // unshift：新收藏排最前
        val out2 = JSONArray()
        out2.put(song)
        for (i in 0 until out.length()) out2.put(out.opt(i))
        NativeStorage.set("aq_fav", out2.toString())
        syncFavKeys(out2)
        runJs("window.__aqSyncFav&&window.__aqSyncFav(" + JSONObject.quote(out2.toString()) + ")")
        toast("已加入喜欢")
        refreshSurfaces()
        // 红心动效：点亮才放，取消不放（照网页）
        try { NativeLikeFxStore.play() } catch (_: Exception) {}
        return true
    }

    private fun syncFavKeys(arr: JSONArray) {
        val keys = HashSet<String>()
        for (i in 0 until arr.length()) {
            val x = arr.optJSONObject(i) ?: continue
            val k = AqData.keyOf(x)
            if (k.isNotEmpty()) keys.add(k)
        }
        AqData.favKeys = keys
    }

    fun favPlKeyOf(pl: JSONObject): String {
        val id = if (pl.has("id") && !pl.isNull("id") && pl.optString("id").isNotEmpty())
            pl.optString("id") else pl.optString("topId")
        return pl.optString("source") + ":" +
            (if (pl.optString("kind").isEmpty()) "playlist" else pl.optString("kind")) + ":" + id
    }

    /** 切换一个歌单的收藏（照网页 toggleFavPlaylist 的落盘形状）。 */
    fun togglePlaylist(pl: JSONObject): Boolean {
        val k = favPlKeyOf(pl)
        val arr = readArr("aq_fav_pl")
        val out = JSONArray()
        var found = false
        for (i in 0 until arr.length()) {
            val x = arr.optJSONObject(i) ?: continue
            if (favPlKeyOf(x) == k) {
                found = true
            } else {
                out.put(x)
            }
        }
        if (found) {
            NativeStorage.set("aq_fav_pl", out.toString())
            syncFavPlKeys(out)
            runJs("window.__aqSyncFavPl&&window.__aqSyncFavPl(" + JSONObject.quote(out.toString()) + ")")
            toast("已取消收藏歌单")
            refreshSurfaces()
            return false
        }
        val name = if (pl.optString("name").isNotEmpty()) pl.optString("name")
        else if (pl.optString("title").isNotEmpty()) pl.optString("title") else "歌单"
        val norm = JSONObject()
        val idStr = if (pl.optString("id").isNotEmpty()) pl.optString("id") else pl.optString("topId")
        norm.put("id", idStr)
        norm.put("topId", if (pl.optString("topId").isNotEmpty()) pl.optString("topId") else pl.optString("id"))
        norm.put("name", name)
        norm.put("title", name)
        norm.put("cover", pl.optString("cover"))
        norm.put("source", if (pl.optString("source").isNotEmpty()) pl.optString("source") else "qq")
        norm.put("kind", if (pl.optString("kind").isNotEmpty()) pl.optString("kind") else "playlist")
        norm.put("intro", if (pl.optString("intro").isNotEmpty()) pl.optString("intro") else pl.optString("desc"))
        val out2 = JSONArray()
        out2.put(norm)
        for (i in 0 until out.length()) out2.put(out.opt(i))
        NativeStorage.set("aq_fav_pl", out2.toString())
        syncFavPlKeys(out2)
        runJs("window.__aqSyncFavPl&&window.__aqSyncFavPl(" + JSONObject.quote(out2.toString()) + ")")
        toast("已加入喜欢的歌单")
        refreshSurfaces()
        return true
    }

    private fun syncFavPlKeys(arr: JSONArray) {
        val keys = HashSet<String>()
        for (i in 0 until arr.length()) {
            val x = arr.optJSONObject(i) ?: continue
            val k = favPlKeyOf(x)
            if (k.isNotEmpty()) keys.add(k)
        }
        NativeDetailEngine.setFavPlKeysNative(keys)
    }

    private fun refreshSurfaces() {
        try { NativeSearchEngine.refreshFavs() } catch (_: Exception) {}
        try { NativeHomeEngine.push() } catch (_: Exception) {}
        try { NativeDetailEngine.refreshFavs() } catch (_: Exception) {}
        try { NativeLibEngine.push() } catch (_: Exception) {}
    }
}
