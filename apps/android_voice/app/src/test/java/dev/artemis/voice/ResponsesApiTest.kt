package dev.artemis.voice

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ResponsesApiTest {
    private fun settings(fallback: String = "") = ModelSettings(ModelProvider.OPENAI, "fake-test-key", "test-model", fallback,
        openAiApi = OpenAiApi.RESPONSES, maxOutputTokens = 8192)
    private fun message(text: String = "{\"ok\":true}") = JSONObject().put("type", "message").put("role", "assistant").put("status", "completed")
        .put("content", JSONArray().put(JSONObject().put("type", "output_text").put("text", text)))
    private fun response() = JSONObject().put("status", "completed").put("output", JSONArray()
        .put(JSONObject().put("type", "reasoning").put("summary", JSONArray()))
        .put(message()))
    private fun decode(value: JSONObject) = ProviderProtocol.decode(ModelProvider.OPENAI, value.toString(), OpenAiApi.RESPONSES)
    private fun rejects(kind: LlmFailureKind, value: JSONObject) {
        try { decode(value); fail("Expected $kind") } catch (error: LlmFailure) { assertEquals(kind, error.kind) }
    }
    @Test fun encodesResponsesTextAndImagesUsingItsOwnSchemaWithoutServerStateOrHostedTools() {
        val wire = ProviderProtocol.encode(settings(), "Return JSON", JSONObject().put("goal", "example"), listOf(byteArrayOf(1, 2, 3)))
        assertEquals("https://api.openai.com/v1/responses", wire.url)
        assertEquals("Bearer fake-test-key", wire.headers["Authorization"])
        val body = JSONObject(wire.body)
        assertEquals("Return JSON", body.getString("instructions")); assertFalse(body.getBoolean("store"))
        assertEquals(8192, body.getInt("max_output_tokens")); assertFalse(body.has("max_completion_tokens"))
        assertFalse(body.has("messages")); assertFalse(body.has("tools")); assertFalse(body.has("previous_response_id"))
        assertFalse(body.has("temperature")); assertFalse(body.has("background"))
        assertEquals("json_object", body.getJSONObject("text").getJSONObject("format").getString("type"))
        val content = body.getJSONArray("input").getJSONObject(0).getJSONArray("content")
        assertEquals("input_text", content.getJSONObject(0).getString("type"))
        assertEquals("input_image", content.getJSONObject(1).getString("type"))
        assertEquals("auto", content.getJSONObject(1).getString("detail"))
        assertEquals("data:image/jpeg;base64,AQID", content.getJSONObject(1).getString("image_url"))
        assertFalse(wire.body.contains("fake-test-key"))
    }
    @Test fun walksOutputItemsRatherThanAssumingFirstItemOrSdkOutputTextProperty() {
        assertTrue(decode(response()).getBoolean("ok"))
        val split = message().put("content", JSONArray()
            .put(JSONObject().put("type", "output_text").put("text", "{\"ok\":"))
            .put(JSONObject().put("type", "output_text").put("text", "true}")))
        assertTrue(decode(response().put("output", JSONArray().put(split))).getBoolean("ok"))
    }
    @Test fun incompleteOutputIsRejectedEvenWhenItsTextIsValidJson() {
        for (reason in listOf("max_output_tokens", "max_messages")) {
            rejects(LlmFailureKind.TRUNCATED, response().put("status", "incomplete").put("incomplete_details", JSONObject().put("reason", reason)))
        }
    }
    @Test fun refusesContentFiltersAndRefusalBlocksBeforeAllowingFallback() {
        for (reason in listOf("content_filter", "steered")) rejects(LlmFailureKind.REFUSAL,
            response().put("status", "incomplete").put("incomplete_details", JSONObject().put("reason", reason)))
        val refusal = message().put("content", JSONArray().put(JSONObject().put("type", "refusal").put("refusal", "No")))
        rejects(LlmFailureKind.REFUSAL, response().put("output", JSONArray().put(refusal)))
        rejects(LlmFailureKind.REFUSAL, response().put("status", "failed").put("error", JSONObject().put("code", "content_filter")))
    }
    @Test fun pendingFailedEmptyIncompleteMessagesAndHostedToolsAreNeverActions() {
        for (status in listOf("queued", "in_progress", "failed", "cancelled", "unknown")) rejects(LlmFailureKind.INVALID_RESPONSE, response().put("status", status))
        rejects(LlmFailureKind.INVALID_RESPONSE, response().put("output", JSONArray()))
        rejects(LlmFailureKind.INVALID_RESPONSE, response().put("output", JSONArray().put(message().put("status", "incomplete"))))
        rejects(LlmFailureKind.INVALID_RESPONSE, response().put("output", JSONArray().put(JSONObject().put("type", "function_call"))))
        rejects(LlmFailureKind.INVALID_RESPONSE, response().put("output", JSONArray().put(message("{}{}"))))
    }
    @Test fun fallbackAndConnectionProbeRetainUserSelectedApiAndBudget() = runBlocking {
        val requests = mutableListOf<ProviderRequest>()
        val client = ProviderClient(ProviderTransport { wire -> requests += wire
            if (requests.size == 1) ProviderResponse(503, "") else ProviderResponse(200, response().toString())
        }, backoff = {})
        assertTrue(client.exchange(settings("backup"), "JSON", JSONObject()).info.fallbackUsed)
        assertEquals(listOf("test-model", "backup"), requests.map { JSONObject(it.body).getString("model") })
        assertTrue(requests.all { it.url.endsWith("/v1/responses") && JSONObject(it.body).getInt("max_output_tokens") == 8192 })
        val probe = ProviderClient(ProviderTransport { wire ->
            assertTrue(wire.url.endsWith("/v1/responses")); assertEquals(8192, JSONObject(wire.body).getInt("max_output_tokens"))
            ProviderResponse(200, response().toString())
        })
        assertEquals("test-model", probe.checkConnection(settings("backup")).model)
    }
    @Test fun outputBudgetIsProviderSpecificOnTheWireAndValidatedBeforeEncoding() {
        for ((provider, field) in listOf(ModelProvider.OPENAI to "max_completion_tokens", ModelProvider.GEMINI to "maxOutputTokens", ModelProvider.ANTHROPIC to "max_tokens")) {
            val wire = ProviderProtocol.encode(ModelSettings(provider, "fake", "model", maxOutputTokens = 16384), "JSON", JSONObject(), emptyList())
            val body = JSONObject(wire.body)
            assertEquals(16384, (if (provider == ModelProvider.GEMINI) body.getJSONObject("generationConfig") else body).getInt(field))
        }
        for (budget in listOf(0, 255, 65537, Int.MAX_VALUE)) {
            try { settings().copy(maxOutputTokens = budget); fail("Expected invalid budget") } catch (_: IllegalArgumentException) { }
        }
        for (invalid in listOf("", "1.5", "-1", "65537", "999999999999")) assertFalse(UiPolicy.validOutputBudget(invalid))
        for (valid in listOf("256", "4096", "65536")) assertTrue(UiPolicy.validOutputBudget(valid))
    }
}
