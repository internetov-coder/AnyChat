package com.anychat.app.nativeui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal enum class VoiceInputStatus { IDLE, LISTENING, PROCESSING, FAILED }

internal class NativeSpeechInput(private val context: Context, private val onResult: (String) -> Unit) {
    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { finish(VoiceInputStatus.FAILED) }
    var status by mutableStateOf(VoiceInputStatus.IDLE)
        private set
    var partial by mutableStateOf("")
        private set
    var volume by mutableFloatStateOf(0f)
        private set

    fun start(language: String) {
        cancel()
        if (!SpeechRecognizer.isRecognitionAvailable(context)) { status = VoiceInputStatus.FAILED; return }
        try {
            val service = SpeechRecognizer.createSpeechRecognizer(context)
            recognizer = service
            status = VoiceInputStatus.LISTENING
            service.setRecognitionListener(object : RecognitionListener {
                private fun active() = recognizer === service
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) { if (active() && rmsdB.isFinite()) volume = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f) }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() { if (active()) { status = VoiceInputStatus.PROCESSING; volume = 0f } }
                override fun onError(error: Int) { if (active()) finish(VoiceInputStatus.FAILED) }
                override fun onPartialResults(partialResults: Bundle?) {
                    if (active()) partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().take(64_000)
                }
                override fun onResults(results: Bundle?) {
                    if (!active()) return
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty().take(64_000)
                    finish(if (text.isBlank()) VoiceInputStatus.FAILED else VoiceInputStatus.IDLE)
                    if (text.isNotBlank()) onResult(text)
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            service.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            })
            handler.postDelayed(timeout, 45_000)
        } catch (_: Exception) { finish(VoiceInputStatus.FAILED) }
    }

    fun stop() {
        if (status != VoiceInputStatus.LISTENING) return
        status = VoiceInputStatus.PROCESSING
        volume = 0f
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, 12_000)
        try { recognizer?.stopListening() } catch (_: Exception) { finish(VoiceInputStatus.FAILED) }
    }

    fun cancel() = finish(VoiceInputStatus.IDLE)

    private fun finish(next: VoiceInputStatus) {
        handler.removeCallbacks(timeout)
        val old = recognizer
        recognizer = null
        runCatching { old?.cancel() }
        runCatching { old?.destroy() }
        status = next
        partial = ""
        volume = 0f
    }
}
