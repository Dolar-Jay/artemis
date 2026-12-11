package dev.artemis.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal data class ProviderReply(val json: JSONObject, val info: LlmCallInfo)
internal class ProviderClient(
    private val transport: ProviderTransport = OkHttpProviderTransport(),
    private val backoff: suspend (Long) -> Unit = { delay(it) },
) {
    suspend fun checkConnection(settings: ModelSettings): LlmCallInfo {
        val reply = exchange(settings.copy(fallbackModel = ""),
            "Connection test only. Return exactly this JSON object: {\"ok\":true}. Do not include Markdown.",
            JSONObject().put("purpose", "User-requested provider connection test. No task or device data is included."))
        if (reply.json.opt("ok") != true) throw LlmFailure(settings.provider, LlmFailureKind.INVALID_RESPONSE)
        return reply.info
    }
    suspend fun exchange(settings: ModelSettings, system: String, task: JSONObject, images: List<ByteArray> = emptyList()): ProviderReply {
        val models = listOf(settings.model, settings.fallbackModel).filter { it.isNotEmpty() }.distinct()
        val started = System.nanoTime()
        var failure: LlmFailure? = null
        var waitMs = 500L
        for ((index, model) in models.withIndex()) {
            currentCoroutineContext().ensureActive()
            if (index > 0) { backoff(waitMs); currentCoroutineContext().ensureActive() }
            // Encode before the network try: local invalid input must not trigger paid fallback calls.
            val wire = withContext(Dispatchers.Default) { ProviderProtocol.encode(settings.copy(model = model), system, task, images) }
            try {
                val reply = transport.execute(wire)
                currentCoroutineContext().ensureActive()
                waitMs = reply.retryAfterSeconds?.coerceIn(0L, 5L)?.times(1000) ?: 500L
                if (reply.code !in 200..299) throw ProviderProtocol.httpFailure(settings.provider, reply.code)
                val json = withContext(Dispatchers.Default) { ProviderProtocol.decode(settings.provider, reply.body, settings.openAiApi) }
                currentCoroutineContext().ensureActive()
                return ProviderReply(json, LlmCallInfo(settings.provider, model, index > 0, (System.nanoTime() - started) / 1_000_000))
            } catch (cancelled: CancellationException) { throw cancelled }
              catch (error: LlmFailure) {
                if (!error.canFallback || index == models.lastIndex) throw error
                failure = error
            }
        }
        throw failure ?: LlmFailure(settings.provider, LlmFailureKind.INVALID_RESPONSE)
    }
}

/** App-owned networking is only invoked explicitly by a consented task or connection-check button. */
object LlmClient {
    private val client = ProviderClient()
    suspend fun request(settings: ModelSettings, system: String, task: JSONObject, images: List<ByteArray> = emptyList(), onCall: (LlmCallInfo) -> Unit = {}): JSONObject {
        val reply = client.exchange(settings, system, task, images)
        onCall(reply.info)
        return reply.json
    }
    suspend fun checkConnection(settings: ModelSettings): LlmCallInfo = client.checkConnection(settings)
}
