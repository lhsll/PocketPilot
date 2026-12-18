package dev.pocketpilot.core.llm

import dev.pocketpilot.core.json.Json
import dev.pocketpilot.core.json.JsonParseException
import dev.pocketpilot.core.json.JsonValue
import dev.pocketpilot.core.model.ChatMessage
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/** LLM 客户端抽象，方便用 Mock 测试 AgentLoop。 */
interface LlmClient {
    fun complete(messages: List<ChatMessage>): String
}

open class LlmException(message: String, cause: Throwable? = null) : Exception(message, cause)

class HttpStatusException(val status: Int, message: String) : LlmException(message)

data class LlmOptions(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val temperature: Double = 0.2,
    val maxTokens: Int = 1024,
    val timeoutMs: Int = 120_000,
    val maxRetries: Int = 1,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * OpenAI 兼容的 /chat/completions 客户端。
 *
 * 只依赖 java.net.HttpURLConnection：Android 与桌面 JVM 都能运行，不需要 OkHttp。
 * 兼容所有 OpenAI 格式的网关（DeepSeek、通义、各类公益站/中转站等）。
 */
class OpenAiCompatClient(private val options: LlmOptions) : LlmClient {

    override fun complete(messages: List<ChatMessage>): String {
        val body = buildRequestBody(messages)
        var lastError: LlmException? = null
        for (attempt in 0..options.maxRetries) {
            try {
                return request(body)
            } catch (e: HttpStatusException) {
                lastError = e
                val retriable = e.status == 429 || e.status == 500 || e.status == 502 || e.status == 503 || e.status == 504
                if (!retriable || attempt == options.maxRetries) throw e
                Thread.sleep(800L * (attempt + 1))
            } catch (e: IOException) {
                val error = LlmException("网络请求失败：${e.message}", e)
                lastError = error
                if (attempt == options.maxRetries) throw error
                Thread.sleep(800L * (attempt + 1))
            }
        }
        throw lastError ?: LlmException("未知错误")
    }

    fun buildRequestBody(messages: List<ChatMessage>): String {
        val messageArray = JsonValue.Arr(messages.map { message ->
            JsonValue.Obj(
                linkedMapOf(
                    "role" to JsonValue.Str(message.role.name.lowercase()),
                    "content" to JsonValue.Str(message.content),
                )
            )
        })
        val root = JsonValue.Obj(
            linkedMapOf(
                "model" to JsonValue.Str(options.model),
                "messages" to messageArray,
                "temperature" to JsonValue.Num(options.temperature),
                "max_tokens" to JsonValue.Num(options.maxTokens.toDouble()),
                "stream" to JsonValue.Bool(false),
            )
        )
        return Json.stringify(root)
    }

    private fun request(body: String): String {
        val url = URI(normalizeBaseUrl(options.baseUrl) + "/chat/completions").toURL()
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = options.timeoutMs
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Authorization", "Bearer ${options.apiKey}")
            connection.setRequestProperty("User-Agent", "PocketPilot/0.1 (Android)")
            connection.setRequestProperty("Accept", "application/json")
            for ((key, value) in options.headers) {
                connection.setRequestProperty(key, value)
            }
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                throw HttpStatusException(status, "HTTP $status：${text.take(300)}")
            }
            return parseContent(text)
        } finally {
            connection.disconnect()
        }
    }

    companion object {

        /** 常见填法归一化：`api.deepseek.com` -> `https://api.deepseek.com/v1`。 */
        fun normalizeBaseUrl(raw: String): String {
            var url = raw.trim()
            if (url.isEmpty()) throw LlmException("Base URL 不能为空")
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                url = "https://$url"
            }
            url = url.trimEnd('/')
            if (!url.endsWith("/v1") && !url.contains("/v1/")) {
                url += "/v1"
            }
            return url
        }

        /** 解析 Chat Completions 响应，支持 content 为字符串或分段数组两种形态。 */
        fun parseContent(responseJson: String): String {
            val root = try {
                Json.parse(responseJson)
            } catch (e: JsonParseException) {
                throw LlmException("响应不是合法 JSON：${e.message}")
            } as? JsonValue.Obj ?: throw LlmException("响应顶层不是对象")
            val choices = (root.opt("choices") as? JsonValue.Arr)?.items
                ?: throw LlmException("响应缺少 choices")
            val first = choices.firstOrNull() as? JsonValue.Obj
                ?: throw LlmException("响应 choices 为空")
            val message = first.opt("message") as? JsonValue.Obj
                ?: throw LlmException("响应缺少 message")
            return when (val content = message.opt("content")) {
                is JsonValue.Str -> content.value
                is JsonValue.Arr -> content.items.mapNotNull { (it as? JsonValue.Obj)?.str("text") }.joinToString("")
                else -> throw LlmException("响应 content 为空")
            }
        }
    }
}
