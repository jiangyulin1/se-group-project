package io.github.jiangyulin1.dsonandr.core

import io.github.jiangyulin1.dsonandr.core.agent.OpenAiCompatLlmClient
import io.github.jiangyulin1.dsonandr.core.model.ModelEndpoint
import io.github.jiangyulin1.dsonandr.core.model.ModelProfile
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class ModelEndpointTest {
    @Test fun originIncludesSchemeAndEffectivePort() {
        assertTrue(ModelEndpoint.sameOrigin("https://EXAMPLE.com/v1", "https://example.com:443/v2"))
        assertFalse(ModelEndpoint.sameOrigin("https://example.com", "http://example.com"))
        assertFalse(ModelEndpoint.sameOrigin("http://localhost:1234", "http://localhost:5678"))
        assertFalse(ModelEndpoint.sameOrigin("https://example.com", "invalid"))
        assertFailsWith<IllegalArgumentException> { ModelEndpoint.origin("https://user:pass@example.com") }
    }

    @Test fun switchingEndpointDoesNotSendTheOldCredential() = runTest {
        val received = mutableListOf<String?>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            received.add(exchange.requestHeaders.getFirst("Authorization"))
            exchange.requestBody.use { it.readBytes() }
            val body = """{"choices":[{"message":{"content":"ok"}}]}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}"
            val profile = ModelProfile("test", "test", "custom", url, "test")
            val key = ModelEndpoint.retainedKey("fake-key-from-previous-service", "https://old.example", url)
            assertTrue(OpenAiCompatLlmClient().probeConnection(profile, key).ok)
            assertEquals(listOf<String?>(null), received)
        } finally { server.stop(0) }
    }
}
