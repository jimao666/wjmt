package com.suibian.sunfile

import com.suibian.sunfile.data.OnlineNeuralTranslator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.InetSocketAddress
import com.sun.net.httpserver.HttpServer

class OnlineNeuralTranslatorTest {
    @Test fun postsOpenAiCompatibleTranslationAndReturnsText() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            var body = ""; var auth = ""
            server.createContext("/v1/chat/completions") { exchange ->
                body = exchange.requestBody.bufferedReader().readText()
                auth = exchange.requestHeaders.getFirst("Authorization").orEmpty()
                val response = """{"choices":[{"message":{"content":"Bonjour"}}]}""".toByteArray()
                exchange.sendResponseHeaders(200, response.size.toLong()); exchange.responseBody.use { it.write(response) }
            }
            server.start()
            val text = OnlineNeuralTranslator.translate("http://127.0.0.1:${server.address.port}/v1", "secret", "model-x", "English", "French", "Hello")
            assertEquals("Bonjour", text)
            assertEquals("a\nb", OnlineNeuralTranslator.extractContent("{\"choices\":[{\"message\":{\"content\":\"a\\nb\"}}]}"))
            assertTrue(body.contains("Hello")); assertTrue(body.contains("English")); assertTrue(body.contains("French"))
            assertEquals("Bearer secret", auth)
        } finally { server.stop(0) }
    }

    @Test fun rejectsRemoteHttpAndOversizeBeforeNetwork() = runBlocking {
        assertTrue(runCatching { OnlineNeuralTranslator.translate("http://example.com/v1", "", "m", "en", "zh", "hello") }.isFailure)
        assertTrue(runCatching { OnlineNeuralTranslator.translate("https://api.example/v1", "", "m", "en", "zh", "x".repeat(32_769)) }.isFailure)
    }

    @Test fun rejectsRedirectAndServerError() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            server.createContext("/v1/chat/completions") { exchange ->
                exchange.requestBody.close(); exchange.responseHeaders.add("Location", "http://127.0.0.1:${server.address.port}/stolen")
                exchange.sendResponseHeaders(302, -1); exchange.close()
            }
            server.start()
            assertTrue(runCatching { OnlineNeuralTranslator.translate("http://127.0.0.1:${server.address.port}/v1", "", "m", "en", "zh", "x") }.isFailure)
        } finally { server.stop(0) }
    }
}
