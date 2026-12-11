package dev.artemis.voice

enum class ModelProvider { OPENAI, GEMINI, ANTHROPIC }
enum class OpenAiApi { CHAT_COMPLETIONS, RESPONSES }
data class ModelSettings(val provider: ModelProvider, val apiKey: String, val model: String, val fallbackModel: String = "",
    val openAiApi: OpenAiApi = OpenAiApi.CHAT_COMPLETIONS, val maxOutputTokens: Int = 4096) {
    override fun toString(): String = "ModelSettings(provider=$provider, apiKey=<redacted>, model=$model, fallbackModel=$fallbackModel)"
    init {
        require(maxOutputTokens in 256..65536) { "Output token limit must be between 256 and 65536. Provider/model limits may be lower." }
        require(apiKey.length in 1..4096 && apiKey.all { it.code in 33..126 }) { "Enter a provider key without spaces or line breaks." }
        require(UiPolicy.validModel(model, provider.name) && model == model.trim()) { "Invalid model ID for this provider." }
        require(UiPolicy.validModel(fallbackModel, provider.name, optional = true) && fallbackModel == fallbackModel.trim()) { "Invalid fallback model ID." }
    }
}

enum class LlmFailureKind { AUTHENTICATION, ACCESS_DENIED, INVALID_REQUEST, MODEL_UNAVAILABLE, RATE_LIMIT, SERVER, NETWORK, TIMEOUT, REDIRECT, REFUSAL, TRUNCATED, INVALID_RESPONSE, RESPONSE_LIMIT }
/** Safe messages only: never retain raw HTTP bodies, authorization headers, task text or IO exceptions. */
class LlmFailure(val provider: ModelProvider, val kind: LlmFailureKind, val status: Int? = null) : Exception(
    "$provider: " + when (kind) {
        LlmFailureKind.AUTHENTICATION -> "key rejected. Re-enter your provider key."
        LlmFailureKind.ACCESS_DENIED -> "access denied. Check model/account permissions."
        LlmFailureKind.INVALID_REQUEST -> "request rejected. Check model support for this API and JSON/image input."
        LlmFailureKind.MODEL_UNAVAILABLE -> "model unavailable. Check the model ID or configure an accessible fallback."
        LlmFailureKind.RATE_LIMIT -> "rate or quota limit reached. Review provider billing/quota and try later."
        LlmFailureKind.SERVER -> "provider temporarily unavailable. Try later."
        LlmFailureKind.NETWORK -> "network request failed. Check internet access."
        LlmFailureKind.TIMEOUT -> "request timed out. Check internet access or try a faster model."
        LlmFailureKind.REDIRECT -> "redirect refused to protect your key."
        LlmFailureKind.REFUSAL -> "provider refused or safety-blocked this request. No fallback is attempted."
        LlmFailureKind.TRUNCATED -> "output was incomplete. No partial action was accepted."
        LlmFailureKind.INVALID_RESPONSE -> "response was not a complete supported JSON result."
        LlmFailureKind.RESPONSE_LIMIT -> "response exceeded the safety size limit."
    } + (status?.let { " (HTTP $it)" } ?: "")
) {
    val canFallback: Boolean get() = kind in setOf(LlmFailureKind.MODEL_UNAVAILABLE, LlmFailureKind.RATE_LIMIT, LlmFailureKind.SERVER,
        LlmFailureKind.NETWORK, LlmFailureKind.TIMEOUT, LlmFailureKind.TRUNCATED, LlmFailureKind.INVALID_RESPONSE)
}

data class LlmCallInfo(val provider: ModelProvider, val model: String, val fallbackUsed: Boolean, val elapsedMs: Long)
enum class ConnectionCheckPhase { IDLE, CHECKING, SUCCEEDED, FAILED, CANCELLED }
data class ConnectionCheck(val phase: ConnectionCheckPhase = ConnectionCheckPhase.IDLE, val model: String = "", val message: String = "")
