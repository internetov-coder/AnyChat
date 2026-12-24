package com.anychat.app.nativeui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.media.MediaRecorder
import android.os.Build
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

internal enum class VoiceInputStatus { IDLE, LISTENING, PROCESSING, FAILED }

internal class NativeSpeechInput(private val context: Context, private val scope: CoroutineScope, private val providers: VoiceProviders, private val onResult: (String) -> Unit) {
    private var recognizer: SpeechRecognizer? = null
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var upload: Job? = null
    private var session = 0L
    private var recordingLanguage = ""
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { finish(VoiceInputStatus.FAILED) }
    private val recordingTimeout = Runnable { if (recorder != null) transcribeRecording() }
    var status by mutableStateOf(VoiceInputStatus.IDLE)
        private set
    var partial by mutableStateOf("")
        private set
    var volume by mutableFloatStateOf(0f)
        private set

    fun start(language: String) {
        cancel()
        if (providers.input.value != null) { startRecording(language); return }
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
        if (recorder != null) { transcribeRecording(); return }
        status = VoiceInputStatus.PROCESSING
        volume = 0f
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, 12_000)
        try { recognizer?.stopListening() } catch (_: Exception) { finish(VoiceInputStatus.FAILED) }
    }

    @Suppress("DEPRECATION")
    private fun startRecording(language: String) {
        try {
            val recording = File.createTempFile("voice-input-", ".m4a", context.cacheDir).also { file = it }
            val active = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
            recorder = active
            recordingLanguage = language
            active.setAudioSource(MediaRecorder.AudioSource.MIC)
            active.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            active.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            active.setAudioChannels(1)
            active.setAudioEncodingBitRate(64_000)
            active.setOutputFile(recording.absolutePath)
            active.prepare()
            active.start()
            status = VoiceInputStatus.LISTENING
            handler.postDelayed(recordingTimeout, 60_000)
        } catch (_: Exception) { finish(VoiceInputStatus.FAILED) }
    }

    private fun transcribeRecording() {
        val active = recorder ?: return
        val recording = file ?: return
        val revision = session
        handler.removeCallbacks(recordingTimeout)
        recorder = null
        val recorded = runCatching { active.stop() }.isSuccess
        runCatching { active.release() }
        if (!recorded) { finish(VoiceInputStatus.FAILED); return }
        status = VoiceInputStatus.PROCESSING
        upload = scope.launch {
            try {
                val transcript = providers.transcribe(recording, recordingLanguage)
                if (revision == session) { status = VoiceInputStatus.IDLE; onResult(transcript) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (revision == session) status = VoiceInputStatus.FAILED }
            finally { recording.delete(); if (file === recording) file = null }
        }
    }

    fun cancel() { session++; finish(VoiceInputStatus.IDLE) }

    private fun finish(next: VoiceInputStatus) {
        handler.removeCallbacks(timeout)
        handler.removeCallbacks(recordingTimeout)
        upload?.cancel()
        upload = null
        recorder?.let { runCatching { it.release() } }
        recorder = null
        file?.delete()
        file = null
        val old = recognizer
        recognizer = null
        runCatching { old?.cancel() }
        runCatching { old?.destroy() }
        status = next
        partial = ""
        volume = 0f
    }
}
