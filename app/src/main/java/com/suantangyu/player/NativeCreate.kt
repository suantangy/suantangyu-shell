package com.suantangyu.player

// AI 创作（cheng 2026-12-19 定版）：用户填自己的 suno-api.io key、
// 自己充值，app 不出钱。key 只存本机 NativeStorage（aq_suno_key），
// 请求直连 www.suno-api.io。接口规格见工作区 suno-api-spec.md：
// 生成走 accept_mode=async＋Idempotency-Key，受理后轮询 requests 拿
// song_id，再 query 轮询到完成；续写/翻唱/母带/分轨是同步受理，
// 长超时、防重复点。audio_url 7 天过期，播放前过期自动 query 刷新。

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors

data class CreateWork(
    val id: String,
    var title: String = "",
    var cover: String = "",
    var origCover: String = "", // -717 换封面前原封面，恢复用
    var url: String = "",
    var durSec: Double = 0.0,
    var lyrics: String = "",
    var lrc: String = "",
    var lrcTried: Boolean = false,
    var style: String = "",
    var status: String = "pending", // pending/completed/failed
    var kind: String = "生成",
    var createdAt: Long = System.currentTimeMillis(),
    var err: String = ""
)

object NativeCreateStore {
    var slotShown by mutableStateOf(false)
    var works by mutableStateOf<List<CreateWork>>(emptyList())
    var balanceText by mutableStateOf("")
    var submitting by mutableStateOf(false)
    var submitLabel by mutableStateOf("")
    var aiWriting by mutableStateOf(false)
    var keyDialog by mutableStateOf(false)
    var dialogCount by mutableStateOf(0) // -719 卡片在场计数，返回先关卡
    var backSignal by mutableStateOf(0)
    var tabOn by mutableStateOf(NativeStorage.get("aq_create_tab") != "0") // -721 页签开关
    var keySet by mutableStateOf((NativeStorage.get("aq_suno_key") ?: "").trim().isNotEmpty()) // -724 设置按钮立刻翻
    var loaded = false

    // 表单（切页签不丢）
    var fTitle by mutableStateOf("")
    var fLyrics by mutableStateOf("")
    var fStyle by mutableStateOf("")
    var fVocal by mutableStateOf("f") // f/m/inst
    // 高级参数
    var fModel by mutableStateOf("suno-v6.1")
    var fMax by mutableStateOf(false)
    var fVariety by mutableStateOf(-1) // -1 不传，0-4
    var fNegative by mutableStateOf("")
    var fStyleWeight by mutableStateOf(-1.0) // -1 不传
    var fWeird by mutableStateOf(-1.0)
    // 克隆音色
    var voices by mutableStateOf<List<Pair<String, String>>>(emptyList()) // voice_id to 名称
    var selVoiceId by mutableStateOf("")
    var voiceBusy by mutableStateOf(false)

    fun key(): String = (NativeStorage.get("aq_suno_key") ?: "").trim()

    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        try {
            val raw = NativeStorage.get("aq_create_works") ?: return
            val arr = JSONArray(raw)
            val list = ArrayList<CreateWork>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(
                    CreateWork(
                        id = o.optString("id"),
                        title = o.optString("title"),
                        cover = o.optString("cover"),
                        origCover = o.optString("origCover"),
                        url = o.optString("url"),
                        durSec = o.optDouble("dur", 0.0),
                        lyrics = o.optString("lyrics"),
                        lrc = o.optString("lrc"),
                        lrcTried = o.optBoolean("lrcTried", false),
                        style = o.optString("style"),
                        status = o.optString("status", "pending"),
                        kind = o.optString("kind", "生成"),
                        createdAt = o.optLong("created", 0L),
                        err = o.optString("err")
                    )
                )
            }
            works = list.filter { it.id.isNotEmpty() }
        } catch (_: Exception) {
        }
    }

    fun persist() {
        try {
            val arr = JSONArray()
            for (w in works.take(200)) {
                arr.put(
                    JSONObject()
                        .put("id", w.id).put("title", w.title).put("cover", w.cover)
                        .put("origCover", w.origCover)
                        .put("url", w.url).put("dur", w.durSec).put("lyrics", w.lyrics)
                        .put("lrc", w.lrc).put("lrcTried", w.lrcTried)
                        .put("style", w.style).put("status", w.status).put("kind", w.kind)
                        .put("created", w.createdAt).put("err", w.err)
                )
            }
            NativeStorage.set("aq_create_works", arr.toString())
        } catch (_: Exception) {
        }
    }

    fun upsert(newWorks: List<CreateWork>) {
        val ids = newWorks.map { it.id }.toSet()
        works = newWorks + works.filter { it.id !in ids }
        persist()
    }

    fun touch() {
        works = works.toList()
        persist()
    }

    fun remove(id: String) {
        works = works.filter { it.id != id }
        persist()
    }
}

object NativeCreateEngine {
    private const val BASE = "https://www.suno-api.io"
    private val io = Executors.newCachedThreadPool { r ->
        Thread(r, "aq-create").apply { isDaemon = true }
    }
    private val polling = HashSet<String>()

    fun toast(msg: String) {
        val act = MainActivity.instance ?: return
        act.runOnUiThread {
            try { Toast.makeText(act, msg, Toast.LENGTH_SHORT).show() } catch (_: Exception) {}
        }
    }

    private fun ui(block: () -> Unit) {
        val act = MainActivity.instance ?: return
        act.runOnUiThread { try { block() } catch (_: Exception) {} }
    }

    class ApiError(message: String, val definite: Boolean = true) : Exception(message)

    /** 返回响应原文；错误抛 ApiError（文案可直接给用户看） */
    private fun http(
        method: String, path: String, body: JSONObject?,
        timeoutMs: Int = 60000, extraHeaders: Map<String, String> = emptyMap()
    ): String {
        val key = NativeCreateStore.key()
        if (key.isEmpty()) throw ApiError("去设置 → 底部页签，点 AI创作旁边的按钮填 key")
        var conn: HttpURLConnection? = null
        try {
            conn = URL(BASE + path).openConnection() as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = 30000
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("Authorization", "Bearer $key")
            for ((k, v) in extraHeaders) conn.setRequestProperty(k, v)
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = if (stream != null) {
                val t = stream.readBytes().toString(Charsets.UTF_8)
                try { stream.close() } catch (_: Exception) {}
                t
            } else ""
            if (code !in 200..299) throw ApiError(errText(code, text))
            // 业务信封 success=false（HTTP 200 也可能）
            try {
                val o = JSONObject(text)
                if (o.has("success") && !o.optBoolean("success", true)) {
                    throw ApiError(o.optString("message").ifEmpty { "请求失败" })
                }
                if (o.has("code") && o.optInt("code", 200) !in 200..299) {
                    throw ApiError(o.optString("message").ifEmpty { "请求失败" })
                }
            } catch (e: ApiError) {
                throw e
            } catch (_: Exception) {
            }
            return text
        } catch (e: ApiError) {
            throw e
        } catch (e: Exception) {
            throw ApiError("网络失败：" + (e.message ?: e.javaClass.simpleName), definite = false)
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun errText(code: Int, text: String): String {
        var msg = ""
        try {
            val o = JSONObject(text)
            msg = o.optString("message")
            if (msg.isEmpty()) msg = o.optJSONObject("error")?.optString("message") ?: ""
        } catch (_: Exception) {
        }
        return when {
            code == 401 -> "key 无效，去 suno-api.io 检查一下"
            code == 402 || (code == 403 && msg.contains("balance", true)) ->
                "余额不足，去 suno-api.io 充值"
            code == 403 -> "key 被禁用或账号暂停"
            code == 429 -> "太频繁了，等一会儿再试"
            msg.isNotEmpty() -> msg
            else -> "请求失败（HTTP $code）"
        }
    }

    /** 从各种信封里抠歌曲数组 */
    private fun clipsOf(text: String): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        try {
            val t = text.trim()
            val arr: JSONArray? = if (t.startsWith("[")) {
                JSONArray(t)
            } else {
                val o = JSONObject(t)
                val data = o.optJSONObject("data")
                data?.optJSONArray("clips") ?: data?.optJSONArray("items")
                    ?: o.optJSONArray("clips")
            }
            if (arr != null) for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { out.add(it) }
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun workOf(o: JSONObject, kind: String, fallbackTitle: String = ""): CreateWork? {
        val id = o.optString("song_id").ifEmpty { o.optString("id") }
        if (id.isEmpty() || id.startsWith("pending:")) return null
        val st = o.optString("status")
        return CreateWork(
            id = id,
            title = o.optString("song_title").ifEmpty { o.optString("title") }
                .ifEmpty { fallbackTitle },
            cover = o.optString("cover_url").ifEmpty { o.optString("image_url") },
            url = o.optString("audio_url"),
            durSec = o.optDouble("duration", 0.0),
            lyrics = o.optString("lyrics"),
            style = o.optString("style_tags").ifEmpty { o.optString("style") },
            status = normStatus(st),
            kind = kind,
            err = o.optString("error_message")
        )
    }

    private fun normStatus(st: String): String = when (st.lowercase()) {
        "completed", "complete", "playable" -> "completed"
        "failed", "error", "rejected" -> "failed"
        else -> "pending"
    }

    // ---------------- 余额 ----------------

    fun refreshBalance() {
        if (NativeCreateStore.key().isEmpty()) {
            ui { NativeCreateStore.balanceText = "" }
            return
        }
        io.execute {
            try {
                val text = http("GET", "/api/user/balance", null, 30000)
                val bal = JSONObject(text).optJSONObject("data")?.optJSONObject("balance")
                val amt = bal?.optDouble("effective_amount", Double.NaN) ?: Double.NaN
                ui {
                    NativeCreateStore.balanceText =
                        if (amt.isNaN()) "" else "余额 ¥" + String.format("%.2f", amt)
                }
            } catch (e: Exception) {
                ui { NativeCreateStore.balanceText = e.message ?: "" }
            }
        }
    }

    // ---------------- 生成 ----------------

    fun generate() {
        val st = NativeCreateStore
        if (st.submitting) return
        if (st.key().isEmpty()) {
            toast("去设置 → 底部页签，点 AI创作旁边的按钮填 key")
            return
        }
        val style = st.fStyle.trim()
        if (style.isEmpty()) {
            toast("先选或填风格")
            return
        }
        if (st.fLyrics.length > 5000 || style.length > 1000 || st.fTitle.length > 100) {
            toast("歌词/风格/标题太长了")
            return
        }
        if (st.selVoiceId.isNotEmpty() && st.fVocal != "inst") {
            // 选了克隆音色：走音色唱新歌（1.2 元出 2 首，Max 2.4 元）
            val vb = JSONObject()
            vb.put("model", st.fModel)
            vb.put("voice_id", st.selVoiceId)
            if (st.fLyrics.trim().isNotEmpty()) vb.put("lyrics", st.fLyrics.trim())
            vb.put("style_requirements", style)
            if (st.fTitle.trim().isNotEmpty()) vb.put("title", st.fTitle.trim())
            if (st.fNegative.trim().isNotEmpty()) vb.put("negative_tags", st.fNegative.trim())
            vb.put("vocal_gender", st.fVocal)
            if (st.fMax) vb.put("max_mode", true)
            if (st.fVariety >= 0) vb.put("variety", st.fVariety)
            if (st.fStyleWeight >= 0) vb.put("style_weight", st.fStyleWeight)
            if (st.fWeird >= 0) vb.put("weirdness_constraint", st.fWeird)
            submitClips("音色生成", "/api/music/voice-profile/cover", vb, "音色生成")
            return
        }
        val body = JSONObject()
        body.put("model", st.fModel)
        body.put("style_tags", style)
        if (st.fTitle.trim().isNotEmpty()) body.put("song_title", st.fTitle.trim())
        if (st.fNegative.trim().isNotEmpty()) body.put("negative_tags", st.fNegative.trim())
        if (st.fMax) body.put("max_mode", true)
        if (st.fVariety >= 0) body.put("variety", st.fVariety)
        if (st.fStyleWeight >= 0) body.put("style_weight", st.fStyleWeight)
        if (st.fWeird >= 0) body.put("weirdness_constraint", st.fWeird)
        if (st.fVocal == "inst") {
            body.put("instrumental", true)
        } else {
            if (st.fLyrics.trim().isNotEmpty()) body.put("lyrics", st.fLyrics.trim())
            body.put("vocal_gender", st.fVocal)
        }
        body.put("accept_mode", "async")
        st.submitting = true
        st.submitLabel = "提交中…"
        io.execute {
            try {
                val text = http(
                    "POST", "/api/music/create/custom", body, 120000,
                    mapOf("Idempotency-Key" to UUID.randomUUID().toString())
                )
                val data = JSONObject(text).optJSONObject("data")
                val reqId = data?.optString("request_id") ?: ""
                if (reqId.isEmpty()) {
                    // 没走 async 回执（服务端形态变了）：按歌曲数组收
                    val ws = clipsOf(text).mapNotNull { workOf(it, "生成", st.fTitle.trim()) }
                    if (ws.isEmpty()) throw ApiError("提交没成功，再试一次")
                    ui { st.upsert(ws) }
                    pollWorks(ws.map { it.id })
                } else {
                    // 受理号落盘：生成中杀后台/重启，进创作页能续查找回
                    NativeStorage.set(
                        "aq_create_pending_req",
                        reqId + "|" + st.fTitle.trim() + "|" + System.currentTimeMillis()
                    )
                    ui { st.submitLabel = "已受理，生成中…" }
                    pollRequest(reqId, st.fTitle.trim())
                }
                refreshBalance()
            } catch (e: Exception) {
                toast(e.message ?: "生成失败")
            } finally {
                ui { st.submitting = false; st.submitLabel = "" }
            }
        }
    }

    /** async 受理后轮询 requests 拿 song_id（5 秒一次，最长约 5 分钟；
     * 两条都登记或顶层到终局才收工，防第二条晚登记被漏掉） */
    private fun pollRequest(reqId: String, fallbackTitle: String) {
        if (!synchronized(polling) { polling.add("req:" + reqId) }) return
        try {
            pollRequestBody(reqId, fallbackTitle)
        } finally {
            synchronized(polling) { polling.remove("req:" + reqId) }
            NativeStorage.del("aq_create_pending_req")
        }
    }

    private fun pollRequestBody(reqId: String, fallbackTitle: String) {
        val deadline = System.currentTimeMillis() + 5 * 60 * 1000
        val seen = HashSet<String>()
        while (System.currentTimeMillis() < deadline) {
            try {
                val text = http("GET", "/api/music/requests/$reqId", null, 30000)
                val data = JSONObject(text).optJSONObject("data")
                val top = data?.optString("status") ?: ""
                val tasks = data?.optJSONArray("tasks")
                val ws = ArrayList<CreateWork>()
                if (tasks != null) for (i in 0 until tasks.length()) {
                    val t = tasks.optJSONObject(i) ?: continue
                    val sid = t.optString("song_id")
                    if (sid.isNotEmpty() && !sid.startsWith("pending:") && seen.add(sid)) {
                        ws.add(
                            CreateWork(
                                id = sid,
                                title = t.optString("title").ifEmpty { fallbackTitle },
                                url = t.optString("audio_url"),
                                durSec = t.optDouble("duration", 0.0),
                                status = normStatus(t.optString("status")),
                                kind = "生成"
                            )
                        )
                    }
                }
                if (ws.isNotEmpty()) {
                    ui { NativeCreateStore.upsert(ws) }
                    pollWorks(ws.map { it.id })
                }
                if (top == "failed" && seen.isEmpty()) {
                    toast(data?.optString("error_message")?.ifEmpty { "生成失败，费用已退回" }
                        ?: "生成失败，费用已退回")
                    return
                }
                if (seen.size >= 2 || top == "completed" || top == "failed") return
            } catch (e: Exception) {
                // 轮询失败不中断，等下一轮
            }
            Thread.sleep(5000)
        }
        if (seen.isEmpty()) toast("生成超时，稍后在作品列表看")
    }

    /** 轮询一批作品到完成/失败（4 秒一次，最长约 10 分钟） */
    fun pollWorks(ids: List<String>) {
        val todo = ids.filter { synchronized(polling) { polling.add(it) } }
        if (todo.isEmpty()) return
        io.execute {
            try {
                val deadline = System.currentTimeMillis() + 10 * 60 * 1000
                var remain = todo
                while (remain.isNotEmpty() && System.currentTimeMillis() < deadline) {
                    try {
                        val text = http(
                            "POST", "/api/music/query",
                            JSONObject().put("song_ids", remain.joinToString(",")), 30000
                        )
                        val done = HashSet<String>()
                        for (o in clipsOf(text)) {
                            val w = workOf(o, "") ?: continue
                            ui {
                                val cur = NativeCreateStore.works.firstOrNull { it.id == w.id }
                                if (cur != null) {
                                    if (w.title.isNotEmpty()) cur.title = w.title
                                    if (w.cover.isNotEmpty() &&
                                        !cur.cover.startsWith("data:")
                                    ) cur.cover = w.cover
                                    if (w.url.isNotEmpty()) cur.url = w.url
                                    if (w.durSec > 0) cur.durSec = w.durSec
                                    if (w.lyrics.isNotEmpty()) cur.lyrics = w.lyrics
                                    if (w.style.isNotEmpty()) cur.style = w.style
                                    cur.status = w.status
                                    cur.err = w.err
                                    NativeCreateStore.touch()
                                }
                            }
                            if (w.status != "pending") done.add(w.id)
                        }
                        remain = remain.filter { it !in done }
                    } catch (_: Exception) {
                    }
                    if (remain.isNotEmpty()) Thread.sleep(4000)
                }
            } finally {
                synchronized(polling) { polling.removeAll(todo.toSet()) }
                refreshBalance()
            }
        }
    }

    fun pollPending() {
        if (NativeCreateStore.key().isEmpty()) return
        val ids = NativeCreateStore.works.filter { it.status == "pending" }.map { it.id }
        if (ids.isNotEmpty()) pollWorks(ids)
        // 杀后台时没登记上的生成受理单：续查
        try {
            val raw = NativeStorage.get("aq_create_pending_req")
            if (!raw.isNullOrEmpty()) {
                val parts = raw.split("|")
                val ts = parts.getOrNull(2)?.toLongOrNull() ?: 0L
                if (System.currentTimeMillis() - ts < 30 * 60 * 1000 && parts[0].isNotEmpty()) {
                    val title = parts.getOrNull(1) ?: ""
                    io.execute { pollRequest(parts[0], title) }
                } else {
                    NativeStorage.del("aq_create_pending_req")
                }
            }
        } catch (_: Exception) {
        }
        // 同步提交（续写/翻唱/母带/分轨）中途被杀：从账号历史找回
        try {
            val raw = NativeStorage.get("aq_create_pending_op")
            if (!raw.isNullOrEmpty()) {
                val o = JSONObject(raw)
                val ts = o.optLong("ts", 0L)
                if (System.currentTimeMillis() - ts < 30 * 60 * 1000) {
                    io.execute {
                        recoverFromHistory(
                            o.optString("label"), o.optString("kind"),
                            o.optString("sourceId"), ts
                        )
                    }
                } else {
                    NativeStorage.del("aq_create_pending_op")
                }
            }
        } catch (_: Exception) {
        }
    }

    /** 同步提交响应丢失时从账号历史找回新作品（防重复点重复扣费） */
    private fun recoverFromHistory(label: String, kind: String, sourceId: String, sinceTs: Long) {
        try {
            val path = if ((kind == "分轨" || kind == "去人声") && sourceId.isNotEmpty()) {
                "/api/music/songs?stem_only=1&source_song_id=" + sourceId + "&page_size=50"
            } else {
                "/api/music/songs?p=1&page_size=50"
            }
            val text = http("GET", path, null, 30000)
            val known = NativeCreateStore.works.map { it.id }.toSet()
            val found = ArrayList<CreateWork>()
            for (o in clipsOf(text)) {
                val w = workOf(o, kind) ?: continue
                if (w.id in known) continue
                // 历史 created_at 是 Unix 秒；只收提交时间附近的新作品
                val createdSec = o.optLong("created_at", 0L)
                if (createdSec > 0 && createdSec * 1000 < sinceTs - 120000) continue
                found.add(w)
            }
            if (found.isNotEmpty()) {
                ui { NativeCreateStore.upsert(found) }
                pollWorks(found.map { it.id })
                toast(label + "已找回 " + found.size + " 条，别重复提交")
            }
        } catch (_: Exception) {
        } finally {
            NativeStorage.del("aq_create_pending_op")
        }
    }

    // ---------------- AI 帮写歌词 ----------------

    fun aiWriteLyrics(theme: String) {
        val st = NativeCreateStore
        if (st.aiWriting) return
        st.aiWriting = true
        io.execute {
            try {
                val text: String
                if (st.key().isNotEmpty()) {
                    // suno-api.io 歌词生成：免费额度每天 300 次
                    val body = JSONObject()
                    body.put("model", "suno-v6.1")
                    body.put(
                        "instruction",
                        "请用中文写一首歌词，主题是：" + theme +
                            "。带 [Verse] 和 [Chorus] 段落标记，每行短一些、押韵顺口。"
                    )
                    if (st.fStyle.trim().isNotEmpty()) body.put("style", st.fStyle.trim())
                    if (st.fTitle.trim().isNotEmpty()) body.put("title", st.fTitle.trim())
                    val resp = http("POST", "/api/lyrics/generate", body, 120000)
                    val data = JSONObject(resp).optJSONObject("data")
                    text = data?.optString("edited_lyrics")?.ifEmpty { data.optString("lyrics") }
                        ?: ""
                } else if (NativeAi.configured()) {
                    val msgs = JSONArray()
                    msgs.put(
                        JSONObject().put("role", "user").put(
                            "content",
                            "请用中文写一首歌词，主题是：" + theme +
                                "。带 [Verse] 和 [Chorus] 段落标记，每行短一些、押韵顺口。只输出歌词本身。"
                        )
                    )
                    text = NativeAi.chat(msgs, 1200)
                } else {
                    throw ApiError("去设置 → 底部页签，点 AI创作旁边的按钮填 key，或先配好 AI通用配置")
                }
                if (text.trim().isEmpty()) throw ApiError("没写出来，再试一次")
                ui { st.fLyrics = text.trim() }
            } catch (e: Exception) {
                toast(e.message ?: "帮写失败")
            } finally {
                ui { st.aiWriting = false }
            }
        }
    }

    // ---------------- 作品菜单：续写/翻唱/母带/分轨 ----------------

    /** 同步受理类统一提交：长超时、防重复、收 clips 入作品列表并轮询 */
    private fun submitClips(
        label: String, path: String, body: JSONObject, kind: String,
        titlePrefix: String = "", sourceId: String = ""
    ) {
        val st = NativeCreateStore
        if (st.submitting) return
        if (st.key().isEmpty()) {
            toast("去设置 → 底部页签，点 AI创作旁边的按钮填 key")
            return
        }
        st.submitting = true
        st.submitLabel = label + "提交中…"
        val submitTs = System.currentTimeMillis()
        NativeStorage.set(
            "aq_create_pending_op",
            JSONObject().put("label", label).put("kind", kind)
                .put("sourceId", sourceId).put("ts", submitTs).toString()
        )
        io.execute {
            try {
                val text = http("POST", path, body, 320000)
                val ws = clipsOf(text).mapNotNull { o ->
                    val w = workOf(o, kind) ?: return@mapNotNull null
                    if (titlePrefix.isNotEmpty() && !w.title.startsWith(titlePrefix)) {
                        w.title = titlePrefix + w.title
                    }
                    w
                }
                if (ws.isEmpty()) throw ApiError(label + "没成功，再试一次")
                NativeStorage.del("aq_create_pending_op")
                ui { st.upsert(ws) }
                toast(label + "已提交，生成中")
                pollWorks(ws.map { it.id })
            } catch (e: ApiError) {
                if (e.definite) {
                    NativeStorage.del("aq_create_pending_op")
                    toast(e.message ?: (label + "失败"))
                } else {
                    // 超时/断网：可能已受理扣费，别让用户重复点，先找回
                    toast("提交结果不确定，正在找回，别重复点")
                    recoverFromHistory(label, kind, sourceId, submitTs)
                }
            } catch (e: Exception) {
                toast(e.message ?: (label + "失败"))
            } finally {
                ui { st.submitting = false; st.submitLabel = "" }
                refreshBalance()
            }
        }
    }

    fun extend(w: CreateWork, prompt: String, continueAt: Double) {
        val body = JSONObject()
        body.put("audioId", w.id)
        body.put("prompt", prompt)
        body.put("continueAt", continueAt)
        body.put("model", "suno-v6.1")
        if (w.style.isNotEmpty()) body.put("style", w.style)
        if (w.title.isNotEmpty()) body.put("title", w.title + "（续写）")
        submitClips("续写", "/api/music/extend", body, "续写", sourceId = w.id)
    }

    fun cover(w: CreateWork, style: String, lyrics: String) {
        val body = JSONObject()
        body.put("sourceClipId", w.id)
        body.put("model", "suno-v6.1")
        body.put("customMode", true)
        if (w.url.isNotEmpty()) body.put("sourceAudioUrl", w.url)
        if (lyrics.trim().isNotEmpty()) body.put("prompt", lyrics.trim())
        if (style.trim().isNotEmpty()) body.put("style", style.trim())
        if (w.title.isNotEmpty()) body.put("title", w.title + "（翻唱）")
        submitClips("翻唱", "/api/music/generate-from-source", body, "翻唱", sourceId = w.id)
    }

    fun remaster(w: CreateWork) {
        val body = JSONObject()
        body.put("song_id", w.id)
        body.put("model", "suno-v6")
        submitClips("母带", "/api/music/remaster", body, "母带", sourceId = w.id)
    }

    fun separate(w: CreateWork, twelve: Boolean) {
        val body = JSONObject()
        body.put("song_id", w.id)
        body.put("stem_mode", if (twelve) "twelve" else "two")
        if (w.url.isNotEmpty()) body.put("source_audio_url", w.url)
        if (w.title.isNotEmpty()) body.put("source_title", w.title)
        submitClips(
            "分轨", "/api/music/separate", body, "分轨",
            titlePrefix = if (w.title.isNotEmpty()) w.title + " " else "",
            sourceId = w.id
        )
    }

    // 编辑小工具（各 0.6 元一次，出 1 条新作品，原歌不动）

    private fun editBody(w: CreateWork, suffix: String): JSONObject {
        val body = JSONObject()
        body.put("model", "suno-v6.1")
        body.put("source_clip_id", w.id)
        if (w.title.isNotEmpty()) body.put("song_title", w.title + suffix)
        return body
    }

    fun crop(w: CreateWork, startS: Double, endS: Double) {
        val body = editBody(w, "（裁剪）")
        body.put("crop_start_s", startS)
        body.put("crop_end_s", endS)
        submitClips("裁剪", "/api/music/crop", body, "裁剪", sourceId = w.id)
    }

    fun removeSection(w: CreateWork, startS: Double, endS: Double) {
        val body = editBody(w, "（删减）")
        body.put("crop_start_s", startS)
        body.put("crop_end_s", endS)
        submitClips("删减", "/api/music/remove-section", body, "删减", sourceId = w.id)
    }

    fun fade(w: CreateWork, direction: String, seconds: Double) {
        val body = editBody(w, if (direction == "in") "（淡入）" else "（淡出）")
        body.put("direction", direction)
        body.put("duration_seconds", seconds)
        submitClips(
            if (direction == "in") "淡入" else "淡出",
            "/api/music/fade", body, "淡入淡出", sourceId = w.id
        )
    }

    fun speed(w: CreateWork, multiplier: Double) {
        val body = editBody(w, "（" + multiplier + " 倍速）")
        body.put("speed_multiplier", multiplier)
        body.put("keep_pitch", true)
        submitClips("变速", "/api/music/speed", body, "变速", sourceId = w.id)
    }

    fun reverse(w: CreateWork) {
        submitClips("倒放", "/api/music/reverse", editBody(w, "（倒放）"), "倒放", sourceId = w.id)
    }

    /** 免费歌词时间轴：POST /api/lyrics/timeline，逐段 word 带换行，
     * 按换行并行、行首时间为段 start_s，拼成 LRC 存作品（只拉一次） */
    fun fetchTimeline(w: CreateWork) {
        if (w.lrc.isNotEmpty() || w.lrcTried || w.status != "completed") return
        if (NativeCreateStore.key().isEmpty()) return
        try {
            val text = http(
                "POST", "/api/lyrics/timeline",
                JSONObject().put("song_id", w.id).put("model", "suno-v6.1"), 60000
            )
            val arr = try {
                org.json.JSONArray(text.trim())
            } catch (_: Exception) {
                JSONObject(text).optJSONArray("lyrics") ?: org.json.JSONArray()
            }
            val sb = StringBuilder()
            var lineStart = -1.0
            val lineText = StringBuilder()
            fun flush() {
                val t = lineText.toString().trim()
                if (t.isNotEmpty() && lineStart >= 0 &&
                    !(t.startsWith("[") && t.endsWith("]")) &&
                    !t.startsWith("Instrumental", true)
                ) {
                    val cs = (lineStart * 100).toInt()
                    sb.append(String.format("[%02d:%02d.%02d]", cs / 6000, (cs / 100) % 60, cs % 100))
                    sb.append(t).append("\n")
                }
                lineText.clear()
                lineStart = -1.0
            }
            for (i in 0 until arr.length()) {
                val seg = arr.optJSONObject(i) ?: continue
                val word = seg.optString("word")
                val start = seg.optDouble("start_s", -1.0)
                if (word.isEmpty()) continue
                val parts = word.split("\n")
                for ((pi, part) in parts.withIndex()) {
                    if (pi > 0) flush()
                    if (part.isNotEmpty()) {
                        if (lineStart < 0) lineStart = start
                        lineText.append(part)
                    }
                }
            }
            flush()
            if (sb.isNotEmpty()) {
                w.lrc = sb.toString()
            } else {
                // 拉过没结果（纯音乐等）：记标记，以后点播不再白等
                w.lrcTried = true
            }
            ui { NativeCreateStore.touch() }
        } catch (_: Exception) {
        }
    }

    /** 喜欢/最近等处点播创作作品前刷新过期直链（按 songmid 里的作品号 query） */
    fun refreshSongUrls(songs: List<JSONObject>) {
        val map = HashMap<String, JSONObject>()
        for (s in songs) {
            val mid = s.optString("songmid")
            if (s.optString("source") == "suno" && mid.startsWith("suno_")) {
                map[mid.removePrefix("suno_")] = s
            }
        }
        if (map.isEmpty() || NativeCreateStore.key().isEmpty()) return
        try {
            val text = http(
                "POST", "/api/music/query",
                JSONObject().put("song_ids", map.keys.joinToString(",")), 20000
            )
            for (o in clipsOf(text)) {
                val nw = workOf(o, "") ?: continue
                val s = map[nw.id] ?: continue
                if (nw.url.isNotEmpty()) s.put("luri", nw.url)
                // -714：自选封面（data URI）优先，不被服务端封面盖掉
                val cw = NativeCreateStore.works.firstOrNull { it.id == nw.id }
                if (cw != null && cw.cover.startsWith("data:")) {
                    s.put("cover", cw.cover)
                } else if (nw.cover.isNotEmpty()) s.put("cover", nw.cover)
                if (nw.lyrics.isNotEmpty()) s.put("lyrics", nw.lyrics)
                // 顺带把时间轴补进作品存档
                val w = NativeCreateStore.works.firstOrNull { it.id == nw.id }
                if (w != null) {
                    if (nw.url.isNotEmpty()) w.url = nw.url
                    fetchTimeline(w)
                    if (w.lrc.isNotEmpty()) s.put("lrc", w.lrc)
                }
            }
            ui { NativeCreateStore.touch() }
        } catch (_: Exception) {
        }
    }

    // ---------------- 播放/下载 ----------------

    private fun songJson(w: CreateWork): JSONObject {
        val o = JSONObject()
        o.put("songmid", "suno_" + w.id)
        o.put("name", w.title.ifEmpty { "AI 创作" })
        o.put("artist", "AI 创作")
        o.put("album", "AI 创作")
        o.put("cover", w.cover)
        o.put("luri", w.url)
        o.put("source", "suno")
        // 实际歌词随歌走：播放页直接用，不按歌名去平台匹配（会配到同名真歌的词）
        if (w.lyrics.isNotEmpty()) o.put("lyrics", w.lyrics)
        if (w.lrc.isNotEmpty()) o.put("lrc", w.lrc)
        if (w.style.isNotEmpty()) o.put("style", w.style)
        if (w.durSec > 0) o.put("interval", w.durSec.toInt())
        return o
    }

    fun play(w: CreateWork) {
        if (w.status != "completed" || w.url.isEmpty()) {
            toast(if (w.status == "failed") "这首生成失败了" else "还在生成中")
            return
        }
        io.execute {
            // audio_url 7 天过期：播前把队列里全部作品地址刷新一遍（免费）
            val doneWorks = NativeCreateStore.works.filter {
                it.status == "completed" && it.url.isNotEmpty()
            }
            refreshUrls(doneWorks)
            fetchTimeline(w)
            ui {
                try {
                    val done = NativeCreateStore.works.filter {
                        it.status == "completed" && it.url.isNotEmpty()
                    }
                    val arr = JSONArray()
                    for (x in done) arr.put(songJson(x))
                    val act = MainActivity.instance ?: return@ui
                    val mode = try {
                        KeepAliveService.instance?.queueUiSnapshot()?.optString("mode", "list")
                            ?: "list"
                    } catch (_: Exception) {
                        "list"
                    }
                    val snap = JSONObject()
                    snap.put("v", 3)
                    snap.put("mode", mode.ifEmpty { "list" })
                    snap.put("curKey", AqData.keyOf(songJson(w)))
                    snap.put("queue", arr)
                    act.startService(
                        Intent(act, KeepAliveService::class.java)
                            .setAction(KeepAliveService.ACTION_QUEUE_SNAPSHOT)
                            .putExtra("json", snap.toString())
                    )
                    act.startService(
                        Intent(act, KeepAliveService::class.java)
                            .setAction(KeepAliveService.ACTION_BRAIN_CMD)
                            .putExtra("cmd", "playkey")
                            .putExtra("key", AqData.keyOf(songJson(w)))
                    )
                } catch (_: Exception) {
                }
            }
        }
    }

    /** 批量 query 刷新作品的过期链接（免费） */
    private fun refreshUrls(list: List<CreateWork>) {
        if (list.isEmpty() || NativeCreateStore.key().isEmpty()) return
        try {
            val text = http(
                "POST", "/api/music/query",
                JSONObject().put("song_ids", list.joinToString(",") { it.id }), 20000
            )
            var changed = false
            for (o in clipsOf(text)) {
                val nw = workOf(o, "") ?: continue
                val cur = list.firstOrNull { it.id == nw.id } ?: continue
                if (nw.url.isNotEmpty() && nw.url != cur.url) {
                    cur.url = nw.url
                    changed = true
                }
                if (nw.cover.isNotEmpty() && nw.cover != cur.cover &&
                    !cur.cover.startsWith("data:")
                ) {
                    cur.cover = nw.cover
                    changed = true
                }
                if (nw.lyrics.isNotEmpty() && nw.lyrics != cur.lyrics) {
                    cur.lyrics = nw.lyrics
                    changed = true
                }
            }
            if (changed) ui { NativeCreateStore.touch() }
        } catch (_: Exception) {
        }
    }


    // ---------------- 二期生成侧：音色/上传/音效/演讲/MIDI/扩写 ----------------

    /** multipart 上传（音色样本、源音频）：fields 文本字段 + file 文件 */
    private fun httpMultipart(
        path: String, fields: Map<String, String>,
        fileName: String, fileBytes: ByteArray, mime: String
    ): String {
        val key = NativeCreateStore.key()
        if (key.isEmpty()) throw ApiError("去设置 → 底部页签，点 AI创作旁边的按钮填 key")
        val boundary = "aq" + UUID.randomUUID().toString().replace("-", "")
        var conn: HttpURLConnection? = null
        try {
            conn = URL(BASE + path).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 30000
            conn.readTimeout = 300000
            conn.doOutput = true
            conn.setRequestProperty("Authorization", "Bearer $key")
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            conn.outputStream.use { out ->
                fun w(t: String) = out.write(t.toByteArray(Charsets.UTF_8))
                for ((k, v) in fields) {
                    w("--$boundary\r\nContent-Disposition: form-data; name=\"$k\"\r\n\r\n$v\r\n")
                }
                w("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$fileName\"\r\nContent-Type: $mime\r\n\r\n")
                out.write(fileBytes)
                w("\r\n--$boundary--\r\n")
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = if (stream != null) {
                val t = stream.readBytes().toString(Charsets.UTF_8)
                try { stream.close() } catch (_: Exception) {}
                t
            } else ""
            if (code !in 200..299) throw ApiError(errText(code, text))
            try {
                val o = JSONObject(text)
                if (o.has("success") && !o.optBoolean("success", true)) {
                    throw ApiError(o.optString("message").ifEmpty { "请求失败" })
                }
            } catch (e: ApiError) {
                throw e
            } catch (_: Exception) {
            }
            return text
        } catch (e: ApiError) {
            throw e
        } catch (e: Exception) {
            throw ApiError("网络失败：" + (e.message ?: e.javaClass.simpleName), definite = false)
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    fun readUriBytes(uriStr: String): Pair<String, ByteArray>? {
        val act = MainActivity.instance ?: return null
        return try {
            val uri = android.net.Uri.parse(uriStr)
            var name = "audio.mp3"
            act.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && c.moveToFirst()) name = c.getString(i) ?: name
            }
            val bytes = act.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return null
            name to bytes
        } catch (_: Exception) {
            null
        }
    }

    fun refreshVoices() {
        val st = NativeCreateStore
        if (st.key().isEmpty()) return
        io.execute {
            try {
                val text = http("GET", "/api/music/voice-profile/list", null, 30000)
                val data = JSONObject(text).opt("data")
                val arr = when (data) {
                    is JSONArray -> data
                    is JSONObject -> data.optJSONArray("items") ?: data.optJSONArray("voices")
                        ?: JSONArray()
                    else -> JSONArray()
                }
                val list = ArrayList<Pair<String, String>>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("voice_id")
                    if (id.isEmpty()) continue
                    if (o.optString("status").isNotEmpty() &&
                        o.optString("status") != "ready"
                    ) continue
                    list.add(id to o.optString("title").ifEmpty { "我的音色" })
                }
                ui {
                    st.voices = list
                    if (st.selVoiceId.isNotEmpty() && list.none { it.first == st.selVoiceId }) {
                        st.selVoiceId = ""
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun mimeOf(name: String): String =
        when (name.substringAfterLast('.', "").lowercase()) {
            "wav" -> "audio/wav"
            "m4a", "mp4" -> "audio/mp4"
            "aac" -> "audio/aac"
            "flac" -> "audio/flac"
            "ogg" -> "audio/ogg"
            else -> "audio/mpeg"
        }

    fun createVoice(uriStr: String, enhanced: Boolean) {
        val st = NativeCreateStore
        if (st.voiceBusy || st.key().isEmpty()) return
        st.voiceBusy = true
        io.execute {
            try {
                val (name, bytes) = readUriBytes(uriStr)
                    ?: throw ApiError("读不到这个文件")
                if (bytes.size > 10 * 1024 * 1024) {
                    throw ApiError("样本超过 10MB，先剪短或压缩")
                }
                val title = name.substringBeforeLast('.').ifEmpty { "我的音色" }
                val text = httpMultipart(
                    "/api/music/voice-profile/create",
                    mapOf(
                        "title" to title, "file_name" to name,
                        "source_file_name" to name, "source_kind" to "upload",
                        "enhanced" to enhanced.toString()
                    ),
                    name, bytes, mimeOf(name)
                )
                val data = JSONObject(text).optJSONObject("data")
                val vid = data?.optString("voice_id") ?: ""
                if (vid.isEmpty()) throw ApiError("音色没建出来，再试一次")
                if (!enhanced) ui { st.selVoiceId = vid }
                if (enhanced) {
                    toast("强化克隆处理中，好了会提示")
                    // 轮询音色列表到就绪（最长约 5 分钟），好了自动选上
                    val deadline = System.currentTimeMillis() + 5 * 60 * 1000
                    var ready = false
                    while (System.currentTimeMillis() < deadline && !ready) {
                        Thread.sleep(10000)
                        try {
                            val lt = http("GET", "/api/music/voice-profile/list", null, 30000)
                            val data2 = JSONObject(lt).opt("data")
                            val arr = when (data2) {
                                is JSONArray -> data2
                                is JSONObject -> data2.optJSONArray("items")
                                    ?: data2.optJSONArray("voices") ?: JSONArray()
                                else -> JSONArray()
                            }
                            for (i in 0 until arr.length()) {
                                val o = arr.optJSONObject(i) ?: continue
                                if (o.optString("voice_id") == vid &&
                                    o.optString("status") == "ready"
                                ) ready = true
                            }
                        } catch (_: Exception) {
                        }
                    }
                    if (ready) {
                        ui { st.selVoiceId = vid }
                        toast("强化音色建好了，已选上")
                    } else {
                        toast("强化克隆还在处理，过会儿点「选择/新建」刷新")
                    }
                } else {
                    toast("音色建好了，已选上，生成就是用这个声音唱")
                }
                refreshVoices()
            } catch (e: Exception) {
                toast(e.message ?: "建音色失败")
            } finally {
                ui { st.voiceBusy = false }
                refreshBalance()
            }
        }
    }

    fun deleteVoice(voiceId: String) {
        io.execute {
            try {
                http(
                    "POST", "/api/music/voice-profile/delete",
                    JSONObject().put("voice_id", voiceId), 30000
                )
                ui {
                    if (NativeCreateStore.selVoiceId == voiceId) {
                        NativeCreateStore.selVoiceId = ""
                    }
                }
                toast("音色已删除")
                refreshVoices()
            } catch (e: Exception) {
                toast(e.message ?: "删除失败")
            }
        }
    }

    /** -717：恢复原封面：本地存了原地址直接用；没存（旧版换的）向服务端查一次 */
    fun restoreCover(w: CreateWork) {
        io.execute {
            try {
                var orig = w.origCover
                if (orig.isEmpty() || orig.startsWith("data:")) {
                    val text = http(
                        "POST", "/api/music/query",
                        JSONObject().put("song_ids", w.id), 20000
                    )
                    for (o in clipsOf(text)) {
                        val nw = workOf(o, "") ?: continue
                        if (nw.id == w.id && nw.cover.isNotEmpty()) orig = nw.cover
                    }
                }
                if (orig.isEmpty() || orig.startsWith("data:")) {
                    toast("没找到原封面")
                    return@execute
                }
                ui {
                    NativeCreateStore.works = NativeCreateStore.works.map {
                        if (it.id == w.id) it.copy(cover = orig, origCover = "") else it
                    }
                    NativeCreateStore.persist()
                }
                syncLibraryCover(w, orig)
                toast("已恢复原封面")
            } catch (e: Exception) {
                toast(e.message ?: "恢复原封面失败")
            }
        }
    }

    /** -715：换封面同步资料库：喜欢/最近/已下载名单里同首歌的封面一起换，
     *  已下载到本地的文件重写封面标签（本地列表封面从文件抠，跟着变） */
    private fun syncLibraryCover(w: CreateWork, dataUri: String) {
        try {
            for (key in listOf("aq_fav", "aq_recent", "aq_dl")) {
                val raw = NativeStorage.get(key) ?: continue
                val arr = JSONArray(raw)
                var changed = false
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (o.optString("songmid") == "suno_" + w.id ||
                        (o.optString("source") == "suno" &&
                            o.optString("songmid").removePrefix("suno_") == w.id)
                    ) {
                        o.put("cover", dataUri)
                        changed = true
                    }
                }
                if (changed) NativeStorage.set(key, arr.toString())
            }
            NativeLibEngine.onStorageChanged("aq_fav")
        } catch (_: Exception) {
        }
        try {
            val song = songJson(w)
            KeepAliveService.instance?.updateCoverForSong("suno_" + w.id, dataUri)
        KeepAliveService.instance?.retagDownloadCover(
                AqData.keyOf(song), w.title, "AI 创作", dataUri
            )
            NativeLibEngine.onLocalChanged()
        } catch (_: Exception) {
        }
    }

    /** -714：选图换封面（免费，纯本地）：居中裁方、压到 800px 存 data URI；
     *  刷新链接时见 data: 不覆盖（见 refreshUrls） */
    fun setCustomCover(w: CreateWork, uriStr: String) {
        io.execute {
            try {
                val (_, bytes) = readUriBytes(uriStr)
                    ?: throw ApiError("读不到这张图")
                val bounds = android.graphics.BitmapFactory.Options()
                    .apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    throw ApiError("这张图打不开，换一张试试")
                }
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 800 &&
                    bounds.outHeight / (sample * 2) >= 800
                ) sample *= 2
                val opts = android.graphics.BitmapFactory.Options()
                    .apply { inSampleSize = sample }
                var bmp = android.graphics.BitmapFactory
                    .decodeByteArray(bytes, 0, bytes.size, opts)
                    ?: throw ApiError("这张图打不开，换一张试试")
                // -717：读 EXIF 方向标记摆正，竖拍照片不横过来
                try {
                    val exif = android.media.ExifInterface(
                        java.io.ByteArrayInputStream(bytes)
                    )
                    val ori = exif.getAttributeInt(
                        android.media.ExifInterface.TAG_ORIENTATION,
                        android.media.ExifInterface.ORIENTATION_NORMAL
                    )
                    val m = android.graphics.Matrix()
                    when (ori) {
                        android.media.ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
                        android.media.ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
                        android.media.ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
                        android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL ->
                            m.postScale(-1f, 1f)
                        android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL ->
                            m.postScale(1f, -1f)
                    }
                    if (!m.isIdentity) {
                        bmp = android.graphics.Bitmap.createBitmap(
                            bmp, 0, 0, bmp.width, bmp.height, m, true
                        )
                    }
                } catch (_: Exception) {
                }
                val side = minOf(bmp.width, bmp.height)
                val cropped = android.graphics.Bitmap.createBitmap(
                    bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side
                )
                val scaled = if (side > 800) android.graphics.Bitmap
                    .createScaledBitmap(cropped, 800, 800, true) else cropped
                val out = java.io.ByteArrayOutputStream()
                scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
                val dataUri = "data:image/jpeg;base64," + android.util.Base64
                    .encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
                // -715：换新对象进列表，作品行立刻重画（原对象改字段列表不刷新）；
                // 资料库喜欢/最近/已下载名单同步换，已下载文件重写封面标签
                ui {
                    NativeCreateStore.works = NativeCreateStore.works.map {
                        if (it.id == w.id) it.copy(
                            cover = dataUri,
                            origCover = if (it.cover.startsWith("data:")) it.origCover
                            else it.cover
                        ) else it
                    }
                    NativeCreateStore.persist()
                }
                syncLibraryCover(w, dataUri)
                toast("封面换好了")
            } catch (e: Exception) {
                toast(e.message ?: "换封面失败")
            }
        }
    }

    /** 用克隆音色翻唱已有作品 */
    fun voiceCoverWork(w: CreateWork) {
        val st = NativeCreateStore
        if (st.selVoiceId.isEmpty()) {
            toast("先在上面选一个克隆音色")
            return
        }
        val body = JSONObject()
        body.put("model", "suno-v6.1")
        body.put("voice_id", st.selVoiceId)
        body.put("song_clip_id", w.id)
        if (w.lyrics.isNotEmpty()) body.put("lyrics", w.lyrics)
        if (w.style.isNotEmpty()) body.put("style_requirements", w.style)
        if (w.title.isNotEmpty()) body.put("title", w.title + "（音色翻唱）")
        submitClips("音色翻唱", "/api/music/voice-profile/cover", body, "音色翻唱", sourceId = w.id)
    }

    /** 上传本地音频翻唱：先免费上传拿 clip，再翻唱 */
    fun uploadCover(uriStr: String, style: String, lyrics: String) {
        val st = NativeCreateStore
        if (st.submitting) return
        if (st.key().isEmpty()) {
            toast("去设置 → 底部页签，点 AI创作旁边的按钮填 key")
            return
        }
        st.submitting = true
        st.submitLabel = "上传中…"
        io.execute {
            try {
                val (name, bytes) = readUriBytes(uriStr)
                    ?: throw ApiError("读不到这个文件")
                val text = httpMultipart(
                    "/api/music/upload-source",
                    mapOf(
                        "file_name" to name, "upload_type" to "file_upload",
                        "model" to "suno-v6.1"
                    ),
                    name, bytes, mimeOf(name)
                )
                val o = JSONObject(text)
                val clipId = o.optString("clip_id")
                    .ifEmpty { o.optJSONObject("data")?.optString("clip_id") ?: "" }
                if (clipId.isEmpty()) throw ApiError("上传没成功，再试一次")
                ui { st.submitting = false; st.submitLabel = "" }
                val body = JSONObject()
                body.put("sourceClipId", clipId)
                body.put("model", "suno-v6.1")
                body.put("customMode", true)
                if (lyrics.trim().isNotEmpty()) body.put("prompt", lyrics.trim())
                if (style.trim().isNotEmpty()) body.put("style", style.trim())
                body.put("title", name.substringBeforeLast('.') + "（翻唱）")
                submitClips("上传翻唱", "/api/music/generate-from-source", body, "上传翻唱")
            } catch (e: Exception) {
                toast(e.message ?: "上传翻唱失败")
                ui { st.submitting = false; st.submitLabel = "" }
            }
        }
    }

    fun sounds(desc: String, loop: Boolean) {
        val body = JSONObject()
        body.put("model", "suno-v6")
        body.put("description", desc.trim())
        body.put("type", if (loop) "loop" else "one_shot")
        body.put("loop", loop)
        submitClips("音效", "/api/music/sounds", body, "音效")
    }

    fun speech(script: String, tone: String, gender: String, backing: Boolean) {
        val st = NativeCreateStore
        val body = JSONObject()
        body.put("script", script.trim())
        if (tone.trim().isNotEmpty()) body.put("tone", tone.trim())
        if (gender.isNotEmpty()) body.put("gender", gender)
        body.put("backing_music", backing)
        body.put("model", st.fModel)
        if (st.fTitle.trim().isNotEmpty()) body.put("song_title", st.fTitle.trim())
        if (st.fMax) body.put("max_mode", true)
        if (st.fVariety >= 0) body.put("variety", st.fVariety)
        submitClips("演讲", "/api/music/speech", body, "演讲")
    }

    fun midiGenerate(uriStr: String, vocal: Boolean) {
        val st = NativeCreateStore
        if (st.submitting) return
        if (st.key().isEmpty()) {
            toast("去设置 → 底部页签，点 AI创作旁边的按钮填 key")
            return
        }
        if (st.fStyle.trim().isEmpty()) {
            toast("先填风格，MIDI 生成要靠风格编曲")
            return
        }
        if (vocal && st.fLyrics.trim().isEmpty()) {
            toast("人声模式要先填歌词")
            return
        }
        st.submitting = true
        st.submitLabel = "读 MIDI…"
        io.execute {
            try {
                val (name, bytes) = readUriBytes(uriStr)
                    ?: throw ApiError("读不到这个文件")
                if (bytes.size > 10 * 1024 * 1024) throw ApiError("MIDI 超过 10MB")
                val body = JSONObject()
                body.put("model", "suno-v6-wild")
                body.put("mode", if (vocal) "vocal" else "instrumental")
                body.put(
                    "midi_base64",
                    android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                )
                body.put("style_tags", st.fStyle.trim())
                if (vocal) body.put("lyrics", st.fLyrics.trim())
                if (st.fTitle.trim().isNotEmpty()) body.put("song_title", st.fTitle.trim())
                if (st.fNegative.trim().isNotEmpty()) {
                    body.put("negative_tags", st.fNegative.trim())
                }
                if (st.fMax) body.put("max_mode", true)
                if (st.fVariety >= 0) body.put("variety", st.fVariety)
                ui { st.submitting = false; st.submitLabel = "" }
                submitClips("MIDI 生成", "/api/music/midi", body, "MIDI 生成")
            } catch (e: Exception) {
                toast(e.message ?: "MIDI 生成失败")
                ui { st.submitting = false; st.submitLabel = "" }
            }
        }
    }

    fun boostStyle() {
        val st = NativeCreateStore
        if (st.key().isEmpty()) {
            toast("去设置 → 底部页签，点 AI创作旁边的按钮填 key")
            return
        }
        if (st.fStyle.trim().isEmpty() && st.fLyrics.trim().isEmpty()) {
            toast("先填一点风格或歌词，再扩写")
            return
        }
        io.execute {
            try {
                val body = JSONObject()
                body.put("model", st.fModel)
                if (st.fStyle.trim().isNotEmpty()) body.put("originalTags", st.fStyle.trim())
                if (st.fLyrics.trim().isNotEmpty()) body.put("lyrics", st.fLyrics.trim())
                body.put("instrumental", st.fVocal == "inst")
                val text = http("POST", "/api/music/boost-style", body, 60000)
                val up = JSONObject(text).optJSONObject("data")
                    ?.optString("upsampledStyle") ?: ""
                if (up.isEmpty()) throw ApiError("没扩写出来，再试一次")
                ui { st.fStyle = up }
                toast("风格已扩写")
            } catch (e: Exception) {
                toast(e.message ?: "扩写失败")
            }
        }
    }

    fun promptSuggestions() {
        val st = NativeCreateStore
        if (st.key().isEmpty()) {
            toast("去设置 → 底部页签，点 AI创作旁边的按钮填 key")
            return
        }
        io.execute {
            try {
                val text = http(
                    "POST", "/api/prompts/suggestions",
                    JSONObject().put("model", st.fModel), 60000
                )
                val data = JSONObject(text).optJSONObject("data")
                val tags = data?.optJSONArray("tags")
                val tagStr = if (tags != null) {
                    (0 until tags.length()).mapNotNull { tags.optString(it) }
                        .filter { it.isNotEmpty() }.joinToString(", ")
                } else ""
                val theme = data?.optJSONArray("lyrics_prompts")?.optString(0) ?: ""
                if (tagStr.isEmpty() && theme.isEmpty()) throw ApiError("没拿到灵感，再试一次")
                ui {
                    if (tagStr.isNotEmpty()) st.fStyle = tagStr
                }
                toast(
                    if (theme.isNotEmpty()) "灵感：" + theme + "（风格已填好）"
                    else "风格灵感已填好"
                )
            } catch (e: Exception) {
                toast(e.message ?: "拿灵感失败")
            }
        }
    }


    // ---------------- 二期作品侧：再创作/下载/授权 ----------------

    fun replaceSection(w: CreateWork, startS: Double, endS: Double, newLyrics: String) {
        val body = JSONObject()
        body.put("model", "suno-v6.1")
        body.put("audioId", w.id)
        body.put("startSeconds", startS)
        body.put("endSeconds", endS)
        body.put("contextLyrics", w.lyrics.ifEmpty { newLyrics })
        if (newLyrics.trim().isNotEmpty()) body.put("infillLyrics", newLyrics.trim())
        if (w.style.isNotEmpty()) body.put("style", w.style)
        if (w.title.isNotEmpty()) body.put("title", w.title + "（替换段落）")
        submitClips("替换段落", "/api/music/replace-section", body, "替换段落", sourceId = w.id)
    }

    fun editLyrics(w: CreateWork, newLyrics: String) {
        val body = JSONObject()
        body.put("model", "suno-v6")
        body.put("song_clip_id", w.id)
        body.put("new_lyrics", newLyrics.trim())
        submitClips("改歌词", "/api/music/edit-lyrics", body, "改歌词", sourceId = w.id)
    }

    fun addInstrumental(w: CreateWork, style: String) {
        val body = JSONObject()
        body.put("model", "suno-v6.1")
        body.put("source_clip_id", w.id)
        if (style.trim().isNotEmpty()) body.put("style_tags", style.trim())
        if (w.title.isNotEmpty()) body.put("song_title", w.title + "（加伴奏）")
        submitClips("加伴奏", "/api/music/add-instrumental", body, "加伴奏", sourceId = w.id)
    }

    fun addVocal(w: CreateWork, lyrics: String, style: String) {
        val body = JSONObject()
        body.put("model", "suno-v6.1")
        body.put("source_clip_id", w.id)
        if (lyrics.trim().isNotEmpty()) body.put("lyrics", lyrics.trim())
        if (style.trim().isNotEmpty()) body.put("style_tags", style.trim())
        if (w.title.isNotEmpty()) body.put("song_title", w.title + "（加人声）")
        submitClips("加人声", "/api/music/add-vocal", body, "加人声", sourceId = w.id)
    }

    fun addStem(w: CreateWork, tag: String) {
        val body = JSONObject()
        body.put("model", "suno-v6.1")
        body.put("source_clip_id", w.id)
        body.put("stem_control_tags", tag.trim().take(120))
        if (w.title.isNotEmpty()) body.put("song_title", w.title + "（加轨）")
        submitClips("加轨", "/api/music/add-stem", body, "加轨", sourceId = w.id)
    }

    fun inspo(w: CreateWork, style: String) {
        val body = JSONObject()
        body.put("model", "suno-v6.1")
        body.put("playlist_clip_ids", JSONArray().put(w.id))
        if (style.trim().isNotEmpty()) body.put("style_tags", style.trim())
        if (w.title.isNotEmpty()) body.put("song_title", w.title + "（灵感）")
        submitClips("灵感", "/api/music/inspo", body, "灵感", sourceId = w.id)
    }

    fun sample(w: CreateWork, startS: Double, endS: Double, style: String) {
        val body = JSONObject()
        body.put("model", "suno-v6.1")
        body.put("source_clip_id", w.id)
        body.put("mode", "chop")
        body.put("start_seconds", startS)
        body.put("end_seconds", endS)
        if (style.trim().isNotEmpty()) body.put("style_tags", style.trim())
        if (w.title.isNotEmpty()) body.put("song_title", w.title + "（采样）")
        submitClips("采样", "/api/music/sample", body, "采样", sourceId = w.id)
    }

    fun mashup(w: CreateWork, other: CreateWork) {
        val body = JSONObject()
        body.put("model", "suno-v6.1")
        body.put("mashup_clip_ids", JSONArray().put(w.id).put(other.id))
        if (w.style.isNotEmpty()) body.put("style_tags", w.style)
        body.put("song_title", (w.title + " × " + other.title).take(100))
        submitClips("融合", "/api/music/mashup", body, "融合", sourceId = w.id)
    }

    fun concat(w: CreateWork, infill: Boolean) {
        val body = JSONObject()
        body.put("song_id", w.id)
        body.put("is_infill", infill)
        submitClips("拼完整版", "/api/music/concat", body, "拼完整版", sourceId = w.id)
    }

    fun vocalRemoval(w: CreateWork) {
        val body = JSONObject()
        body.put("model", "suno-v6.1")
        body.put("source_clip_id", w.id)
        if (w.title.isNotEmpty()) body.put("song_title", w.title)
        submitClips(
            "去人声", "/api/music/vocal-removal", body, "去人声",
            titlePrefix = if (w.title.isNotEmpty()) w.title + " " else "",
            sourceId = w.id
        )
    }

    fun downloadWav(w: CreateWork) {
        if (w.status != "completed") {
            toast("生成完才能下载")
            return
        }
        toast("正在准备 WAV…")
        io.execute {
            try {
                val text = http(
                    "POST", "/api/music/wav",
                    JSONObject().put("model", "suno-v6.1").put("audioId", w.id),
                    320000
                )
                val data = JSONObject(text).optJSONObject("data")
                val url = data?.optString("wavUrl")?.ifEmpty { data.optString("wav_url") }
                    ?: ""
                if (url.isEmpty()) throw ApiError("WAV 还没准备好，过会儿再试")
                ui { NativeDownloads.downloadDirect(songJson(w), url) }
            } catch (e: Exception) {
                toast(e.message ?: "WAV 下载失败")
            }
        }
    }

    /** 把字节存进系统下载文件夹 */
    private fun saveBytes(name: String, mime: String, bytes: ByteArray): Boolean {
        val act = MainActivity.instance ?: return false
        return try {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name)
                put(android.provider.MediaStore.Downloads.MIME_TYPE, mime)
                put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "Download")
            }
            val uri = act.contentResolver.insert(
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
            ) ?: return false
            act.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun httpBytes(path: String, body: JSONObject?): ByteArray {
        val key = NativeCreateStore.key()
        if (key.isEmpty()) throw ApiError("去设置 → 底部页签，点 AI创作旁边的按钮填 key")
        var conn: HttpURLConnection? = null
        try {
            conn = URL(BASE + path).openConnection() as HttpURLConnection
            conn.requestMethod = if (body == null) "GET" else "POST"
            conn.connectTimeout = 30000
            conn.readTimeout = 120000
            conn.setRequestProperty("Authorization", "Bearer $key")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                val t = conn.errorStream?.readBytes()?.toString(Charsets.UTF_8) ?: ""
                throw ApiError(errText(code, t))
            }
            return conn.inputStream.use { it.readBytes() }
        } catch (e: ApiError) {
            throw e
        } catch (e: Exception) {
            throw ApiError("网络失败：" + (e.message ?: e.javaClass.simpleName), definite = false)
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    fun downloadMidi(w: CreateWork) {
        toast("正在取 MIDI…")
        io.execute {
            try {
                val bytes = httpBytes(
                    "/api/music/download-file",
                    JSONObject().put("song_id", w.id).put("kind", "midi")
                )
                val name = (w.title.ifEmpty { "track" })
                    .replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".mid"
                if (saveBytes(name, "audio/midi", bytes)) {
                    toast("MIDI 已存到下载文件夹：" + name)
                } else {
                    toast("存文件失败")
                }
            } catch (e: Exception) {
                toast(e.message ?: "MIDI 下载失败（只有分轨的轨道能下 MIDI）")
            }
        }
    }

    // 商用授权：查资格/绑身份/签发/下 PDF（免费，累计充值够门槛才行）
    fun authorization(w: CreateWork, onNeedIdentity: () -> Unit) {
        io.execute {
            try {
                val text = http("GET", "/api/music/authorization/context", null, 30000)
                val data = JSONObject(text).optJSONObject("data")
                val identity = data?.optJSONObject("identity")
                val elig = data?.optJSONObject("eligibility")
                if (identity?.optBoolean("exists", false) != true) {
                    val cur = elig?.optDouble("current_amount", 0.0) ?: 0.0
                    val need = elig?.optDouble("personal_required_amount", 200.0) ?: 200.0
                    toast("先绑授权身份（累计充值 ¥" +
                        String.format("%.0f", cur) + "，个人门槛 ¥" +
                        String.format("%.0f", need) + "）")
                    ui { onNeedIdentity() }
                    return@execute
                }
                if (elig?.optBoolean("personal_eligible", false) != true &&
                    elig?.optBoolean("company_eligible", false) != true
                ) {
                    val cur = elig?.optDouble("current_amount", 0.0) ?: 0.0
                    val need = elig?.optDouble("personal_required_amount", 200.0) ?: 200.0
                    toast("累计充值 ¥" + String.format("%.0f", cur) +
                        "，还没到个人授权门槛 ¥" + String.format("%.0f", need))
                    return@execute
                }
                val body = JSONObject()
                body.put("song_ids", JSONArray().put(w.id))
                body.put("confirm_risk_terms", true)
                val resp = http(
                    "POST", "/api/music/authorization/certificates", body, 120000
                )
                val cert = JSONObject(resp).optJSONObject("data")
                    ?.optJSONObject("certificate")
                val certId = cert?.optLong("id", 0L) ?: 0L
                if (certId <= 0) throw ApiError("授权书没签出来，再试一次")
                val pdf = httpBytes(
                    "/api/music/authorization/certificates/" + certId + "/download", null
                )
                val name = "授权书-" + (w.title.ifEmpty { "歌曲" })
                    .replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".pdf"
                if (saveBytes(name, "application/pdf", pdf)) {
                    toast("授权书已存到下载文件夹：" + name)
                } else {
                    toast("授权书签好了，但存文件失败")
                }
            } catch (e: Exception) {
                toast(e.message ?: "授权失败")
            }
        }
    }

    fun bindIdentity(
        legalName: String, idNumber: String, phone: String, email: String,
        onDone: () -> Unit
    ) {
        io.execute {
            try {
                val body = JSONObject()
                body.put("identity_type", "personal")
                body.put("legal_name", legalName.trim())
                body.put("id_number", idNumber.trim())
                body.put("contact_name", legalName.trim())
                body.put("phone", phone.trim())
                body.put("email", email.trim())
                body.put("confirm_locked", true)
                http("POST", "/api/music/authorization/identity", body, 60000)
                toast("授权身份绑好了，再点商用授权签发")
                ui { onDone() }
            } catch (e: Exception) {
                toast(e.message ?: "绑定失败")
            }
        }
    }

    fun download(w: CreateWork) {
        if (w.status != "completed" || w.url.isEmpty()) {
            toast("生成完才能下载")
            return
        }
        io.execute {
            refreshUrls(listOf(w))
            fetchTimeline(w)
            ui { NativeDownloads.downloadDirect(songJson(w), w.url) }
        }
    }
}

// ---------------- 创作页 UI（照资料库/设置页的卡片与字段样式） ----------------

private class CreatePal(dark: Boolean) {
    val bg = if (dark) Color(0xFF000000) else Color(0xFFF3F3F6)
    val card = if (dark) Color(0xFF1C1C1E) else Color(0xFFFAFAFC) // -713 与主页/设置卡片同号，弹窗共用此色
    val fill = if (dark) Color(0xFF2C2C2E) else Color(0xFFEEEEEF)
    val label = if (dark) Color(0xFFF5F5F7) else Color(0xFF1C1C1E)
    val label2 = if (dark) Color(0x99EBEBF5) else Color(0xB83C3C43)
    val label3 = if (dark) Color(0x73EBEBF5) else Color(0x8C3C3C43)
}

private val STYLE_GROUPS: List<Pair<String, List<String>>> = listOf(
    "曲风" to listOf("流行", "民谣", "摇滚", "电子", "古风", "说唱", "爵士", "R&B", "乡村", "金属", "治愈系", "儿歌"),
    "乐器" to listOf("钢琴", "木吉他", "电吉他", "弦乐", "鼓", "合成器", "古筝", "二胡", "萨克斯", "贝斯"),
    "情绪" to listOf("温暖", "伤感", "热血", "欢快", "安静", "浪漫", "励志", "怀旧")
)

@Composable
private fun CreateField(
    value: String, onChange: (String) -> Unit, placeholder: String,
    pal: CreatePal, modifier: Modifier = Modifier, singleLine: Boolean = true,
    minHeight: Int = 40, password: Boolean = false
) {
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = singleLine,
        textStyle = TextStyle(color = pal.label, fontSize = 15.sp, lineHeight = 21.sp),
        cursorBrush = SolidColor(NativeDockStore.accent),
        visualTransformation = if (password) PasswordVisualTransformation()
        else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = modifier.heightIn(min = minHeight.dp)
            .clip(RoundedCornerShape(10.dp)).background(pal.fill),
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart
            ) {
                if (value.isEmpty()) {
                    Text(placeholder, color = pal.label3, fontSize = 15.sp, lineHeight = 21.sp)
                }
                inner()
            }
        }
    )
}

@Composable
private fun CreateChip(text: String, on: Boolean, pal: CreatePal, onClick: () -> Unit) {
    val accent = NativeDockStore.accent
    Box(
        Modifier.clip(RoundedCornerShape(16.dp))
            .background(if (on) accent else pal.fill)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() }
            .padding(horizontal = 13.dp, vertical = 7.dp)
    ) {
        Text(
            text, fontSize = 14.sp,
            color = if (on) Color.White else pal.label,
            fontWeight = if (on) FontWeight(600) else FontWeight(400)
        )
    }
}

@Composable
private fun CreateSeg(
    opts: List<Pair<String, String>>, cur: String, pal: CreatePal,
    onPick: (String) -> Unit
) {
    val accent = NativeDockStore.accent
    Row(
        Modifier.fillMaxWidth().height(38.dp)
            .background(pal.fill, RoundedCornerShape(9.dp)).padding(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for ((v, t) in opts) {
            val on = cur == v
            Box(
                Modifier.weight(1f).height(34.dp)
                    .background(if (on) accent else Color.Transparent, RoundedCornerShape(7.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onPick(v) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    t, fontSize = 14.sp,
                    color = if (on) Color.White else pal.label2,
                    fontWeight = if (on) FontWeight(600) else FontWeight(400)
                )
            }
        }
    }
}

@Composable
private fun CreateDialog(
    title: String, pal: CreatePal, onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    // -719：卡片在场时返回键先关卡，不回主页
    androidx.compose.runtime.DisposableEffect(Unit) {
        NativeCreateStore.dialogCount++
        onDispose { NativeCreateStore.dialogCount-- }
    }
    var seenBack by remember { mutableStateOf(NativeCreateStore.backSignal) }
    LaunchedEffect(NativeCreateStore.backSignal) {
        if (NativeCreateStore.backSignal != seenBack) {
            seenBack = NativeCreateStore.backSignal
            onDismiss()
        }
    }
    // 卡片全盖 Dock：走系统 Dialog 窗口，迷你条导航栏一起变灰点不了
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onDismiss() },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 28.dp)
                .clip(RoundedCornerShape(16.dp)).background(pal.card)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {}
                .padding(20.dp)
        ) {
            Text(title, color = pal.label, fontSize = 17.sp, fontWeight = FontWeight(600))
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
    }
}

@Composable
private fun CreatePinkBtn(
    text: String, enabled: Boolean = true, modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier.height(46.dp).clip(RoundedCornerShape(11.dp))
            .background(NativeDockStore.accent)
            .alpha(if (enabled) 1f else 0.5f)
            .then(
                if (enabled) Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onClick() } else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight(600))
    }
}

@Composable
private fun WorkCover(url: String, pal: CreatePal, size: Int = 52) {
    var bmp by remember(url) { mutableStateOf(CoverCache.get(url)) }
    LaunchedEffect(url) { if (bmp == null && url.isNotEmpty()) bmp = CoverCache.load(url) }
    val b = bmp
    if (b != null) {
        Image(
            bitmap = b.asImageBitmap(), contentDescription = null,
            modifier = Modifier.size(size.dp).clip(RoundedCornerShape(10.dp)),
            contentScale = ContentScale.Crop
        )
    } else {
        Box(
            Modifier.size(size.dp).clip(RoundedCornerShape(10.dp)).background(pal.fill),
            contentAlignment = Alignment.Center
        ) {
            Text("♪", color = pal.label3, fontSize = 22.sp)
        }
    }
}

private fun fmtDur(sec: Double): String {
    if (sec <= 0) return ""
    val s = sec.toInt()
    return (s / 60).toString() + ":" + String.format("%02d", s % 60)
}

/** -721：填 key 卡片共用（设置页打开；创作页不再放 key 入口） */
@Composable
fun NativeCreateKeyDialog() {
    val st = NativeCreateStore
    val dark = NativeDockStore.dark
    val pal = remember(dark) { CreatePal(dark) }
    var keyInput by remember { mutableStateOf("") }
    LaunchedEffect(st.keyDialog) {
        if (st.keyDialog) keyInput = st.key()
    }
    if (st.keyDialog) {
        Box(Modifier.fillMaxSize().zIndex(6f)) {
                CreateDialog("AI创作配置", pal, onDismiss = { st.keyDialog = false }) {
                    Text(
                        "去 suno-api.io 注册充值后，在控制台创建 key 填到这里。key 只存在你手机里。",
                        color = pal.label2, fontSize = 14.sp, lineHeight = 20.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    CreateField(
                        keyInput, { keyInput = it }, "sk-…", pal,
                        Modifier.fillMaxWidth(), password = true
                    )
                    Spacer(Modifier.height(16.dp))
                    Row {
                        CreatePinkBtn("保存", modifier = Modifier.weight(1f)) {
                            NativeStorage.set("aq_suno_key", keyInput.trim())
                            st.keySet = keyInput.trim().isNotEmpty()
                            st.keyDialog = false
                            NativeCreateEngine.refreshBalance()
                            NativeCreateEngine.pollPending()
                        }
                        if (st.key().isNotEmpty()) {
                            Spacer(Modifier.width(10.dp))
                            Box(
                                Modifier.weight(1f).height(46.dp)
                                    .clip(RoundedCornerShape(11.dp)).background(pal.fill)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        NativeStorage.del("aq_suno_key")
                                    st.keySet = false
                                        st.keyDialog = false
                                        st.balanceText = ""
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text("清除 key", color = pal.label, fontSize = 15.sp)
                            }
                        }
                    }
                }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NativeCreateRoot() {
    val st = NativeCreateStore
    val dark = NativeDockStore.dark
    val pal = remember(dark) { CreatePal(dark) }
    val accent = NativeDockStore.accent
    var aiDialog by remember { mutableStateOf(false) }
    var aiTheme by remember { mutableStateOf("") }
    var menuWork by remember { mutableStateOf<CreateWork?>(null) }
    var coverCardWork by remember { mutableStateOf<CreateWork?>(null) }
    var extendWork by remember { mutableStateOf<CreateWork?>(null) }
    var extendPrompt by remember { mutableStateOf("") }
    var extendAt by remember { mutableStateOf("") }
    var coverWork by remember { mutableStateOf<CreateWork?>(null) }
    var coverStyle by remember { mutableStateOf("") }
    var sepWork by remember { mutableStateOf<CreateWork?>(null) }
    var editWork by remember { mutableStateOf<CreateWork?>(null) }
    var rangeWork by remember { mutableStateOf<CreateWork?>(null) }
    var rangeKind by remember { mutableStateOf("") }
    var rangeStart by remember { mutableStateOf("") }
    var rangeEnd by remember { mutableStateOf("") }
    var fadeWork by remember { mutableStateOf<CreateWork?>(null) }
    var fadeDir by remember { mutableStateOf("out") }
    var fadeSec by remember { mutableStateOf("3") }
    var speedWork by remember { mutableStateOf<CreateWork?>(null) }
    var reverseWork by remember { mutableStateOf<CreateWork?>(null) }
    var advancedOpen by remember { mutableStateOf(false) }
    var voiceDialog by remember { mutableStateOf(false) }
    var voiceEnhanced by remember { mutableStateOf(false) }
    var soundsDialog by remember { mutableStateOf(false) }
    var soundsDesc by remember { mutableStateOf("") }
    var soundsLoop by remember { mutableStateOf(false) }
    var speechDialog by remember { mutableStateOf(false) }
    var speechScript by remember { mutableStateOf("") }
    var speechTone by remember { mutableStateOf("") }
    var speechGender by remember { mutableStateOf("f") }
    var speechBacking by remember { mutableStateOf(true) }
    var uploadDialog by remember { mutableStateOf(false) }
    var uploadStyle by remember { mutableStateOf("") }
    var midiDialog by remember { mutableStateOf(false) }
    var midiVocal by remember { mutableStateOf(false) }
    var againWork by remember { mutableStateOf<CreateWork?>(null) }
    var dlWork by remember { mutableStateOf<CreateWork?>(null) }
    var opWork by remember { mutableStateOf<CreateWork?>(null) }
    var opKind by remember { mutableStateOf("") }
    var opText by remember { mutableStateOf("") }
    var opStart by remember { mutableStateOf("") }
    var opEnd by remember { mutableStateOf("") }
    var mashWork by remember { mutableStateOf<CreateWork?>(null) }
    var concatWork by remember { mutableStateOf<CreateWork?>(null) }
    var vocalWork by remember { mutableStateOf<CreateWork?>(null) }
    var remasterWork by remember { mutableStateOf<CreateWork?>(null) }
    var identityDialog by remember { mutableStateOf(false) }
    var idName by remember { mutableStateOf("") }
    var idNumber by remember { mutableStateOf("") }
    var idPhone by remember { mutableStateOf("") }
    var idEmail by remember { mutableStateOf("") }

    LaunchedEffect(st.slotShown) {
        if (st.slotShown) {
            st.ensureLoaded()
            NativeCreateEngine.refreshBalance()
            NativeCreateEngine.pollPending()
            NativeCreateEngine.refreshVoices()
        }
    }

    Box(Modifier.fillMaxSize().background(pal.bg)) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val topInset = if (NativeHomeStore.rectTopPx > 0) {
            with(density) { NativeHomeStore.rectTopPx.toDp() }
        } else 51.dp
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.height(topInset))
            val listState = androidx.compose.foundation.lazy.rememberLazyListState()
            LaunchedEffect(listState) {
                var lastIdx = -1
                var lastOff = 0
                androidx.compose.runtime.snapshotFlow {
                    listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
                }.collect { (idx, off) ->
                    if (NativeCreateStore.slotShown && lastIdx >= 0) {
                        val dy = when {
                            idx > lastIdx -> 60
                            idx < lastIdx -> -60
                            else -> off - lastOff
                        }
                        if (idx == 0 && off < 120) {
                            if (NativeDockStore.collapsed) NativeDockStore.collapsed = false
                        } else if (dy > 24) {
                            if (!NativeDockStore.collapsed) NativeDockStore.collapsed = true
                        } else if (dy < -24) {
                            if (NativeDockStore.collapsed) NativeDockStore.collapsed = false
                        }
                    }
                    lastIdx = idx
                    lastOff = off
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 20.dp, end = 20.dp, top = 0.dp, bottom = 150.dp
                )
            ) {
            item {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(pal.card).padding(16.dp)
                ) {
                    CreateField(
                        st.fTitle, { st.fTitle = it }, "歌名（可空）", pal,
                        Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("歌词", color = pal.label, fontSize = 15.sp, fontWeight = FontWeight(600))
                        Spacer(Modifier.weight(1f))
                        Box(
                            Modifier.clip(RoundedCornerShape(14.dp)).background(accent)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { if (!st.aiWriting) aiDialog = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                if (st.aiWriting) "AI 帮写中…" else "AI 帮写",
                                color = Color.White, fontSize = 13.sp, fontWeight = FontWeight(600)
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    CreateField(
                        st.fLyrics, { st.fLyrics = it },
                        "填歌词，支持 [Verse] [Chorus] 段落标记", pal,
                        Modifier.fillMaxWidth(), singleLine = false, minHeight = 130
                    )
                    Spacer(Modifier.height(16.dp))
                    Text("风格", color = pal.label, fontSize = 15.sp, fontWeight = FontWeight(600))
                    Spacer(Modifier.height(8.dp))
                    for ((group, tags) in STYLE_GROUPS) {
                        Text(group, color = pal.label3, fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                        ) {
                            for (tag in tags) {
                                val on = st.fStyle.split(",", "，").map { it.trim() }.contains(tag)
                                CreateChip(tag, on, pal) {
                                    val cur = st.fStyle.split(",", "，")
                                        .map { it.trim() }.filter { it.isNotEmpty() }
                                        .toMutableList()
                                    if (on) cur.remove(tag) else cur.add(tag)
                                    st.fStyle = cur.joinToString(", ")
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    CreateField(
                        st.fStyle, { st.fStyle = it }, "风格描述，也可手写", pal,
                        Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(16.dp))
                    Spacer(Modifier.height(10.dp))
                    Row {
                        for ((label, act) in listOf<Pair<String, () -> Unit>>(
                            "风格扩写" to { NativeCreateEngine.boostStyle() },
                            "随机灵感" to { NativeCreateEngine.promptSuggestions() }
                        )) {
                            Box(
                                Modifier.clip(RoundedCornerShape(14.dp)).background(pal.fill)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) { act() }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(label, color = accent, fontSize = 13.sp, fontWeight = FontWeight(600))
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        Spacer(Modifier.weight(1f))
                        Box(
                            Modifier.clip(RoundedCornerShape(14.dp)).background(pal.fill)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { advancedOpen = !advancedOpen }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                if (advancedOpen) "收起高级参数" else "高级参数",
                                color = pal.label2, fontSize = 13.sp, fontWeight = FontWeight(600)
                            )
                        }
                    }
                    if (advancedOpen) {
                        Spacer(Modifier.height(14.dp))
                        Text("模型", color = pal.label3, fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                        ) {
                            for ((v, t) in listOf(
                                "suno-v6.1" to "V6.1", "suno-v6.1-wild" to "V6.1 Wild",
                                "suno-v6" to "V6", "suno-v6-wild" to "V6 Wild",
                                "suno-v6-mini" to "V6 Mini"
                            )) {
                                CreateChip(t, st.fModel == v, pal) { st.fModel = v }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text("变化程度（不选是默认）", color = pal.label3, fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                        ) {
                            for ((v, t) in listOf(
                                -1 to "默认", 0 to "关", 1 to "正常",
                                2 to "高", 3 to "更高", 4 to "最大"
                            )) {
                                CreateChip(t, st.fVariety == v, pal) { st.fVariety = v }
                            }
                            CreateChip("Max Mode（双倍价）", st.fMax, pal) { st.fMax = !st.fMax }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text("风格贴合度（不选是默认）", color = pal.label3, fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                        ) {
                            for ((v, t) in listOf(
                                -1.0 to "默认", 0.3 to "松", 0.5 to "中", 0.8 to "紧", 1.0 to "最紧"
                            )) {
                                CreateChip(t, st.fStyleWeight == v, pal) { st.fStyleWeight = v }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text("创意度（不选是默认）", color = pal.label3, fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                        ) {
                            for ((v, t) in listOf(
                                -1.0 to "默认", 0.2 to "稳", 0.5 to "中", 0.8 to "放飞"
                            )) {
                                CreateChip(t, st.fWeird == v, pal) { st.fWeird = v }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        CreateField(
                            st.fNegative, { st.fNegative = it },
                            "不要的风格，比如：电子，说唱", pal, Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("克隆音色", color = pal.label, fontSize = 15.sp, fontWeight = FontWeight(600))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            st.voices.firstOrNull { it.first == st.selVoiceId }?.second
                                ?: "未选（普通生成）",
                            color = pal.label2, fontSize = 13.sp
                        )
                        Spacer(Modifier.weight(1f))
                        Box(
                            Modifier.clip(RoundedCornerShape(14.dp)).background(pal.fill)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    NativeCreateEngine.refreshVoices()
                                    voiceDialog = true
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("选择/新建", color = accent, fontSize = 13.sp, fontWeight = FontWeight(600))
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    CreateSeg(
                        listOf("f" to "女声", "m" to "男声", "inst" to "纯音乐"),
                        st.fVocal, pal
                    ) { st.fVocal = it }
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                    CreatePinkBtn(
                        when {
                            st.submitting -> st.submitLabel.ifEmpty { "生成中…" }
                            st.selVoiceId.isNotEmpty() && st.fVocal != "inst" ->
                                if (st.fMax) "用我的音色生成（2.4 元出 2 首）"
                                else "用我的音色生成（1.2 元出 2 首）"
                            else -> if (st.fMax) "生成（1.2 元出 2 首）"
                            else "生成（0.6 元出 2 首）"
                        },
                        enabled = !st.submitting,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (st.key().isEmpty()) {
                            NativeCreateEngine.toast("去设置 → 底部页签，点 AI创作旁边的按钮填 key")
                        } else {
                            NativeCreateEngine.generate()
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier.height(46.dp)
                            .clip(RoundedCornerShape(11.dp)).background(pal.fill)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                if (st.key().isEmpty()) {
                                    NativeCreateEngine.toast(
                                        "去设置 → 底部页签，点 AI创作旁边的按钮填 key"
                                    )
                                } else NativeCreateEngine.refreshBalance()
                            }
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (st.key().isEmpty()) "未填 key"
                            else st.balanceText.ifEmpty { "余额 --" },
                            color = if (st.key().isEmpty()) accent else pal.label,
                            fontSize = 14.sp, fontWeight = FontWeight(600)
                        )
                    }
                    }
                    if (st.key().isEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "去 suno-api.io 注册充值，0.6 元生成一次出 2 首，钱从你自己账户扣",
                            color = pal.label3, fontSize = 12.sp
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(pal.card).padding(16.dp)
                ) {
                    Text("更多创作", color = pal.label, fontSize = 15.sp, fontWeight = FontWeight(600))
                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                    ) {
                        CreateChip(
                            "上传音频翻唱（0.6 元）",
                            false, pal
                        ) { uploadDialog = true }
                        CreateChip("音效（0.6 元）", false, pal) { soundsDialog = true }
                        CreateChip(
                            "演讲（" + (if (st.fMax) "1.2" else "0.6") + " 元）",
                            false, pal
                        ) { speechDialog = true }
                        CreateChip(
                            "MIDI 生成（" + (if (st.fMax) "1.2" else "0.6") + " 元）",
                            false, pal
                        ) { midiDialog = true }
                    }
                }
                Spacer(Modifier.height(20.dp))
                Text(
                    "我的作品", color = pal.label, fontSize = 18.sp,
                    fontWeight = FontWeight(700)
                )
                Spacer(Modifier.height(10.dp))
                if (st.works.isEmpty()) {
                    Text("还没有作品，生成一首试试", color = pal.label3, fontSize = 14.sp)
                }
            }
            items(st.works, key = { it.id }) { w ->
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(14.dp)).background(pal.card)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { NativeCreateEngine.play(w) }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    WorkCover(w.cover, pal)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            w.title.ifEmpty { "未命名" }, color = pal.label,
                            fontSize = 16.sp, fontWeight = FontWeight(600),
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            when (w.status) {
                                "completed" -> w.kind + " · " + fmtDur(w.durSec)
                                "failed" -> "生成失败" +
                                    if (w.err.isNotEmpty()) "：" + w.err else ""
                                else -> w.kind + " · 生成中…"
                            },
                            color = if (w.status == "failed") accent else pal.label2,
                            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (w.status == "pending") {
                        CircularProgressIndicator(
                            Modifier.size(20.dp), color = accent, strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(18.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { menuWork = w },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("···", color = pal.label2, fontSize = 18.sp, fontWeight = FontWeight(700))
                    }
                }
            }
            }
        }

        coverCardWork?.let { w0 ->
            val w = st.works.firstOrNull { it.id == w0.id } ?: w0
            CreateDialog("封面", pal, onDismiss = { coverCardWork = null }) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    WorkCover(w.cover, pal, 180)
                }
                Spacer(Modifier.height(16.dp))
                Row {
                    CreatePinkBtn("换封面", modifier = Modifier.weight(1f)) {
                        coverCardWork = null
                        MainActivity.instance?.pickCreateFile("image/*") { uri ->
                            NativeCreateEngine.setCustomCover(w, uri)
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    val canRestore = w.cover.startsWith("data:")
                    Box(
                        Modifier.weight(1f).height(46.dp)
                            .clip(RoundedCornerShape(11.dp)).background(pal.fill)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                if (canRestore) {
                                    coverCardWork = null
                                    NativeCreateEngine.restoreCover(w)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "恢复原封面", fontSize = 15.sp,
                            color = if (canRestore) pal.label else pal.label3
                        )
                    }
                }
            }
        }

        if (aiDialog) {
            CreateDialog("AI 帮写歌词", pal, onDismiss = { aiDialog = false }) {
                CreateField(
                    aiTheme, { aiTheme = it }, "写个主题，比如：毕业离别", pal,
                    Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(16.dp))
                CreatePinkBtn("帮我写", modifier = Modifier.fillMaxWidth()) {
                    if (aiTheme.trim().isNotEmpty()) {
                        aiDialog = false
                        NativeCreateEngine.aiWriteLyrics(aiTheme.trim())
                    }
                }
            }
        }

        menuWork?.let { w ->
            CreateDialog(w.title.ifEmpty { "未命名" }, pal, onDismiss = { menuWork = null }) {
                val opts = if (w.status == "completed") listOf(
                    "播放", "下载到资料库", "封面",
                    "续写（0.6 元）", "翻唱（0.6 元）",
                    "母带重制（0.6 元）",
                    "用我的音色翻唱（1.2 元）", "再创作",
                    "分轨", "编辑", "更多下载", "删除"
                ) else listOf("删除")
                for (opt in opts) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                menuWork = null
                                when (opt) {
                                    "播放" -> NativeCreateEngine.play(w)
                                    "下载到资料库" -> NativeCreateEngine.download(w)
                                    "封面" -> coverCardWork = w
                                    "续写（0.6 元）" -> {
                                        extendPrompt = ""
                                        extendAt = if (w.durSec > 40)
                                            (w.durSec - 30).toInt().toString() else "10"
                                        extendWork = w
                                    }
                                    "翻唱（0.6 元）" -> {
                                        coverStyle = w.style
                                        coverWork = w
                                    }
                                    "母带重制（0.6 元）" -> remasterWork = w
                                    "用我的音色翻唱（1.2 元）" ->
                                        NativeCreateEngine.voiceCoverWork(w)
                                    "再创作" -> againWork = w
                                    "更多下载" -> dlWork = w
                                    "分轨" -> sepWork = w
                                    "编辑" -> editWork = w
                                    "删除" -> st.remove(w.id)
                                }
                            }
                            .padding(vertical = 13.dp, horizontal = 6.dp)
                    ) {
                        Text(
                            opt, fontSize = 16.sp,
                            color = if (opt == "删除") accent else pal.label
                        )
                    }
                }
            }
        }

        extendWork?.let { w ->
            CreateDialog("续写", pal, onDismiss = { extendWork = null }) {
                Text(
                    "从第几秒开始续写（原曲 " + fmtDur(w.durSec) + "，起点后至少留 10 秒）",
                    color = pal.label2, fontSize = 14.sp
                )
                Spacer(Modifier.height(10.dp))
                CreateField(
                    extendAt, { extendAt = it.filter { c -> c.isDigit() } },
                    "秒", pal, Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                CreateField(
                    extendPrompt, { extendPrompt = it },
                    "续写歌词或描述", pal, Modifier.fillMaxWidth(),
                    singleLine = false, minHeight = 90
                )
                Spacer(Modifier.height(16.dp))
                CreatePinkBtn("续写（0.6 元出 2 条）", modifier = Modifier.fillMaxWidth()) {
                    val at = extendAt.toDoubleOrNull() ?: 0.0
                    if (at > 0 && extendPrompt.trim().isNotEmpty()) {
                        extendWork = null
                        NativeCreateEngine.extend(w, extendPrompt.trim(), at)
                    }
                }
            }
        }

        coverWork?.let { w ->
            CreateDialog("翻唱", pal, onDismiss = { coverWork = null }) {
                Text("换个风格重新唱这首，歌词不变", color = pal.label2, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                CreateField(
                    coverStyle, { coverStyle = it }, "新风格，比如：爵士，女声，萨克斯",
                    pal, Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(16.dp))
                CreatePinkBtn("翻唱（0.6 元）", modifier = Modifier.fillMaxWidth()) {
                    if (coverStyle.trim().isNotEmpty()) {
                        coverWork = null
                        NativeCreateEngine.cover(w, coverStyle.trim(), w.lyrics)
                    }
                }
            }
        }

        sepWork?.let { w ->
            CreateDialog("分轨", pal, onDismiss = { sepWork = null }) {
                Text(
                    "把人声和伴奏拆开，每种出 2 个版本",
                    color = pal.label2, fontSize = 14.sp
                )
                Spacer(Modifier.height(14.dp))
                CreatePinkBtn("人声 + 伴奏（1.2 元）", modifier = Modifier.fillMaxWidth()) {
                    sepWork = null
                    NativeCreateEngine.separate(w, false)
                }
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier.fillMaxWidth().height(46.dp)
                        .clip(RoundedCornerShape(11.dp)).background(pal.fill)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            sepWork = null
                            NativeCreateEngine.separate(w, true)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("十二轨细拆（3 元）", color = pal.label, fontSize = 15.sp)
                }
            }
        }

        editWork?.let { w ->
            CreateDialog("编辑", pal, onDismiss = { editWork = null }) {
                val opts = listOf(
                    "裁剪（0.6 元）", "删减（0.6 元）", "淡入淡出（0.6 元）",
                    "变速（0.6 元）", "倒放（0.6 元）"
                )
                for (opt in opts) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                editWork = null
                                when (opt) {
                                    "裁剪（0.6 元）" -> {
                                        rangeKind = "裁剪"
                                        rangeStart = "0"
                                        rangeEnd = if (w.durSec > 0)
                                            minOf(30, w.durSec.toInt()).toString() else "30"
                                        rangeWork = w
                                    }
                                    "删减（0.6 元）" -> {
                                        rangeKind = "删减"
                                        rangeStart = if (w.durSec > 45) "30" else "5"
                                        rangeEnd = if (w.durSec > 45) "45"
                                        else minOf(20, w.durSec.toInt()).toString()
                                        rangeWork = w
                                    }
                                    "淡入淡出（0.6 元）" -> {
                                        fadeDir = "out"
                                        fadeSec = "3"
                                        fadeWork = w
                                    }
                                    "变速（0.6 元）" -> speedWork = w
                                    "倒放（0.6 元）" -> reverseWork = w
                                }
                            }
                            .padding(vertical = 13.dp, horizontal = 6.dp)
                    ) {
                        Text(opt, fontSize = 16.sp, color = pal.label)
                    }
                }
                Text(
                    "编辑都出一首新歌，原歌不动",
                    color = pal.label2, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 6.dp, start = 6.dp)
                )
            }
        }

        rangeWork?.let { w ->
            CreateDialog(rangeKind, pal, onDismiss = { rangeWork = null }) {
                Text(
                    if (rangeKind == "裁剪")
                        "只保留这一段，其余切掉（原曲 " + fmtDur(w.durSec) + "）"
                    else
                        "删掉这一段，前后接上（原曲 " + fmtDur(w.durSec) + "）",
                    color = pal.label2, fontSize = 14.sp
                )
                Spacer(Modifier.height(12.dp))
                Row {
                    Box(Modifier.weight(1f)) {
                        CreateField(
                            rangeStart, { rangeStart = it.filter { c -> c.isDigit() } },
                            "开始秒", pal, Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f)) {
                        CreateField(
                            rangeEnd, { rangeEnd = it.filter { c -> c.isDigit() } },
                            "结束秒", pal, Modifier.fillMaxWidth()
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                CreatePinkBtn(rangeKind + "（0.6 元）", modifier = Modifier.fillMaxWidth()) {
                    val a = rangeStart.toDoubleOrNull() ?: -1.0
                    val b = rangeEnd.toDoubleOrNull() ?: -1.0
                    if (a >= 0 && b > a && (w.durSec <= 0 || b <= w.durSec)) {
                        rangeWork = null
                        if (rangeKind == "裁剪") NativeCreateEngine.crop(w, a, b)
                        else NativeCreateEngine.removeSection(w, a, b)
                    } else {
                        NativeCreateEngine.toast(
                            "秒数不对：开始要小于结束，结束不能超过原曲 " + fmtDur(w.durSec)
                        )
                    }
                }
            }
        }

        fadeWork?.let { w ->
            CreateDialog("淡入或淡出（一次一个方向）", pal, onDismiss = { fadeWork = null }) {
                Text(
                    "一次只能做一个方向，两头都要就分两次，各 0.6 元",
                    color = pal.label2, fontSize = 13.sp
                )
                Spacer(Modifier.height(12.dp))
                Row {
                    for ((dir, label) in listOf("in" to "淡入", "out" to "淡出")) {
                        Box(
                            Modifier.weight(1f).height(42.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (fadeDir == dir) accent else pal.fill)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { fadeDir = dir },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                label, fontSize = 15.sp,
                                color = if (fadeDir == dir) Color.White else pal.label
                            )
                        }
                        if (dir == "in") Spacer(Modifier.width(10.dp))
                    }
                }
                Spacer(Modifier.height(12.dp))
                CreateField(
                    fadeSec, { fadeSec = it.filter { c -> c.isDigit() } },
                    "时长（秒）", pal, Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(16.dp))
                CreatePinkBtn(
                    (if (fadeDir == "in") "淡入" else "淡出") + "（0.6 元）",
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val sec = fadeSec.toDoubleOrNull() ?: 0.0
                    if (sec > 0 && (w.durSec <= 0 || sec <= w.durSec)) {
                        fadeWork = null
                        NativeCreateEngine.fade(w, fadeDir, sec)
                    } else {
                        NativeCreateEngine.toast(
                            "秒数不对：要大于 0，不能超过原曲 " + fmtDur(w.durSec)
                        )
                    }
                }
            }
        }

        speedWork?.let { w ->
            CreateDialog("变速", pal, onDismiss = { speedWork = null }) {
                Text("保持音高不变，只变快慢", color = pal.label2, fontSize = 14.sp)
                Spacer(Modifier.height(12.dp))
                for (m in listOf(0.8, 0.9, 1.1, 1.25)) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                speedWork = null
                                NativeCreateEngine.speed(w, m)
                            }
                            .padding(vertical = 13.dp, horizontal = 6.dp)
                    ) {
                        Text(m.toString() + " 倍（0.6 元）", fontSize = 16.sp, color = pal.label)
                    }
                }
            }
        }

        reverseWork?.let { w ->
            CreateDialog("倒放", pal, onDismiss = { reverseWork = null }) {
                Text(
                    "把整首歌倒着放，出 1 首新歌，扣 0.6 元。确定吗？",
                    color = pal.label2, fontSize = 14.sp, lineHeight = 20.sp
                )
                Spacer(Modifier.height(16.dp))
                CreatePinkBtn("倒放（0.6 元）", modifier = Modifier.fillMaxWidth()) {
                    reverseWork = null
                    NativeCreateEngine.reverse(w)
                }
            }
        }

        if (voiceDialog) {
            CreateDialog("克隆音色", pal, onDismiss = { voiceDialog = false }) {
                Text(
                    "上传一段自己的干净人声（10 秒以上、10MB 以内，免费建音色），" +
                        "之后生成就用这个声音唱，1.2 元一次出 2 首。只能克隆自己的声音。",
                    color = pal.label2, fontSize = 13.sp, lineHeight = 19.sp
                )
                Spacer(Modifier.height(12.dp))
                CreateChip("不选音色（普通生成）", st.selVoiceId.isEmpty(), pal) {
                    st.selVoiceId = ""
                    voiceDialog = false
                }
                for ((vid, vname) in st.voices) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CreateChip(vname, st.selVoiceId == vid, pal) {
                            st.selVoiceId = vid
                            voiceDialog = false
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            "删除", color = accent, fontSize = 13.sp,
                            modifier = Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { NativeCreateEngine.deleteVoice(vid) }
                                .padding(6.dp)
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CreateChip("强化克隆（10 元）", voiceEnhanced, pal) {
                        voiceEnhanced = !voiceEnhanced
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "样本带版权内容时才需要，失败退款",
                        color = pal.label3, fontSize = 12.sp
                    )
                }
                Spacer(Modifier.height(14.dp))
                CreatePinkBtn(
                    if (st.voiceBusy) "建音色中…" else "上传人声样本新建音色",
                    enabled = !st.voiceBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    voiceDialog = false
                    val enh = voiceEnhanced
                    MainActivity.instance?.pickCreateFile("audio/*") { uri ->
                        NativeCreateEngine.createVoice(uri, enh)
                    }
                }
            }
        }

        if (uploadDialog) {
            CreateDialog("上传音频翻唱", pal, onDismiss = { uploadDialog = false }) {
                Text(
                    "选手机里一首歌上传（免费），再按新风格翻唱，0.6 元出 2 首。" +
                        "歌词用上面歌词框里的，空着就让它自己唱。",
                    color = pal.label2, fontSize = 13.sp, lineHeight = 19.sp
                )
                Spacer(Modifier.height(12.dp))
                CreateField(
                    uploadStyle, { uploadStyle = it },
                    "新风格，比如：爵士，女声，萨克斯", pal, Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(16.dp))
                CreatePinkBtn("选音频上传翻唱", modifier = Modifier.fillMaxWidth()) {
                    uploadDialog = false
                    val us = uploadStyle
                    val ul = st.fLyrics
                    MainActivity.instance?.pickCreateFile("audio/*") { uri ->
                        NativeCreateEngine.uploadCover(uri, us, ul)
                    }
                }
            }
        }

        if (soundsDialog) {
            CreateDialog("音效", pal, onDismiss = { soundsDialog = false }) {
                Text(
                    "生成几秒钟的音效（雷声、雨声、转场声），0.6 元一次。" +
                        "英文短句描述效果最稳。",
                    color = pal.label2, fontSize = 13.sp, lineHeight = 19.sp
                )
                Spacer(Modifier.height(12.dp))
                CreateField(
                    soundsDesc, { soundsDesc = it },
                    "比如：rain on window, thunder", pal, Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                CreateSeg(
                    listOf("one" to "单次", "loop" to "循环"),
                    if (soundsLoop) "loop" else "one", pal
                ) { soundsLoop = it == "loop" }
                Spacer(Modifier.height(16.dp))
                CreatePinkBtn("生成音效（0.6 元）", modifier = Modifier.fillMaxWidth()) {
                    if (soundsDesc.trim().isEmpty()) {
                        NativeCreateEngine.toast("先描述想要的声音")
                    } else {
                        soundsDialog = false
                        NativeCreateEngine.sounds(soundsDesc, soundsLoop)
                    }
                }
            }
        }

        if (speechDialog) {
            CreateDialog("演讲", pal, onDismiss = { speechDialog = false }) {
                Text(
                    "把稿子生成说话音频，可配背景音乐，" +
                        (if (st.fMax) "1.2" else "0.6") + " 元一次出 2 条。",
                    color = pal.label2, fontSize = 13.sp, lineHeight = 19.sp
                )
                Spacer(Modifier.height(12.dp))
                CreateField(
                    speechScript, { speechScript = it },
                    "演讲稿全文", pal, Modifier.fillMaxWidth(),
                    singleLine = false, minHeight = 100
                )
                Spacer(Modifier.height(10.dp))
                CreateField(
                    speechTone, { speechTone = it },
                    "语气，比如：激昂有力，语速由慢到快", pal, Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                CreateSeg(
                    listOf("f" to "女声", "m" to "男声"), speechGender, pal
                ) { speechGender = it }
                Spacer(Modifier.height(12.dp))
                CreateChip("配背景音乐", speechBacking, pal) {
                    speechBacking = !speechBacking
                }
                Spacer(Modifier.height(16.dp))
                CreatePinkBtn("生成演讲（" + (if (st.fMax) "1.2" else "0.6") + " 元）", modifier = Modifier.fillMaxWidth()) {
                    if (speechScript.trim().isEmpty()) {
                        NativeCreateEngine.toast("先填演讲稿")
                    } else {
                        speechDialog = false
                        NativeCreateEngine.speech(
                            speechScript, speechTone, speechGender, speechBacking
                        )
                    }
                }
            }
        }

        if (midiDialog) {
            CreateDialog("MIDI 生成", pal, onDismiss = { midiDialog = false }) {
                Text(
                    "选一个 MIDI 文件，按它的旋律编曲成歌，" +
                        (if (st.fMax) "1.2" else "0.6") + " 元出 2 首。" +
                        "风格用上面风格框里的；人声模式还要填好歌词。",
                    color = pal.label2, fontSize = 13.sp, lineHeight = 19.sp
                )
                Spacer(Modifier.height(12.dp))
                CreateSeg(
                    listOf("inst" to "纯伴奏", "vocal" to "带人声"),
                    if (midiVocal) "vocal" else "inst", pal
                ) { midiVocal = it == "vocal" }
                Spacer(Modifier.height(16.dp))
                CreatePinkBtn("选 MIDI 文件生成", modifier = Modifier.fillMaxWidth()) {
                    midiDialog = false
                    val mv = midiVocal
                    MainActivity.instance?.pickCreateFile("*/*") { uri ->
                        NativeCreateEngine.midiGenerate(uri, mv)
                    }
                }
            }
        }

        againWork?.let { w ->
            CreateDialog("再创作", pal, onDismiss = { againWork = null }) {
                val p06 = "0.6"
                val opts = listOf(
                    "替换段落（" + p06 + " 元）", "改歌词（0.6 元）",
                    "加伴奏（" + p06 + " 元）", "加人声（" + p06 + " 元）",
                    "加一轨（" + p06 + " 元）", "灵感（" + p06 + " 元）",
                    "采样（" + p06 + " 元）", "融合（" + p06 + " 元）",
                    "拼成完整版（0.05 元）", "去人声（1.2 元）"
                )
                for (opt in opts) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                againWork = null
                                when {
                                    opt.startsWith("融合") -> mashWork = w
                                    opt.startsWith("拼成完整版") -> concatWork = w
                                    opt.startsWith("去人声") -> vocalWork = w
                                    else -> {
                                        opKind = opt.substringBefore("（")
                                        opText = when (opKind) {
                                            "改歌词" -> w.lyrics
                                            "加伴奏", "灵感" -> w.style
                                            "加一轨" -> "add Drums"
                                            else -> ""
                                        }
                                        opStart = "30"
                                        opEnd = if (w.durSec > 45) "45"
                                        else minOf(20, w.durSec.toInt()).toString()
                                        opWork = w
                                    }
                                }
                            }
                            .padding(vertical = 12.dp, horizontal = 6.dp)
                    ) {
                        Text(opt, fontSize = 16.sp, color = pal.label)
                    }
                }
            }
        }

        opWork?.let { w ->
            CreateDialog(opKind, pal, onDismiss = { opWork = null }) {
                Text(
                    when (opKind) {
                        "替换段落" -> "只重唱选中的一段（至少 2 秒），其余不动。" +
                            "新歌词空着就照原词重唱"
                        "改歌词" -> "改完整歌词里的一句（只能改一处），整首重新生成"
                        "加伴奏" -> "给这首重新编曲加伴奏，填想要的风格"
                        "加人声" -> "给伴奏加人声，填歌词和演唱风格"
                        "加一轨" -> "加一种乐器轨，英文指令最稳，比如 add Drums"
                        "灵感" -> "参考这首生成相近的新歌，填风格"
                        "采样" -> "截取一段做素材，生成新歌"
                        else -> ""
                    },
                    color = pal.label2, fontSize = 13.sp, lineHeight = 19.sp
                )
                Spacer(Modifier.height(12.dp))
                if (opKind == "替换段落" || opKind == "采样") {
                    Row {
                        Box(Modifier.weight(1f)) {
                            CreateField(
                                opStart, { opStart = it.filter { c -> c.isDigit() } },
                                "开始秒", pal, Modifier.fillMaxWidth()
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Box(Modifier.weight(1f)) {
                            CreateField(
                                opEnd, { opEnd = it.filter { c -> c.isDigit() } },
                                "结束秒", pal, Modifier.fillMaxWidth()
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "原曲 " + fmtDur(w.durSec),
                        color = pal.label3, fontSize = 12.sp
                    )
                    Spacer(Modifier.height(10.dp))
                }
                CreateField(
                    opText, { opText = it },
                    when (opKind) {
                        "替换段落" -> "这一段的新歌词（可空）"
                        "改歌词" -> "完整歌词，改其中一句"
                        "加人声" -> "歌词"
                        "加一轨" -> "add Drums"
                        else -> "风格"
                    },
                    pal, Modifier.fillMaxWidth(),
                    singleLine = opKind != "改歌词" && opKind != "加人声",
                    minHeight = if (opKind == "改歌词") 140 else 44
                )
                Spacer(Modifier.height(16.dp))
                CreatePinkBtn(
                    opKind + "（" +
                        "0.6 元）",
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val a = opStart.toDoubleOrNull() ?: -1.0
                    val b = opEnd.toDoubleOrNull() ?: -1.0
                    val rangeOk = a >= 0 && b > a && (w.durSec <= 0 || b <= w.durSec)
                    when {
                        (opKind == "替换段落" || opKind == "采样") && !rangeOk ->
                            NativeCreateEngine.toast("秒数不对：开始小于结束，不超过原曲")
                        opKind == "替换段落" && b - a < 2 ->
                            NativeCreateEngine.toast("替换段落至少 2 秒")
                        opKind == "改歌词" && opText.trim().isEmpty() ->
                            NativeCreateEngine.toast("先填完整歌词")
                        opKind == "加一轨" && opText.trim().isEmpty() ->
                            NativeCreateEngine.toast("先填加什么轨，比如 add Drums")
                        else -> {
                            opWork = null
                            when (opKind) {
                                "替换段落" -> NativeCreateEngine.replaceSection(w, a, b, opText)
                                "改歌词" -> NativeCreateEngine.editLyrics(w, opText)
                                "加伴奏" -> NativeCreateEngine.addInstrumental(w, opText)
                                "加人声" -> NativeCreateEngine.addVocal(w, opText, w.style)
                                "加一轨" -> NativeCreateEngine.addStem(w, opText)
                                "灵感" -> NativeCreateEngine.inspo(w, opText)
                                "采样" -> NativeCreateEngine.sample(w, a, b, w.style)
                            }
                        }
                    }
                }
            }
        }

        mashWork?.let { w ->
            CreateDialog("融合", pal, onDismiss = { mashWork = null }) {
                Text(
                    "选另一首作品，两首合成一首新歌（" +
                        "0.6 元出 2 首）",
                    color = pal.label2, fontSize = 13.sp
                )
                Spacer(Modifier.height(10.dp))
                val others = st.works.filter { it.id != w.id && it.status == "completed" }
                if (others.isEmpty()) {
                    Text("还没有其它已完成的作品", color = pal.label3, fontSize = 14.sp)
                }
                for (o in others.take(12)) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                mashWork = null
                                NativeCreateEngine.mashup(w, o)
                            }
                            .padding(vertical = 12.dp, horizontal = 6.dp)
                    ) {
                        Text(
                            o.title.ifEmpty { "未命名" }, fontSize = 15.sp,
                            color = pal.label, maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        concatWork?.let { w ->
            CreateDialog("拼成完整版", pal, onDismiss = { concatWork = null }) {
                Text(
                    "把续写或替换段落的产物和原歌拼成完整一首，0.05 元。" +
                        "这首是续写的产物还是替换段落的产物？",
                    color = pal.label2, fontSize = 13.sp, lineHeight = 19.sp
                )
                Spacer(Modifier.height(16.dp))
                CreatePinkBtn("续写产物，拼上", modifier = Modifier.fillMaxWidth()) {
                    concatWork = null
                    NativeCreateEngine.concat(w, false)
                }
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier.fillMaxWidth().height(46.dp)
                        .clip(RoundedCornerShape(11.dp)).background(pal.fill)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            concatWork = null
                            NativeCreateEngine.concat(w, true)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("替换段落产物，拼上", color = pal.label, fontSize = 15.sp)
                }
            }
        }

        dlWork?.let { w ->
            CreateDialog("更多下载", pal, onDismiss = { dlWork = null }) {
                val opts = listOf(
                    "下载 WAV 无损（免费）", "下载 MIDI（免费，分轨的轨道）",
                    "商用授权书（免费）"
                )
                for (opt in opts) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                dlWork = null
                                when (opt) {
                                    "下载 WAV 无损（免费）" ->
                                        NativeCreateEngine.downloadWav(w)
                                    "下载 MIDI（免费，分轨的轨道）" ->
                                        NativeCreateEngine.downloadMidi(w)
                                    else -> NativeCreateEngine.authorization(w) {
                                        identityDialog = true
                                    }
                                }
                            }
                            .padding(vertical = 13.dp, horizontal = 6.dp)
                    ) {
                        Text(opt, fontSize = 16.sp, color = pal.label)
                    }
                }
                Text(
                    "WAV 进资料库，MIDI 和授权书存系统下载文件夹",
                    color = pal.label2, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 6.dp, start = 6.dp)
                )
            }
        }

        if (identityDialog) {
            CreateDialog("绑定授权身份", pal, onDismiss = { identityDialog = false }) {
                Text(
                    "签商用授权书要先绑真实身份，绑了不能自己改。" +
                        "信息直接发给 suno-api.io，不存在手机里。",
                    color = pal.label2, fontSize = 13.sp, lineHeight = 19.sp
                )
                Spacer(Modifier.height(12.dp))
                CreateField(idName, { idName = it }, "真实姓名", pal, Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                CreateField(
                    idNumber, { idNumber = it }, "身份证号", pal, Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                CreateField(idPhone, { idPhone = it }, "手机号", pal, Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                CreateField(idEmail, { idEmail = it }, "邮箱", pal, Modifier.fillMaxWidth())
                Spacer(Modifier.height(16.dp))
                CreatePinkBtn("绑定", modifier = Modifier.fillMaxWidth()) {
                    if (idName.trim().isEmpty() || idNumber.trim().isEmpty() ||
                        idPhone.trim().isEmpty() || idEmail.trim().isEmpty()
                    ) {
                        NativeCreateEngine.toast("四项都要填")
                    } else {
                        NativeCreateEngine.bindIdentity(
                            idName, idNumber, idPhone, idEmail
                        ) { identityDialog = false }
                    }
                }
            }
        }

        remasterWork?.let { w ->
            CreateDialog("母带重制", pal, onDismiss = { remasterWork = null }) {
                Text(
                    "把这首歌重新做一遍母带，出 2 个版本，扣 0.6 元。原歌不动。",
                    color = pal.label2, fontSize = 13.sp, lineHeight = 19.sp
                )
                Spacer(Modifier.height(16.dp))
                CreatePinkBtn("确认母带重制（0.6 元）", modifier = Modifier.fillMaxWidth()) {
                    remasterWork = null
                    NativeCreateEngine.remaster(w)
                }
            }
        }

        vocalWork?.let { w ->
            CreateDialog("去人声", pal, onDismiss = { vocalWork = null }) {
                Text(
                    "把人声去掉、留伴奏，出 2 个版本，扣 1.2 元。确定吗？",
                    color = pal.label2, fontSize = 14.sp, lineHeight = 20.sp
                )
                Spacer(Modifier.height(16.dp))
                CreatePinkBtn("去人声（1.2 元）", modifier = Modifier.fillMaxWidth()) {
                    vocalWork = null
                    NativeCreateEngine.vocalRemoval(w)
                }
            }
        }
    }
}
