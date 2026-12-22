package com.anychat.app.nativeui.network

import com.anychat.app.nativeui.data.ProviderConfig
import com.anychat.app.nativeui.data.ProviderFormat
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class ProviderApiTest {
    private fun MockWebServer.config(format: ProviderFormat = ProviderFormat.OPENAI) =
        ProviderConfig(name = "Fixture", baseUrl = url("/v1").toString(), model = "sample", format = format.name, userAgent = "AnyChat-test")

    @Test fun catalogSendsAuthorizationAndCustomUserAgent() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"data":[{"id":"sample","reasoning":true}]}"""))
            val models = ProviderApi().models(server.config(), "fixture-key")
            assertEquals("sample", models.single().id)
            val request = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("/v1/models", request.path)
            assertEquals("Bearer fixture-key", request.getHeader("Authorization"))
            assertEquals("AnyChat-test", request.getHeader("User-Agent"))
        }
    }

    @Test fun streamsUnicodeReasoningAndUsage() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setChunkedBody(
                "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"думки\",\"content\":\"Привіт\"}}]}\n\n" +
                    "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":30,\"cached_tokens\":4,\"reasoning_tokens\":3}}\n\n" +
                    "data: [DONE]\n\n", 3,
            ))
            val updates = mutableListOf<StreamUpdate>()
            ProviderApi().chat(server.config(), "fixture-key", listOf(PromptMessage("user", "Hi")), { updates.add(it) })
            assertEquals("Привіт", updates.joinToString("") { it.text })
            assertEquals("думки", updates.joinToString("") { it.thinking })
            assertEquals(4L, updates.mapNotNull { it.usage.cached }.single())
            assertEquals(3L, updates.mapNotNull { it.usage.reasoning }.single())
            val request = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("/v1/chat/completions", request.path)
            assertEquals("Bearer fixture-key", request.getHeader("Authorization"))
        }
    }

    @Test fun retriesUnsupportedStreamOptionsOnlyBeforeReceivingText() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Unsupported stream_options"}}"""))
            server.enqueue(MockResponse().setBody("  \n{\"choices\":[{\"message\":{\"content\":\"Hello\"},\"finish_reason\":\"stop\"}]}"))
            val updates = mutableListOf<StreamUpdate>()
            ProviderApi().chat(server.config(), "", listOf(PromptMessage("user", "Hello")), { updates.add(it) })
            assertEquals("Hello", updates.joinToString("") { it.text })
            val first = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
            val second = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
            assertTrue(first.has("stream_options"))
            assertFalse(second.has("stream_options"))
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun rateLimitIsExposedWithoutAutomaticDuplicateRequest() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"Too many requests"}}"""))
            val failure = runCatching {
                ProviderApi().chat(server.config(), "", listOf(PromptMessage("user", "Hello"))) {}
            }.exceptionOrNull() as ProviderFailure
            assertEquals(429, failure.status)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun canceledCallDoesNotWaitForNetworkReadTimeout() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val api = ProviderApi()
            val pending = async {
                api.chat(server.config(), "", listOf(PromptMessage("user", "Hello"))) {}
            }
            assertNotNull(withContext(Dispatchers.IO) { server.takeRequest(3, TimeUnit.SECONDS) })
            withTimeout(2000) { pending.cancelAndJoin() }
            assertTrue(pending.isCancelled)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun imageGenerationReturnsBase64PayloadAndSendsPrompt() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"data":[{"b64_json":"QUJD"}]}"""))
            val image = ProviderApi().generateImage(server.config().copy(imageModel = "image-model"), "fixture-key", "Fixture picture", "1024x1024")
            assertArrayEquals("ABC".toByteArray(), image)
            val request = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("/v1/images/generations", request.path)
            val body = JsonParser.parseString(request.body.readUtf8()).asJsonObject
            assertEquals("Fixture picture", body["prompt"].asString)
            assertEquals("1024x1024", body["size"].asString)
        }
    }
}
