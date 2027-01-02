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
import java.io.File
import okio.Buffer

class ProviderApiTest {
    private fun MockWebServer.config(format: ProviderFormat = ProviderFormat.OPENAI) =
        ProviderConfig(name = "Fixture", baseUrl = url("/v1").toString(), model = "sample", format = format.name, userAgent = "AnyChat-test")

    @Test fun followsUpImageUsingTheBytesReturnedByTheFirstRequest() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"data":[{"b64_json":"YW55Y2hhdC1pbWFnZS1yZWZlcmVuY2U="}]}"""))
            server.enqueue(MockResponse().setBody("""{"data":[{"b64_json":"QUJD"}]}"""))
            val config = server.config().copy(imageModel = "image-model")
            val api = ProviderApi()
            val first = api.generateImage(config, "key", "Draw a blue circle", "")
            val reference = File.createTempFile("image-reference-", ".png")
            try {
                reference.writeBytes(first.bytes)
                api.editImage(config, "key", "Make it green", "", listOf(reference to "image/png"))
                assertEquals("/v1/images/generations", server.takeRequest(2, TimeUnit.SECONDS)?.path)
                val edit = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                assertEquals("/v1/images/edits", edit.path)
                val multipart = edit.body.readUtf8()
                assertTrue(multipart.contains("anychat-image-reference"))
                assertTrue(multipart.contains("Make it green"))
            } finally { reference.delete() }
        }
    }

    @Test fun readsCompressedCatalogResponses() = runBlocking {
        MockWebServer().use { server ->
            val payload = java.io.ByteArrayOutputStream().apply {
                java.util.zip.GZIPOutputStream(this).use { it.write("""{"data":[{"id":"gzip-model"}]}""".toByteArray()) }
            }.toByteArray()
            server.enqueue(MockResponse().setHeader("Content-Encoding", "gzip").setBody(Buffer().write(payload)))
            assertEquals("gzip-model", ProviderApi().models(server.config(), "").single().id)
        }
    }

    @Test fun voiceUsesSeparateRoutesAndPayloads() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"text":"Bonjour"}"""))
            server.enqueue(MockResponse().setHeader("Content-Type", "audio/mpeg").setBody("fixture-audio"))
            val recording = File.createTempFile("voice-fixture-", ".m4a")
            try {
                recording.writeText("fixture-recording")
                val api = ProviderApi()
                val config = server.config().copy(baseUrl = server.url("/v1/audio/transcriptions").toString())
                assertEquals("Bonjour", api.transcribe(config, "stt-key", recording, "fr"))
                assertEquals("fixture-audio", api.speak(config, "tts-key", "Bonjour", "alloy").toString(Charsets.UTF_8))
                val stt = server.takeRequest(2, TimeUnit.SECONDS)!!
                assertEquals("/v1/audio/transcriptions", stt.path)
                assertEquals("Bearer stt-key", stt.getHeader("Authorization"))
                assertTrue(stt.body.readUtf8().contains("fixture-recording"))
                val tts = server.takeRequest(2, TimeUnit.SECONDS)!!
                assertEquals("/v1/audio/speech", tts.path)
                assertEquals("Bearer tts-key", tts.getHeader("Authorization"))
                assertEquals("alloy", JsonParser.parseString(tts.body.readUtf8()).asJsonObject.get("voice").asString)
            } finally { recording.delete() }
        }
    }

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

    @Test fun streamsTokensWhenGatewayLabelsSseAsJson() = runBlocking {
        val firstToken = java.util.concurrent.CountDownLatch(1)
        java.net.ServerSocket(0).use { serverSocket ->
            val worker = kotlin.concurrent.thread(name = "sse-json-gateway") {
                serverSocket.accept().use { socket ->
                    val input = socket.getInputStream()
                    val header = StringBuilder()
                    while (!header.endsWith("\r\n\r\n")) {
                        val next = input.read()
                        if (next < 0) return@use
                        header.append(next.toChar())
                    }
                    val length = Regex("Content-Length:\\s*(\\d+)", RegexOption.IGNORE_CASE)
                        .find(header)?.groupValues?.get(1)?.toInt() ?: 0
                    repeat(length) { if (input.read() < 0) return@use }
                    val output = socket.getOutputStream()
                    fun writeChunk(text: String) {
                        val bytes = text.toByteArray()
                        output.write("${bytes.size.toString(16)}\r\n".toByteArray())
                        output.write(bytes)
                        output.write("\r\n".toByteArray())
                        output.flush()
                    }
                    output.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\n".toByteArray())
                    output.flush()
                    writeChunk("data: {\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}\n\n")
                    check(firstToken.await(3, TimeUnit.SECONDS)) { "Client buffered the SSE body instead of emitting the first token" }
                    writeChunk("data: {\"choices\":[{\"delta\":{\"content\":\"lo\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
                    output.write("0\r\n\r\n".toByteArray())
                    output.flush()
                }
            }
            val config = ProviderConfig(name = "Fixture", baseUrl = "http://127.0.0.1:${serverSocket.localPort}/v1", model = "sample", format = "OPENAI", userAgent = "AnyChat-test")
            val updates = mutableListOf<String>()
            ProviderApi().chat(config, "fixture-key", listOf(PromptMessage("user", "Hi"))) { update ->
                if (update.text.isNotEmpty()) {
                    updates += update.text
                    firstToken.countDown()
                }
            }
            worker.join(3_000)
            assertEquals(listOf("Hel", "lo"), updates)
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

    @Test fun maxOutputFallbackKeepsRequestedLimitAndNeverRepeatsSuccessfulStream() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Unsupported max_completion_tokens"}}"""))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"},"finish_reason":"stop"}]}"""))
            val output = mutableListOf<StreamUpdate>()
            ProviderApi().chat(server.config(), "", listOf(PromptMessage("user", "Hello")), emptyList(), GenerationOptions(maxOutputTokens = 123)) { output.add(it) }
            val first = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
            val second = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
            assertEquals(123, first["max_completion_tokens"].asInt)
            assertFalse(second.has("max_completion_tokens"))
            assertEquals(123, second["max_tokens"].asInt)
            assertEquals("OK", output.joinToString("") { it.text })
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun imageGenerationReturnsBase64PayloadAndSendsPrompt() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"data":[{"b64_json":"QUJD"}]}"""))
            val image = ProviderApi().generateImage(server.config().copy(imageModel = "image-model"), "fixture-key", "Fixture picture", "1024x1024")
            assertArrayEquals("ABC".toByteArray(), image.bytes)
            val request = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("/v1/images/generations", request.path)
            val body = JsonParser.parseString(request.body.readUtf8()).asJsonObject
            assertEquals("Fixture picture", body["prompt"].asString)
            assertEquals("1024x1024", body["size"].asString)
        }
    }
    @Test fun imageEditUsesMultipartAndPreservesUsage() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"model":"image-actual","usage":{"input_tokens":13,"output_tokens":5},"data":[{"b64_json":"QUJD"}]}"""))
            val file = kotlin.io.path.createTempFile(suffix = ".png").toFile()
            try {
                file.writeBytes("fixture-image".toByteArray())
                val result = ProviderApi().editImage(server.config(), "fixture-key", "Make blue", "1024x1024", listOf(file to "image/png"))
                assertArrayEquals("ABC".toByteArray(), result.bytes)
                assertEquals("image-actual", result.model)
                assertEquals(13L, result.usage.input)
                val request = server.takeRequest(2, TimeUnit.SECONDS)!!
                assertEquals("/v1/images/edits", request.path)
                assertTrue(request.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
                val body = request.body.readUtf8()
                assertTrue(body.contains("fixture-image"))
                assertTrue(body.contains("Make blue"))
                assertFalse(body.contains("name=\"model\""))
            } finally { file.delete() }
        }
    }
    @Test fun geminiImageGenerationAndEditUseNativeContentEndpoint() = runBlocking {
        MockWebServer().use { server ->
            val payload = """{"modelVersion":"gemini-image-actual","candidates":[{"content":{"parts":[{"text":"done"},{"inlineData":{"mimeType":"image/png","data":"QUJD"}}]}}],"usageMetadata":{"promptTokenCount":7,"candidatesTokenCount":10}}"""
            server.enqueue(MockResponse().setBody(payload))
            server.enqueue(MockResponse().setBody(payload))
            val config = server.config(ProviderFormat.GEMINI).copy(imageModel = "gemini-image")
            val generated = ProviderApi().generateImage(config, "fixture-key", "Picture", "1024x1536")
            assertArrayEquals("ABC".toByteArray(), generated.bytes)
            assertEquals("gemini-image-actual", generated.model)
            assertEquals("done", generated.text)
            assertEquals(7L, generated.usage.input)
            val first = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertTrue(first.path!!.contains("/v1/models/gemini-image:generateContent"))
            val configBody = JsonParser.parseString(first.body.readUtf8()).asJsonObject.getAsJsonObject("generationConfig")
            assertEquals("2:3", configBody.getAsJsonObject("imageConfig")["aspectRatio"].asString)
            val file = java.io.File.createTempFile("fixture", ".png")
            try {
                file.writeBytes("XYZ".toByteArray())
                ProviderApi().editImage(config, "fixture-key", "Change", "", listOf(file to "image/png"))
                val second = JsonParser.parseString(server.takeRequest(2, TimeUnit.SECONDS)!!.body.readUtf8()).asJsonObject
                val parts = second.getAsJsonArray("contents")[0].asJsonObject.getAsJsonArray("parts")
                assertEquals("WFla", parts[1].asJsonObject.getAsJsonObject("inlineData")["data"].asString)
            } finally { file.delete() }
        }
    }
}
