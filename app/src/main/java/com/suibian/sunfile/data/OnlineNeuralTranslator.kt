package com.suibian.sunfile.data

import java.net.HttpURLConnection
import java.net.URL

/** OpenAI-compatible online neural translation. Selected text leaves the device; never logs API keys/body. */
object OnlineNeuralTranslator {
    internal fun extractContent(json: String): String {
        val choices = json.indexOf("\"choices\"")
        require(choices >= 0) { "在线模型响应缺少choices" }
        val message = json.indexOf("\"message\"", choices)
        require(message >= 0) { "在线模型响应缺少message" }
        val key = json.indexOf("\"content\"", message)
        require(key >= 0) { "在线模型响应缺少content" }
        var at = json.indexOf(':', key) + 1
        while (at < json.length && json[at].isWhitespace()) at++
        require(at < json.length && json[at] == '"') { "content不是字符串" }
        at++
        val out = StringBuilder()
        while (at < json.length) {
            val c = json[at++]
            if (c == '"') return out.toString().trim()
            if (c != '\\') { out.append(c); continue }
            require(at < json.length) { "JSON转义截断" }
            when (val e = json[at++]) {
                '"', '\\', '/' -> out.append(e)
                'b' -> out.append('\b'); 'f' -> out.append('\u000c'); 'n' -> out.append('\n'); 'r' -> out.append('\r'); 't' -> out.append('\t')
                'u' -> { require(at + 4 <= json.length); out.append(json.substring(at, at + 4).toInt(16).toChar()); at += 4 }
                else -> error("未知JSON转义")
            }
        }
        error("content字符串未闭合")
    }

    suspend fun translate(baseUrl: String, apiKey: String, model: String, from: String, to: String, text: String,
        timeoutMs: Int = 45_000): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        require(text.length in 1..32_768) { "在线翻译文本长度超限" }
        require(baseUrl.startsWith("https://", true) || baseUrl.startsWith("http://127.0.0.1", true) || baseUrl.startsWith("http://localhost", true)) {
            "在线翻译要求HTTPS；仅允许本机环回HTTP"
        }
        require(model.isNotBlank()) { "未配置在线模型" }
        val conn = URL(baseUrl.trimEnd('/') + "/chat/completions").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"; conn.connectTimeout = timeoutMs; conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = false; conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (apiKey.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer $apiKey")
            fun json(value: String): String = buildString {
                append('"')
                value.forEach { c -> when (c) {
                    '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
                    else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
                } }
                append('"')
            }
            val requestText = """{"model":${json(model)},"temperature":0,"stream":false,"messages":[{"role":"system","content":${json("Translate from $from to $to. Return only the translation, preserve formatting and meaning.")}},{"role":"user","content":${json(text)}}]}"""
            val request = requestText.toByteArray(Charsets.UTF_8)
            require(request.size <= 128 * 1024) { "在线翻译请求过大" }
            conn.setFixedLengthStreamingMode(request.size); conn.outputStream.use { it.write(request) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val response = stream?.use { it.readNBytes(256 * 1024 + 1) } ?: byteArrayOf()
            require(response.size <= 256 * 1024) { "在线翻译响应超过256KiB" }
            if (code !in 200..299) error("在线翻译HTTP $code: ${response.toString(Charsets.UTF_8).take(240)}")
            extractContent(response.toString(Charsets.UTF_8)).also { require(it.isNotEmpty()) { "在线模型返回空译文" } }
        } finally { conn.disconnect() }
    }
}
