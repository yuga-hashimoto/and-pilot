package com.yugahashimoto.andpilot.runtime

import kotlinx.coroutines.runBlocking
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCodeApiClientTest {

    @Test
    fun sendPrompt_sendsModelProviderAndModelIdAndAuthHeader() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"healthy":true}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"sess-1"}"""))
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"parts":[{"type":"text","text":"こんにちは"}]}""",
                ),
            )

            val client = OpenCodeApiClient(
                baseUrl = server.url("/").toString(),
                username = "andpilot",
                password = "secret-password",
                httpClient = OkHttpClient(),
            )

            val response = client.sendPrompt(
                prompt = "テスト",
                modelId = "anthropic/claude-sonnet-4-5",
            )

            assertFalse(response.isMockFallback)
            assertEquals("こんにちは", response.text)

            val expectedAuth = Credentials.basic("andpilot", "secret-password")

            val healthReq = server.takeRequest()
            assertEquals("/global/health", healthReq.path)
            assertEquals(expectedAuth, healthReq.getHeader("Authorization"))

            val sessionReq = server.takeRequest()
            assertEquals("/session", sessionReq.path)
            assertEquals(expectedAuth, sessionReq.getHeader("Authorization"))

            val messageReq = server.takeRequest()
            assertEquals("/session/sess-1/message", messageReq.path)
            assertEquals(expectedAuth, messageReq.getHeader("Authorization"))

            val sentJson = JSONObject(messageReq.body.readUtf8())
            val modelObj = sentJson.getJSONObject("model")
            assertEquals("anthropic", modelObj.getString("providerID"))
            assertEquals("claude-sonnet-4-5", modelObj.getString("modelID"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun sendPrompt_on404_resetsCachedSessionCreatesNewSessionAndRetriesOnce() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            // First call establishes cached session "sess-stale"
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"healthy":true}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"sess-stale"}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"parts":[{"type":"text","text":"ok-1"}]}"""))

            // Second call: health 200 -> message on sess-stale returns 404 -> createSession returns sess-fresh -> retry succeeds
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"healthy":true}"""))
            server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"session not found"}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"sess-fresh"}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"parts":[{"type":"text","text":"recovered"}]}"""))

            val client = OpenCodeApiClient(
                baseUrl = server.url("/").toString(),
                password = "pw",
                httpClient = OkHttpClient(),
            )

            val first = client.sendPrompt("first")
            assertEquals("ok-1", first.text)

            val second = client.sendPrompt("second")
            assertFalse(second.isMockFallback)
            assertEquals("recovered", second.text)

            // Drain first 3 requests
            repeat(3) { server.takeRequest() }

            assertEquals("/global/health", server.takeRequest().path)
            assertEquals("/session/sess-stale/message", server.takeRequest().path)
            assertEquals("/session", server.takeRequest().path)
            assertEquals("/session/sess-fresh/message", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun sendPrompt_whenHealthyButServerReturns500_returnsErrorWithoutMockFallback() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"healthy":true}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"sess-1"}"""))
            server.enqueue(MockResponse().setResponseCode(500).setBody("internal boom"))

            val client = OpenCodeApiClient(
                baseUrl = server.url("/").toString(),
                password = "pw",
                httpClient = OkHttpClient(),
            )

            val response = client.sendPrompt("hello")

            assertFalse("Healthy server failure must not silently fall back to offline demo", response.isMockFallback)
            assertTrue(response.extractedWorkflows.isEmpty())
            assertTrue("Expected HTTP 500 in error text: ${response.text}", response.text.contains("500"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun sendPrompt_whenHealthyButServerReturns401_returnsErrorWithoutMockFallback() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"healthy":true}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"sess-1"}"""))
            server.enqueue(MockResponse().setResponseCode(401).setBody("unauthorized"))

            val client = OpenCodeApiClient(
                baseUrl = server.url("/").toString(),
                password = "wrong",
                httpClient = OkHttpClient(),
            )

            val response = client.sendPrompt("hello")

            assertFalse("401 failure must not silently fall back to offline demo", response.isMockFallback)
            assertTrue(response.extractedWorkflows.isEmpty())
            assertTrue("Expected HTTP 401 in error text: ${response.text}", response.text.contains("401"))
        } finally {
            server.shutdown()
        }
    }
}
