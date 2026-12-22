package com.suantangyu.player

import org.json.JSONObject
import java.net.URLEncoder

/**
 * 3.3.0 原生解析大脑：把网页播放器的 resolvePlayWithQ → resolvePlayAtQuality
 * → resolveBySource 整条链逐分支移植到 Kotlin，在前台服务里独立运行。
 * 覆盖的源类型与网页完全一致：淡月疏星（直链拼接）、雾隐青山（POST 接口）、
 * LX 脚本源（走 LxEngine 的 QuickJS）、玉宁熙（四平台接口）、松间听雨（直链
 * 拼接）、通用 API 源（/url/{plat}/{id}/{q} 等常见形态）。
 * 3.15.0 起与网页对齐：同平台全灭后每档搜 QQ 同名兜底、降级按真档
 * 降到 128k 封底；另有源×平台冷却（壳独有）。网页请求里的 CORS 代理
 * 腿在原生侧无意义，已略去。
 */
object LxResolver {

    class SrcCfg(
        val idx: Int,
        val id: String,
        val name: String,
        val type: String,
        val url: String,
        val script: String,
        val platforms: List<String>,
        val extra: String
    ) {
        fun key(): String = "cfg$idx"
        fun isScript(): Boolean = script.length >= 30
    }

    private class R(val url: String, val lx: Boolean, val construct: Boolean = false)

    fun parseSources(configJson: String): List<SrcCfg> {
        val out = ArrayList<SrcCfg>()
        try {
            val arr = JSONObject(configJson).optJSONArray("sources") ?: return out
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val plats = ArrayList<String>()
                val pa = o.optJSONArray("platforms")
                if (pa != null) {
                    for (j in 0 until pa.length()) {
                        val p = pa.optString(j)
                        if (p.isNotEmpty()) plats.add(p)
                    }
                }
                out.add(
                    SrcCfg(
                        i,
                        o.optString("id"),
                        o.optString("name"),
                        o.optString("type"),
                        o.optString("url"),
                        o.optString("script"),
                        plats,
                        (o.optString("jsUrl") + " " + o.optString("fromFile")).trim()
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    // ---------- 与网页逐字对齐的基础函数 ----------

    private val QUALITY_ORDER = listOf("master", "hires", "flac24bit", "flac", "320k", "192k", "128k", "64k")

    private fun qualityRank(q: String): Int {
        val i = QUALITY_ORDER.indexOf(q)
        return if (i < 0) 999 else i
    }

    // 3.15.0 定案：降级按真档走——REAL_TIERS 逐档下走、128k（标准）
    // 封底；flac24bit≈hires、192k≈320k 为孪生档不重复问，64k 不走。
    // 不数档数：起点由设置音质定，封底全员统一（与网页同步改）
    private val REAL_TIERS = listOf("master", "hires", "flac", "320k", "128k")

    private fun canonTier(q: String): String {
        return when (q) {
            "flac24bit" -> "hires"
            "192k" -> "320k"
            "64k" -> "128k"
            else -> q
        }
    }

    private fun qualityFallbacks(fromQ: String): List<String> {
        var start = QUALITY_ORDER.indexOf(fromQ)
        if (start < 0) start = QUALITY_ORDER.indexOf("flac")
        if (start < 0) start = 0
        val ri = REAL_TIERS.indexOf(canonTier(QUALITY_ORDER[start]))
        return REAL_TIERS.subList(if (ri < 0) 2 else ri, REAL_TIERS.size)
    }

    private fun qualityMeets(actual: String?, wanted: String): Boolean {
        if (wanted.isEmpty()) return true
        if (actual.isNullOrEmpty()) return false
        return qualityRank(actual) <= qualityRank(wanted)
    }

    fun normPlat(p: String): String {
        return when (p.lowercase()) {
            "wy", "netease" -> "netease"
            "kw", "kuwo" -> "kuwo"
            "kg", "kugou" -> "kugou"
            "mg", "migu" -> "migu"
            "tx" -> "qq"
            else -> p.lowercase().ifEmpty { "qq" }
        }
    }

    private fun platToLxCode(p: String): String {
        return when (normPlat(p)) {
            "netease" -> "wy"
            "kugou" -> "kg"
            "kuwo" -> "kw"
            "migu" -> "mg"
            else -> "tx"
        }
    }

    private fun toLxQuality(q: String): String {
        return when (q) {
            "64k" -> "128k"
            "192k" -> "320k"
            "hires" -> "flac24bit"
            else -> q
        }
    }

    fun cleanPlayMid(song: JSONObject, midIn: String? = null): String {
        var mid = (midIn ?: song.optString("songmid")
            .ifEmpty { song.optString("mid") }
            .ifEmpty { song.optString("id") }).trim()
        mid = mid.replace(Regex("^(kw_|kg_|ne_|mg_|qq_|tx_|wy_)", RegexOption.IGNORE_CASE), "")
        val rid = song.optString("rid")
        if (rid.isNotEmpty()) {
            mid = rid.replace(Regex("^MUSIC_", RegexOption.IGNORE_CASE), "")
        }
        val hash = song.optString("hash")
        if (hash.isNotEmpty()) mid = hash.lowercase()
        val neId = song.optString("neteaseId")
        if (neId.isNotEmpty()) mid = neId
        return mid
    }

    fun keyOfJson(song: JSONObject): String {
        val a = song.optString("songmid").ifEmpty { song.optString("id") }
        return a + "|" + song.optString("name")
    }

    private fun tagPlayUrl(url: String?, q: String?): String? {
        if (url.isNullOrEmpty() || q.isNullOrEmpty()) return url
        val s = url.trim()
        if (!s.startsWith("http:", true) && !s.startsWith("https:", true)) return s
        if (Regex("[?&#](?:aq_q|lx_q)=", RegexOption.IGNORE_CASE).containsMatchIn(s)) return s
        return if (s.contains("#")) s + "&aq_q=" + enc(q) else s + "#aq_q=" + enc(q)
    }

    private fun apiLevelToPlayQ(level: String?): String? {
        val lv = (level ?: "").lowercase()
        if (lv.isEmpty()) return null
        if (Regex("jymaster|master|clear|臻品|dolby|atmos").containsMatchIn(lv) &&
            !Regex("exhigh|standard").containsMatchIn(lv)
        ) {
            if (lv == "atmos") return "hires"
            return "master"
        }
        if (Regex("hires|2599|flac24|24bit|4000k").containsMatchIn(lv)) return "hires"
        if (Regex("lossless|flac|sq|2000k").containsMatchIn(lv)) return "flac"
        if (Regex("exhigh|320").containsMatchIn(lv)) return "320k"
        if (Regex("higher|192").containsMatchIn(lv)) return "192k"
        if (Regex("standard|128").containsMatchIn(lv)) return "128k"
        if (lv.contains("64")) return "64k"
        return null
    }

    private fun detectQualityFromUrl(url: String?): String? {
        if (url.isNullOrEmpty()) return null
        val u = url.lowercase()
        val mTag = Regex("[?&#](?:aq_q|lx_q)=([a-z0-9_]+)").find(u)
        if (mTag != null) {
            when (mTag.groupValues[1]) {
                "master", "jymaster" -> return "master"
                "hires", "flac24bit" -> return "hires"
                "flac", "lossless" -> return "flac"
                "320k", "exhigh" -> return "320k"
                "192k" -> return "192k"
                "128k", "standard" -> return "128k"
                "64k" -> return "64k"
            }
        }
        val mLevel = Regex("[?&]level=([a-z0-9_]+)").find(u)
        if (mLevel != null) {
            when (mLevel.groupValues[1]) {
                "lossless", "flac" -> return "flac"
                "exhigh", "320", "320k" -> return "320k"
                "standard", "128", "128k" -> return "128k"
                "higher" -> return "192k"
                "hires", "master", "jymaster" -> return "flac"
            }
        }
        if (Regex("ai0[0-9]|aim0|jymaster|dolby|atmos").containsMatchIn(u)) return "master"
        if (Regex("[/_-]master|master\\.|quality=master").containsMatchIn(u)) return "master"
        if (Regex("hires|flac24|24bit|\\.mflac|rs01|r000").containsMatchIn(u)) return "hires"
        if (Regex("f000|f0m0|\\.flac(\\?|$)|lossless|/sq").containsMatchIn(u)) return "flac"
        if (Regex("m800|320k|exhigh|/hq").containsMatchIn(u)) return "320k"
        if (Regex("m6[0-9]{2}|192k").containsMatchIn(u)) return "192k"
        if (Regex("m500|m400|128k|standard").containsMatchIn(u)) return "128k"
        if (Regex("m200|64k").containsMatchIn(u)) return "64k"
        if (Regex("\\.flac(\\?|$)").containsMatchIn(u)) return "flac"
        if (Regex("\\.mp3(\\?|$)").containsMatchIn(u)) return "128k"
        return null
    }

    private fun nxLevel(qIn: String, platIn: String): String {
        val q = qIn.ifEmpty { "flac" }
        val plat = normPlat(platIn)
        val base = when (q) {
            "64k" -> "standard"
            "128k" -> "standard"
            "192k" -> "exhigh"
            "320k" -> "exhigh"
            "flac" -> "lossless"
            "flac24bit" -> "hires"
            "hires" -> "hires"
            "master" -> "master"
            else -> "lossless"
        }
        return when (plat) {
            "migu" -> if (base == "master") "hires" else base
            "kugou" -> if (base == "hires") "master" else base
            else -> base
        }
    }

    private fun ynxType(q: String): String {
        return when (q) {
            "64k", "128k" -> "低品质"
            "192k", "320k" -> "中品质"
            "flac" -> "SQ无损"
            "flac24bit", "hires", "master" -> "臻品母带"
            else -> "SQ无损"
        }
    }

    private fun enc(s: String): String = try {
        URLEncoder.encode(s, "UTF-8")
    } catch (e: Exception) {
        s
    }

    // -732：酷狗 fs 域名只有 http、https 是死的（万象酷狗链），
    // 升级会把能播能下的链升死——该域名豁免，保持 http 原样
    private fun httpsUp(s: String): String {
        val t = s.trim()
        val host = t.substringAfter("://", "").substringBefore("/")
            .substringBefore(":").substringBefore("?").lowercase()
        if (host.endsWith(".kugou.com")) return t
        return t.replace(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
    }

    private fun codeIs0(res: JSONObject): Boolean = res.optString("code") == "0"
    private fun codeIs(res: JSONObject, v: Int): Boolean = res.optString("code") == v.toString()

    // ---------- 主链（对齐 resolvePlayWithQ / resolvePlayAtQuality） ----------

    /** 3.36.0：解析结果带出身——地址来自本平台链（viaQq=false）还是
     * 链内 QQ 兜底（viaQq=true）。回链日志按出身标记，不再拿域名猜
     * （旧法按域名含 qqmusic 判，念心 tx.php 的 mcp 域名被误标成本
     * 平台，2026-11-09 助手据此误报「本平台自救」——事故在案） */
    data class Prov(val url: String, val viaQq: Boolean, val srcName: String = "", val tier: String = "")
    // 3.48.0：resolveAtQuality 的命中（地址 + 赢的源），尾行要写脚本名和档
    private data class Hit(val url: String, val srcName: String)

    fun resolve(
        song: JSONObject,
        sources: List<SrcCfg>,
        wantQ: String,
        autoDown: Boolean,
        engine: LxEngine?,
        budgetMs: Long = 90000L,
        banUrls: Set<String> = emptySet(),
        ignoreCooling: Boolean = false,
        log: (String) -> Unit
    ): String? = resolveProv(song, sources, wantQ, autoDown, engine, budgetMs, banUrls, ignoreCooling, log)?.url

    fun resolveProv(
        song: JSONObject,
        sources: List<SrcCfg>,
        wantQ: String,
        autoDown: Boolean,
        engine: LxEngine?,
        budgetMs: Long = 90000L,
        banUrls: Set<String> = emptySet(),
        ignoreCooling: Boolean = false,
        log: (String) -> Unit
    ): Prov? {
        // 3.58.0：本地音乐——歌自带本地地址（luri）时不走解析链，
        // 直接交回本地地址由脑子播；不写脚本日志段（本地歌没走脚本）
        val luri = song.optString("luri")
        if (luri.isNotEmpty()) return Prov(luri, false, "本地音乐", "")
        // 3.12.0：解析分段记录（脚本日志搬进脑子）——一进一出包一段，
        // 段头/段尾写进独立脚本日志，解析本体一字不改
        ScriptSeg.begin(song)
        var out: Prov? = null
        try {
            out = resolveBody(song, sources, wantQ, autoDown, engine, budgetMs, banUrls, ignoreCooling, log)
        } finally {
            ScriptSeg.end(out?.url, out?.srcName ?: "", out?.tier ?: "", out?.viaQq ?: false)
        }
        return out
    }

    private fun resolveBody(
        song: JSONObject,
        sources: List<SrcCfg>,
        wantQ: String,
        autoDown: Boolean,
        engine: LxEngine?,
        budgetMs: Long = 90000L,
        banUrls: Set<String> = emptySet(),
        ignoreCooling: Boolean = false,
        log: (String) -> Unit
    ): Prov? {
        // 3.3.1：单曲解析总时限（默认 90 秒，脚本源慢调用由引擎 30 秒/次封顶，
        // 这里再封整曲上限，防一首坏歌把单线程解析队列拖死、后面全断）；
        // 报错回链传剩余预算 + 死址名单（3.17.0 单址、3.18.0 会话内
        // 累积成名单），到点就收；链在任何一档、任何源（含 QQ 兜底）
        // 交回名单里的死址都当场毙掉继续走
        val deadline = System.currentTimeMillis() + budgetMs
        val tiers = if (autoDown) qualityFallbacks(wantQ) else listOf(wantQ)
        val songPlat = normPlat(song.optString("source").ifEmpty { "qq" })
        // 3.37.0：QQ 兜底垫底（cheng 2026-11-10 定调：「既然选择某个
        // 平台听歌，不管单脚本或者多脚本，就要先接受那个平台降档，
        // 最后才到 QQ 平台」）——本平台各档先按序问完，全灭才搜一次
        // QQ 版、按档走一遍；降档不数档数、128k 封底（旧规矩保留）。
        // 3.15 的每档交替与 3.36 的构造判死例外至此并成这一条：高档
        // 缺货时同档 QQ 抢在低档真原曲前命中的路，从结构上断掉
        for (q in tiers) {
            if (System.currentTimeMillis() > deadline) {
                log("引擎：单曲解析超时跳过 " + song.optString("name"))
                ScriptSeg.note("引擎：单曲解析超时跳过 " + song.optString("name"))
                return null
            }
            val hit = resolveAtQuality(song, q, sources, engine, log, deadline, banUrls, ignoreCooling)
            if (hit != null) return Prov(hit.url, false, hit.srcName, canonTier(q))
        }
        if (songPlat != "qq" && System.currentTimeMillis() <= deadline) {
            val alt = searchQqAltDesc(song)
            if (alt != null) {
                log("引擎：本平台各档已尽，启用 QQ 兜底 " + song.optString("name"))
                ScriptSeg.note("引擎：本平台各档已尽，启用 QQ 兜底 " + song.optString("name"))
                for (q in tiers) {
                    if (System.currentTimeMillis() > deadline) break
                    val hit2 = resolveAtQuality(alt, q, sources, engine, log, deadline, banUrls, ignoreCooling)
                    if (hit2 != null) {
                        log("引擎：QQ 兜底命中 " + song.optString("name") + "（" + q + "）")
                        return Prov(hit2.url, true, hit2.srcName, canonTier(q))
                    }
                }
            }
        }
        return null
    }

    private fun resolveAtQuality(
        song: JSONObject,
        q: String,
        sources: List<SrcCfg>,
        engine: LxEngine?,
        log: (String) -> Unit,
        deadline: Long = Long.MAX_VALUE,
        banUrls: Set<String> = emptySet(),
        ignoreCooling: Boolean = false
    ): Hit? {
        val mid = cleanPlayMid(song)
        if (mid.isEmpty()) return null
        val songPlat = normPlat(song.optString("source").ifEmpty { "qq" })
        val chain = sources.filter { s ->
            s.platforms.isEmpty() || s.platforms.contains("all") || s.platforms.contains(songPlat)
        }
        for (src in chain) {
            if (System.currentTimeMillis() > deadline) return null
            // 3.54.0：停车场探针绕过冻（cheng 定）——探针一分钟才问一
            // 次，本就是去测腿好了没，直接问；冻只管高频那几路
            // （预取、点播），不管探针。绕过时冻住的源照问，问活
            // 了下面解冻；问死了照样重新冻上。
            if (!ignoreCooling && isCooling(src, songPlat)) continue
            val t0 = System.currentTimeMillis()
            var threw = false
            val r = try {
                resolveBySource(src, song, q, mid, engine, log)
            } catch (e: Exception) {
                threw = true
                null
            }
            if (r == null) {
                // 3.15.0 源×平台冷却：硬失败（抛异常、或耗满 8 秒超时级
                // 时长仍无果）才凉这个源在这个平台 1 分钟（3.54.0
                // 由 3 分钟缩到 1 分钟，cheng 定）；快速答
                // 「没有」不凉——那是歌的问题不是源死了
                // 3.43.0：脚本源亲口报的错经引擎回传为异常、同样算抛
                // 异常（此前被引擎吞成普通空结果，只有耗满 8 秒才凉，
                // 秒断永远不凉——2026-11-11 xcvts 失联实证）
                if (threw || System.currentTimeMillis() - t0 >= 8000L) {
                    benchSource(src, songPlat, log)
                }
                continue
            }
            if (r.url in banUrls) {
                // 报错回链死址名单（3.17.0 单址、3.18.0 累积成名单）：
                // 死过的地址再交回来不算数，当这个源没答、继续问下一
                // 个；不冷却——源没错，死的是那份文件
                ScriptSeg.note("引擎：死址重现，作废继续")
                continue
            }
            if (r.construct) {
                // 3.35.0 预验：已验死缓存命中、或探针确认空 302 → 当这个
                // 源在本档没答，继续走链；不冷却——源没错，是这一档
                // 没货（同「没有这首歌」不凉的规矩）
                if (deadConstructUrls.contains(r.url)) {
                    ScriptSeg.note("引擎：构造址已验死，跳过 " + src.name)
                    continue
                }
                val chk = constructDeadCheck
                if (chk != null && chk(r.url)) {
                    deadConstructUrls.add(r.url)
                    log("引擎：预验作废 " + src.name + "（" + q + " 档空 302、该档无货）→ 继续走链")
                    ScriptSeg.note("引擎：预验作废 " + src.name + " " + q + " 档（空 302）")
                    continue
                }
            }
            if (r.lx) {
                // 3.42.0 验档：LX 脚本结果原本免音质关，答不出高档的
                // 脚本会闷头交低档文件冒充本档成功、堵死后面源的高档
                // 出货（2026-11-11 网易实证：酸汤鱼在母带档交 320k，
                // 念心的 hires 永远轮不到）。只在无损及以上档验文件
                // 本体：探针确认是有损文件才毙这一源的这一档、继续
                // 走链；探不准一律放行。不冷却（同音质不达标规矩），
                // 降到 320k 档时同一文件会被正当地收下。
                val ct = canonTier(q)
                if (ct == "master" || ct == "hires" || ct == "flac") {
                    if (lossyLxUrls.contains(r.url)) {
                        ScriptSeg.note("引擎：验档已验有损，跳过 " + src.name)
                        continue
                    }
                    if (!okLxUrls.contains(r.url)) {
                        val lc = lossyCheck
                        if (lc != null && lc(r.url)) {
                            lossyLxUrls.add(r.url)
                            log("引擎：验档作废 " + src.name + "（" + ct + " 档交回有损文件）→ 继续走链")
                            ScriptSeg.note("引擎：验档作废 " + src.name + " " + ct + " 档")
                            continue
                        }
                        okLxUrls.add(r.url)
                    }
                }
                unbenchSource(src, songPlat, log)
                return Hit(r.url, src.name)
            }
            val det = detectQualityFromUrl(r.url)
            if (det == null || qualityMeets(det, q)) {
                unbenchSource(src, songPlat, log)
                return Hit(r.url, src.name)
            }
            // 3.15.0 对齐网页：音质不达标只毙这个源、继续问下一个源；
            // 旧行为整档判败，会让排第一的源一个低音质址带死整档
        }
        return null
    }

    // ---------- 3.15.0：源×平台冷却 + QQ 兜底搜索 ----------

    private val srcCooldownUntil = HashMap<String, Long>()

    fun clearCooldowns() {
        synchronized(srcCooldownUntil) { srcCooldownUntil.clear() }
    }

    private fun isCooling(src: SrcCfg, plat: String): Boolean {
        val until = synchronized(srcCooldownUntil) {
            srcCooldownUntil[src.key() + "|" + plat]
        } ?: return false
        return System.currentTimeMillis() < until
    }

    private fun benchSource(src: SrcCfg, plat: String, log: (String) -> Unit) {
        synchronized(srcCooldownUntil) {
            srcCooldownUntil[src.key() + "|" + plat] =
                System.currentTimeMillis() + 60_000L
        }
        log("引擎：源冷却 " + src.name + " 平台 " + plat + "（1 分钟）")
    }

    // 3.54.0：探针探活解冻——绕过冻问活了的源，把它的冻摘掉
    // （腿自己证明活着了，没必要再关着）；没冻住就是空操作。
    // 只有探针绕过时才可能命中（平时冻住的源根本问不到）。
    private fun unbenchSource(src: SrcCfg, plat: String, log: (String) -> Unit) {
        val removed = synchronized(srcCooldownUntil) {
            srcCooldownUntil.remove(src.key() + "|" + plat) != null
        }
        if (removed) {
            log("引擎：源解冻 " + src.name + " 平台 " + plat + "（探针探活）")
        }
    }

    // 3.35.0 构造源预验：构造型源（念心/淡月疏星）拼址永不失败，链在
    // 所选档「成功」停步，空档（母带缺货回空 302）要到播放才暴露、只能
    // 靠报错回链事后降档。预验钩子由服务注入（走 Cronet 单例引擎发只
    // 取头的请求）：只有确认空 302 才判死、链当场继续走（下一源→QQ
    // 兜底→下一档）；超时/无回音/其它状态一律放行。判死地址会话内
    // 缓存、不重复探。钩子未注入时行为与旧版一致。
    @Volatile
    var constructDeadCheck: ((String) -> Boolean)? = null

    private val deadConstructUrls =
        java.util.Collections.synchronizedSet(HashSet<String>())

    // 3.42.0 LX 验档钩子（由服务注入，走 Cronet 单例只读文件头几字
    // 节）：返回 true 只代表「铁证有损」（MP3 的 ID3/帧同步头、m4a
    // 的 ftyp 盒）；无损头、认不出、超时、失败一律 false 放行。判
    // 决按地址在会话内缓存：同一地址在母带→Hi-Res→flac 逐档重问
    // 时不重复探。钩子未注入时行为与旧版一致。
    @Volatile
    var lossyCheck: ((String) -> Boolean)? = null

    private val lossyLxUrls =
        java.util.Collections.synchronizedSet(HashSet<String>())

    private val okLxUrls =
        java.util.Collections.synchronizedSet(HashSet<String>())

    /** QQ 兜底搜索：歌名+歌手搜 QQ，取首个可建描述符的结果 */
    private fun searchQqAltDesc(song: JSONObject): JSONObject? {
        val singer = song.optString("artist")
            .ifEmpty { song.optString("singer") }
        val kw = (song.optString("name") + " " + singer).trim()
        if (kw.isEmpty()) return null
        val url = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=" +
            enc(kw) + "&format=json&p=1&n=10&new_json=1&cr=1&t=0"
        val data = try {
            LxHttp.fetchJson(
                url,
                headers = mapOf("Referer" to "https://y.qq.com/"),
                timeoutSec = 5
            )
        } catch (_: Exception) {
            null
        } ?: return null
        val list = data.optJSONObject("data")?.optJSONObject("song")
            ?.optJSONArray("list") ?: return null
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            val built = buildQqDescriptor(item)
            if (built != null) return built
        }
        return null
    }

    /** QQ 搜索结果 → 描述符（与服务侧 buildQqDescriptor 同字段） */
    private fun buildQqDescriptor(item: JSONObject): JSONObject? {
        val mid = item.optString("songmid").ifEmpty { item.optString("mid") }
        val nm = item.optString("songname").ifEmpty { item.optString("name") }
        if (mid.isEmpty() || nm.isEmpty()) return null
        val singers = item.optJSONArray("singer")
        val names = ArrayList<String>()
        if (singers != null) {
            for (j in 0 until singers.length()) {
                val sn = singers.optJSONObject(j)?.optString("name") ?: ""
                if (sn.isNotEmpty()) names.add(sn)
            }
        }
        val artistStr = names.joinToString("/")
        val amid = item.optString("albummid")
        val album = item.optString("albumname")
        val cover = if (amid.isNotEmpty()) {
            "https://y.gtimg.cn/music/photo_new/T002R300x300M000" + amid + ".jpg"
        } else {
            ""
        }
        val o = JSONObject()
        o.put("source", "qq")
        o.put("songmid", mid)
        o.put("mid", mid)
        o.put("id", mid)
        o.put("name", nm)
        o.put("songname", nm)
        o.put("artist", artistStr)
        o.put("singer", artistStr)
        o.put("singername", artistStr)
        o.put("album", album)
        o.put("albumName", album)
        o.put("albumname", album)
        o.put("albummid", amid)
        o.put("albumMid", amid)
        o.put("cover", cover)
        o.put("img", cover)
        o.put("interval", item.optString("interval"))
        return o
    }

    // ---------- resolveBySource 逐分支移植 ----------

    private fun resolveBySource(
        src: SrcCfg,
        song: JSONObject,
        forceQ: String,
        midIn: String,
        engine: LxEngine?,
        log: (String) -> Unit
    ): R? {
        val q = forceQ.ifEmpty { "flac" }
        val mid = cleanPlayMid(song, midIn)
        if (mid.isEmpty()) return null
        val songPlat = normPlat(song.optString("source").ifEmpty { "qq" })
        val srcPlats = src.platforms
        if (srcPlats.isNotEmpty() && !srcPlats.contains("all") && !srcPlats.contains(songPlat)) {
            if (srcPlats.size == 1) return null
        }
        val hay = src.name + src.url + src.extra
        val isYuxi = src.id == "yuxi" ||
            Regex("屿溪|雾隐青山|yuxi|新裤子|终章|musicserver\\.haitangw\\.cc", RegexOption.IGNORE_CASE)
                .containsMatchIn(hay)
        val isChangqing = !isYuxi && (src.id == "changqing" ||
            Regex("长青|淡月疏星|changqing|元力菌|yinyue\\.haitangw\\.net", RegexOption.IGNORE_CASE)
                .containsMatchIn(hay))

        // —— 淡月疏星：直链拼接（host 写死，与网页一致） ——
        if (isChangqing) {
            val cqPlat = when (songPlat) {
                "netease" -> "wy"; "kugou" -> "kg"; "kuwo" -> "kw"; "migu" -> "mg"; else -> "qq"
            }
            val cqMapAll = mapOf(
                "qq" to mapOf("64k" to "standard", "128k" to "standard", "192k" to "exhigh", "320k" to "exhigh", "flac" to "lossless", "flac24bit" to "jymaster", "hires" to "jymaster", "master" to "jymaster"),
                "wy" to mapOf("64k" to "standard", "128k" to "standard", "192k" to "exhigh", "320k" to "exhigh", "flac" to "lossless", "flac24bit" to "hires", "hires" to "hires", "master" to "jymaster"),
                "kg" to mapOf("64k" to "standard", "128k" to "standard", "192k" to "exhigh", "320k" to "exhigh", "flac" to "lossless", "flac24bit" to "master", "hires" to "master", "master" to "master"),
                "kw" to mapOf("64k" to "standard", "128k" to "standard", "192k" to "exhigh", "320k" to "exhigh", "flac" to "lossless", "flac24bit" to "master", "hires" to "master", "master" to "master"),
                "mg" to mapOf("64k" to "standard", "128k" to "standard", "192k" to "exhigh", "320k" to "exhigh", "flac" to "lossless", "flac24bit" to "hires", "hires" to "hires", "master" to "hires")
            )
            val cqLevel = (cqMapAll[cqPlat] ?: cqMapAll["qq"]!!)[q] ?: "lossless"
            val cqPath = when (cqPlat) {
                "wy" -> "/wy/wy.php"; "kg" -> "/kg/kg_song_kw.php"; "kw" -> "/kw/kw.php"; "mg" -> "/mg/migu.php"; else -> "/qq/qq_kw.php"
            }
            var cqId = mid
            if (cqPlat == "kg") {
                cqId = song.optString("hash").ifEmpty { song.optString("FileHash") }
                    .ifEmpty { song.optString("songmid") }.ifEmpty { mid }.lowercase()
            }
            val cqUrl = "https://yinyue.haitangw.net" + cqPath +
                "?type=mp3&id=" + enc(cqId) + "&level=" + enc(cqLevel)
            val cqQ = apiLevelToPlayQ(cqLevel) ?: (if (q == "master") "master" else q)
            return R(tagPlayUrl(cqUrl, cqQ) ?: cqUrl, false, construct = true)
        }

        // —— 雾隐青山：POST /v1/music/resolve-url，level 链最多试 4 档 ——
        if (isYuxi) {
            val yxPlat = when (songPlat) {
                "netease" -> "wy"; "kugou" -> "kg"; "kuwo" -> "kw"; "migu" -> "mg"; else -> "tx"
            }
            val yxMapAll = mapOf(
                "tx" to mapOf("64k" to "standard", "128k" to "standard", "192k" to "exhigh", "320k" to "exhigh", "flac" to "lossless", "flac24bit" to "2599", "hires" to "2599", "master" to "jymaster"),
                "wy" to mapOf("64k" to "standard", "128k" to "standard", "192k" to "exhigh", "320k" to "exhigh", "flac" to "lossless", "flac24bit" to "hires", "hires" to "hires", "master" to "jymaster"),
                "kw" to mapOf("64k" to "standard", "128k" to "standard", "192k" to "exhigh", "320k" to "exhigh", "flac" to "lossless", "flac24bit" to "atmos", "hires" to "atmos", "master" to "master"),
                "kg" to mapOf("64k" to "standard", "128k" to "standard", "192k" to "exhigh", "320k" to "exhigh", "flac" to "lossless", "flac24bit" to "hires", "hires" to "hires", "master" to "clear"),
                "mg" to mapOf("64k" to "128k", "128k" to "128k", "192k" to "320k", "320k" to "320k", "flac" to "flac", "flac24bit" to "flac24bit", "hires" to "hires", "master" to "hires")
            )
            val yxLevel = (yxMapAll[yxPlat] ?: yxMapAll["tx"]!!)[q] ?: "exhigh"
            var yxId = mid
            if (yxPlat == "kg") {
                yxId = song.optString("hash").ifEmpty { song.optString("FileHash") }
                    .ifEmpty { song.optString("songmid") }.ifEmpty { mid }.lowercase()
            }
            var yxBase = src.url.trimEnd('/')
            if (!yxBase.contains("musicserver.haitangw.cc", ignoreCase = true)) {
                yxBase = "https://musicserver.haitangw.cc"
            }
            val yxUrl = yxBase + "/v1/music/resolve-url"
            val yxFall = mapOf(
                "jymaster" to listOf("2599", "lossless", "exhigh", "standard"),
                "2599" to listOf("lossless", "exhigh", "standard"),
                "hires" to listOf("lossless", "exhigh", "standard"),
                "master" to listOf("atmos", "lossless", "exhigh", "standard"),
                "atmos" to listOf("lossless", "exhigh", "standard"),
                "clear" to listOf("hires", "lossless", "exhigh", "standard"),
                "lossless" to listOf("exhigh", "standard"),
                "flac24bit" to listOf("flac", "320k", "128k"),
                "flac" to listOf("320k", "128k"),
                "exhigh" to listOf("standard"),
                "320k" to listOf("128k")
            )
            val yxTry = ArrayList<String>()
            yxTry.add(yxLevel)
            for (lv in (yxFall[yxLevel] ?: listOf("exhigh", "standard"))) {
                if (!yxTry.contains(lv)) yxTry.add(lv)
            }
            var tried = 0
            for (lv in yxTry) {
                if (tried++ >= 4) break
                val body = JSONObject()
                    .put("source", yxPlat)
                    .put("rid", yxId)
                    .put("level", lv)
                    .toString()
                val res = LxHttp.fetchJson(
                    yxUrl, "POST",
                    mapOf("Content-Type" to "application/json", "Accept" to "application/json"),
                    body, 8
                ) ?: continue
                var music: String? = null
                if (codeIs0(res)) {
                    val d = res.optJSONObject("data")
                    if (d != null && d.optString("url").isNotEmpty()) music = d.optString("url")
                    else if (res.optString("url").isNotEmpty()) music = res.optString("url")
                }
                if (music == null) {
                    val dAny = res.opt("data")
                    if (dAny is String && dAny.startsWith("http", true)) music = dAny
                }
                if (music != null && music.startsWith("http", true)) {
                    val out = httpsUp(music)
                    val yxQ = apiLevelToPlayQ(lv) ?: q
                    return R(tagPlayUrl(out, yxQ) ?: out, false)
                }
            }
            return null
        }

        // —— LX 脚本源：QuickJS 运行时 ——
        if (src.isScript() && engine != null) {
            val u = runLxScript(src, song, q, engine, log)
            if (u != null) return R(httpsUp(u), true)
        }

        // —— 玉宁熙（星河入梦）：四平台接口 ——
        if (src.id == "ynx" ||
            Regex("玉宁熙|星河入梦|yuafeng", RegexOption.IGNORE_CASE).containsMatchIn(src.name + src.url)
        ) {
            return ynxResolve(src, song, q, mid)
        }

        // —— 松间听雨（念心）：直链拼接 ——
        if (src.id == "nianxin" ||
            Regex("念心|松间听雨|nianxin", RegexOption.IGNORE_CASE).containsMatchIn(src.name + src.url)
        ) {
            if (srcPlats.isNotEmpty() && !srcPlats.contains(songPlat) && !srcPlats.contains("all")) {
                if (songPlat != "qq") return null
            }
            val nxFile = when (songPlat) {
                "netease" -> "wy.php"; "kuwo" -> "kw.php"; "kugou" -> "kg.php"; "migu" -> "mg.php"; else -> "tx.php"
            }
            var level = nxLevel(q, songPlat)
            if (level.isEmpty() || level == "undefined") level = "lossless"
            val baseNx = src.url.ifEmpty { "https://mcp.nianxinxz.com" }.trimEnd('/')
            val idCandidates = ArrayList<String>()
            when (songPlat) {
                "kugou" -> {
                    val h = song.optString("hash").ifEmpty { song.optString("FileHash") }
                        .ifEmpty { song.optString("songmid") }.ifEmpty { mid }.lowercase()
                    if (h.isNotEmpty()) idCandidates.add(h)
                }
                "migu" -> {
                    for (x in listOf(
                        song.optString("miguSongId"), song.optString("copyrightId"),
                        mid, song.optString("contentId")
                    )) {
                        val v = x.trim()
                        if (v.isNotEmpty() && !idCandidates.contains(v)) idCandidates.add(v)
                    }
                }
                else -> idCandidates.add(mid)
            }
            if (idCandidates.isEmpty()) return null
            val nxPlayUrl = baseNx.replace(Regex("^http:", RegexOption.IGNORE_CASE), "https:") +
                "/share/ceshi/" + nxFile +
                "?id=" + enc(idCandidates[0]) +
                "&level=" + enc(level) +
                "&type=mp3"
            val nxQ = apiLevelToPlayQ(level) ?: when (level) {
                "master" -> "master"; "hires" -> "hires"; "lossless" -> "flac"; else -> null
            }
            return R(nxQ?.let { tagPlayUrl(nxPlayUrl, it) } ?: nxPlayUrl, false, construct = true)
        }

        // —— 通用 API 源：常见路径形态挨个试（最多 4 个） ——
        if (src.url.isNotEmpty() && (src.type == "api" || src.type == "js" || src.type.isEmpty())) {
            return genericApiResolve(src, song, q, mid, songPlat, srcPlats)
        }
        return null
    }

    private const val YNX_KEY = "ak_7cf9da787d54a3a12484fc8c92b2796eb5348c3e76cff8ca"

    private fun ynxResolve(src: SrcCfg, song: JSONObject, q: String, mid: String): R? {
        val songPlat = normPlat(song.optString("source").ifEmpty { "qq" })
        when (songPlat) {
            "qq" -> {
                var baseY = src.url.ifEmpty { "https://v.yuafeng.cn" }.trimEnd('/')
                if (!baseY.contains("yuafeng.cn", ignoreCase = true)) baseY = "https://v.yuafeng.cn"
                val typeNames = ArrayList<String>()
                typeNames.add(ynxType(q))
                when (q) {
                    "128k", "64k" -> typeNames.add("低品质")
                    "320k", "192k" -> typeNames.add("中品质")
                    "flac" -> typeNames.add("SQ无损")
                    "hires", "flac24bit", "master" -> typeNames.add("臻品母带")
                }
                val seenT = HashSet<String>()
                for (tn in typeNames) {
                    if (tn.isEmpty() || !seenT.add(tn)) continue
                    val yurl = baseY + "/api/qqmusic?type=" + enc(tn) +
                        "&mid=" + enc(mid) + "&apikey=" + enc(YNX_KEY)
                    val res = LxHttp.fetchJson(
                        yurl, "GET", mapOf("Authorization" to "Bearer $YNX_KEY"), null, 6
                    ) ?: continue
                    var music: String? = null
                    if (codeIs0(res)) {
                        val d = res.optJSONObject("data")
                        if (d != null) {
                            if (d.optString("music").isNotEmpty()) music = d.optString("music")
                            else if (d.optString("url").isNotEmpty()) music = d.optString("url")
                        }
                        if (music == null && res.optString("music").isNotEmpty()) music = res.optString("music")
                        if (music == null && res.optString("url").isNotEmpty()) music = res.optString("url")
                    }
                    if (music == null) {
                        val t = res.optString("_text").trim()
                        if (t.startsWith("http", true)) music = t
                    }
                    if (music != null) {
                        val mu = httpsUp(music)
                        if (tn == "臻品母带" || q == "master" || q == "hires") {
                            var tq = if (q == "master" || tn == "臻品母带") {
                                if (q == "hires") "hires" else "master"
                            } else q
                            if (q == "master") tq = "master"
                            else if (q == "hires" || q == "flac24bit") tq = "hires"
                            return R(tagPlayUrl(mu, tq) ?: mu, false)
                        }
                        return R(mu, false)
                    }
                }
                return null
            }
            "netease" -> {
                fun pickWyPack(res: JSONObject?): Pair<String, String?>? {
                    if (res == null) return null
                    var url: String? = null
                    var qRet: String? = null
                    if (codeIs(res, 200) && res.optString("url").startsWith("http", true)) {
                        url = httpsUp(res.optString("url"))
                        qRet = res.optString("quality").ifEmpty { null }
                    } else {
                        val d = res.optJSONObject("data")
                        if (d != null && d.optString("url").startsWith("http", true)) {
                            url = httpsUp(d.optString("url"))
                            qRet = d.optString("quality").ifEmpty { res.optString("quality") }.ifEmpty { null }
                        } else if (res.optString("_text").isNotEmpty()) {
                            try {
                                val j = JSONObject(res.optString("_text").replace(Regex("^[^\\{]*"), ""))
                                if (j.optString("url").startsWith("http", true)) {
                                    url = httpsUp(j.optString("url"))
                                    qRet = j.optString("quality").ifEmpty { null }
                                }
                            } catch (_: Exception) {
                            }
                        }
                    }
                    if (url == null) return null
                    var qn = (qRet ?: "").lowercase()
                    qn = when (qn) {
                        "jymaster", "master" -> "master"
                        "hires", "flac24bit" -> "hires"
                        "lossless", "sq", "flac" -> "flac"
                        "exhigh", "320", "320k" -> "320k"
                        else -> if (qn.isEmpty()) "" else qn
                    }
                    return Pair(url, qn.ifEmpty { null })
                }
                fun tryWyQuality(qq: String): Pair<String, String?>? {
                    val body = JSONObject()
                        .put("source", "wy")
                        .put("musicId", mid)
                        .put("quality", qq)
                        .toString()
                    val res = LxHttp.fetchJson(
                        "https://c.wwwweb.top/music/url", "POST",
                        mapOf("Content-Type" to "application/json", "Accept" to "application/json"),
                        body, 5
                    )
                    return pickWyPack(res)
                }
                val wyTry = when (q) {
                    "master" -> listOf("master", "hires", "flac")
                    "hires", "flac24bit" -> listOf("hires", "flac")
                    "flac" -> listOf("flac", "320k")
                    else -> listOf(q)
                }
                val seenW = HashSet<String>()
                for (wq in wyTry) {
                    if (wq.isEmpty() || !seenW.add(wq)) continue
                    val pack = tryWyQuality(wq) ?: continue
                    val tagged = pack.second ?: wq
                    val tagQ = if (q == "master" && (tagged == "master" || wq == "master")) "master" else tagged
                    return R(tagPlayUrl(pack.first, tagQ) ?: pack.first, false)
                }
                return null
            }
            "kuwo" -> {
                val kwBr = when (q) {
                    "64k", "128k" -> "128kmp3"
                    "192k", "320k" -> "320kmp3"
                    "flac" -> "2000kflac"
                    "flac24bit", "hires", "master" -> "4000kflac"
                    else -> "2000kflac"
                }
                val uid = (Math.random() * 0xffffff).toInt().toString()
                val kwUrl = "https://nmobi.kuwo.cn/mobi.s?f=web&source=kwplayercar_ar_6.0.0.9_B_jiakong_vh.apk" +
                    "&type=convert_url_with_sign&rid=" + enc(mid) +
                    "&br=" + enc(kwBr) + "&user=" + uid + "&loginUid=" + uid
                val res = LxHttp.fetchJson(kwUrl, "GET", emptyMap(), null, 5)
                var kwPlay = ""
                if (res != null) {
                    val d = res.optJSONObject("data")
                    kwPlay = if (d != null && d.optString("url").isNotEmpty()) d.optString("url")
                    else res.optString("url")
                }
                if (kwPlay.isNotEmpty() && kwPlay != "None" && kwPlay.startsWith("http", true)) {
                    kwPlay = httpsUp(kwPlay.split("?")[0])
                    val kwQ = when {
                        kwBr.contains("4000k") -> if (q == "master") "master" else "hires"
                        Regex("2000k|flac").containsMatchIn(kwBr) -> "flac"
                        kwBr.contains("320") -> "320k"
                        else -> "128k"
                    }
                    return R(tagPlayUrl(kwPlay, kwQ) ?: kwPlay, false)
                }
                return null
            }
            "kugou" -> {
                val mainHash = song.optString("hash").ifEmpty { song.optString("FileHash") }
                    .ifEmpty { song.optString("songmid") }.ifEmpty { mid }.uppercase()
                val kgMid = song.optString("songmid").ifEmpty { song.optString("id") }.ifEmpty { mid }
                val albumId = song.optString("albumId").ifEmpty { song.optString("album_id") }
                val kgUrl = "https://yy.zddyr.top/lx/api/?source=kg&quality=" + enc(q) +
                    "&mainHash=" + enc(mainHash) +
                    "&songmid=" + enc(kgMid) +
                    "&albumId=" + enc(albumId)
                val res = LxHttp.fetchJson(kgUrl, "GET", emptyMap(), null, 5)
                if (res != null && codeIs(res, 200) && res.optString("url").startsWith("http", true)) {
                    val out = httpsUp(res.optString("url"))
                    val kgQ = when (q) {
                        "master" -> "master"
                        "hires", "flac24bit" -> "hires"
                        else -> q.ifEmpty { "flac" }
                    }
                    return R(tagPlayUrl(out, kgQ) ?: out, false)
                }
                return null
            }
            else -> return null // 咪咕：网页端同样交其它源
        }
    }

    private fun genericApiResolve(
        src: SrcCfg,
        song: JSONObject,
        q: String,
        mid: String,
        songPlat: String,
        srcPlats: List<String>
    ): R? {
        val base = src.url.trimEnd('/')
        val platCode = mapOf("qq" to "tx", "netease" to "wy", "kugou" to "kg", "kuwo" to "kw", "migu" to "mg")
        val codes = ArrayList<String>()
        fun pushCode(p: String) {
            val c = platCode[p] ?: return
            if (!codes.contains(c)) codes.add(c)
        }
        val declared = srcPlats.filter { it != "all" }
        if (declared.isNotEmpty()) {
            if (declared.contains(songPlat) || srcPlats.contains("all")) pushCode(songPlat)
            declared.forEach { pushCode(it) }
        } else {
            pushCode(songPlat)
            for (c in listOf("tx", "wy", "kg", "kw", "mg")) {
                if (!codes.contains(c)) codes.add(c)
            }
        }
        if (codes.isEmpty()) codes.add(platCode[songPlat] ?: "tx")
        val tryUrls = ArrayList<String>()
        for (code in codes) {
            tryUrls.add(base + "/url/" + code + "/" + enc(mid) + "/" + enc(q))
            tryUrls.add(base + "/url/" + code + "/" + enc(mid) + "/" + enc(nxLevel(q, songPlat)))
            tryUrls.add(base + "/" + code + "/url?id=" + enc(mid) + "&quality=" + enc(q))
        }
        if (songPlat == "qq") {
            tryUrls.add(base + "/api/qqmusic?mid=" + enc(mid) + "&type=" + enc(ynxType(q)))
            tryUrls.add(base + "/api/qqmusic?type=" + enc(ynxType(q)) + "&mid=" + enc(mid))
            tryUrls.add(base + "?id=" + enc(mid) + "&level=" + enc(nxLevel(q, songPlat)))
        }
        if (songPlat == "netease") {
            val body = JSONObject()
                .put("source", "wy")
                .put("musicId", mid)
                .put("quality", q)
                .toString()
            val impWy = LxHttp.fetchJson(
                base + "/music/url", "POST",
                mapOf("Content-Type" to "application/json"), body, 5
            )
            if (impWy != null && codeIs(impWy, 200) && impWy.optString("url").startsWith("http", true)) {
                val impU = httpsUp(impWy.optString("url"))
                var impQ = impWy.optString("quality").ifEmpty { q }.lowercase()
                if (impQ == "jymaster") impQ = "master"
                if (impQ == "lossless") impQ = "flac"
                return R(tagPlayUrl(impU, impQ.ifEmpty { q }) ?: impU, false)
            }
        }
        tryUrls.add(base + "/url?id=" + enc(mid) + "&quality=" + enc(q) + "&type=" + (platCode[songPlat] ?: "tx"))
        tryUrls.add(base + "/url?id=" + enc(mid) + "&quality=" + enc(q) + "&source=" + (platCode[songPlat] ?: "tx"))
        var tried = 0
        for (u in tryUrls) {
            if (tried++ >= 4) break
            val d = LxHttp.fetchJson(u, "GET", emptyMap(), null, 4) ?: continue
            val urlField = d.optString("url")
            if (urlField.startsWith("http", true)) return R(httpsUp(urlField), false)
            val dAny = d.opt("data")
            if (dAny is JSONObject) {
                if (dAny.optString("music").startsWith("http", true)) {
                    return R(httpsUp(dAny.optString("music")), false)
                }
                if (dAny.optString("url").startsWith("http", true)) {
                    return R(httpsUp(dAny.optString("url")), false)
                }
            } else if (dAny is String && dAny.startsWith("http", true)) {
                return R(httpsUp(dAny), false)
            }
            val t = d.optString("_text").trim()
            if (t.startsWith("http", true)) return R(httpsUp(t), false)
        }
        return null
    }

    // ---------- LX 脚本调用（对齐 runLxPluginMusicUrl） ----------

    private fun runLxScript(
        src: SrcCfg,
        song: JSONObject,
        forceQ: String,
        engine: LxEngine,
        log: (String) -> Unit
    ): String? {
        val mid = cleanPlayMid(song)
        if (mid.isEmpty()) return null
        val code = platToLxCode(song.optString("source").ifEmpty { "qq" })
        val musicInfo = JSONObject()
        musicInfo.put("songmid", mid)
        musicInfo.put("mid", mid)
        musicInfo.put("id", mid)
        musicInfo.put(
            "hash",
            song.optString("hash").ifEmpty { song.optString("FileHash") }.ifEmpty { mid }.lowercase()
        )
        musicInfo.put("name", song.optString("name"))
        musicInfo.put("songname", song.optString("name"))
        musicInfo.put("singer", song.optString("artist"))
        musicInfo.put("singername", song.optString("artist"))
        musicInfo.put("albumName", song.optString("album"))
        musicInfo.put("albumname", song.optString("album"))
        musicInfo.put(
            "albumId",
            song.optString("albummid").ifEmpty { song.optString("albumId") }
                .ifEmpty { song.optString("album_id") }
        )
        musicInfo.put("albummid", song.optString("albummid").ifEmpty { song.optString("albumId") })
        musicInfo.put("strMediaMid", mid)
        musicInfo.put("interval", song.optString("interval"))
        musicInfo.put("img", song.optString("cover"))
        val q0 = toLxQuality(forceQ)
        val attempts = ArrayList<String>()
        for (t in listOf(q0, "flac", "320k", "128k")) {
            if (!attempts.contains(t)) attempts.add(t)
        }
        var scriptErr: String? = null
        for ((ai, tq) in attempts.withIndex()) {
            val payload = JSONObject()
                .put("action", "musicUrl")
                .put("source", code)
                .put(
                    "info", JSONObject()
                        .put("musicInfo", musicInfo)
                        .put("type", tq)
                )
            val url = try {
                engine.callMusicUrlBlocking(src.key(), payload.toString(), 30000L)
            } catch (e: LxEngine.ScriptCallException) {
                // 3.43.0：这一档脚本亲口报错——先记下，其余档照旧试
                // 完（档间差异归脚本自己管）；全灭且出过错才在下面把
                // 错抛给解析层，按「抛异常」口径冷却这个源×平台
                if (scriptErr == null) scriptErr = e.message
                null
            }
            if (url != null && url.trim().startsWith("http", true)) {
                return url.trim()
            }
            // 3.108.5（cheng 拍板）：第一问干净落空（没址、没报错）
            // 就收手——其余档等外层逐档下走时再问，不在本档连问。
            // 旧行为一档连问三四档、降档后又从头重问，一首歌一个
            // 脚本最多九问，白烧数秒（2026-12-05 点播 6 秒实证）。
            // 第一问是报错才照旧问完余档：报错即冻源×平台，冻之前
            // 让它把本档能出的低档货出完，别误冻一个能干活的源。
            if (ai == 0 && scriptErr == null) return null
        }
        if (scriptErr != null) throw LxEngine.ScriptCallException(scriptErr)
        return null
    }
}

/** 脚本日志分段（3.12.0 建，3.12.1 改暂存落盘）：resolve 一进一出记
 * 一段——段头（歌名-歌手）、段尾（✓ 解析成功 → host［脚本（接口）档］/ ✗ 解析失败）；段
 * 进行中的脚本行由服务侧引擎回调转入。段先在内存暂存，歌真正起播
 * （或点播终点失败）才落盘进 lx_script.log——预置/补仓解析没被播到
 * 的段永不出现，与旧网页脚本日志「播到才并入」的规矩一致。fileSink
 * 由服务在 onCreate 挂上；后台日志的记录内容与文件一概不经此处。 */
object ScriptSeg {
    /** 一段解析的暂存：歌的 key + 已盖时间戳的行（3.12.1 起先暂存、
     * 歌真正起播才落盘——预置/补仓解析的段没被播到就永远不出现，
     * 与旧网页脚本日志「播到才并入」的规矩一致，cheng 2026-11-06 定） */
    class Seg(val key: String) {
        val lines = ArrayList<String>()
    }

    private val lock = Any()

    /** 3.103.0：静默解析（音源测试专用）——测试解析不许在脚本日志里
     * 留段（与网页测试的丢弃桶同一规矩）。按线程计数，嵌套安全。 */
    private val silentTl = ThreadLocal<Int>()

    fun silentEnter() {
        silentTl.set((silentTl.get() ?: 0) + 1)
    }

    fun silentExit() {
        val v = (silentTl.get() ?: 1) - 1
        if (v <= 0) silentTl.remove() else silentTl.set(v)
    }

    private fun isSilent(): Boolean = (silentTl.get() ?: 0) > 0

    /** 正在解析的段，按解析线程分开记（补仓 resolveExec 与换源/起播
     * swapExec 可能同刻各开一段，段头段尾按线程配对不错位） */
    private val openSegs = LinkedHashMap<Long, Seg>()

    /** 脚本行（JS 线程转发，无从知道属于哪次调用）归最近开着的那段 */
    private var mirrorTarget: Seg? = null

    /** 暂存队列（解析完、还没起播的段）：同一首歌只留最新一段
     * （3.16.0 改——断网时补仓对同几首歌反复重问，失败段叠加会把
     * 待播歌的成功段从 FIFO 里挤掉，2026-11-07 实测 Sugar 段丢失），
     * 上限 32 首、满了丢最老的 */
    private val pending = ArrayDeque<Seg>()

    /** 落盘口子：服务在 onCreate 挂上（把一行原文 append 进 lx_script.log） */
    @Volatile
    var fileSink: ((String) -> Unit)? = null

    private fun stamp(msg: String): String {
        return try {
            java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                .format(java.util.Date()) + " " + msg
        } catch (_: Exception) {
            msg
        }
    }

    fun begin(song: JSONObject) {
        if (isSilent()) return
        synchronized(lock) {
            val seg = Seg(LxResolver.keyOfJson(song))
            val name = song.optString("name")
            val artist = song.optString("artist")
            seg.lines.add(
                stamp(
                    if (artist.isEmpty()) "▶ 播放: " + name
                    else "▶ 播放: " + name + " - " + artist
                )
            )
            openSegs[Thread.currentThread().id] = seg
            mirrorTarget = seg
        }
    }

    /** 脚本自己的行（服务侧引擎回调转入）：没有开着的段就丢弃 */
    fun line(msg: String) {
        synchronized(lock) {
            val seg = mirrorTarget ?: return
            if (!openSegs.containsValue(seg)) return
            seg.lines.add(stamp(msg))
        }
    }

    /** 解析线程自己的注记（如单曲解析超时跳过）：记进本线程的段 */
    fun note(msg: String) {
        synchronized(lock) {
            val seg = openSegs[Thread.currentThread().id] ?: return
            seg.lines.add(stamp(msg))
        }
    }

    // 3.48.0：尾行改 ✓/✗（段头 ▶ 播放留着，头尾一眼分开）；成功时括号里写
    // 赢的脚本和档（链上第几档，与验档作废行的档同义；QQ 兜底赢的标 QQ兜底）。
    // 3.57.0：外层括号改 ［］（与内层接口名（）区分）；多接口源在接口名处写
    // 赢的接口（取段内最后一条「使用接口」行），单接口源没有这行、不写接口名。
    // 段尾加接口名（多接口源取段内最后一条「使用接口」行，赢家最后落笔；
    // 单接口源没有这行，返回空、不显示。行形如
    // "[酸汤鱼音源] '[酷我] 使用接口:', '枫叶'"，接口名在最后一段单引号里；
    // 无引号形如「使用接口: 枫叶」时走兜底分支）
    private fun extractIface(lines: List<String>): String {
        var found: String? = null
        for (ln in lines) {
            if (ln.contains("使用接口")) found = ln
        }
        if (found == null) return ""
        val idx = found.indexOf("使用接口") + "使用接口".length
        val tail = found.substring(idx)
        val lastQ = tail.lastIndexOf('\'')
        if (lastQ >= 0) {
            val firstQ = tail.lastIndexOf('\'', lastQ - 1)
            if (firstQ >= 0 && lastQ > firstQ) {
                val name = tail.substring(firstQ + 1, lastQ).trim()
                if (name.isNotEmpty()) return name
            }
        }
        val t2 = tail.trimStart(':', '：', ' ', '\'', '"', ',', '，')
        val end = t2.indexOfFirst { it == '\'' || it == '"' || it == ',' || it == ' ' || it == '，' }
        return (if (end >= 0) t2.substring(0, end) else t2).trim()
    }

    fun end(url: String?, srcName: String = "", tier: String = "", viaQq: Boolean = false) {
        if (isSilent()) return
        synchronized(lock) {
            val seg = openSegs.remove(Thread.currentThread().id) ?: return
            if (url != null) {
                var host = ""
                try {
                    host = java.net.URL(url).host ?: ""
                } catch (_: Exception) {
                }
                val who = if (srcName.isNotEmpty() && tier.isNotEmpty()) {
                    val iface = extractIface(seg.lines)
                    val ifacePart = if (iface.isNotEmpty()) "（" + iface + "）" else ""
                    val qqPart = if (viaQq) " QQ兜底 " else ""
                    "［" + srcName + ifacePart + qqPart + tier + "档］"
                } else ""
                seg.lines.add(
                    stamp(if (host.isNotEmpty()) "✓ 解析成功 → " + host + who else "✓ 解析成功" + who)
                )
            } else {
                seg.lines.add(stamp("✗ 解析失败"))
            }
            // 同 key 旧段先清掉，只留这一段（见 pending 注释）
            val pit = pending.iterator()
            while (pit.hasNext()) {
                if (pit.next().key == seg.key) pit.remove()
            }
            pending.addLast(seg)
            while (pending.size > 32) pending.removeFirst()
            if (mirrorTarget === seg) {
                mirrorTarget = openSegs.values.lastOrNull()
            }
        }
    }

    /** 这首歌真正起播（或点播终点失败）时，把它暂存的段按解析先后落盘 */
    fun flushFor(key: String) {
        if (key.isEmpty()) return
        val sink = fileSink ?: return
        synchronized(lock) {
            val it = pending.iterator()
            while (it.hasNext()) {
                val seg = it.next()
                if (seg.key == key) {
                    // 3.17.0：段头改盖落盘（≈起播）时刻——段内各行是
                    // 解析时盖的戳，补仓常提前十几分钟解析，面板上最新
                    // 一段却顶着十几分钟前的时间，看着像坏了（cheng
                    // 2026-11-07 指出「时间不对」）；段头对齐起播时刻，
                    // 段内行保留解析原戳（哪会儿解析的、用了几秒不丢）
                    if (seg.lines.isNotEmpty()) {
                        val head = seg.lines[0]
                        val sp = head.indexOf(' ')
                        if (sp > 0) seg.lines[0] = stamp(head.substring(sp + 1))
                    }
                    for (l in seg.lines) sink(l)
                    it.remove()
                }
            }
        }
    }
}
