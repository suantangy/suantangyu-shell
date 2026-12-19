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
    var loaded = false

    // 表单（切页签不丢）
    var fTitle by mutableStateOf("")
    var fLyrics by mutableStateOf("")
    var fStyle by mutableStateOf("")
    var fVocal by mutableStateOf("f") // f/m/inst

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

    private fun toast(msg: String) {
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
        if (key.isEmpty()) throw ApiError("还没填 key")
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
            toast("先填 key（去 suno-api.io 注册充值）")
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
        val body = JSONObject()
        body.put("model", "suno-v6.1")
        body.put("style_tags", style)
        if (st.fTitle.trim().isNotEmpty()) body.put("song_title", st.fTitle.trim())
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
                                    if (w.cover.isNotEmpty()) cur.cover = w.cover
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
            val path = if (kind == "分轨" && sourceId.isNotEmpty()) {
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
                    throw ApiError("先填 key，或先在设置里配好 AI")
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
            toast("先填 key")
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
                if (nw.cover.isNotEmpty()) s.put("cover", nw.cover)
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
                if (nw.cover.isNotEmpty() && nw.cover != cur.cover) {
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
    val card = if (dark) Color(0xFF1C1C1E) else Color(0xFFFFFFFF)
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
private fun WorkCover(url: String, pal: CreatePal) {
    var bmp by remember(url) { mutableStateOf(CoverCache.get(url)) }
    LaunchedEffect(url) { if (bmp == null && url.isNotEmpty()) bmp = CoverCache.load(url) }
    val b = bmp
    if (b != null) {
        Image(
            bitmap = b.asImageBitmap(), contentDescription = null,
            modifier = Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)),
            contentScale = ContentScale.Crop
        )
    } else {
        Box(
            Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)).background(pal.fill),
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NativeCreateRoot() {
    val st = NativeCreateStore
    val dark = NativeDockStore.dark
    val pal = remember(dark) { CreatePal(dark) }
    val accent = NativeDockStore.accent
    var keyInput by remember { mutableStateOf("") }
    LaunchedEffect(st.keyDialog) {
        if (st.keyDialog) keyInput = st.key()
    }
    var aiDialog by remember { mutableStateOf(false) }
    var aiTheme by remember { mutableStateOf("") }
    var menuWork by remember { mutableStateOf<CreateWork?>(null) }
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

    LaunchedEffect(st.slotShown) {
        if (st.slotShown) {
            st.ensureLoaded()
            NativeCreateEngine.refreshBalance()
            NativeCreateEngine.pollPending()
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
                    start = 16.dp, end = 16.dp, top = 14.dp, bottom = 150.dp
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
                            Modifier.clip(RoundedCornerShape(14.dp)).background(pal.fill)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { if (!st.aiWriting) aiDialog = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                if (st.aiWriting) "AI 帮写中…" else "AI 帮写",
                                color = accent, fontSize = 13.sp, fontWeight = FontWeight(600)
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
                    CreateSeg(
                        listOf("f" to "女声", "m" to "男声", "inst" to "纯音乐"),
                        st.fVocal, pal
                    ) { st.fVocal = it }
                    Spacer(Modifier.height(16.dp))
                    CreatePinkBtn(
                        when {
                            st.submitting -> st.submitLabel.ifEmpty { "生成中…" }
                            st.key().isEmpty() -> "填 key 后生成"
                            else -> "生成（0.6 元出 2 首）"
                        },
                        enabled = !st.submitting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (st.key().isEmpty()) {
                            keyInput = ""
                            st.keyDialog = true
                        } else {
                            NativeCreateEngine.generate()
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

        if (st.keyDialog) {
            CreateDialog("填 key", pal, onDismiss = { st.keyDialog = false }) {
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
                    "播放", "下载到资料库", "续写（0.6 元）", "翻唱（0.6 元）",
                    "母带重制（0.6 元）", "分轨", "编辑", "删除"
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
                                    "母带重制（0.6 元）" -> NativeCreateEngine.remaster(w)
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
                                        rangeStart = "30"
                                        rangeEnd = "45"
                                        rangeWork = w
                                    }
                                    "淡入淡出（0.6 元）" -> {
                                        fadeDir = "out"
                                        fadeSec = "3"
                                        fadeWork = w
                                    }
                                    "变速（0.6 元）" -> speedWork = w
                                    "倒放（0.6 元）" -> NativeCreateEngine.reverse(w)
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
                    }
                }
            }
        }

        fadeWork?.let { w ->
            CreateDialog("淡入淡出", pal, onDismiss = { fadeWork = null }) {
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
                CreatePinkBtn("淡入淡出（0.6 元）", modifier = Modifier.fillMaxWidth()) {
                    val sec = fadeSec.toDoubleOrNull() ?: 0.0
                    if (sec > 0) {
                        fadeWork = null
                        NativeCreateEngine.fade(w, fadeDir, sec)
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
    }
}
