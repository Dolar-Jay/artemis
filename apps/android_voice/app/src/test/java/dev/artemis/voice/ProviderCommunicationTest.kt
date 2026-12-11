package dev.artemis.voice

import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProviderCommunicationTest {
    private fun settings(provider: ModelProvider = ModelProvider.OPENAI, fallback: String = "") = ModelSettings(provider, "fake-test-key", "test-model", fallback)
    private fun task() = JSONObject().put("goal", "Test task")
    private fun success(provider: ModelProvider, text: String = "{\"ok\":true}"): String = when (provider) {
        ModelProvider.OPENAI -> JSONObject().put("choices", JSONArray().put(JSONObject().put("finish_reason", "stop").put("message", JSONObject().put("content", text)))).toString()
        ModelProvider.GEMINI -> JSONObject().put("candidates", JSONArray().put(JSONObject().put("finishReason", "STOP").put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))))).toString()
        ModelProvider.ANTHROPIC -> JSONObject().put("stop_reason", "end_turn").put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text))).toString()
    }
    private fun failure(kind: LlmFailureKind, body: () -> Unit) {
        try { body(); fail("Expected $kind") } catch (error: LlmFailure) { assertEquals(kind, error.kind) }
    }
    @Test fun keysAreHeaderOnlyAndFixedHttpsEndpointsAreUsedForAllProviders() {
        for (provider in ModelProvider.entries) {
            val wire = ProviderProtocol.encode(settings(provider), "Return JSON", task(), emptyList())
            assertTrue(wire.url.startsWith("https://")); assertFalse(wire.url.contains("?"))
            assertFalse(wire.body.contains("fake-test-key")); assertFalse(wire.toString().contains("fake-test-key"))
            assertFalse(settings(provider).toString().contains("fake-test-key"))
            when (provider) {
                ModelProvider.OPENAI -> { assertEquals("https://api.openai.com/v1/chat/completions", wire.url); assertEquals("Bearer fake-test-key", wire.headers["Authorization"]) }
                ModelProvider.GEMINI -> { assertEquals("https://generativelanguage.googleapis.com/v1beta/models/test-model:generateContent", wire.url); assertEquals("fake-test-key", wire.headers["x-goog-api-key"]) }
                ModelProvider.ANTHROPIC -> { assertEquals("https://api.anthropic.com/v1/messages", wire.url); assertEquals("Bearer fake-test-key", wire.headers["Authorization"]); assertFalse(wire.headers.containsKey("x-api-key")); assertEquals("2026-10-21", wire.headers["anthropic-version"]) }
            }
        }
    }
    @Test fun validatesKeysAndProviderModelIdsBeforeNetwork() {
        for (key in listOf("", "has space", "line\nbreak", "line\rbreak")) {
            try { ModelSettings(ModelProvider.OPENAI, key, "model"); fail("Invalid key") } catch (_: IllegalArgumentException) { }
        }
        try { ModelSettings(ModelProvider.GEMINI, "fake", "https://bad/url"); fail("Invalid model") } catch (_: IllegalArgumentException) { }
    }
    @Test fun openAiUsesJsonModeBoundedCompletionWithoutUnsupportedTemperatureOverride() {
        val json = JSONObject(ProviderProtocol.encode(settings(), "Return JSON", task(), emptyList()).body)
        assertEquals("json_object", json.getJSONObject("response_format").getString("type"))
        assertEquals(4096, json.getInt("max_completion_tokens")); assertFalse(json.has("temperature")); assertFalse(json.getBoolean("store"))
        assertEquals("system", json.getJSONArray("messages").getJSONObject(0).getString("role"))
    }
    @Test fun providerImageEnvelopesAreDistinctAndNeverContainKeyInBody() {
        val image = listOf(byteArrayOf(1, 2, 3))
        val openai = JSONObject(ProviderProtocol.encode(settings(), "JSON", task(), image).body)
        assertEquals("data:image/jpeg;base64,AQID", openai.getJSONArray("messages").getJSONObject(1).getJSONArray("content").getJSONObject(1).getJSONObject("image_url").getString("url"))
        val gemini = JSONObject(ProviderProtocol.encode(settings(ModelProvider.GEMINI), "JSON", task(), image).body)
        assertTrue(gemini.has("systemInstruction"))
        assertEquals("AQID", gemini.getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(1).getJSONObject("inlineData").getString("data"))
        assertEquals("application/json", gemini.getJSONObject("generationConfig").getString("responseMimeType"))
        val anthropic = JSONObject(ProviderProtocol.encode(settings(ModelProvider.ANTHROPIC), "JSON", task(), image).body)
        assertEquals("AQID", anthropic.getJSONArray("messages").getJSONObject(0).getJSONArray("content").getJSONObject(0).getJSONObject("source").getString("data"))
        assertEquals("JSON", anthropic.getString("system")); assertEquals(4096, anthropic.getInt("max_tokens"))
    }
    @Test fun decodesAllThreeCompletedJsonResponses() {
        for (provider in ModelProvider.entries) assertTrue(ProviderProtocol.decode(provider, success(provider)).getBoolean("ok"))
    }
    @Test fun discardsGeminiThoughtsAndAnthropicThinking() {
        val gemini = JSONObject(success(ModelProvider.GEMINI))
        gemini.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").put("parts", JSONArray()
            .put(JSONObject().put("thought", true).put("text", "PRIVATE THOUGHT"))
            .put(JSONObject().put("text", "{\"ok\":true}")))
        assertTrue(ProviderProtocol.decode(ModelProvider.GEMINI, gemini.toString()).getBoolean("ok"))
        val anthropic = JSONObject(success(ModelProvider.ANTHROPIC)).put("content", JSONArray()
            .put(JSONObject().put("type", "thinking").put("thinking", "PRIVATE THOUGHT"))
            .put(JSONObject().put("type", "text").put("text", "{\"ok\":true}")))
        assertTrue(ProviderProtocol.decode(ModelProvider.ANTHROPIC, anthropic.toString()).getBoolean("ok"))
    }
    @Test fun rejectsTruncationEvenWhenPartialContentLooksLikeValidJson() {
        val openai = JSONObject(success(ModelProvider.OPENAI)); openai.getJSONArray("choices").getJSONObject(0).put("finish_reason", "length")
        val gemini = JSONObject(success(ModelProvider.GEMINI)); gemini.getJSONArray("candidates").getJSONObject(0).put("finishReason", "MAX_TOKENS")
        val anthropic = JSONObject(success(ModelProvider.ANTHROPIC)).put("stop_reason", "max_tokens")
        for ((provider, raw) in listOf(ModelProvider.OPENAI to openai, ModelProvider.GEMINI to gemini, ModelProvider.ANTHROPIC to anthropic)) failure(LlmFailureKind.TRUNCATED) { ProviderProtocol.decode(provider, raw.toString()) }
    }
    @Test fun refusesSafetyBlocksAndOpenAiRefusals() {
        val openai = JSONObject(success(ModelProvider.OPENAI)); openai.getJSONArray("choices").getJSONObject(0).getJSONObject("message").put("refusal", "Cannot comply")
        failure(LlmFailureKind.REFUSAL) { ProviderProtocol.decode(ModelProvider.OPENAI, openai.toString()) }
        failure(LlmFailureKind.REFUSAL) { ProviderProtocol.decode(ModelProvider.GEMINI, """{"promptFeedback":{"blockReason":"SAFETY"}}""") }
        failure(LlmFailureKind.REFUSAL) { ProviderProtocol.decode(ModelProvider.ANTHROPIC, """{"stop_reason":"refusal"}""") }
    }
    @Test fun currentGeminiPolicyAndContinuationReasonsAreNotSuccessfulActions() {
        for (reason in listOf("ESCALATION", "PUP_LIMITED_DISABLED", "MODEL_ARMOR", "IMAGE_PROHIBITED_CONTENT", "IMAGE_RECITATION")) {
            val raw = JSONObject(success(ModelProvider.GEMINI))
            raw.getJSONArray("candidates").getJSONObject(0).put("finishReason", reason)
            failure(LlmFailureKind.REFUSAL) { ProviderProtocol.decode(ModelProvider.GEMINI, raw.toString()) }
        }
        val raw = JSONObject(success(ModelProvider.GEMINI))
        raw.getJSONArray("candidates").getJSONObject(0).put("finishReason", "CONTINUATION")
        failure(LlmFailureKind.TRUNCATED) { ProviderProtocol.decode(ModelProvider.GEMINI, raw.toString()) }
    }
    @Test fun rejectsFencesTrailingObjectsEmptyAndToolCalls() {
        for (content in listOf("```json\n{}\n```", "{}{}", "[]", "", "{\"ok\":true")) failure(LlmFailureKind.INVALID_RESPONSE) { ProviderProtocol.decode(ModelProvider.OPENAI, success(ModelProvider.OPENAI, content)) }
        val tool = JSONObject(success(ModelProvider.OPENAI)); tool.getJSONArray("choices").getJSONObject(0).put("finish_reason", "tool_calls")
        failure(LlmFailureKind.INVALID_RESPONSE) { ProviderProtocol.decode(ModelProvider.OPENAI, tool.toString()) }
    }
    @Test fun rejectsLenientJsonExtensionsDuplicateKeysAndExcessiveNesting() {
        val invalid = listOf("{'ok':true}", "{ok:true}", "{\"ok\":true,}", "{\"a\":[1,]}",
            "{\"ok\":true,\"ok\":false}", "{\"ok\":true,\"\\u006fk\":false}", "{\"a\":NaN}",
            "{\"a\":01}", "{\"a\":+1}", "{\"a\":.5}", "{\"a\":1.}", "{\"a\":1e}",
            "{\"a\":true/*comment*/}", "{\"a\":\"line\nfeed\"}", "{\"a\":\"\\q\"}",
            "{\"a\":" + "[".repeat(65) + "0" + "]".repeat(65) + "}")
        for (content in invalid) failure(LlmFailureKind.INVALID_RESPONSE) {
            ProviderProtocol.decode(ModelProvider.OPENAI, success(ModelProvider.OPENAI, content))
        }
        assertTrue(ProviderProtocol.decode(ModelProvider.OPENAI,
            success(ModelProvider.OPENAI, "{\"ok\":true,\"nested\":[null,-1.2e+3,{},[false]],\"escape\":\"\\u0041\\n\\\\\"}")).getBoolean("ok"))
    }
    @Test fun httpFailuresAreClassifiedWithoutProviderBody() {
        for (status in listOf(400, 401, 403, 302)) assertFalse(ProviderProtocol.httpFailure(ModelProvider.OPENAI, status).canFallback)
        for (status in listOf(404, 408, 429, 500, 503, 529)) assertTrue(ProviderProtocol.httpFailure(ModelProvider.OPENAI, status).canFallback)
    }
    @Test fun optionalFallbackIsSameProviderBoundedAndReportsActualModel() = runBlocking {
        for (provider in ModelProvider.entries) {
            val requests = mutableListOf<ProviderRequest>(); val waits = mutableListOf<Long>()
            val client = ProviderClient(ProviderTransport { request -> requests += request
                if (requests.size == 1) ProviderResponse(503, "", 2) else ProviderResponse(200, success(provider))
            }, backoff = { waits += it })
            val reply = client.exchange(settings(provider, "backup-model"), "Return JSON", task())
            assertEquals(2, requests.size); assertEquals(listOf(2000L), waits)
            assertTrue(requests.all { it.provider == provider })
            assertTrue(reply.info.fallbackUsed); assertEquals("backup-model", reply.info.model)
            assertTrue(requests.last().url.contains(if (provider == ModelProvider.GEMINI) "backup-model" else "/v1/"))
        }
    }
    @Test fun authenticationAndRefusalNeverTriggerFallback() = runBlocking {
        for (status in listOf(401, 403, 302)) {
            var calls = 0
            val client = ProviderClient(ProviderTransport { calls++; ProviderResponse(status, "SHOULD NEVER BE EXPOSED") }, backoff = {})
            try { client.exchange(settings(fallback = "backup"), "JSON", task()); fail("Expected error") }
            catch (error: LlmFailure) { assertFalse(error.message.orEmpty().contains("SHOULD")) }
            assertEquals(1, calls)
        }
        var calls = 0
        val client = ProviderClient(ProviderTransport { calls++; ProviderResponse(200, """{"choices":[{"finish_reason":"content_filter","message":{}}]}""") }, backoff = {})
        try { client.exchange(settings(fallback = "backup"), "JSON", task()); fail("Expected refusal") } catch (error: LlmFailure) { assertEquals(LlmFailureKind.REFUSAL, error.kind) }
        assertEquals(1, calls)
    }
    @Test fun malformedJsonCanUseFallbackAndDuplicateModelIsNotCalledTwice() = runBlocking {
        var calls = 0
        val client = ProviderClient(ProviderTransport { calls++; ProviderResponse(200, if (calls == 1) "not JSON" else success(ModelProvider.OPENAI)) }, backoff = {})
        assertTrue(client.exchange(settings(fallback = "backup"), "JSON", task()).info.fallbackUsed)
        calls = 0
        try { client.exchange(settings(fallback = "test-model"), "JSON", task()); fail("Expected malformed response") } catch (_: LlmFailure) { }
        assertEquals(1, calls)
    }
    @Test fun cancelDuringBackoffNeverDispatchesFallback() = runBlocking {
        var calls = 0; val waiting = CompletableDeferred<Unit>()
        val client = ProviderClient(ProviderTransport { calls++; ProviderResponse(503, "") }, backoff = { waiting.complete(Unit); awaitCancellation() })
        val job = launch { client.exchange(settings(fallback = "backup"), "JSON", task()) }
        waiting.await(); job.cancelAndJoin(); assertEquals(1, calls)
    }
    @Test fun connectionProbeUsesNoTaskOrImagesAndDoesNotHideBrokenPrimaryWithFallback() = runBlocking {
        var requests = 0
        val client = ProviderClient(ProviderTransport { wire ->
            requests++; assertFalse(wire.body.contains("Test task")); assertFalse(wire.body.contains("image_url"))
            assertTrue(wire.body.contains("connection test", ignoreCase = true))
            ProviderResponse(200, success(ModelProvider.OPENAI))
        }, backoff = {})
        assertEquals("test-model", client.checkConnection(settings(fallback = "backup")).model)
        assertEquals(1, requests)
        requests = 0
        val failing = ProviderClient(ProviderTransport { requests++; ProviderResponse(503, "") }, backoff = {})
        try { failing.checkConnection(settings(fallback = "backup")); fail("Expected failed primary") } catch (_: LlmFailure) { }
        assertEquals(1, requests)
    }
    @Test fun oversizedImagesAreRejectedBeforeTransport() = runBlocking {
        var calls = 0
        val client = ProviderClient(ProviderTransport { calls++; error("Must not send") })
        try { client.exchange(settings(fallback = "backup"), "JSON", task(), listOf(ByteArray(1_500_001))); fail("Expected rejection") } catch (_: IllegalArgumentException) { }
        assertEquals(0, calls)
    }
}
