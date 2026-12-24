package com.anychat.app.nativeui

import android.content.Context
import com.anychat.app.nativeui.data.ProviderConfig
import com.anychat.app.nativeui.data.ProviderFormat
import com.anychat.app.nativeui.data.ProviderKeyVault
import com.anychat.app.nativeui.network.ProviderApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File

internal enum class VoiceDirection { INPUT, OUTPUT }
internal enum class AutoSpeech(val label: Int) {
    NEVER(R.string.voice_auto_never), AFTER_DICTATION(R.string.voice_auto_dictation), ALWAYS(R.string.voice_auto_always),
}

internal data class VoiceEndpoint(val url: String, val model: String, val voice: String, val hasKey: Boolean) {
    companion object {
        fun valid(url: String, model: String): Boolean {
            val target = url.trim().toHttpUrlOrNull() ?: return false
            return (target.isHttps || target.host in setOf("localhost", "127.0.0.1", "::1")) &&
                target.username.isEmpty() && target.password.isEmpty() && target.fragment == null && model.trim().length in 1..200
        }
    }
}

internal class VoiceProviders(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("native_voice", Context.MODE_PRIVATE)
    private val vault = ProviderKeyVault()
    private val api = ProviderApi()
    private fun prefix(direction: VoiceDirection) = direction.name
    private fun read(direction: VoiceDirection, values: Map<String, *> = prefs.all): VoiceEndpoint? {
        val p = prefix(direction)
        val url = values["${p}_url"] as? String ?: return null
        val model = values["${p}_model"] as? String ?: return null
        return VoiceEndpoint(url, model, values["${p}_voice"] as? String ?: "alloy", "${p}_key" in values)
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

    suspend fun save(direction: VoiceDirection, url: String, model: String, voice: String, key: String) {
        require(VoiceEndpoint.valid(url, model) && key.length <= 2048 && voice.length <= 100)
        withContext(Dispatchers.IO) {
            val p = prefix(direction)
            val edit = prefs.edit().putString("${p}_url", url.trim()).putString("${p}_model", model.trim())
                .putString("${p}_voice", voice.trim().ifEmpty { "alloy" })
            if (key.isNotBlank()) edit.putString("${p}_key", vault.encrypt(key.trim()))
            else if (read(direction)?.url != url.trim()) edit.remove("${p}_key")
            check(edit.commit())
        }
        (if (direction == VoiceDirection.INPUT) mutableInput else mutableOutput).value = read(direction)
    }

    fun clear(direction: VoiceDirection) {
        val p = prefix(direction)
        prefs.edit().remove("${p}_url").remove("${p}_model").remove("${p}_voice").remove("${p}_key").apply()
        (if (direction == VoiceDirection.INPUT) mutableInput else mutableOutput).value = null
    }

    private fun config(endpoint: VoiceEndpoint) = ProviderConfig(name = "Voice", format = ProviderFormat.OPENAI.name, baseUrl = endpoint.url, model = endpoint.model)

    suspend fun transcribe(file: File, language: String): String {
        val (endpoint, key) = credentials(VoiceDirection.INPUT)
        return api.transcribe(config(endpoint), key, file, language.substringBefore('-').takeIf { it.length == 2 })
    }

    suspend fun synthesize(input: String, preferredVoice: String?): ByteArray {
        val (endpoint, key) = credentials(VoiceDirection.OUTPUT)
        return api.speak(config(endpoint), key, input, preferredVoice?.trim()?.takeIf { it.length in 1..100 } ?: endpoint.voice)
    }

    private suspend fun credentials(direction: VoiceDirection) = withContext(Dispatchers.IO) {
        val snapshot = prefs.all
        val endpoint = read(direction, snapshot) ?: error("Voice endpoint missing")
        endpoint to vault.decrypt(snapshot["${prefix(direction)}_key"] as? String)
    }
}
