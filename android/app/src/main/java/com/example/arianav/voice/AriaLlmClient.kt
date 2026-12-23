package com.example.arianav.voice

import com.example.arianav.BuildConfig
import com.example.arianav.data.AppPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/**
 * Supported OpenAI-compatible chat-completions providers.
 * All three use POST {endpoint} with `Authorization: Bearer <key>` and a JSON body
 * `{model, messages:[...]}`; the reply is read from `choices[0].message.content`.
 */
enum class LlmProvider(
    val id: String,
    val label: String,
    val defaultBaseUrl: String,
    val defaultModel: String
) {
    OPENAI(
        "openai",
        "OpenAI",
        "https://api.openai.com/v1/chat/completions",
        "gpt-4o-mini"
    ),
    GEMINI(
        "gemini",
        "Google Gemini",
        "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
        "gemini-2.0-flash"
    ),
    CUSTOM(
        "custom",
        "직접 입력 (OpenAI 호환)",
        "",
        ""
    );

    companion object {
        fun fromId(id: String?): LlmProvider =
            entries.firstOrNull { it.id == (id ?: "").trim().lowercase() } ?: OPENAI
    }
}

/** Structured response from the LLM. Unknown or missing actions collapse to [ACTION_NONE]. */
data class LlmResponse(
    val reply: String,
    val action: String = AriaLlmClient.ACTION_NONE,
    val query: String = ""
)

data class LlmAskResult(
    val success: Boolean,
    val response: LlmResponse? = null,
    val error: String? = null,
    val httpCode: Int? = null,
    val elapsedMs: Long = 0L
)

data class LlmConnectionResult(
    val success: Boolean,
    val message: String,
    val elapsedMs: Long
)

/**
 * Real HTTP client for the optional "Aria AI" mode.
 *
 * Security: the API key is read from [AppPreferences] (Keystore-encrypted, app-private),
 * sent only in the Authorization header to the endpoint the user configured, and never
 * logged or included in error text. Non-local endpoints must use HTTPS.
 */
class AriaLlmClient(private val prefs: AppPreferences) {

    fun provider(): LlmProvider = LlmProvider.fromId(prefs.llmProvider)

    /** True when AI mode is enabled and an API key is stored. */
    fun isReady(): Boolean = prefs.llmEnabled && prefs.llmApiKey.isNotBlank()

    /** Full chat-completions URL derived from the preset or the user-entered base URL. */
    fun resolveEndpoint(): String? {
        val provider = provider()
        val raw = prefs.llmBaseUrl.trim().ifBlank { provider.defaultBaseUrl }.trimEnd('/')
        if (raw.isEmpty()) return null
        return if (raw.endsWith("/chat/completions", ignoreCase = true)) raw else "$raw/chat/completions"
    }

    fun resolveModel(): String {
        val provider = provider()
        return prefs.llmModel.trim().ifBlank { provider.defaultModel }
    }

    /** Returns null when the endpoint is acceptable, otherwise a Korean reason. */
    fun endpointProblem(endpoint: String?): String? {
        if (endpoint.isNullOrBlank()) return "엔드포인트 URL을 입력하세요."
        val url = try {
            URL(endpoint)
        } catch (_: Exception) {
            return "엔드포인트 URL 형식이 올바르지 않습니다."
        }
        val scheme = url.protocol.lowercase()
        val host = url.host.lowercase()
        val local = host == "localhost" || host == "127.0.0.1" || host == "::1"
        if (scheme == "https") return null
        if (scheme == "http" && local) return null
        return "보안을 위해 HTTPS 엔드포인트만 사용할 수 있습니다. (localhost만 HTTP 허용)"
    }

    /**
     * Sends [userText] with the current navigation state and returns the parsed reply/action.
     * Never throws: network/HTTP/parse problems come back as [LlmAskResult.success] = false.
     */
    suspend fun ask(
        userText: String,
        statusContext: String,
        timeoutMs: Int = REQUEST_TIMEOUT_MS
    ): LlmAskResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val endpoint = resolveEndpoint()
        endpointProblem(endpoint)?.let {
            return@withContext LlmAskResult(success = false, error = it, elapsedMs = System.currentTimeMillis() - started)
        }
        val model = resolveModel()
        if (model.isBlank()) {
            return@withContext LlmAskResult(
                success = false,
                error = "모델명을 입력하세요.",
                elapsedMs = System.currentTimeMillis() - started
            )
        }
        val apiKey = prefs.llmApiKey
        if (apiKey.isBlank()) {
            return@withContext LlmAskResult(
                success = false,
                error = "API 키가 저장되어 있지 않습니다. 설정에서 키를 입력하세요.",
                elapsedMs = System.currentTimeMillis() - started
            )
        }

        val payload = JSONObject()
            .put("model", model)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", buildSystemPrompt(statusContext)))
                    .put(JSONObject().put("role", "user").put("content", userText.trim()))
            )
            .put("temperature", 0.2)
            .put("max_tokens", 320)

        val out = postJson(endpoint!!, apiKey, payload, CONNECT_TIMEOUT_MS, timeoutMs)
        val elapsed = System.currentTimeMillis() - started
        if (out.code !in 200..299) {
            val message = out.error ?: httpErrorMessage(out.code, out.body)
            return@withContext LlmAskResult(
                success = false,
                error = message,
                httpCode = out.code.takeIf { it > 0 },
                elapsedMs = elapsed
            )
        }
        val content = extractContent(out.body)
        if (content.isNullOrBlank()) {
            return@withContext LlmAskResult(
                success = false,
                error = "AI 응답은 받았지만 내용을 해석하지 못했습니다.",
                httpCode = out.code,
                elapsedMs = elapsed
            )
        }
        LlmAskResult(
            success = true,
            response = parseActionResponse(content),
            error = null,
            httpCode = out.code,
            elapsedMs = elapsed
        )
    }

    /**
     * Sends a tiny real request to verify endpoint, model and API key.
     * Works regardless of the "use AI" toggle so users can test before enabling.
     */
    suspend fun testConnection(timeoutMs: Int = REQUEST_TIMEOUT_MS): LlmConnectionResult =
        withContext(Dispatchers.IO) {
            val started = System.currentTimeMillis()
            val endpoint = resolveEndpoint()
            endpointProblem(endpoint)?.let {
                return@withContext LlmConnectionResult(false, it, System.currentTimeMillis() - started)
            }
            val model = resolveModel()
            if (model.isBlank()) {
                return@withContext LlmConnectionResult(false, "모델명을 입력하세요.", System.currentTimeMillis() - started)
            }
            val apiKey = prefs.llmApiKey
            if (apiKey.isBlank()) {
                return@withContext LlmConnectionResult(
                    false,
                    "API 키가 저장되어 있지 않습니다. 키를 입력하고 저장한 뒤 테스트하세요.",
                    System.currentTimeMillis() - started
                )
            }

            val payload = JSONObject()
                .put("model", model)
                .put(
                    "messages",
                    JSONArray()
                        .put(
                            JSONObject().put("role", "system").put(
                                "content",
                                "연결 테스트용 도우미다. 반드시 {\"reply\":\"연결 성공\",\"action\":\"none\"} 형태의 JSON만 출력한다."
                            )
                        )
                        .put(JSONObject().put("role", "user").put("content", "연결 테스트"))
                )
                .put("temperature", 0.0)
                .put("max_tokens", 64)

            val out = postJson(endpoint!!, apiKey, payload, CONNECT_TIMEOUT_MS, timeoutMs)
            val elapsed = System.currentTimeMillis() - started
            if (out.code !in 200..299) {
                val message = out.error ?: httpErrorMessage(out.code, out.body)
                return@withContext LlmConnectionResult(false, message, elapsed)
            }
            val content = extractContent(out.body)
            if (content.isNullOrBlank()) {
                return@withContext LlmConnectionResult(
                    false,
                    "응답은 받았지만 내용을 해석하지 못했습니다. 모델명을 확인하세요. (${provider().label} / $model)",
                    elapsed
                )
            }
            val parsed = parseActionResponse(content)
            val preview = parsed.reply.replace(Regex("\\s+"), " ").take(40)
            LlmConnectionResult(
                true,
                "연결 성공 · ${provider().label} · 모델 $model · ${elapsed}ms · 응답: $preview",
                elapsed
            )
        }

    // ---------------------------------------------------------------- HTTP

    private data class HttpOutcome(val code: Int, val body: String, val error: String?)

    private fun postJson(
        endpoint: String,
        apiKey: String,
        payload: JSONObject,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): HttpOutcome {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(endpoint)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("User-Agent", "AriaNav/${BuildConfig.VERSION_NAME} (Android navigation app)")
            }
            val bytes = payload.toString().toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            HttpOutcome(code, text, null)
        } catch (_: SocketTimeoutException) {
            HttpOutcome(-1, "", "응답 시간이 초과되었습니다(${readTimeoutMs / 1000}초). 네트워크 상태를 확인하세요.")
        } catch (_: UnknownHostException) {
            HttpOutcome(-1, "", "네트워크 오류: 서버 주소를 찾을 수 없습니다. 인터넷 연결을 확인하세요.")
        } catch (e: IOException) {
            HttpOutcome(-1, "", "네트워크 오류: ${e.javaClass.simpleName}")
        } catch (e: Exception) {
            HttpOutcome(-1, "", "요청을 보내지 못했습니다: ${e.javaClass.simpleName}")
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    private fun httpErrorMessage(code: Int, body: String): String {
        val base = when (code) {
            400 -> "요청이 거부되었습니다. 모델명·엔드포인트를 확인하세요. (HTTP 400)"
            401 -> "API 키가 올바르지 않거나 만료되었습니다. 설정에서 키를 다시 확인하세요. (HTTP 401)"
            403 -> "API 키 권한·결제·지역 제한으로 거부되었습니다. (HTTP 403)"
            404 -> "엔드포인트나 모델을 찾을 수 없습니다. URL과 모델명을 확인하세요. (HTTP 404)"
            408 -> "요청 시간이 초과되었습니다. 잠시 후 다시 시도하세요. (HTTP 408)"
            413 -> "요청 내용이 너무 큽니다. (HTTP 413)"
            429 -> "요청 한도를 초과했거나 크레딧이 부족합니다. 잠시 후 다시 시도하세요. (HTTP 429)"
            in 500..599 -> "제공자 서버 오류입니다. 잠시 후 다시 시도하세요. (HTTP $code)"
            else -> "API 요청에 실패했습니다. (HTTP $code)"
        }
        // Never echo provider details for auth errors (they can contain a key fragment).
        if (code == 401 || code == 403) return base
        val detail = extractProviderError(body)
        return if (detail.isNullOrBlank()) base else "$base · $detail"
    }

    private fun extractProviderError(body: String): String? {
        if (body.isBlank()) return null
        return try {
            val o = JSONObject(body)
            val err = o.optJSONObject("error")
            val msg = err?.optString("message")?.takeIf { it.isNotBlank() }
                ?: o.optString("message").takeIf { it.isNotBlank() }
                ?: o.optString("detail").takeIf { it.isNotBlank() }
            msg?.replace(Regex("\\s+"), " ")?.take(140)
        } catch (_: Exception) {
            null
        }
    }

    private fun extractContent(body: String): String? {
        return try {
            val root = JSONObject(body)
            val choices = root.optJSONArray("choices")
            val message = choices?.optJSONObject(0)?.optJSONObject("message")
            val content = message?.optString("content")?.takeIf { it.isNotBlank() }
            content ?: root.optString("output_text").takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val ACTION_NONE = "none"
        const val REQUEST_TIMEOUT_MS = 15_000
        private const val CONNECT_TIMEOUT_MS = 10_000

        val SUPPORTED_ACTIONS = setOf(
            ACTION_NONE, "search", "navigate", "nearby", "start_sim", "stop_sim",
            "zoom_in", "zoom_out", "mode_3d", "mode_2d", "go_home", "go_work",
            "current_location", "stop_nav"
        )

        /**
         * Parses an OpenAI-compatible message content string into [LlmResponse].
         * Accepts raw JSON, JSON wrapped in ``` fences, or plain text. When JSON parsing
         * fails the whole text is used as the spoken reply with action "none".
         */
        fun parseActionResponse(content: String): LlmResponse {
            val text = content.trim()
            if (text.isEmpty()) return LlmResponse(reply = "확인했습니다.", action = ACTION_NONE)
            val jsonText = extractJsonObject(text)
            if (jsonText != null) {
                try {
                    val o = JSONObject(jsonText)
                    val reply = o.optString("reply").trim()
                    val rawAction = o.optString("action").trim().lowercase()
                    val action = if (rawAction in SUPPORTED_ACTIONS) rawAction else ACTION_NONE
                    val query = o.optString("query").trim()
                    if (reply.isNotEmpty() || action != ACTION_NONE) {
                        return LlmResponse(
                            reply = reply.ifEmpty { defaultReplyFor(action) },
                            action = action,
                            query = query
                        )
                    }
                } catch (_: Exception) {
                    // fall through to plain-text handling
                }
            }
            val plain = stripCodeFences(text).trim()
            return LlmResponse(reply = plain.ifEmpty { "확인했습니다." }, action = ACTION_NONE, query = "")
        }

        private fun extractJsonObject(text: String): String? {
            val cleaned = stripCodeFences(text)
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return cleaned.substring(start, end + 1)
        }

        private fun stripCodeFences(text: String): String {
            val t = text.trim()
            if (!t.startsWith("```")) return t
            val firstLineEnd = t.indexOf('\n')
            val withoutOpen = if (firstLineEnd > 0) t.substring(firstLineEnd + 1) else t.removePrefix("```")
            return withoutOpen.trim().removeSuffix("```").trim()
        }

        private fun defaultReplyFor(action: String): String = when (action) {
            "search", "navigate" -> "장소를 찾아보겠습니다."
            "nearby" -> "주변 장소를 찾아보겠습니다."
            "start_sim" -> "모의주행을 시작합니다."
            "stop_sim" -> "모의주행을 종료합니다."
            "zoom_in" -> "지도를 확대합니다."
            "zoom_out" -> "지도를 축소합니다."
            "mode_3d" -> "3D 보기로 전환합니다."
            "mode_2d" -> "2D 보기로 전환합니다."
            "go_home" -> "집으로 안내를 준비합니다."
            "go_work" -> "회사로 안내를 준비합니다."
            "current_location" -> "현재 위치를 확인합니다."
            "stop_nav" -> "안내를 종료합니다."
            else -> "확인했습니다."
        }

        /** System prompt: role, strict JSON action schema, TTS length rules and live context. */
        fun buildSystemPrompt(statusContext: String): String = buildString {
            appendLine("당신은 한국의 안드로이드 내비게이션 앱 \"아리아 내비\"의 음성 비서 \"아리아\"입니다.")
            appendLine("사용자의 한국어 음성 명령을 이해하고, 반드시 JSON 객체 하나만 출력하세요. 코드 블록·설명·인사말을 덧붙이지 마세요.")
            appendLine("출력 형식: {\"reply\":\"한국어 1~2문장 답변\",\"action\":\"동작\",\"query\":\"검색어(필요할 때만)\"}")
            appendLine("action 값은 다음 중 하나만 사용하세요:")
            appendLine("- none: 앱 동작 없이 질문에 답하거나 안내만 함")
            appendLine("- search: 장소·주소를 검색해 검색 결과 목록을 표시 (query=검색어)")
            appendLine("- navigate: 장소·주소를 검색해 첫 결과로 경로를 계산 (query=검색어)")
            appendLine("- nearby: 주변 검색 (query=\"주유소\"|\"주차장\"|\"음식점\"|\"카페\"|\"편의점\")")
            appendLine("- start_sim: 모의주행 시작 (경로가 이미 계산되어 있을 때)")
            appendLine("- stop_sim: 모의주행 종료")
            appendLine("- zoom_in: 지도 확대")
            appendLine("- zoom_out: 지도 축소")
            appendLine("- mode_3d: 3D 보기로 전환")
            appendLine("- mode_2d: 2D 보기로 전환")
            appendLine("- go_home: 집으로 안내")
            appendLine("- go_work: 회사로 안내")
            appendLine("- current_location: 현재 위치 안내")
            appendLine("- stop_nav: 경로 안내 종료")
            appendLine("규칙:")
            appendLine("1. reply는 TTS로 읽히므로 80자 이내의 자연스러운 한국어 1~2문장으로 씁니다.")
            appendLine("2. 앱이 실행할 수 없거나 현재 상태상 불가능한 요청이면 action은 \"none\"으로 하고 reply로 짧게 설명하세요.")
            appendLine("3. 실시간 교통, 단속, 과속 단속, 정확한 도착 시각처럼 제공되지 않는 정보를 지어내지 마세요.")
            appendLine("4. 현재 상태 컨텍스트에 없는 사실을 추측하지 마세요.")
            appendLine("5. 위치 좌표 숫자를 그대로 읽지 마세요.")
            appendLine()
            appendLine("[현재 상태 컨텍스트]")
            append(statusContext.trim())
        }
    }
}
