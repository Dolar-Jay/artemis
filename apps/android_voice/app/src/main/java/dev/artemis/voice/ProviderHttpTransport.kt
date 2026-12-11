package dev.artemis.voice

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal fun interface ProviderTransport { suspend fun execute(request: ProviderRequest): ProviderResponse }

/** One pooled TLS client. No logging, custom trust store, cookies, persistent cache or implicit retry. */
internal class OkHttpProviderTransport(private val client: OkHttpClient = defaultClient()) : ProviderTransport {
    companion object {
        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS).writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).build()
    }
    override suspend fun execute(request: ProviderRequest): ProviderResponse = suspendCancellableCoroutine { continuation ->
        val http = Request.Builder().url(request.url).post(request.body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .apply { request.headers.forEach { (name, value) -> header(name, value) } }.build()
        val call = client.newCall(http)
        continuation.invokeOnCancellation { call.cancel() }
        if (!continuation.isActive) return@suspendCancellableCoroutine
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, error: IOException) {
                val kind = if (error is InterruptedIOException) LlmFailureKind.TIMEOUT else LlmFailureKind.NETWORK
                if (continuation.isActive) continuation.resumeWithException(LlmFailure(request.provider, kind))
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use {
                        val retry = it.header("Retry-After")?.toLongOrNull()?.coerceIn(0L, 5L)
                        // Never expose error bodies (which can echo credentials, prompts or account data).
                        if (!it.isSuccessful) ProviderResponse(it.code, "", retry)
                        else {
                            val body = it.body ?: throw LlmFailure(request.provider, LlmFailureKind.INVALID_RESPONSE)
                            if (body.contentLength() > ProviderProtocol.MAX_RESPONSE_BYTES) throw LlmFailure(request.provider, LlmFailureKind.RESPONSE_LIMIT)
                            val bytes = ByteArrayOutputStream()
                            body.byteStream().use { input ->
                                val buffer = ByteArray(8192)
                                while (!call.isCanceled()) {
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    if (bytes.size() + read > ProviderProtocol.MAX_RESPONSE_BYTES) throw LlmFailure(request.provider, LlmFailureKind.RESPONSE_LIMIT)
                                    bytes.write(buffer, 0, read)
                                }
                            }
                            val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
                            ProviderResponse(it.code, text, retry)
                        }
                    }
                    if (continuation.isActive) continuation.resume(result)
                } catch (error: Exception) {
                    val safe = when (error) {
                        is LlmFailure -> error
                        is CharacterCodingException -> LlmFailure(request.provider, LlmFailureKind.INVALID_RESPONSE)
                        is InterruptedIOException -> LlmFailure(request.provider, LlmFailureKind.TIMEOUT)
                        is IOException -> LlmFailure(request.provider, LlmFailureKind.NETWORK)
                        else -> LlmFailure(request.provider, LlmFailureKind.INVALID_RESPONSE)
                    }
                    if (continuation.isActive) continuation.resumeWithException(safe)
                }
            }
        })
    }
}
