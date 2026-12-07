package com.wxgate.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * OpenAI 兼容的 /chat/completions 调用。不引第三方库：HttpURLConnection + org.json 够用。
 */
object ApiClient {

    data class Msg(val role: String, val content: String)

    data class Outcome(val ok: Boolean, val text: String, val error: String? = null)

    fun endpoint(baseUrl: String): String {
        val b = baseUrl.trim()
        if (b.isEmpty()) return ""
        if (b.endsWith("/chat/completions")) return b
        return if (b.endsWith("/")) b + "chat/completions" else "$b/chat/completions"
    }

    fun chat(
        baseUrl: String,
        apiKey: String,
        model: String,
        system: String,
        history: List<Msg>,
        userText: String,
        timeoutMs: Int = 60_000
    ): Outcome {
        val url = endpoint(baseUrl)
        if (url.isEmpty()) return Outcome(false, "", "接口地址没填")
        if (apiKey.isEmpty()) return Outcome(false, "", "API Key 没填")
        if (model.isEmpty()) return Outcome(false, "", "模型名没填")

        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", system))
        history.forEach { messages.put(JSONObject().put("role", it.role).put("content", it.content)) }
        messages.put(JSONObject().put("role", "user").put("content", userText))

        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.85)
            .put("max_tokens", 400)
            .put("stream", false)
            .toString()

        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = timeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
            } ?: ""

            if (code !in 200..299) {
                return Outcome(false, "", "HTTP $code: ${raw.take(300)}")
            }

            val json = JSONObject(raw)
            val choices = json.optJSONArray("choices")
            if (choices == null || choices.length() == 0) {
                return Outcome(false, "", "返回里没有 choices: ${raw.take(200)}")
            }
            val msg = choices.getJSONObject(0).optJSONObject("message")
            val content = msg?.optString("content") ?: ""
            val cleaned = clean(content)
            if (cleaned.isEmpty()) Outcome(false, "", "模型返回了空内容")
            else Outcome(true, cleaned)
        } catch (e: Exception) {
            Outcome(false, "", "${e.javaClass.simpleName}: ${e.message}")
        } finally {
            conn?.disconnect()
        }
    }

    /** 模型偶尔会自带引号或换行，清一遍再发出去。 */
    private fun clean(raw: String): String {
        var s = raw.trim()
        s = s.removePrefix("\"").removeSuffix("\"")
        s = s.removePrefix("“").removeSuffix("”")
        s = s.removePrefix("「").removeSuffix("」")
        s = s.removePrefix("我：").removePrefix("我:")
        s = s.replace("\r\n", "\n").trim()
        // 多段落压成一行，避免在微信里出现一堆空行
        s = s.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
        return s.take(600)
    }
}