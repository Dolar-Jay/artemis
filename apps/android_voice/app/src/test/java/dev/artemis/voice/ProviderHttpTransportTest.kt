package dev.artemis.voice

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test

/** Real HTTP sockets to loopback only; no provider credential, billable request or internet needed. */
class ProviderHttpTransportTest {
    private fun wire(server: MockWebServer) = ProviderRequest(ModelProvider.OPENAI, server.url("/v1/chat/completions").toString(),
        mapOf("Authorization" to "Bearer fake-test-key"), "{\"test\":true}")

    @Test(timeout = 10000) fun postsUtf8BodyAndHeaderWithoutPuttingKeyInUrl() = runBlocking {
        val server = MockWebServer(); server.start()
        try {
            server.enqueue(MockResponse().setBody("{\"ok\":true}"))
            val response = OkHttpProviderTransport().execute(wire(server))
            assertEquals(200, response.code); assertEquals("{\"ok\":true}", response.body)
            val sent = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("POST", sent.method); assertEquals("/v1/chat/completions", sent.path)
            assertEquals("Bearer fake-test-key", sent.getHeader("Authorization")); assertEquals("{\"test\":true}", sent.body.readUtf8())
        } finally { server.shutdown() }
    }
    @Test(timeout = 10000) fun redirectDoesNotForwardAuthorizationToAnotherServer() = runBlocking {
        val first = MockWebServer(); val second = MockWebServer(); first.start(); second.start()
        try {
            first.enqueue(MockResponse().setResponseCode(302).addHeader("Location", second.url("/steal")))
            val response = OkHttpProviderTransport().execute(wire(first))
            assertEquals(302, response.code); assertEquals(0, second.requestCount)
        } finally { first.shutdown(); second.shutdown() }
    }
    @Test(timeout = 10000) fun cancellationClosesAnInFlightCallAndDoesNotReturnAResult() = runBlocking {
        val server = MockWebServer(); server.start()
        try {
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            var completed = false
            val job = launch(Dispatchers.Default) { OkHttpProviderTransport().execute(wire(server)); completed = true }
            assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            withTimeout(2000) { job.cancelAndJoin() }
            assertFalse(completed); assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }
    @Test(timeout = 10000) fun callDeadlineProducesSanitizedTimeout() = runBlocking {
        val server = MockWebServer(); server.start()
        try {
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val client = OkHttpClient.Builder().callTimeout(250, TimeUnit.MILLISECONDS).retryOnConnectionFailure(false).build()
            try { OkHttpProviderTransport(client).execute(wire(server)); fail("Expected timeout") }
            catch (error: LlmFailure) { assertEquals(LlmFailureKind.TIMEOUT, error.kind); assertFalse(error.toString().contains("fake-test-key")) }
        } finally { server.shutdown() }
    }
    @Test(timeout = 10000) fun errorBodiesAreNotExposedAndRetryAfterIsCapped() = runBlocking {
        val server = MockWebServer(); server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "3600").setBody("echoed-key-and-private-task"))
            val response = OkHttpProviderTransport().execute(wire(server))
            assertEquals("", response.body); assertEquals(5L, response.retryAfterSeconds)
            assertFalse(response.toString().contains("echoed-key"))
        } finally { server.shutdown() }
    }
    @Test(timeout = 10000) fun unknownLengthChunkedResponseCannotExceedByteBudget() = runBlocking {
        val server = MockWebServer(); server.start()
        try {
            server.enqueue(MockResponse().setChunkedBody("x".repeat(ProviderProtocol.MAX_RESPONSE_BYTES + 1), 8192))
            try { OkHttpProviderTransport().execute(wire(server)); fail("Expected size failure") }
            catch (error: LlmFailure) { assertEquals(LlmFailureKind.RESPONSE_LIMIT, error.kind) }
        } finally { server.shutdown() }
    }
}
