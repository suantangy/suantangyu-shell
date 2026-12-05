package com.suantangyu.player

import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 3.103.0：音源测试原生化（LX 残余第一件）——逐函数对齐网页
 * testOneSource/testSourceQualities：每个平台先现查探测歌（QQ 晴天、
 * 其余海阔天空；现查失败回落写死 ID），再逐档（128k/320k/flac/
 * hires/master）用脑子的引擎单源解析，最后逐条验活（原生 HTTP 读
 * 头验活代替网页的一次性音频元素：能拿到 200/206 且读到字节算活，
 * 6 秒超时判死——语义近似、非逐帧等价）。结果经 __aqApplySrcTest
 * 写回页面源对象（_qmap/_platmap/_test），设置快照照旧由页面组装。
 * 测试解析走 ScriptSeg 静默，不污染脚本日志（同网页丢弃桶规矩）。
 */
object NativeSrcTest {

    private val levels = listOf("128k", "320k", "flac", "hires", "master")
    private val gens = HashMap<Int, Int>()

    fun owns(): Boolean = MainActivity.instance?.webDataMode == true

    /** 入口：服务不在或源不存在时返回 false，调用方回落页面老路 */
    fun start(idx: Int): Boolean {
        val svc = KeepAliveService.instance ?: return false
        val cfg = svc.srcCfgAt(idx) ?: return false
        if (!owns()) return false
        val gen = synchronized(gens) {
            val g = (gens[idx] ?: 0) + 1
            gens[idx] = g
            g
        }
        val plats = cfg.platforms.ifEmpty { listOf("qq") }
        // 先置测试中（各档/各平台 null → 快照显示 testing）
        val q0 = JSONObject()
        for (q in levels) q0.put(q, JSONObject.NULL)
        val p0 = JSONObject()
        for (p in plats) p0.put(p, JSONObject.NULL)
        apply(idx, true, q0, p0, null)
        toast("正在测试「" + cfg.name + "」· " + if (plats.contains("netease") && !plats.contains("qq")) "海阔天空" else "晴天")
        AqData.io.execute {
            runTest(idx, cfg.name, plats, gen)
        }
        return true
    }

    private fun alive(idx: Int, gen: Int): Boolean =
        synchronized(gens) { gens[idx] == gen }

    private fun runTest(idx: Int, name: String, plats: List<String>, gen: Int) {
        val svc = KeepAliveService.instance ?: return
        val qmap = HashMap<String, Boolean?>()
        for (q in levels) qmap[q] = null
        val platmap = HashMap<String, Boolean>()
        var anyOk = false
        for (plat in plats) {
            if (!alive(idx, gen)) return
            val song = probeSong(plat)
            val pend = ArrayList<Pair<String, String>>()
            for (q in levels) {
                if (!alive(idx, gen)) return
                val url = try {
                    svc.srcTestResolve(song, idx, q)
                } catch (_: Exception) {
                    null
                }
                if (url != null && (url.startsWith("http://") || url.startsWith("https://"))) {
                    pend.add(Pair(q, url))
                }
            }
            if (!alive(idx, gen)) return
            var platOk = false
            if (pend.isNotEmpty()) {
                val pool = Executors.newFixedThreadPool(pend.size.coerceAtMost(5))
                try {
                    val futs = pend.map { p -> pool.submit(Callable { probeAlive(p.second) }) }
                    for (i in pend.indices) {
                        val ok = try {
                            futs[i].get(7, TimeUnit.SECONDS)
                        } catch (_: Exception) {
                            false
                        }
                        if (ok) {
                            platOk = true
                            qmap[pend[i].first] = true
                        }
                    }
                } finally {
                    pool.shutdownNow()
                }
            }
            if (!alive(idx, gen)) return
            platmap[plat] = platOk
            if (platOk) anyOk = true
            // 照网页：每平台测完，未测到的档先标失败（后续平台可翻绿）
            val qNow = JSONObject()
            for (q in levels) {
                val v = qmap[q]
                qNow.put(q, v ?: false)
                if (v == null) qmap[q] = false
            }
            val pNow = JSONObject()
            for ((k, v) in platmap) pNow.put(k, v)
            apply(idx, true, qNow, pNow, null)
        }
        if (!alive(idx, gen)) return
        val qFin = JSONObject()
        for (q in levels) qFin.put(q, qmap[q] ?: false)
        val pFin = JSONObject()
        for (p in plats) pFin.put(p, platmap[p] ?: false)
        apply(idx, false, qFin, pFin, anyOk)
        var okN = 0
        for (p in plats) if (platmap[p] == true) okN++
        toast("$name：通过平台 $okN/${plats.size}")
    }

    /** 探测歌：先现查（歌名命中、歌手优先），失败回落写死值（同网页） */
    private fun probeSong(plat: String): JSONObject {
        val title = if (plat == "qq") "晴天" else "海阔天空"
        val artist = if (plat == "qq") "周杰伦" else "Beyond"
        val list = try {
            when (plat) {
                "netease" -> AqData.searchNetease(title, 1)
                "kuwo" -> AqData.searchKuwo(title, 1)
                "kugou" -> AqData.searchKugou(title, 1)
                "migu" -> AqData.searchMigu(title, 1)
                else -> AqData.searchQQ(title, 1)
            }
        } catch (_: Exception) {
            emptyList()
        }
        var nameHit: JSONObject? = null
        var first: JSONObject? = null
        for (s in list) {
            if (s.optString("songmid").isEmpty()) continue
            if (first == null) first = s
            if (!s.optString("name").contains(title)) continue
            if (nameHit == null) nameHit = s
            if (s.optString("artist").contains(artist)) return s
        }
        return nameHit ?: first ?: fallbackProbe(plat)
    }

    private fun fallbackProbe(plat: String): JSONObject {
        val o = JSONObject()
        when (plat) {
            "netease" -> o.put("songmid", "1357375695").put("id", "1357375695")
                .put("name", "海阔天空").put("artist", "Beyond").put("source", "netease")
            "kugou" -> o.put("songmid", "8aad0c9e49b9cfc9c7f87a1321f5e82e").put("id", "8aad0c9e49b9cfc9c7f87a1321f5e82e")
                .put("name", "海阔天空").put("artist", "Beyond").put("source", "kugou")
            "kuwo" -> o.put("songmid", "228427").put("id", "228427")
                .put("name", "海阔天空").put("artist", "Beyond").put("source", "kuwo")
            "migu" -> o.put("songmid", "60054701923").put("id", "60054701923")
                .put("name", "海阔天空").put("artist", "Beyond").put("source", "migu")
            else -> o.put("songmid", "0039MnYb0qxYhV").put("albummid", "000MkMni19ClKG")
                .put("name", "晴天").put("artist", "周杰伦").put("source", "qq")
        }
        return o
    }

    /** 验活：Range 读头，能拿到 200/206 且读到字节算活，6 秒封顶 */
    private fun probeAlive(url: String): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 6000
            conn.readTimeout = 6000
            conn.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"
            )
            conn.setRequestProperty("Range", "bytes=0-2047")
            val code = conn.responseCode
            if (code != 200 && code != 206) return false
            val ins = conn.inputStream
            val buf = ByteArray(512)
            val n = ins.read(buf)
            try { ins.close() } catch (_: Exception) {}
            n > 0
        } catch (_: Exception) {
            false
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun apply(idx: Int, testing: Boolean, qmap: JSONObject, platmap: JSONObject, ok: Boolean?) {
        // 3.105.0：结果先直写 NativeStorage 的 aq_sources（壳是真相源），
        // 再经 __aqApplySrcTest 同步页面内存与设置快照（页面删除后只剩直写）
        try {
            val raw = NativeStorage.get("aq_sources")
            if (raw != null) {
                val arr = org.json.JSONArray(raw)
                val s = arr.optJSONObject(idx)
                if (s != null) {
                    if (testing) {
                        s.put("_testing", true)
                    } else {
                        s.remove("_testing")
                        s.remove("_testToken")
                    }
                    s.put("_qmap", qmap)
                    s.put("_platmap", platmap)
                    if (ok != null) {
                        s.put("_test", JSONObject().put("ok", ok).put("at", System.currentTimeMillis()))
                        s.put("_qtest", JSONObject().put("ok", ok).put("at", System.currentTimeMillis()))
                    }
                    NativeStorage.set("aq_sources", arr.toString())
                }
            }
        } catch (_: Exception) {
        }
        val payload = JSONObject()
            .put("testing", testing)
            .put("qmap", qmap)
            .put("platmap", platmap)
        if (ok != null) payload.put("ok", ok)
        val act = MainActivity.instance ?: return
        act.runJsOnPage(
            "window.__aqApplySrcTest&&window.__aqApplySrcTest(" + idx + "," +
                JSONObject.quote(payload.toString()) + ")"
        )
        // 3.107.0：设置归原生引擎后测试进度/结果由引擎快照呈现；
        // 收尾再喂一次脑子配置（页面 saveJSON 的 postSourcesConfig
        // 可能带着旧音质值随后而至，引擎的新鲜组装放最后）
        try { NativeSetEngine.push() } catch (_: Exception) {}
        if (!testing) {
            try { NativeSources.refresh() } catch (_: Exception) {}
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
}
