package dev.artemis.voice

import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

internal data class ProviderRequest(val provider: ModelProvider, val url: String, val headers: Map<String, String>, val body: String) {
    override fun toString(): String = "ProviderRequest(provider=$provider, headers=<redacted>, body=<redacted>)"
}
internal data class ProviderResponse(val code: Int, val body: String, val retryAfterSeconds: Long? = null) {
    override fun toString(): String = "ProviderResponse(code=$code, body=<redacted>)"
}

/** Provider wire formats are isolated from Android/UI and exercised by real JVM tests. */
internal object ProviderProtocol {
    const val MAX_RESPONSE_BYTES = 262_144
    fun encode(settings: ModelSettings, system: String, task: JSONObject, images: List<ByteArray>): ProviderRequest {
        require(images.size <= 2 && images.all { it.isNotEmpty() && it.size <= 1_500_000 }) { "Image input exceeds the request budget." }
        val user = task.toString()
        require(system.length + user.length <= 262_144) { "Text input exceeds the request budget." }
        val encoded = images.map { Base64.getEncoder().encodeToString(it) }
        val provider = settings.provider
        val headers = mutableMapOf("Content-Type" to "application/json; charset=utf-8", "Accept" to "application/json")
        val url: String
        val body: JSONObject
        when (provider) {
            ModelProvider.OPENAI -> {
                headers["Authorization"] = "Bearer ${settings.apiKey}"
                if (settings.openAiApi == OpenAiApi.RESPONSES) {
                    url = "https://api.openai.com/v1/responses"
                    val content = JSONArray().put(JSONObject().put("type", "input_text").put("text", user))
                    encoded.forEach { content.put(JSONObject().put("type", "input_image").put("detail", "auto").put("image_url", "data:image/jpeg;base64,$it")) }
                    body = JSONObject().put("model", settings.model).put("instructions", system).put("store", false)
                        .put("max_output_tokens", settings.maxOutputTokens)
                        .put("text", JSONObject().put("format", JSONObject().put("type", "json_object")))
                        .put("input", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
                } else {
                    url = "https://api.openai.com/v1/chat/completions"
                    val content: Any = if (encoded.isEmpty()) user else JSONArray().apply {
                        put(JSONObject().put("type", "text").put("text", user))
                        encoded.forEach { put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$it"))) }
                    }
                    body = JSONObject().put("model", settings.model).put("store", false).put("max_completion_tokens", settings.maxOutputTokens)
                        .put("response_format", JSONObject().put("type", "json_object"))
                        .put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", system))
                            .put(JSONObject().put("role", "user").put("content", content)))
                }
                // Do not force temperature=0: some reasoning models only accept their default.
            }
            ModelProvider.GEMINI -> {
                url = "https://generativelanguage.googleapis.com/v1beta/models/${settings.model}:generateContent"
                headers["x-goog-api-key"] = settings.apiKey
                body = JSONObject().put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                    .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", user)).apply {
                        encoded.forEach { put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", it))) }
                    })))
                    .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("maxOutputTokens", settings.maxOutputTokens))
            }
            ModelProvider.ANTHROPIC -> {
                url = "https://api.anthropic.com/v1/messages"
                headers["Authorization"] = "Bearer ${settings.apiKey}"
                headers["anthropic-version"] = "2026-10-21"
                val content = JSONArray()
                encoded.forEach { content.put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", it))) }
                content.put(JSONObject().put("type", "text").put("text", user))
                body = JSONObject().put("model", settings.model).put("max_tokens", settings.maxOutputTokens).put("system", system)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            }
        }
        return ProviderRequest(provider, url, headers.toMap(), body.toString())
    }

    fun httpFailure(provider: ModelProvider, code: Int): LlmFailure = LlmFailure(provider, when {
        code in 300..399 -> LlmFailureKind.REDIRECT
        code == 401 -> LlmFailureKind.AUTHENTICATION
        code == 403 -> LlmFailureKind.ACCESS_DENIED
        code == 404 -> LlmFailureKind.MODEL_UNAVAILABLE
        code == 408 -> LlmFailureKind.TIMEOUT
        code == 429 -> LlmFailureKind.RATE_LIMIT
        code in 500..599 -> LlmFailureKind.SERVER
        else -> LlmFailureKind.INVALID_REQUEST
    }, code)

    fun decode(provider: ModelProvider, raw: String, openAiApi: OpenAiApi = OpenAiApi.CHAT_COMPLETIONS): JSONObject = try {
        val root = objectOnly(raw)
        val text = when (provider) {
            ModelProvider.OPENAI -> if (openAiApi == OpenAiApi.RESPONSES) decodeResponses(root) else {
                val choice = root.getJSONArray("choices").getJSONObject(0)
                val message = choice.getJSONObject("message")
                if (!message.isNull("refusal") && message.optString("refusal").isNotEmpty() || choice.optString("finish_reason") == "content_filter") throw LlmFailure(provider, LlmFailureKind.REFUSAL)
                if (choice.optString("finish_reason") == "length") throw LlmFailure(provider, LlmFailureKind.TRUNCATED)
                require(choice.getString("finish_reason") == "stop")
                require(message.optJSONArray("tool_calls")?.length().let { it == null || it == 0 })
                strictString(message, "content")
            }
            ModelProvider.GEMINI -> {
                val feedback = root.optJSONObject("promptFeedback")
                val block = feedback?.optString("blockReason").orEmpty()
                if (block.isNotEmpty() && block != "BLOCK_REASON_UNSPECIFIED") throw LlmFailure(provider, LlmFailureKind.REFUSAL)
                val candidate = root.getJSONArray("candidates").getJSONObject(0)
                val reason = candidate.getString("finishReason")
                if (reason in setOf("MAX_TOKENS", "CONTINUATION")) throw LlmFailure(provider, LlmFailureKind.TRUNCATED)
                if (reason in setOf("SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII", "IMAGE_SAFETY", "IMAGE_PROHIBITED_CONTENT", "IMAGE_RECITATION", "ESCALATION", "PUP_LIMITED_DISABLED", "MODEL_ARMOR")) throw LlmFailure(provider, LlmFailureKind.REFUSAL)
                require(reason == "STOP")
                val parts = candidate.getJSONObject("content").getJSONArray("parts")
                buildString { for (index in 0 until parts.length()) {
                    val part = parts.getJSONObject(index)
                    if (!part.optBoolean("thought", false)) { require(!part.has("functionCall")); append(strictString(part, "text")) }
                } }
            }
            ModelProvider.ANTHROPIC -> {
                val reason = root.getString("stop_reason")
                if (reason == "refusal") throw LlmFailure(provider, LlmFailureKind.REFUSAL)
                if (reason in setOf("max_tokens", "model_context_window_exceeded")) throw LlmFailure(provider, LlmFailureKind.TRUNCATED)
                require(reason == "end_turn")
                val parts = root.getJSONArray("content")
                buildString { for (index in 0 until parts.length()) {
                    val part = parts.getJSONObject(index)
                    when (part.getString("type")) {
                        "text" -> append(strictString(part, "text"))
                        "thinking", "redacted_thinking" -> Unit
                        else -> error("Unexpected content block.")
                    }
                } }
            }
        }
        objectOnly(text)
    } catch (error: LlmFailure) { throw error }
      catch (_: Exception) { throw LlmFailure(provider, LlmFailureKind.INVALID_RESPONSE) }

    /** Responses output can start with a reasoning item. output_text is an SDK helper, not the wire contract. */
    private fun decodeResponses(root: JSONObject): String {
        val provider = ModelProvider.OPENAI
        val output = root.optJSONArray("output") ?: JSONArray()
        // A refusal anywhere wins, even in an incomplete/otherwise malformed response.
        for (index in 0 until output.length()) {
            val content = output.getJSONObject(index).optJSONArray("content") ?: continue
            for (part in 0 until content.length()) {
                if (content.getJSONObject(part).optString("type") == "refusal") throw LlmFailure(provider, LlmFailureKind.REFUSAL)
            }
        }
        val incomplete = root.optJSONObject("incomplete_details")?.optString("reason").orEmpty()
        if (incomplete in setOf("content_filter", "steered") || root.optJSONObject("error")?.optString("code") == "content_filter") throw LlmFailure(provider, LlmFailureKind.REFUSAL)
        if (root.optString("status") == "incomplete" && incomplete in setOf("max_output_tokens", "max_messages")) throw LlmFailure(provider, LlmFailureKind.TRUNCATED)
        require(root.getString("status") == "completed" && root.isNull("error") && root.isNull("incomplete_details"))
        return buildString {
            for (index in 0 until output.length()) {
                val item = output.getJSONObject(index)
                when (item.getString("type")) {
                    "reasoning" -> Unit // Never surface private reasoning or interpret it as an action.
                    "message" -> {
                        require(item.getString("role") == "assistant" && item.getString("status") == "completed")
                        val content = item.getJSONArray("content")
                        for (part in 0 until content.length()) {
                            val block = content.getJSONObject(part)
                            require(block.getString("type") == "output_text")
                            append(strictString(block, "text"))
                        }
                    }
                    else -> error("Unexpected Responses output item.")
                }
            }
        }
    }

    private fun strictString(json: JSONObject, key: String): String = json.get(key).also { require(it is String) } as String

    private fun objectOnly(raw: String): JSONObject = StrictJson.objectOnly(raw)
}
