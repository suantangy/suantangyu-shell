package com.suantangyu.player

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * 3.104.0：AI 直连（终局第二步）——壳拿着用户存在 NativeStorage 里的
 * 配置直连 AI 供应商，不再经数据页所在站点的 /api/ai 中转（那个中转
 * 是给浏览器绕 CORS 的，原生 HTTP 没有这道墙）。请求构造逐条照
 * _worker.js 的 handleAi/handleAiModels，响应解析照网页 AI_REC.
 * callChat/listModels，保证与页面路径行为一致。DeepSeek 官方地址的
 * thinking 开关同 worker 规矩：按任务指定，默认关。
 */
object NativeAi {

    class AiException(message: String) : Exception(message)

    val io = Executors.newCachedThreadPool { r ->
        Thread(r, "aq-ai").apply { isDaemon = true }
    }

    // ---------------- 配置（NativeStorage 即 aq_* 存储） ----------------

    fun apiUrl(): String = (NativeStorage.get("aq_ai_url") ?: "").trimEnd('/')
    fun protocol(): String = (NativeStorage.get("aq_ai_proto") ?: "").ifEmpty { "openai" }
    fun apiKey(): String = NativeStorage.get("aq_ai_key") ?: ""
    fun model(): String = NativeStorage.get("aq_ai_model") ?: ""
    fun configured(): Boolean = apiUrl().isNotEmpty() && apiKey().isNotEmpty() && model().isNotEmpty()
    fun isOn(): Boolean = NativeStorage.get("aq_ai_on") == "1"
    fun searchOn(): Boolean = NativeStorage.get("aq_ai_search") == "1"
    fun storyOn(): Boolean = NativeStorage.get("aq_story_on") == "1"

    fun owns(): Boolean = MainActivity.instance?.webDataMode == true

    // ---------------- 底层请求（照 worker 构造） ----------------

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /** 返回 (HTTP 状态, 响应原文)；传输层失败抛 AiException */
    private fun http(method: String, url: String, headers: Map<String, String>, body: String?, timeoutMs: Int): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = 30000
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = true
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            if (body != null) {
                conn.doOutput = true
                val bytes = body.toByteArray(Charsets.UTF_8)
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = if (stream != null) {
                val t = stream.readBytes().toString(Charsets.UTF_8)
                try { stream.close() } catch (_: Exception) {}
                t
            } else ""
            return Pair(code, text)
        } catch (e: AiException) {
            throw e
        } catch (e: Exception) {
            throw AiException("AI请求失败: " + (e.message ?: e.javaClass.simpleName))
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    /** 照 worker handleAi 构造请求；返回 (状态, 原文) */
    fun chatRaw(
        protocol: String, endpoint: String, apiKey: String, model: String,
        messages: JSONArray, maxTokens: Int, thinking: Boolean
    ): Pair<Int, String> {
        val ep = endpoint.trimEnd('/')
        if (ep.isEmpty() || apiKey.isEmpty() || model.isEmpty()) throw AiException("missing endpoint/apiKey/model")
        if (!ep.startsWith("https://", ignoreCase = true)) throw AiException("endpoint must be https")
        val headers = HashMap<String, String>()
        val url: String
        val body = JSONObject()
        when (protocol) {
            "anthropic" -> {
                url = "$ep/messages"
                val sys = ArrayList<String>()
                val msgs = JSONArray()
                for (i in 0 until messages.length()) {
                    val m = messages.optJSONObject(i) ?: continue
                    if (m.optString("role") == "system") {
                        sys.add(m.optString("content"))
                    } else {
                        msgs.put(m)
                    }
                }
                body.put("model", model)
                body.put("max_tokens", if (maxTokens > 0) maxTokens else 4096)
                body.put("messages", msgs)
                if (sys.isNotEmpty()) body.put("system", sys.joinToString("\n"))
                headers["x-api-key"] = apiKey
                headers["anthropic-version"] = "2023-06-01"
            }
            "gemini" -> {
                url = "$ep/models/" + enc(model) + ":generateContent?key=" + enc(apiKey)
                val parts = JSONArray()
                for (i in 0 until messages.length()) {
                    val m = messages.optJSONObject(i) ?: continue
                    parts.put(JSONObject().put("text", m.optString("content")))
                }
                body.put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                if (maxTokens > 0) {
                    body.put("generationConfig", JSONObject().put("maxOutputTokens", maxTokens))
                }
            }
            else -> {
                url = "$ep/chat/completions"
                body.put("model", model)
                body.put("messages", messages)
                body.put("temperature", 0.7)
                if (maxTokens > 0) body.put("max_tokens", maxTokens)
                if (ep.contains("api.deepseek.com", ignoreCase = true)) {
                    body.put("thinking", JSONObject().put("type", if (thinking) "enabled" else "disabled"))
                }
                headers["Authorization"] = "Bearer $apiKey"
            }
        }
        return http("POST", url, headers, body.toString(), 180000)
    }

    /** 照 worker handleAiModels 构造请求；返回 (状态, 原文) */
    fun modelsRaw(protocol: String, endpoint: String, apiKey: String): Pair<Int, String> {
        val ep = endpoint.trimEnd('/')
        if (ep.isEmpty() || apiKey.isEmpty()) throw AiException("missing endpoint/apiKey")
        if (!ep.startsWith("https://", ignoreCase = true)) throw AiException("endpoint must be https")
        val headers = HashMap<String, String>()
        val url: String
        when (protocol) {
            "anthropic" -> {
                url = "$ep/models"
                headers["x-api-key"] = apiKey
                headers["anthropic-version"] = "2023-06-01"
            }
            "gemini" -> {
                url = "$ep/models?key=" + enc(apiKey)
            }
            else -> {
                url = "$ep/models"
                headers["Authorization"] = "Bearer $apiKey"
            }
        }
        return http("GET", url, headers, null, 30000)
    }

    // ---------------- 高层（照 AI_REC.callChat/listModels 解析） ----------------

    /** 用当前配置发一轮对话，返回助手文本；失败抛 AiException */
    fun chat(messages: JSONArray, maxTokens: Int = 0, thinking: Boolean = false): String {
        val (code, text) = chatRaw(protocol(), apiUrl(), apiKey(), model(), messages, maxTokens, thinking)
        if (code !in 200..299) {
            throw AiException("AI请求失败: HTTP " + code + if (text.isNotEmpty()) " " + text.take(200) else "")
        }
        val data = try {
            JSONObject(text)
        } catch (_: Exception) {
            throw AiException("AI返回格式异常")
        }
        return parseChatText(protocol(), data)
    }

    fun parseChatText(protocol: String, data: JSONObject): String {
        return when (protocol) {
            "anthropic" -> {
                val blocks = data.optJSONArray("content") ?: return ""
                val sb = StringBuilder()
                for (i in 0 until blocks.length()) {
                    sb.append(blocks.optJSONObject(i)?.optString("text", "") ?: "")
                }
                sb.toString()
            }
            "gemini" -> {
                val cands = data.optJSONArray("candidates") ?: return ""
                val sb = StringBuilder()
                for (i in 0 until cands.length()) {
                    val parts = cands.optJSONObject(i)?.optJSONObject("content")?.optJSONArray("parts") ?: continue
                    for (j in 0 until parts.length()) {
                        val t = parts.optJSONObject(j)?.optString("text", "") ?: ""
                        if (t.isNotEmpty()) sb.append(t)
                    }
                }
                sb.toString()
            }
            else -> {
                val msg = data.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                    ?: return ""
                msg.optString("content", "").ifEmpty { msg.optString("reasoning_content", "") }
            }
        }
    }

    fun listModels(): List<String> {
        val (code, text) = modelsRaw(protocol(), apiUrl(), apiKey())
        if (code !in 200..299) {
            throw AiException("获取模型失败: HTTP " + code + if (text.isNotEmpty()) " " + text.take(200) else "")
        }
        val data = try {
            JSONObject(text)
        } catch (_: Exception) {
            throw AiException("获取模型失败: 返回格式异常")
        }
        return parseModelIds(protocol(), data)
    }

    fun parseModelIds(protocol: String, data: JSONObject): List<String> {
        val ids = ArrayList<String>()
        if (protocol == "gemini") {
            val arr = data.optJSONArray("models") ?: return ids
            for (i in 0 until arr.length()) {
                var n = arr.optJSONObject(i)?.optString("name", "") ?: ""
                if (n.startsWith("models/")) n = n.substring(7)
                if (n.isNotEmpty() && !ids.contains(n)) ids.add(n)
            }
        } else {
            val arr = data.optJSONArray("data") ?: return ids
            for (i in 0 until arr.length()) {
                val id = arr.optJSONObject(i)?.optString("id", "") ?: ""
                if (id.isNotEmpty() && !ids.contains(id)) ids.add(id)
            }
        }
        return ids
    }

    fun testConnection(): Boolean {
        val msgs = JSONArray().put(JSONObject().put("role", "user").put("content", "你好"))
        chat(msgs, 10)
        return true
    }
}
