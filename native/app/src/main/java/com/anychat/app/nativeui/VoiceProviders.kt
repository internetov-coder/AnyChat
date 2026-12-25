package com.anychat.app.nativeui

import android.content.Context
import android.util.Base64
import com.anychat.app.nativeui.data.ProviderKeyVault
import com.anychat.app.nativeui.network.HttpProfile
import com.anychat.app.nativeui.network.HttpTransport
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal enum class VoiceDirection { INPUT, OUTPUT }
internal enum class VoiceApiFormat { OPENAI, GEMINI, ELEVENLABS, DEEPSEEK }
internal enum class AutoSpeech(val label: Int) {
    NEVER(R.string.voice_auto_never), AFTER_DICTATION(R.string.voice_auto_dictation), ALWAYS(R.string.voice_auto_always),
}

internal data class VoiceEndpoint(
    val url: String,
    val model: String,
    val voice: String,
    val hasKey: Boolean,
    val format: VoiceApiFormat = VoiceApiFormat.OPENAI,
    val language: String = "",
    val speed: Float? = null,
    val responseFormat: String = "mp3",
) {
    companion object {
        fun valid(url: String, model: String): Boolean {
            val target = url.trim().toHttpUrlOrNull() ?: return false
            return (target.isHttps || target.host in setOf("localhost", "127.0.0.1", "::1")) &&
                target.username.isEmpty() && target.password.isEmpty() && target.fragment == null && model.trim().length in 1..200
        }

        fun defaultUrl(format: VoiceApiFormat): String = when (format) {
            VoiceApiFormat.GEMINI -> "https://generativelanguage.googleapis.com/v1beta"
            VoiceApiFormat.ELEVENLABS -> "https://api.elevenlabs.io/v1"
            VoiceApiFormat.DEEPSEEK -> "https://api.deepseek.com"
            else -> "https://api.openai.com/v1"
        }

        fun defaultSpeechModel(format: VoiceApiFormat): String = when (format) {
            VoiceApiFormat.GEMINI -> "gemini-2.5-flash-preview-tts"
            else -> "gpt-4o-mini-tts"
        }

        fun defaultVoice(format: VoiceApiFormat): String = when (format) {
            VoiceApiFormat.GEMINI -> "Kore"
            else -> "alloy"
        }

        fun defaultTranscriptionModel(format: VoiceApiFormat): String = when (format) {
            VoiceApiFormat.GEMINI -> "gemini-2.5-flash"
            else -> "whisper-1"
        }
    }
}

internal class VoiceProviders(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("native_voice", Context.MODE_PRIVATE)
    private val vault = ProviderKeyVault()
    private fun prefix(direction: VoiceDirection) = direction.name
    private fun read(direction: VoiceDirection, values: Map<String, *> = prefs.all): VoiceEndpoint? {
        val p = prefix(direction)
        val url = values["${p}_url"] as? String ?: return null
        val model = values["${p}_model"] as? String ?: return null
        return VoiceEndpoint(
            url = url, model = model,
            voice = values["${p}_voice"] as? String ?: "alloy",
            hasKey = "${p}_key" in values,
            format = VoiceApiFormat.entries.firstOrNull { it.name == values["${p}_format"] } ?: VoiceApiFormat.OPENAI,
            language = values["${p}_language"] as? String ?: "",
            speed = (values["${p}_speed"] as? Float)?.takeIf { it in 0.25f..4f }
                ?: (values["${p}_speed"] as? String)?.toFloatOrNull()?.takeIf { it in 0.25f..4f },
            responseFormat = values["${p}_format_audio"] as? String ?: "mp3",
        )
    }
    private val mutableInput = MutableStateFlow(read(VoiceDirection.INPUT))
    private val mutableOutput = MutableStateFlow(read(VoiceDirection.OUTPUT))
    val input = mutableInput.asStateFlow()
    val output = mutableOutput.asStateFlow()
    private val mutableAutoSpeech = MutableStateFlow(AutoSpeech.entries.firstOrNull { it.name == prefs.getString("auto_speech", null) } ?: AutoSpeech.AFTER_DICTATION)
    val autoSpeech = mutableAutoSpeech.asStateFlow()

    fun setAutoSpeech(mode: AutoSpeech) {
        prefs.edit().putString("auto_speech", mode.name).apply()
        mutableAutoSpeech.value = mode
    }

    suspend fun save(direction: VoiceDirection, url: String, model: String, voice: String, key: String,
                     format: VoiceApiFormat = VoiceApiFormat.OPENAI, language: String = "", speed: Float? = null,
                     responseFormat: String = "mp3") {
        require(VoiceEndpoint.valid(url, model) && key.length <= 2048 && voice.length <= 100)
        require(language.length <= 20 && (speed == null || speed in 0.25f..4f))
        withContext(Dispatchers.IO) {
            val p = prefix(direction)
            val edit = prefs.edit().putString("${p}_url", url.trim()).putString("${p}_model", model.trim())
                .putString("${p}_voice", voice.trim().ifEmpty { VoiceEndpoint.defaultVoice(format) })
                .putString("${p}_format", format.name)
                .putString("${p}_language", language.trim())
                .putString("${p}_format_audio", responseFormat.trim().ifEmpty { "mp3" })
            if (speed == null) edit.remove("${p}_speed") else edit.putFloat("${p}_speed", speed)
            if (key.isNotBlank()) edit.putString("${p}_key", vault.encrypt(key.trim()))
            else if (read(direction)?.url != url.trim()) edit.remove("${p}_key")
            check(edit.commit())
        }
        (if (direction == VoiceDirection.INPUT) mutableInput else mutableOutput).value = read(direction)
    }

    fun clear(direction: VoiceDirection) {
        val p = prefix(direction)
        prefs.edit().remove("${p}_url").remove("${p}_model").remove("${p}_voice").remove("${p}_key").remove("${p}_format")
            .remove("${p}_language").remove("${p}_speed").remove("${p}_format_audio").apply()
        (if (direction == VoiceDirection.INPUT) mutableInput else mutableOutput).value = null
    }

    suspend fun listVoices(url: String, model: String, format: VoiceApiFormat, key: String = ""): List<Pair<String, String>> {
        val builtIn = when (format) {
            VoiceApiFormat.OPENAI -> listOf("alloy", "ash", "ballad", "coral", "echo", "fable", "nova", "onyx", "sage", "shimmer", "verse", "marin", "cedar").map { it to it.replaceFirstChar(Char::uppercase) }
            VoiceApiFormat.DEEPSEEK -> listOf("stella" to "Stella", "tide" to "Tide")
            VoiceApiFormat.GEMINI -> listOf("Kore", "Puck", "Charon", "Aoede", "Fenrir", "Leda", "Orus", "Zephyr", "Autonoe", "Callirrhoe", "Enceladus", "Iapetus", "Umbriel", "Algieba", "Despina", "Erinome", "Laomedeia", "Achernar", "Gacrux", "Sulafat").map { it to it }
            VoiceApiFormat.ELEVENLABS -> emptyList()
        }
        if (format == VoiceApiFormat.OPENAI || format == VoiceApiFormat.DEEPSEEK) return builtIn
        val effectiveKey = key.ifBlank {
            val snapshot = prefs.all
            if ((snapshot["OUTPUT_url"] as? String) == url.trim()) runCatching { vault.decrypt(snapshot["OUTPUT_key"] as? String) }.getOrDefault("") else ""
        }
        return try {
            val base = url.trim().trimEnd('/')
            val request = when (format) {
                VoiceApiFormat.ELEVENLABS -> Request.Builder().url("$base/voices")
                    .header("xi-api-key", effectiveKey).header("Accept", "application/json").get().build()
                VoiceApiFormat.GEMINI -> Request.Builder().url("$base/voices?type=prebuilt&page_size=1000")
                    .header("x-goog-api-key", effectiveKey).header("Accept", "application/json").get().build()
                else -> return builtIn
            }
            val raw = withContext(Dispatchers.IO) { HttpTransport.newCall(request, HttpProfile.AGENT).execute().use { response ->
                if (!response.isSuccessful) error("Voice list HTTP ${response.code}")
                response.body?.string().orEmpty()
            } }
            val root = JsonParser.parseString(raw).asJsonObject
            val fetched = when (format) {
                VoiceApiFormat.ELEVENLABS -> root.getAsJsonArray("voices")?.mapNotNull { item ->
                    val row = item.asJsonObject
                    val id = row.get("voice_id")?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
                    val name = row.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: id
                    id to name
                }.orEmpty()
                VoiceApiFormat.GEMINI -> root.getAsJsonArray("voices")?.mapNotNull { item ->
                    val row = item.asJsonObject
                    val id = row.get("id")?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
                    val name = row.get("displayName")?.takeIf { it.isJsonPrimitive }?.asString ?: id
                    id to name
                }.orEmpty()
                else -> emptyList()
            }
            fetched.ifEmpty { builtIn }
        } catch (_: Exception) {
            builtIn.ifEmpty { listOf("21m00Tcm4TlvDq8ikWAM" to "Default voice") }
        }
    }

    suspend fun transcribe(file: File, language: String): String {
        val (endpoint, key) = credentials(VoiceDirection.INPUT)
        val lang = language.trim().takeIf { it.isNotEmpty() }
        return when (endpoint.format) {
            VoiceApiFormat.OPENAI -> openAiTranscribe(endpoint, key, file, lang)
            VoiceApiFormat.ELEVENLABS -> elevenLabsTranscribe(endpoint, key, file, lang)
            VoiceApiFormat.DEEPSEEK -> deepSeekTranscribe(endpoint, key, file)
            VoiceApiFormat.GEMINI -> geminiTranscribe(endpoint, key, file, lang)
        }
    }

    suspend fun synthesize(input: String, preferredVoice: String?): ByteArray {
        val (endpoint, key) = credentials(VoiceDirection.OUTPUT)
        val voice = preferredVoice?.trim()?.takeIf { it.length in 1..100 } ?: endpoint.voice
        return when (endpoint.format) {
            VoiceApiFormat.OPENAI -> openAiSpeech(endpoint, key, input, voice)
            VoiceApiFormat.GEMINI -> geminiSpeech(endpoint, key, input, voice)
            VoiceApiFormat.ELEVENLABS -> elevenLabsSpeech(endpoint, key, input, voice)
            VoiceApiFormat.DEEPSEEK -> deepSeekSpeech(endpoint, key, input, voice)
        }
    }

    private suspend fun credentials(direction: VoiceDirection) = withContext(Dispatchers.IO) {
        val snapshot = prefs.all
        val endpoint = read(direction, snapshot) ?: error("Voice endpoint missing")
        endpoint to vault.decrypt(snapshot["${prefix(direction)}_key"] as? String)
    }

    private fun base(endpoint: VoiceEndpoint) = endpoint.url.trim().trimEnd('/')
    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    private val jsonType = "application/json".toMediaType()

    private suspend fun execute(request: Request, accept: String = "application/json"): ByteArray = withContext(Dispatchers.IO) {
        val call = HttpTransport.newCall(request, HttpProfile.AGENT)
        call.execute().use { response ->
            val bytes = response.body?.bytes() ?: ByteArray(0)
            if (!response.isSuccessful) error("Voice HTTP ${response.code}: ${bytes.toString(Charsets.UTF_8).take(200)}")
            if (response.header("Content-Type").orEmpty().contains("json") && accept.startsWith("audio", true)) {
                error("Voice service returned JSON instead of audio: ${bytes.toString(Charsets.UTF_8).take(200)}")
            }
            bytes
        }
    }

    private suspend fun openAiSpeech(endpoint: VoiceEndpoint, key: String, input: String, voice: String): ByteArray {
        val format = endpoint.responseFormat.ifBlank { "mp3" }
        val body = JsonObject().apply {
            addProperty("model", endpoint.model)
            addProperty("input", input)
            addProperty("text", input)
            addProperty("voice", voice)
            addProperty("response_format", format)
            if (endpoint.language.isNotBlank()) addProperty("language", endpoint.language)
            endpoint.speed?.let { addProperty("speed", it) }
        }.toString().toRequestBody(jsonType)
        val accept = when (format.lowercase()) { "wav" -> "audio/wav"; "opus", "ogg" -> "audio/ogg"; "aac" -> "audio/aac"; "flac" -> "audio/flac"; else -> "audio/mpeg" }
        val request = Request.Builder().url("${base(endpoint)}/audio/speech")
            .header("Authorization", "Bearer $key").header("Accept", accept).post(body).build()
        return execute(request, accept = "audio/mpeg")
    }

    private suspend fun elevenLabsSpeech(endpoint: VoiceEndpoint, key: String, input: String, voice: String): ByteArray {
        val voiceId = voice.ifBlank { "21m00Tcm4TlvDq8ikWAM" }
        val body = JsonObject().apply {
            addProperty("text", input)
            addProperty("model_id", endpoint.model)
        }.toString().toRequestBody(jsonType)
        val request = Request.Builder().url("${base(endpoint)}/text-to-speech/${encode(voiceId)}")
            .header("xi-api-key", key).header("Accept", "audio/mpeg").post(body).build()
        return execute(request, accept = "audio/mpeg")
    }

    private suspend fun deepSeekSpeech(endpoint: VoiceEndpoint, key: String, input: String, voice: String): ByteArray {
        val body = JsonObject().apply {
            addProperty("text", input)
            addProperty("voice_id", voice)
            addProperty("format", "wav")
        }.toString().toRequestBody(jsonType)
        val request = Request.Builder().url("${base(endpoint)}/tools/tts")
            .header("Authorization", "Bearer $key").post(body).build()
        val audio = execute(request)
        if (audio.size >= 4 && audio[0] == 'R'.code.toByte() && audio[1] == 'I'.code.toByte() &&
            audio[2] == 'F'.code.toByte() && audio[3] == 'F'.code.toByte()) return audio
        return wavFromPcm(audio, 24_000)
    }

    private suspend fun geminiSpeech(endpoint: VoiceEndpoint, key: String, input: String, voice: String): ByteArray {
        val body = JsonObject().apply {
            add("contents", JsonArray().apply {
                add(JsonObject().apply {
                    add("parts", JsonArray().apply { add(JsonObject().apply { addProperty("text", input) }) })
                })
            })
            add("generationConfig", JsonObject().apply {
                add("responseModalities", JsonArray().apply { add("AUDIO") })
                add("speechConfig", JsonObject().apply {
                    add("voiceConfig", JsonObject().apply {
                        add("prebuiltVoiceConfig", JsonObject().apply { addProperty("voiceName", voice) })
                    })
                })
            })
        }.toString().toRequestBody(jsonType)
        val url = "${base(endpoint)}/models/${encode(endpoint.model)}:generateContent"
        val request = Request.Builder().url(url).header("x-goog-api-key", key).post(body).build()
        val raw = execute(request).toString(Charsets.UTF_8)
        val root = JsonParser.parseString(raw).asJsonObject
        val parts = root.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
            ?.getAsJsonObject("content")?.getAsJsonArray("parts")
            ?: error("Gemini returned no audio")
        val inline = parts.mapNotNull { part -> part.asJsonObject.getAsJsonObject("inlineData") }.firstOrNull()
            ?: error("Gemini returned no audio")
        val mime = inline.get("mimeType")?.asString.orEmpty()
        val pcm = Base64.decode(inline.get("data")?.asString ?: error("Gemini returned no audio data"), Base64.DEFAULT)
        if (mime.contains("wav", true) || mime.contains("mpeg", true) || mime.contains("mp3", true)) return pcm
        val rate = Regex("rate=(\\d+)").find(mime)?.groupValues?.get(1)?.toIntOrNull() ?: 24_000
        return wavFromPcm(pcm, rate)
    }

    private suspend fun openAiTranscribe(endpoint: VoiceEndpoint, key: String, file: File, language: String?): String {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", endpoint.model)
            .addFormDataPart("response_format", "json")
            .apply { language?.let { addFormDataPart("language", it) } }
            .addFormDataPart("file", file.name, file.asRequestBody(audioMime(file).toMediaType()))
            .build()
        val request = Request.Builder().url("${base(endpoint)}/audio/transcriptions")
            .header("Authorization", "Bearer $key").post(body).build()
        return textOf(execute(request).toString(Charsets.UTF_8))
    }

    private suspend fun elevenLabsTranscribe(endpoint: VoiceEndpoint, key: String, file: File, language: String?): String {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model_id", endpoint.model)
            .addFormDataPart("tag_audio_events", "false")
            .addFormDataPart("timestamps_granularity", "none")
            .apply { language?.let { addFormDataPart("language_code", it) } }
            .addFormDataPart("file", file.name, file.asRequestBody(audioMime(file).toMediaType()))
            .build()
        val request = Request.Builder().url("${base(endpoint)}/speech-to-text")
            .header("xi-api-key", key).post(body).build()
        return textOf(execute(request).toString(Charsets.UTF_8))
    }

    private suspend fun deepSeekTranscribe(endpoint: VoiceEndpoint, key: String, file: File): String {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", file.name, file.asRequestBody(audioMime(file).toMediaType()))
            .build()
        val request = Request.Builder().url("${base(endpoint)}/tools/asr")
            .header("Authorization", "Bearer $key").post(body).build()
        return textOf(execute(request).toString(Charsets.UTF_8))
    }

    private suspend fun geminiTranscribe(endpoint: VoiceEndpoint, key: String, file: File, language: String?): String {
        val encoded = withContext(Dispatchers.IO) { Base64.encodeToString(file.readBytes(), Base64.NO_WRAP) }
        val prompt = "Transcribe the speech in this audio word for word. Reply with the transcript only, without quotes or commentary. If there is no speech, reply with an empty message." +
            (language?.let { " The speech is in \"$it\"." } ?: "")
        val body = JsonObject().apply {
            add("contents", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("role", "user")
                    add("parts", JsonArray().apply {
                        add(JsonObject().apply { addProperty("text", prompt) })
                        add(JsonObject().apply {
                            add("inlineData", JsonObject().apply {
                                addProperty("mimeType", audioMime(file))
                                addProperty("data", encoded)
                            })
                        })
                    })
                })
            })
        }.toString().toRequestBody(jsonType)
        val url = "${base(endpoint)}/models/${encode(endpoint.model)}:generateContent"
        val request = Request.Builder().url(url).header("x-goog-api-key", key).post(body).build()
        val root = JsonParser.parseString(execute(request).toString(Charsets.UTF_8)).asJsonObject
        val parts = root.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
            ?.getAsJsonObject("content")?.getAsJsonArray("parts")
        val text = parts?.mapNotNull { part -> part.asJsonObject.get("text")?.takeIf { it.isJsonPrimitive }?.asString }
            ?.joinToString("")?.trim().orEmpty()
        if (text.isBlank()) error("Empty transcript")
        return text.take(32_000)
    }

    private fun textOf(raw: String): String {
        val root = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
            ?: error("Transcription server returned non-JSON: ${raw.take(200)}")
        return root.get("text")?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }
            ?: error("Empty transcript")
    }

    private fun audioMime(file: File): String = when (file.extension.lowercase()) {
        "m4a" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "ogg" -> "audio/ogg"
        "webm" -> "audio/webm"
        else -> "audio/mp4"
    }

    private fun wavFromPcm(pcm: ByteArray, sampleRate: Int): ByteArray {
        val channels = 1
        val bits = 16
        val dataSize = pcm.size
        val out = ByteArrayOutputStream(dataSize + 44)
        fun le32(value: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
        fun le16(value: Int) = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(value.toShort()).array()
        out.write("RIFF".toByteArray())
        out.write(le32(36 + dataSize))
        out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray())
        out.write(le32(16))
        out.write(le16(1))
        out.write(le16(channels))
        out.write(le32(sampleRate))
        out.write(le32(sampleRate * channels * bits / 8))
        out.write(le16(channels * bits / 8))
        out.write(le16(bits))
        out.write("data".toByteArray())
        out.write(le32(dataSize))
        out.write(pcm)
        return out.toByteArray()
    }
}
