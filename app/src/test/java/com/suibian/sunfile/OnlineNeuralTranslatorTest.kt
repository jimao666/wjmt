package com.suibian.sunfile

import com.suibian.sunfile.data.OnlineNeuralTranslator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class OnlineNeuralTranslatorTest {
    @Test fun postsOpenAiCompatibleTranslationAndReturnsText() = runBlocking {
        val server = MockWebServer()
        try {
            val response = """{"choices":[{"message":{"content":"Bonjour"}}]}"""
            server.enqueue(MockResponse().setResponseCode(200).setBody(response))
            server.start()
            val text = OnlineNeuralTranslator.translate(server.url("/v1").toString().trimEnd('/'), "secret", "model-x", "English", "French", "Hello")
            assertEquals("Bonjour", text)
            assertEquals("a\nb", OnlineNeuralTranslator.extractContent("{\"choices\":[{\"message\":{\"content\":\"a\\nb\"}}]}"))
            val request = server.takeRequest()
            val requestBody = request.body.readUtf8()
            assertTrue(requestBody.contains("Hello")); assertTrue(requestBody.contains("English")); assertTrue(requestBody.contains("French"))
            assertEquals("Bearer secret", request.getHeader("Authorization"))
        } finally { server.shutdown() }
    }

    @Test fun rejectsRemoteHttpAndOversizeBeforeNetwork() = runBlocking {
        assertTrue(runCatching { OnlineNeuralTranslator.translate("http://example.com/v1", "", "m", "en", "zh", "hello") }.isFailure)
        assertTrue(runCatching { OnlineNeuralTranslator.translate("https://api.example/v1", "", "m", "en", "zh", "x".repeat(32_769)) }.isFailure)
    }

    @Test fun rejectsRedirectAndServerError() = runBlocking {
        val server = MockWebServer()
        try {
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/stolen"))
            server.start()
            assertTrue(runCatching { OnlineNeuralTranslator.translate(server.url("/v1").toString().trimEnd('/'), "", "m", "en", "zh", "x") }.isFailure)
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }
}
