package com.anychat.app.nativeui.network

import okio.ByteString.Companion.decodeBase64
import com.anychat.app.nativeui.data.ProviderConfig
import com.anychat.app.nativeui.data.ProviderFormat
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class ProviderApi {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    suspend fun models(provider: ProviderConfig, key: String): List<CatalogModel> {
        val request = request(provider, key, endpoint(provider, "models"))
        return execute(request, key) { response ->
            ProviderProtocol.parseModels(response.bodyRequired().boundedBytes(4 * 1024 * 1024).toString(Charsets.UTF_8), provider.wireFormat)
        }
    }

    suspend fun chat(provider: ProviderConfig, key: String, messages: List<PromptMessage>, onUpdate: (StreamUpdate) -> Unit): List<ModelToolCall> =
        chat(provider, key, messages, emptyList(), onUpdate)

    suspend fun chat(provider: ProviderConfig, key: String, messages: List<PromptMessage>, tools: List<ToolDefinition>,
        onUpdate: (StreamUpdate) -> Unit): List<ModelToolCall> {
        var emitted = false
        val callCollector = ToolCallCollector()
        suspend fun stream(includeUsage: Boolean) {
            val format = provider.wireFormat
            val url = when (format) {
                ProviderFormat.OPENAI -> endpoint(provider, "chat/completions")
                ProviderFormat.RESPONSES -> endpoint(provider, "responses")
                ProviderFormat.ANTHROPIC -> endpoint(provider, "messages")
                ProviderFormat.GEMINI -> endpoint(provider, "models/${provider.model.removePrefix("models/")}:streamGenerateContent")
                    .newBuilder().addQueryParameter("alt", "sse").build()
            }
            val includeThoughts = format == ProviderFormat.GEMINI && url.host == "generativelanguage.googleapis.com" &&
                (provider.reasoningSupported == true || provider.model.contains("gemini-2.5") || provider.model.contains("gemini-3"))
            val body = ProviderProtocol.chatRequest(format, provider.model, messages, provider.reasoningEffort, includeUsage, includeThoughts, tools)
            val request = request(provider, key, url, body)
            execute(request, key) { response ->
                val parser = ProtocolStream(format)
                val responseBody = response.bodyRequired()
                val mediaType = responseBody.contentType()
                val source = responseBody.source()
                // Some compatible servers return a complete JSON object despite stream:true.
                val isJson = mediaType?.subtype?.contains("json", ignoreCase = true) == true ||
                    looksLikeJson(source)
                fun emit(update: StreamUpdate) {
                    emitted = emitted || update.text.isNotEmpty() || update.thinking.isNotEmpty() || update.tools.isNotEmpty()
                    callCollector.accept(update.tools)
                    onUpdate(update)
                }
                if (isJson) {
                    emit(parser.accept(responseBody.boundedBytes(8 * 1024 * 1024).toString(Charsets.UTF_8), plainJson = true))
                } else {
                    SseDecoder.read(responseBody.charStream()) { payload ->
                        emit(parser.accept(payload))
                        payload.trim() != "[DONE]"
                    }
                }
                if (!parser.completed && !emitted) throw ProviderFailure(detail = "Empty response")
                if (!parser.completed) throw ProviderFailure(detail = "Stream ended before completion")
                if (parser.truncatedTools && callCollector.hasCalls()) throw ProviderFailure(detail = "Tool call was truncated")
            }
        }
        try {
            stream(includeUsage = true)
        } catch (failure: ProviderFailure) {
            if (!emitted && provider.wireFormat == ProviderFormat.OPENAI && failure.status == 400 &&
                failure.detail.contains("stream_options", ignoreCase = true)) {
                stream(includeUsage = false)
            } else throw failure
        }
        return callCollector.finish()
    }

    suspend fun generateImage(provider: ProviderConfig, key: String, prompt: String, size: String): ByteArray {
        require(provider.wireFormat in listOf(ProviderFormat.OPENAI, ProviderFormat.RESPONSES))
        val request = request(provider, key, endpoint(provider, "images/generations"), ProviderProtocol.imageRequest(provider.imageModel, prompt, size))
        val image = execute(request, key) { response ->
            val root = JsonParser.parseString(response.bodyRequired().boundedBytes(24 * 1024 * 1024).toString(Charsets.UTF_8)).obj()
            val data = root.field("data").arr().firstOrNull().obj()
            if (data == null) throw ProviderFailure(detail = "Image response has no data")
            data
        }
        image.str("b64_json")?.let { encoded ->
            val bytes = encoded.decodeBase64()?.toByteArray() ?: throw ProviderFailure(detail = "Invalid image data")
            if (bytes.size > MAX_IMAGE_BYTES) throw ProviderFailure(detail = "Image exceeds size limit")
            return bytes
        }
        val url = image.str("url")?.toHttpUrlOrNull()?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
            ?: throw ProviderFailure(detail = "Invalid image URL")
        // Download the image without forwarding provider authorization to its host.
        return execute(Request.Builder().url(url).get().build(), "") { it.bodyRequired().boundedBytes(MAX_IMAGE_BYTES) }
    }

    private fun request(provider: ProviderConfig, key: String, url: HttpUrl, body: JsonObject? = null): Request {
        val builder = Request.Builder()
        var target = url
        if (key.isNotBlank()) {
            when (provider.wireFormat) {
                ProviderFormat.OPENAI, ProviderFormat.RESPONSES -> {
                    if (provider.apiKeyHeader) builder.header("api-key", key) else builder.header("Authorization", "Bearer $key")
                }
                ProviderFormat.ANTHROPIC -> builder.header("x-api-key", key)
                ProviderFormat.GEMINI -> target = url.newBuilder().setQueryParameter("key", key).build()
            }
        }
        if (provider.wireFormat == ProviderFormat.ANTHROPIC) builder.header("anthropic-version", "2023-06-01")
        if (provider.userAgent.isNotBlank()) builder.header("User-Agent", provider.userAgent)
        builder.url(target).header("Accept", "application/json, text/event-stream")
        if (body != null) builder.post(body.toString().toRequestBody(JSON)) else builder.get()
        return builder.build()
    }

    private suspend fun <T> execute(request: Request, key: String, decode: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(ProviderFailure())
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            if (!response.isSuccessful) {
                                val body = response.body?.let { runCatching { it.boundedBytes(64 * 1024).toString(Charsets.UTF_8) }.getOrDefault("") }.orEmpty()
                                val detail = runCatching {
                                    val root = JsonParser.parseString(body).obj()
                                    root.field("error").obj().str("message") ?: root.str("error") ?: root.str("message")
                                }.getOrNull().orEmpty()
                                throw ProviderFailure(response.code, sanitize(detail, key))
                            }
                            val value = decode(response)
                            if (continuation.isActive) continuation.resume(value)
                        } catch (failure: ProviderFailure) {
                            if (continuation.isActive) continuation.resumeWithException(ProviderFailure(failure.status, sanitize(failure.detail, key)))
                        } catch (_: Exception) {
                            if (continuation.isActive) continuation.resumeWithException(ProviderFailure(detail = "Invalid or interrupted response"))
                        }
                    }
                }
            })
        }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private const val MAX_IMAGE_BYTES = 16 * 1024 * 1024

        fun endpoint(provider: ProviderConfig, path: String): HttpUrl {
            val url = provider.baseUrl.trim().toHttpUrlOrNull()
                ?: throw ProviderFailure(detail = "Invalid provider URL")
            require(url.username.isEmpty() && url.password.isEmpty() && url.fragment == null)
            var base = url.encodedPath.trimEnd('/')
            listOf("/chat/completions", "/images/generations", "/responses", "/messages", "/models").firstOrNull {
                base.endsWith(it)
            }?.let { base = base.removeSuffix(it) }
            return url.newBuilder().encodedPath("$base/$path").build()
        }

        private fun looksLikeJson(source: okio.BufferedSource): Boolean {
            val peek = source.peek()
            if (peek.request(3) && peek.buffer[0] == 0xef.toByte() &&
                peek.buffer[1] == 0xbb.toByte() && peek.buffer[2] == 0xbf.toByte()) peek.skip(3)
            repeat(1024) {
                if (peek.exhausted()) return false
                val char = peek.readByte().toInt().toChar()
                if (!char.isWhitespace()) return char == '{'
            }
            return false
        }

        private fun sanitize(text: String, key: String): String =
            (if (key.isBlank()) text else text.replace(key, "[redacted]")).take(320)
    }
}

private fun Response.bodyRequired(): ResponseBody = body ?: throw ProviderFailure(detail = "Missing response body")

private fun ResponseBody.boundedBytes(limit: Int): ByteArray {
    val stream = source()
    if (contentLength() > limit || stream.request(limit.toLong() + 1)) throw ProviderFailure(detail = "Response exceeds size limit")
    return stream.readByteArray()
}
