package com.anychat.app.nativeui.network

import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody
import okhttp3.MultipartBody
import java.io.File
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class GeneratedImage(val bytes: ByteArray, val model: String?, val usage: TokenUsage, val text: String = "")
data class GeneratedVideo(val bytes: ByteArray, val model: String?, val duration: Double? = null, val mime: String = "video/mp4")

class ProviderApi {
    private val catalogClient = HttpProfile.CATALOG
    private val imageClient = HttpProfile.IMAGE
    private val videoClient = HttpProfile.VIDEO

    suspend fun models(provider: ProviderConfig, key: String): List<CatalogModel> {
        val request = request(provider, key, endpoint(provider, "models"))
        val body = execute(request, key, catalogClient) { response ->
            response.bodyRequired().boundedBytes(4 * 1024 * 1024).toString(Charsets.UTF_8)
        }
        return withContext(Dispatchers.Default) { ProviderProtocol.parseModels(body, provider.wireFormat) }
    }

    internal suspend fun transcribe(provider: ProviderConfig, key: String, recording: File, language: String?): String {
        require(recording.length() in 1..8_000_000)
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", provider.model)
            .addFormDataPart("file", "recording.m4a", recording.asRequestBody("audio/mp4".toMediaType()))
            .apply { language?.takeIf { it.isNotBlank() }?.let { addFormDataPart("language", it) } }.build()
        return execute(requestBody(provider, key, endpoint(provider, "audio/transcriptions"), body), key) { response ->
            JsonParser.parseString(response.bodyRequired().boundedBytes(256 * 1024).toString(Charsets.UTF_8))
                .obj().str("text")?.trim()?.takeIf { it.isNotEmpty() }?.take(32_000) ?: throw ProviderFailure(detail = "Empty transcript")
        }
    }

    internal suspend fun speak(provider: ProviderConfig, key: String, input: String, voice: String): ByteArray {
        val body = jsonObject {
            addProperty("model", provider.model)
            addProperty("input", input)
            addProperty("voice", voice)
            addProperty("response_format", "mp3")
        }
        val request = request(provider, key, endpoint(provider, "audio/speech"), body).newBuilder().header("Accept", "audio/mpeg").build()
        return execute(request, key) { response ->
            if (response.body?.contentType()?.subtype?.contains("json", ignoreCase = true) == true) throw ProviderFailure(detail = "Expected speech audio")
            response.bodyRequired().boundedBytes(8 * 1024 * 1024).takeIf { it.isNotEmpty() } ?: throw ProviderFailure(detail = "Empty speech audio")
        }
    }

    internal suspend fun embeddings(provider: ProviderConfig, key: String, input: List<String>): List<List<Double>> {
        require(input.size in 1..33 && input.all { it.length in 1..4000 })
        val body = jsonObject {
            addProperty("model", provider.model)
            add("input", com.google.gson.JsonArray().apply { input.forEach { add(it) } })
        }
        return execute(request(provider, key, endpoint(provider, "embeddings"), body), key) { response ->
            val root = JsonParser.parseString(response.bodyRequired().boundedBytes(5 * 1024 * 1024).toString(Charsets.UTF_8)).obj()
            val data = root?.getAsJsonArray("data") ?: throw ProviderFailure(detail = "Missing embeddings")
            require(data.size() == input.size)
            val rows = data.map { row ->
                val item = row.asJsonObject
                val index = item.get("index").asInt
                val vector = item.getAsJsonArray("embedding")
                require(vector.size() in 1..4096)
                index to vector.map { it.asDouble.also { value -> require(value.isFinite()) } }
            }.sortedBy { it.first }
            require(rows.map { it.first } == input.indices.toList() && rows.map { it.second.size }.distinct().size == 1)
            rows.map { it.second }
        }
    }

    suspend fun chat(provider: ProviderConfig, key: String, messages: List<PromptMessage>, onUpdate: (StreamUpdate) -> Unit): List<ModelToolCall> =
        chat(provider, key, messages, emptyList(), onUpdate)

    suspend fun chat(provider: ProviderConfig, key: String, messages: List<PromptMessage>, tools: List<ToolDefinition>,
        onUpdate: (StreamUpdate) -> Unit): List<ModelToolCall> = chat(provider, key, messages, tools, GenerationOptions(), onUpdate)

    suspend fun chat(provider: ProviderConfig, key: String, messages: List<PromptMessage>, tools: List<ToolDefinition>,
        options: GenerationOptions, onUpdate: (StreamUpdate) -> Unit): List<ModelToolCall> {
        var emitted = false
        val callCollector = ToolCallCollector()
        var includeEncryptedReasoning = provider.wireFormat == ProviderFormat.RESPONSES && provider.reasoningSupported != false &&
            (provider.reasoningSupported == true || provider.reasoningEffort.isNotBlank() || isReasoningFamily(provider.model))
        suspend fun stream(includeUsage: Boolean, legacyMaxTokens: Boolean) {
            val format = provider.wireFormat
            val url = when (format) {
                ProviderFormat.OPENAI -> endpoint(provider, "chat/completions")
                ProviderFormat.RESPONSES -> endpoint(provider, "responses")
                ProviderFormat.ANTHROPIC -> endpoint(provider, "messages")
                ProviderFormat.GEMINI -> endpoint(provider, geminiPath(provider.model, "streamGenerateContent"))
                    .newBuilder().addQueryParameter("alt", "sse").build()
            }
            val includeThoughts = format == ProviderFormat.GEMINI && url.host == "generativelanguage.googleapis.com" &&
                (provider.reasoningSupported == true || provider.model.contains("gemini-2.5") || provider.model.contains("gemini-3"))
            val request = withContext(Dispatchers.Default) {
                val body = ProviderProtocol.chatRequest(format, provider.model, messages, provider.reasoningEffort, includeUsage, includeThoughts, tools, options)
                if (format == ProviderFormat.RESPONSES && includeEncryptedReasoning) {
                    body.add("include", com.google.gson.JsonArray().apply { add("reasoning.encrypted_content") })
                }
                if (format == ProviderFormat.OPENAI && url.host == "api.deepseek.com" && provider.model.contains("deepseek", true) && provider.reasoningEffort.isNotBlank()) {
                    if (provider.reasoningEffort == "none") body.remove("reasoning_effort")
                    body.add("thinking", jsonObject { addProperty("type", if (provider.reasoningEffort == "none") "disabled" else "enabled") })
                }
                if (format == ProviderFormat.OPENAI && legacyMaxTokens && options.maxOutputTokens != null) {
                    body.remove("max_completion_tokens")
                    body.addProperty("max_tokens", options.maxOutputTokens)
                }
                request(provider, key, url, body)
            }
            execute(request, key) { response ->
                val parser = ProtocolStream(format)
                val responseBody = response.bodyRequired()
                val source = responseBody.source()
                // Decide from the body, not Content-Type. Some gateways label SSE as application/json,
                // which previously buffered the entire reply before the first token was shown.
                val isJson = looksLikeJson(source) && !looksLikeSse(source)
                fun emit(update: StreamUpdate) {
                    emitted = emitted || update.text.isNotEmpty() || update.thinking.isNotEmpty() || update.tools.isNotEmpty() || update.replay.isNotEmpty()
                    callCollector.accept(update.tools)
                    onUpdate(update)
                }
                if (isJson) {
                    emit(parser.accept(responseBody.boundedBytes(8 * 1024 * 1024).toString(Charsets.UTF_8), plainJson = true))
                } else {
                    SseDecoder.read(responseBody.byteStream().reader(Charsets.UTF_8)) { payload ->
                        emit(parser.accept(payload))
                        payload.trim() != "[DONE]"
                    }
                }
                if (!parser.completed && !emitted) throw ProviderFailure(detail = "Empty response")
                if (!parser.completed) throw ProviderFailure(detail = "Stream ended before completion")
                if (parser.truncatedTools && callCollector.hasCalls()) throw ProviderFailure(detail = "Tool call was truncated")
            }
        }
        var includeUsage = true
        var legacyMaxTokens = false
        while (true) {
            try {
                stream(includeUsage, legacyMaxTokens)
                break
            } catch (failure: ProviderFailure) {
                if (emitted || failure.status !in listOf(400, 422)) throw failure
                when {
                    provider.wireFormat == ProviderFormat.RESPONSES && includeEncryptedReasoning && failure.detail.contains("include", ignoreCase = true) -> includeEncryptedReasoning = false
                    provider.wireFormat != ProviderFormat.OPENAI -> throw failure
                    includeUsage && failure.detail.contains("stream_options", ignoreCase = true) -> includeUsage = false
                    !legacyMaxTokens && options.maxOutputTokens != null && failure.detail.contains("max_completion_tokens", ignoreCase = true) -> legacyMaxTokens = true
                    else -> throw failure
                }
            }
        }
        return callCollector.finish()
    }

    suspend fun generateImage(provider: ProviderConfig, key: String, prompt: String, size: String): GeneratedImage {
        require(provider.wireFormat.supportsImageGeneration)
        if (provider.wireFormat == ProviderFormat.GEMINI) return geminiImage(provider, key, prompt, size, emptyList())
        val options = decodePhotoOptions(size)
        val request = request(provider, key, endpoint(provider, "images/generations"), ProviderProtocol.imageRequest(provider.imageModel, prompt, options))
        return decodeImage(request, key)
    }

    suspend fun editImage(provider: ProviderConfig, key: String, prompt: String, size: String, images: List<Pair<File, String>>): GeneratedImage {
        require(provider.wireFormat.supportsImageGeneration)
        require(images.isNotEmpty() && images.size <= 4)
        require(images.sumOf { it.first.length() } <= 24L * 1024 * 1024)
        if (provider.wireFormat == ProviderFormat.GEMINI) return geminiImage(provider, key, prompt, size, images)
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("prompt", prompt).addFormDataPart("n", "1").apply {
                if (provider.imageModel.isNotBlank()) addFormDataPart("model", provider.imageModel)
                val options = decodePhotoOptions(size)
                if (isGrokImageModel(provider.imageModel)) {
                    if (options.aspect.isNotBlank() && options.aspect != "auto") addFormDataPart("aspect_ratio", options.aspect)
                    if (options.resolution.isNotBlank() && options.resolution != "auto") addFormDataPart("resolution", options.resolution)
                    if (options.quality.isNotBlank() && options.quality != "auto") addFormDataPart("quality", options.quality)
                } else {
                    if (options.size.isNotBlank() && options.size != "auto") addFormDataPart("size", options.size)
                    if (options.quality.isNotBlank() && options.quality != "auto") addFormDataPart("quality", options.quality)
                }
                images.forEach { (file, mime) ->
                    require(file.isFile && file.length() <= 20L * 1024 * 1024 && mime.startsWith("image/"))
                    addFormDataPart(if (images.size == 1) "image" else "image[]", file.name, file.asRequestBody(mime.toMediaType()))
                }
            }.build()
        return decodeImage(requestBody(provider, key, endpoint(provider, "images/edits"), body), key)
    }

    private suspend fun geminiImage(provider: ProviderConfig, key: String, prompt: String, size: String, images: List<Pair<File, String>>): GeneratedImage {
        val model = provider.imageModel.ifBlank { provider.model }.takeIf { it.isNotBlank() } ?: throw ProviderFailure(detail = "Choose a Gemini image model")
        if (images.sumOf { it.first.length() } > 14L * 1024 * 1024) throw ProviderFailure(detail = "Gemini inline image edit exceeds the request size limit")
        val parts = withContext(Dispatchers.IO) {
            listOf(jsonObject { addProperty("text", prompt) }) + images.map { (file, mime) ->
                require(file.isFile && file.length() <= 20L * 1024 * 1024 && mime.startsWith("image/"))
                jsonObject { add("inlineData", jsonObject { addProperty("mimeType", mime); addProperty("data", file.readBytes().toByteString().base64()) }) }
            }
        }
        val aspect = decodePhotoOptions(size).geminiAspectRatio()
        val payload = jsonObject {
            add("contents", jsonArray(listOf(jsonObject { addProperty("role", "user"); add("parts", jsonArray(parts)) })))
            add("generationConfig", jsonObject {
                add("responseModalities", com.google.gson.JsonArray().apply { add("TEXT"); add("IMAGE") })
                if (aspect != null) add("imageConfig", jsonObject { addProperty("aspectRatio", aspect) })
            })
        }
        val request = withContext(Dispatchers.Default) { request(provider, key, endpoint(provider, geminiPath(model, "generateContent")), payload) }
        val envelope = execute(request, key, imageClient) { response ->
            JsonParser.parseString(response.bodyRequired().boundedBytes(24 * 1024 * 1024).toString(Charsets.UTF_8)).obj()
                ?: throw ProviderFailure(detail = "Invalid image response")
        }
        val candidate = envelope.field("candidates").arr().firstOrNull().obj()
        val resultParts = candidate.field("content").obj().field("parts").arr()
        val encoded = resultParts.firstNotNullOfOrNull { part ->
            val inline = part.obj().field("inlineData").obj() ?: part.obj().field("inline_data").obj()
            val mime = inline.str("mimeType") ?: inline.str("mime_type")
            inline.str("data")?.takeIf { mime?.startsWith("image/") == true }
        } ?: throw ProviderFailure(detail = candidate.str("finishReason") ?: envelope.field("promptFeedback").obj().str("blockReason") ?: "Image response has no image")
        val bytes = encoded.decodeBase64()?.toByteArray() ?: throw ProviderFailure(detail = "Invalid image data")
        if (bytes.size > MAX_IMAGE_BYTES) throw ProviderFailure(detail = "Image exceeds size limit")
        val usage = envelope.field("usageMetadata").obj()
        return GeneratedImage(bytes, envelope.str("modelVersion") ?: model, TokenUsage(usage.long("promptTokenCount"), usage.long("candidatesTokenCount"),
            usage.long("thoughtsTokenCount"), usage.long("cachedContentTokenCount")),
            resultParts.filter { it.obj().field("thought")?.let { flag -> flag.isJsonPrimitive && flag.asJsonPrimitive.isBoolean && flag.asBoolean } != true }
                .mapNotNull { it.obj().str("text") }.joinToString("\n").take(32_000))
    }

    private suspend fun decodeImage(request: Request, key: String): GeneratedImage {
        val envelope = execute(request, key, imageClient) { response ->
            JsonParser.parseString(response.bodyRequired().boundedBytes(24 * 1024 * 1024).toString(Charsets.UTF_8)).obj()
                ?: throw ProviderFailure(detail = "Invalid image response")
        }
        val image = envelope.field("data").arr().firstOrNull().obj() ?: throw ProviderFailure(detail = "Image response has no data")
        val usage = envelope.field("usage").obj()
        val tokens = TokenUsage(usage.long("input_tokens"), usage.long("output_tokens"),
            usage.field("output_tokens_details").obj().long("reasoning_tokens"),
            usage.field("input_tokens_details").obj().long("cached_tokens"))
        val bytes = image.str("b64_json")?.let { encoded ->
            encoded.decodeBase64()?.toByteArray() ?: throw ProviderFailure(detail = "Invalid image data")
        } ?: run {
            val url = image.str("url")?.toHttpUrlOrNull()?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
                ?: throw ProviderFailure(detail = "Invalid image URL")
            execute(Request.Builder().url(url).get().build(), "", imageClient) { it.bodyRequired().boundedBytes(MAX_IMAGE_BYTES) }
        }
        if (bytes.size > MAX_IMAGE_BYTES) throw ProviderFailure(detail = "Image exceeds size limit")
        return GeneratedImage(bytes, envelope.str("model"), tokens)
    }

    suspend fun generateVideo(provider: ProviderConfig, key: String, prompt: String, durationSeconds: Int,
                             aspectRatio: String, resolution: String, image: Pair<File, String>? = null): GeneratedVideo {
        require(prompt.isNotBlank())
        val model = provider.videoModel.trim().ifBlank { throw ProviderFailure(detail = "Choose a video model") }
        val duration = durationSeconds.coerceIn(1, 15)
        val payload = withContext(Dispatchers.Default) {
            jsonObject {
                addProperty("model", model)
                addProperty("prompt", prompt.trim())
                addProperty("duration", duration)
                if (image == null) {
                    if (aspectRatio in listOf("1:1", "16:9", "9:16", "4:3", "3:4", "3:2", "2:3", "21:9", "5:2")) addProperty("aspect_ratio", aspectRatio)
                }
                if (resolution in listOf("480p", "720p", "1080p")) addProperty("resolution", resolution)
                if (image != null) {
                    val (file, mime) = image
                    require(file.isFile && file.length() <= 20L * 1024 * 1024 && mime.startsWith("image/"))
                    add("image", jsonObject { addProperty("url", "data:$mime;base64," + file.readBytes().toByteString().base64()) })
                }
            }
        }
        val start = request(provider, key, endpoint(provider, "videos/generations"), payload)
        val requestId = execute(start, key, videoClient) { response ->
            val envelope = JsonParser.parseString(response.bodyRequired().boundedBytes(256 * 1024).toString(Charsets.UTF_8)).obj()
                ?: throw ProviderFailure(detail = "Invalid video response")
            envelope.str("request_id") ?: throw ProviderFailure(detail = "Video response has no request id")
        }
        var result: JsonObject? = null
        for (attempt in 0 until MAX_VIDEO_POLLS) {
            delay(if (attempt == 0) 2_000L else 4_000L)
            val poll = execute(request(provider, key, endpoint(provider, "videos/$requestId")), key, catalogClient) { response ->
                JsonParser.parseString(response.bodyRequired().boundedBytes(256 * 1024).toString(Charsets.UTF_8)).obj()
                    ?: throw ProviderFailure(detail = "Invalid video status response")
            }
            when (poll.str("status")?.lowercase()) {
                "done", "completed", "succeeded" -> { result = poll; break }
                "failed", "error", "expired" -> {
                    val error = poll.field("error").obj()
                    throw ProviderFailure(detail = error.str("message") ?: error.str("code") ?: poll.str("error") ?: "Video generation failed")
                }
                "pending", "queued", "running", "in_progress", "processing" -> Unit
                else -> throw ProviderFailure(detail = poll.str("status") ?: "Unknown video status")
            }
        }
        val done = result ?: throw ProviderFailure(detail = "Video generation timed out")
        val video = done.field("video").obj()
        val url = video.str("url")?.toHttpUrlOrNull()?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
            ?: throw ProviderFailure(detail = "Invalid video URL")
        val bytes = execute(Request.Builder().url(url).header("User-Agent", "AnyChat/2.0").get().build(), "", videoClient) { response ->
            response.bodyRequired().boundedBytes(MAX_VIDEO_BYTES)
        }
        if (bytes.size > MAX_VIDEO_BYTES) throw ProviderFailure(detail = "Video exceeds size limit")
        val videoDuration = runCatching { video.field("duration")?.asDouble }.getOrNull()
        return GeneratedVideo(bytes, done.str("model") ?: model, videoDuration, responseMime(video.str("mime_type")))
    }

    private fun responseMime(value: String?): String = value?.takeIf { it.startsWith("video/") } ?: "video/mp4"

    private fun request(provider: ProviderConfig, key: String, url: HttpUrl, body: JsonObject? = null): Request =
        requestBody(provider, key, url, body?.toString()?.toRequestBody(JSON))

    private fun requestBody(provider: ProviderConfig, key: String, url: HttpUrl, body: RequestBody?): Request {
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
        if (body != null) builder.post(body) else builder.get()
        return builder.build()
    }

    private suspend fun <T> execute(request: Request, key: String, transport: HttpProfile = HttpProfile.CHAT, decode: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = HttpTransport.newCall(request, transport)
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
        private const val MAX_VIDEO_BYTES = 128 * 1024 * 1024
        private const val MAX_VIDEO_POLLS = 225

        private fun geminiPath(model: String, action: String): String {
            val id = model.trim()
            require(id.isNotBlank())
            val name = if (id.startsWith("tunedModels/") || id.startsWith("models/")) id else "models/$id"
            return "$name:$action"
        }

        fun endpoint(provider: ProviderConfig, path: String): HttpUrl {
            val url = provider.baseUrl.trim().toHttpUrlOrNull()
                ?: throw ProviderFailure(detail = "Invalid provider URL")
            require(url.username.isEmpty() && url.password.isEmpty() && url.fragment == null)
            var base = url.encodedPath.trimEnd('/')
            listOf("/chat/completions", "/images/generations", "/images/edits", "/videos/generations", "/videos", "/audio/transcriptions", "/audio/speech", "/embeddings", "/responses", "/messages", "/models").firstOrNull {
                base.endsWith(it)
            }?.let { base = base.removeSuffix(it) }
            return url.newBuilder().encodedPath("$base/$path").build()
        }

        internal fun looksLikeJson(source: okio.BufferedSource): Boolean {
            val prefix = peekPrefix(source)
            return prefix.startsWith("{") || prefix.startsWith("[")
        }

        internal fun looksLikeSse(source: okio.BufferedSource): Boolean {
            val prefix = peekPrefix(source)
            return prefix.startsWith("data:") || prefix.startsWith("event:") || prefix.startsWith("id:") ||
                prefix.startsWith("retry:") || prefix.startsWith(":")
        }

        private fun peekPrefix(source: okio.BufferedSource): String {
            val peek = source.peek()
            if (peek.request(3) && peek.buffer[0] == 0xef.toByte() &&
                peek.buffer[1] == 0xbb.toByte() && peek.buffer[2] == 0xbf.toByte()) peek.skip(3)
            val prefix = StringBuilder()
            repeat(64) {
                if (peek.exhausted()) return prefix.toString().trimStart()
                val char = peek.readByte().toInt().toChar()
                if (prefix.isEmpty() && char.isWhitespace()) return@repeat
                prefix.append(char)
                if (char == '\n' || prefix.length >= 16) return prefix.toString().trimStart()
            }
            return prefix.toString().trimStart()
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
