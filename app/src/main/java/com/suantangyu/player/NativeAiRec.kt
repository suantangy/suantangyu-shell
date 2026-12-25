package com.suantangyu.player

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicInteger

/**
* 3.104.0：AI 智能推荐生成管线原生化——逐函数移植网页 AI_REC 的
* 生成编排（fetchAiHotPool/fetchAiBackupPool/verifyPool/topUpCands/
* aiPick/mapPicks/fillFromCands/applyFreshTop5/applyFreshBody/
* genForPlat/generateDaily）：真实榜单打底 → 按平台验货 → AI 只从
* 验过的候选里挑 → 与昨日名单的新鲜度规矩 → 按平台按日缓存
* （aq_ai_cache_v5/aq_ai_prev_v5，与网页同键同形，互通）。
* 提示词与判定口径一字不改（cheng 定：提示词是终版）。
*/
object NativeAiRec {

class Cand(val name: String, val artist: String, val song: JSONObject)

fun owns(): Boolean = NativeAi.owns() && NativeAi.isOn() && NativeAi.configured()

// ---------------- 通用小工具（网页同名函数移植） ----------------

fun nrm(s: String?): String = (s?: "").replace(Regex("\\s+"), "").lowercase()

fun freshKey(s: JSONObject?): String =
nrm(s?.optString("name", "")?: "") + "|" + nrm(s?.optString("artist", "")?: "")

/** 容错解析 AI 返回的 JSON 数组（截断时抢救完整的 {...} 条目） */
fun parseAiJson(text: String?): List<JSONObject> {
val t = text?: ""
val m = Regex("\\[[\\s\\S]*\\]").find(t)
val src = m?.value?: t
try {
val arr = JSONArray(src)
val out = ArrayList<JSONObject>()
for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it)}
return out
} catch (_: Exception) {
}
val out = ArrayList<JSONObject>()
for (mm in Regex("\\{[^{}]*\\}").findAll(src)) {
try {
val p = JSONObject(mm.value)
if (p.has("name")) out.add(p)
} catch (_: Exception) {
}
}
if (out.isNotEmpty()) return out
throw NativeAi.AiException("AI返回格式异常")
}

/** AI 搜歌挑版（网页 pickAiBestMatch）：主标题对不上直接跳过 */
fun pickAiBestMatch(results: List<JSONObject>, wantName: String, wantArtist: String?): JSONObject? {
fun normT(s: String?): String = (s?: "").replace(Regex("\\s+"), "").lowercase()
fun baseT(s: String?): String =
normT(s).replace(Regex("[（(\\]]*[）)】\\]]"), "")
fun hasVer(s: String): Boolean = Regex("dj|live|伴奏|remix", RegexOption.IGNORE_CASE).containsMatchIn(s)
val wn = normT(wantName)
val wb = baseT(wantName)
val wa = normT(wantArtist)
var best: JSONObject? = null
var bestScore = -1e9
for (r in results) {
val rn = normT(r.optString("name", ""))
val rb = baseT(r.optString("name", ""))
val ra = normT(r.optString("artist", ""))
if (rb.isEmpty() || wb.isEmpty()) continue
var score = 0.0
if (rb == wb) score += 10
else if (rb.contains(wb) || wb.contains(rb)) score += 5
else continue
if (wa.isNotEmpty() && wa!= "未知" && ra.isNotEmpty() && (ra.contains(wa) || wa.contains(ra))) score += 5
val rVer = hasVer(rn)
val wVer = hasVer(wn)
if (rVer &&!wVer) score -= 8
else if (wVer &&!rVer) score -= 2
if (score > bestScore) {
bestScore = score
best = r
}
}
return best
}

// ---------------- 缓存（aq_ai_cache_v5 / aq_ai_prev_v5） ----------------

private fun todayStr(): String {
val d = java.util.Calendar.getInstance()
return d.get(java.util.Calendar.YEAR).toString() + "-" +
("0" + (d.get(java.util.Calendar.MONTH) + 1)).takeLast(2) + "-" +
("0" + d.get(java.util.Calendar.DAY_OF_MONTH)).takeLast(2)
}

private fun storeOf(key: String): JSONObject {
val raw = NativeStorage.get(key)?: return JSONObject()
return try {
JSONObject(raw)
} catch (_: Exception) {
JSONObject()
}
}

private fun writeStore(key: String, store: JSONObject) {
val text = store.toString()
NativeStorage.set(key, text)
// 同步进页面镜像（页面回退路径读的是它自己的 localStorage）
try {
MainActivity.instance?.runJsOnPage(
"try{localStorage.setItem(" + JSONObject.quote(key) + "," + JSONObject.quote(text) + ")}catch(e){}"
)
} catch (_: Exception) {
}
}

fun cacheGet(plat: String): List<JSONObject>? {
val e = storeOf("aq_ai_cache_v5").optJSONObject(plat)?: return null
if (e.optInt("v", 0)!= 5) return null
if (e.optString("date", "")!= todayStr()) return null
if (e.optString("model", "")!= NativeAi.model()) return null
val arr = e.optJSONArray("songs")?: return null
if (arr.length() == 0) return null
val out = ArrayList<JSONObject>()
for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it)}
return if (out.isEmpty()) null else out
}

fun cacheSet(plat: String, songs: List<JSONObject>) {
val store = storeOf("aq_ai_cache_v5")
val old = store.optJSONObject(plat)
if (old!= null && old.optJSONArray("songs")!= null &&
old.optJSONArray("songs")!!.length() > 0 && old.optString("date", "")!= todayStr()
) {
val prev = storeOf("aq_ai_prev_v5")
prev.put(plat, JSONObject().put("date", old.optString("date", "")).put("songs", old.optJSONArray("songs")))
writeStore("aq_ai_prev_v5", prev)
}
val arr = JSONArray()
for (s in songs) arr.put(s)
store.put(
plat, JSONObject().put("v", 5).put("date", todayStr())
.put("model", NativeAi.model()).put("songs", arr)
)
writeStore("aq_ai_cache_v5", store)
}

fun prevGet(plat: String): List<JSONObject>? {
val p = storeOf("aq_ai_prev_v5").optJSONObject(plat)?: return null
val arr = p.optJSONArray("songs")?: return null
if (arr.length() == 0) return null
val out = ArrayList<JSONObject>()
for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it)}
return if (out.isEmpty()) null else out
}

// ---------------- 榜单池 ----------------

private fun addSongs(pool: ArrayList<JSONObject>, seen: HashSet<String>, list: List<JSONObject>, cap: Int) {
for (s in list.take(cap)) {
val name = s.optString("name", "")
if (name.isEmpty()) continue
val k = nrm(name) + "|" + nrm(s.optString("artist", ""))
if (seen.contains(k)) continue
seen.add(k)
pool.add(JSONObject().put("name", name).put("artist", s.optString("artist", "")))
}
}

private fun discoverNetId(plat: String): String? {
try {
val boards = if (plat == "netease") AqData.neToplistOverview() else AqData.qqToplistOverview()
for (b in boards) {
val n = b.optString("name", "").ifEmpty { b.optString("title", "")}
val bid = b.optString("topId", "").ifEmpty { b.optString("id", "")}
if (bid.isNotEmpty() && Regex("网络热歌|抖音|流行指数|潮流").containsMatchIn(n)) return bid
}
} catch (_: Exception) {
}
return if (plat == "netease") "5059661515" else null
}

fun fetchAiHotPool(): List<JSONObject> {
val pool = ArrayList<JSONObject>()
val seen = HashSet<String>()
val jobs = ArrayList<Future<*>>()
fun job(f: () -> List<JSONObject>): Future<*> =
NativeAi.io.submit(Callable {
val r = try {
f()
} catch (_: Exception) {
emptyList()
}
synchronized(pool) { addSongs(pool, seen, r, 40)}
})
jobs.add(job {
val d = AqData.toplistDetail("26", "qq", null)
AqData.jList(d.optJSONArray("songs"))
})
jobs.add(job {
val d = AqData.toplistDetail("3778678", "netease", null)
AqData.jList(d.optJSONArray("songs"))
})
for (plat in listOf("qq", "netease")) {
jobs.add(job {
val id = discoverNetId(plat)?: return@job emptyList()
val d = AqData.toplistDetail(id, plat, null)
AqData.jList(d.optJSONArray("songs"))
})
}
for (j in jobs) try {
j.get(60, java.util.concurrent.TimeUnit.SECONDS)
} catch (_: Exception) {
}
return pool.take(120)
}

fun fetchAiBackupPool(basePool: List<JSONObject>): List<JSONObject> {
val seen = HashSet<String>()
for (s in basePool) seen.add(nrm(s.optString("name", "")) + "|" + nrm(s.optString("artist", "")))
val extra = ArrayList<JSONObject>()
fun fromPlat(plat: String, boards: List<JSONObject>) {
val ranked = boards.sortedBy { b ->
val n = b.optString("name", "").ifEmpty { b.optString("title", "")}
when {
n.contains("热歌") -> 0
Regex("流行|飙升|新歌").containsMatchIn(n) -> 1
else -> 2
}
}
var bi = 0
for (bd in ranked) {
if (bi >= 2) break
bi++
val topId = bd.optString("topId", "").ifEmpty { bd.optString("id", "")}
if (topId.isEmpty()) continue
val det = try {
AqData.toplistDetail(topId, plat, bd)
} catch (_: Exception) {
null
}?: continue
var got = 0
for (s in AqData.jList(det.optJSONArray("songs")).take(40)) {
val name = s.optString("name", "")
if (name.isEmpty()) continue
val k = nrm(name) + "|" + nrm(s.optString("artist", ""))
if (seen.contains(k)) continue
seen.add(k)
extra.add(JSONObject().put("name", name).put("artist", s.optString("artist", "")))
got++
}
if (got >= 10) break
}
}
try {
fromPlat("kuwo", AqData.kwToplistOverview())
} catch (_: Exception) {
}
try {
fromPlat("kugou", AqData.kgToplistOverview())
} catch (_: Exception) {
}
return extra
}

// ---------------- 验货 ----------------

private fun searchPlatStrict(plat: String, kw: String): List<JSONObject> {
return try {
when (plat) {
"netease" -> AqData.searchNetease(kw, 1)
"kuwo" -> AqData.searchKuwo(kw, 1)
"kugou" -> AqData.searchKugou(kw, 1)
"migu" -> AqData.searchMigu(kw, 1)
else -> AqData.searchQQ(kw, 1)
}
} catch (_: Exception) {
emptyList()
}
}

fun verifyPool(pool: List<JSONObject>, plat: String): List<Cand> {
val target = 72
val slots = arrayOfNulls<Cand>(pool.size)
val order = pool.indices.toMutableList()
order.shuffle()
val ptr = AtomicInteger(0)
val got = AtomicInteger(0)
val t0 = System.currentTimeMillis()
val workers = (0 until 8).map {
NativeAi.io.submit(Callable {
while (true) {
if (got.get() >= target || System.currentTimeMillis() - t0 > 30000) break
val oi = ptr.getAndIncrement()
if (oi >= order.size) break
val idx = order[oi]
val item = pool[idx]
try {
val res = searchPlatStrict(plat, item.optString("name", "") + " " + item.optString("artist", ""))
val hit = pickAiBestMatch(res, item.optString("name", ""), item.optString("artist", ""))
if (hit!= null) {
val hs = hit.optString("source", "")
if (hs.isEmpty() || hs == plat) {
slots[idx] = Cand(item.optString("name", ""), item.optString("artist", ""), hit)
got.incrementAndGet()
}
}
} catch (_: Exception) {
}
}
})
}
for (w in workers) try {
w.get(45, java.util.concurrent.TimeUnit.SECONDS)
} catch (_: Exception) {
}
return slots.filterNotNull()
}

fun topUpCands(plat: String, candsIn: List<Cand>): List<Cand> {
val target = 56
val cands = ArrayList(candsIn)
val seen = HashSet<String>()
for (c in cands) seen.add(freshKey(c.song))
for (kw in listOf("热歌", "流行歌曲", "华语新歌", "经典老歌")) {
if (cands.size >= target) break
val res = searchPlatStrict(plat, kw)
for (s in res) {
if (cands.size >= target) break
val k = freshKey(s)
if (seen.contains(k)) continue
seen.add(k)
val src = s.optString("source", "")
if (src.isEmpty() || src == plat) {
cands.add(Cand(s.optString("name", ""), s.optString("artist", ""), s))
}
}
}
return cands
}

// ---------------- 新鲜度规矩 ----------------

fun applyFreshTop5(listIn: List<JSONObject>, cands: List<Cand>, prevSongs: List<JSONObject>?): List<JSONObject> {
if (prevSongs.isNullOrEmpty() || listIn.isEmpty()) return listIn
val list = ArrayList(listIn)
val prevTop = HashSet<String>()
for (s in prevSongs.take(5)) prevTop.add(freshKey(s))
val inList = HashSet<String>()
for (s in list) inList.add(freshKey(s))
var i = 0
while (i < minOf(5, list.size)) {
if (prevTop.contains(freshKey(list[i]))) {
var done = false
var j = 5
while (j < list.size) {
if (!prevTop.contains(freshKey(list[j]))) {
val t = list[i]; list[i] = list[j]; list[j] = t
done = true
break
}
j++
}
if (!done) {
for (c in cands) {
val cs = c.song
val k = freshKey(cs)
if (!inList.contains(k) &&!prevTop.contains(k)) {
val dis = list.removeAt(i)
list.add(i, cs)
list.add(dis)
inList.add(k)
break
}
}
}
}
i++
}
return list
}

fun applyFreshBody(listIn: List<JSONObject>, cands: List<Cand>, prevSongs: List<JSONObject>?): List<JSONObject> {
if (prevSongs.isNullOrEmpty()) return listIn
val list = ArrayList(listIn)
val prevAll = HashSet<String>()
for (s in prevSongs) prevAll.add(freshKey(s))
val inList = HashSet<String>()
for (s in list) inList.add(freshKey(s))
val spares = ArrayList<JSONObject>()
for (c in cands) {
val k = freshKey(c.song)
if (!inList.contains(k) &&!prevAll.contains(k)) spares.add(c.song)
}
var overlap = 0
for (s in list) if (prevAll.contains(freshKey(s))) overlap++
var i = list.size - 1
while (i >= 5 && overlap > 20 && spares.isNotEmpty()) {
if (prevAll.contains(freshKey(list[i]))) {
list[i] = spares.removeAt(0)
overlap--
}
i--
}
return list
}

// ---------------- 生成编排 ----------------

private val inflight = HashMap<String, Future<List<JSONObject>>>()

fun generateDaily(force: Boolean, plat: String, onHead: ((List<JSONObject>, List<JSONObject>) -> Unit)? = null): List<JSONObject> {
if (!NativeAi.configured()) throw NativeAi.AiException("请先在设置 → AI服务中配置 AI 模型")
if (!force) {
val cached = cacheGet(plat)
if (cached!= null) return cached
}
return genForPlat(plat, onHead)
}

fun genForPlat(plat: String, onHead: ((List<JSONObject>, List<JSONObject>) -> Unit)? = null): List<JSONObject> {
val fut: Future<List<JSONObject>>
synchronized(inflight) {
val cur = inflight[plat]
if (cur!= null) {
fut = cur
} else {
val f = NativeAi.io.submit(Callable { genRun(plat, onHead)})
inflight[plat] = f
fut = f
}
}
try {
return fut.get(300, java.util.concurrent.TimeUnit.SECONDS)
} finally {
synchronized(inflight) {
if (inflight[plat] === fut) inflight.remove(plat)
}
}
}

private fun pickPrompt(sub: List<Cand>, n: Int): String {
val lt = sub.mapIndexed { i, s ->
(i + 1).toString() + ".《" + s.name + "》- " + s.artist.ifEmpty { "未知"}
}.joinToString("\n")
val taste = StringBuilder()
try {
for (key in listOf("aq_fav", "aq_recent")) {
val raw = NativeStorage.get(key) ?: continue
val arr = JSONArray(raw)
var c = 0
for (i in 0 until arr.length()) {
if (c >= 15) break
val o = arr.optJSONObject(i) ?: continue
val nm = o.optString("name", ""); if (nm.isEmpty()) continue
taste.append("《").append(nm).append("》- ").append(o.optString("artist", "").ifEmpty { o.optString("singer", "") }).append("\n"); c++
}
}
} catch (_: Exception) { }
val tastePart = if (taste.isNotEmpty()) "用户喜欢和最近听的歌（按这个口味挑）：\n" + taste.toString() + "\n" else ""
return tastePart + "以下是今天各音乐平台热歌榜、网络热歌榜真实上榜的歌曲清单（共" + sub.size + "首），每行一首：\n" + lt +
"\n\n请严格从上面清单中挑选" + n + "首你最推荐的热门歌曲，按推荐度从高到低排序。" +
"只返回JSON数组，不要返回其他任何内容，绝不编造清单之外的歌曲。格式：[{\"name\":\"歌名\",\"artist\":\"歌手\"},...]"
}

private fun genRun(plat: String, onHead: ((List<JSONObject>, List<JSONObject>) -> Unit)?): List<JSONObject> {
val target = 20
var pool: List<JSONObject> = try {
fetchAiHotPool()
} catch (_: Exception) {
emptyList()
}
if (pool.size < 60) {
try {
val extra = fetchAiBackupPool(pool)
if (extra.isNotEmpty()) pool = pool + extra
} catch (_: Exception) {
}
}
if (pool.isEmpty()) throw NativeAi.AiException("榜单获取失败")
var cands = verifyPool(pool, plat)
if (cands.size < 48) {
try {
cands = topUpCands(plat, cands)
} catch (_: Exception) {
}
}
if (cands.isEmpty()) throw NativeAi.AiException("本平台暂无可推荐歌曲")
val prevSongs = prevGet(plat)

var aiOk = false
var aiErr = ""
fun aiPick(sub: List<Cand>, n: Int): List<JSONObject> {
return try {
val msgs = JSONArray().put(
JSONObject().put("role", "user").put("content", pickPrompt(sub, n))
)
val arr = parseAiJson(NativeAi.chat(msgs))
if (arr.isNotEmpty()) aiOk = true
arr
} catch (e: Exception) {
aiErr = e.message?: ""
emptyList()
}
}
fun mapPicks(picks: List<JSONObject>, used: HashSet<String>): List<JSONObject> {
val out = ArrayList<JSONObject>()
for (x in picks) {
val name = x.optString("name", "")
if (name.isEmpty()) continue
val nx = nrm(name)
val ax = nrm(x.optString("artist", ""))
var found: Cand? = null
for (c in cands) {
if (used.contains(freshKey(c.song))) continue
if (nrm(c.name) == nx && (ax.isEmpty() || nrm(c.artist) == ax)) {
found = c; break
}
}
if (found == null) {
for (c in cands) {
if (used.contains(freshKey(c.song))) continue
if (nrm(c.name) == nx) {
found = c; break
}
}
}
if (found!= null) {
used.add(freshKey(found.song))
out.add(found.song)
}
}
return out
}
fun fillFromCands(list: MutableList<JSONObject>, used: HashSet<String>, upto: Int) {
for (c in cands) {
if (list.size >= upto) break
val k = freshKey(c.song)
if (!used.contains(k)) {
used.add(k)
list.add(c.song)
}
}
}

val half = (cands.size + 1) / 2
val f1 = NativeAi.io.submit(Callable { aiPick(cands.subList(0, half), 10)})
val f2 = NativeAi.io.submit(Callable { aiPick(cands.subList(half, cands.size), 10)})
var headPicks: List<JSONObject> = try {
f1.get(200, java.util.concurrent.TimeUnit.SECONDS)
} catch (_: Exception) {
emptyList()
}
var tailFut: Future<List<JSONObject>>? = f2
if (headPicks.isEmpty()) {
headPicks = try {
f2.get(200, java.util.concurrent.TimeUnit.SECONDS)
} catch (_: Exception) {
emptyList()
}
tailFut = null
}
if (headPicks.isEmpty() &&!aiOk) {
throw NativeAi.AiException(
if (aiErr.isNotEmpty()) "AI调用失败: " + aiErr.take(80) else "AI请求失败，请检查 AI配置"
)
}
val used = HashSet<String>()
var prov = ArrayList(mapPicks(headPicks, used))
fillFromCands(prov, used, 10)
prov = ArrayList(applyFreshTop5(prov, cands, prevSongs))
used.clear()
for (s in prov) used.add(freshKey(s))
try {
onHead?.invoke(prov.take(5), ArrayList(prov))
} catch (_: Exception) {
}
val r2: List<JSONObject> = if (tailFut!= null) {
try {
tailFut.get(200, java.util.concurrent.TimeUnit.SECONDS)
} catch (_: Exception) {
emptyList()
}
} else emptyList()
val full0 = ArrayList(prov)
full0.addAll(mapPicks(r2, used))
val seenF = HashSet<String>()
val ded = ArrayList<JSONObject>()
for (s in full0) {
val k = freshKey(s)
if (!seenF.contains(k)) {
seenF.add(k)
ded.add(s)
}
}
fillFromCands(ded, used, target)
val full = applyFreshBody(ded, cands, prevSongs)
cacheSet(plat, full)
return full
}

// ---------------- 预生成（本站优先、其余后台慢备） ----------------

@Volatile
private var pregenRunning = false

fun pregenKick(curPlat: String) {
if (!NativeAi.isOn() ||!NativeAi.configured()) return
if (pregenRunning) return
pregenRunning = true
NativeAi.io.execute {
try {
val queue = ArrayList<String>()
queue.add(curPlat)
for (p in listOf("qq", "netease", "kuwo", "kugou", "migu")) {
if (p!= curPlat) queue.add(p)
}
for (plat in queue) {
if (cacheGet(plat)!= null) continue
try {
genForPlat(plat, null)
} catch (_: Exception) {
}
Thread.sleep(1200)
}
} catch (_: Exception) {
} finally {
pregenRunning = false
}
}
}
}
