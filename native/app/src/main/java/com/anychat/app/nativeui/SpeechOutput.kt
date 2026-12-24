package com.anychat.app.nativeui

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SpeechOutput(private val context: Context, private val scope: CoroutineScope, private val providers: VoiceProviders) {
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    var available by mutableStateOf<Boolean?>(null)
        private set
    private val defaultLocale = context.resources.configuration.locales[0]
    private var closed = false
    var playing by mutableStateOf<Long?>(null)
        private set
    private var lastUtterance = ""
    private var remoteJob: Job? = null
    private var player: MediaPlayer? = null
    private var remoteFile: File? = null
    private var revision = 0L
    var networkFailed by mutableStateOf(false)
        private set

    init {
        engine = TextToSpeech(context.applicationContext) { status ->
            main.post { if (!closed) available = status == TextToSpeech.SUCCESS }
        }.also { tts ->
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) {
                    main.post { if (lastUtterance == utteranceId) playing = null }
                }
                @Deprecated("Required for Android's TTS listener")
                override fun onError(utteranceId: String?) {
                    main.post { if (lastUtterance.substringBefore(':') == utteranceId?.substringBefore(':')) playing = null }
                }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    main.post { if (lastUtterance.substringBefore(':') == utteranceId?.substringBefore(':')) playing = null }
                }
            })
        }
    }

    fun speak(id: Long, text: String, language: Locale = defaultLocale, voice: String? = null): Boolean {
        if (text.isBlank() || closed) return false
        if (providers.output.value != null) {
            stop()
            networkFailed = false
            val current = revision
            playing = id
            remoteJob = scope.launch {
                try {
                    for (piece in splitText(text, 3000)) {
                        val bytes = providers.synthesize(piece, voice)
                        val file = File.createTempFile("voice-output-", ".mp3", context.cacheDir)
                        remoteFile = file
                        try {
                            withContext(Dispatchers.IO) { file.writeBytes(bytes) }
                            if (current != revision) break
                            playRemoteChunk(file)
                        } finally {
                            file.delete()
                            if (remoteFile === file) remoteFile = null
                        }
                    }
                } catch (_: kotlinx.coroutines.TimeoutCancellationException) { if (current == revision) networkFailed = true }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { if (current == revision) networkFailed = true }
                finally { if (current == revision) { releaseRemote(); playing = null } }
            }
            return true
        }
        val tts = engine ?: return false
        if (available != true || text.isBlank()) return false
        stop()
        if (tts.setLanguage(language) < TextToSpeech.LANG_AVAILABLE && tts.setLanguage(Locale.getDefault()) < TextToSpeech.LANG_AVAILABLE) return false
        val limit = TextToSpeech.getMaxSpeechInputLength().coerceAtMost(3500).coerceAtLeast(1)
        val pieces = splitText(text, limit)
        val session = System.nanoTime().toString()
        lastUtterance = "$session:${pieces.lastIndex}"
        playing = id
        pieces.forEachIndexed { i, piece ->
            if (tts.speak(piece, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "$session:$i") == TextToSpeech.ERROR) {
                stop()
                return false
            }
        }
        return true
    }

    private suspend fun playRemoteChunk(file: File) {
        val completion = kotlinx.coroutines.CompletableDeferred<Unit>()
        val audio = MediaPlayer()
        player = audio
        try {
            audio.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            audio.setDataSource(file.absolutePath)
            audio.setOnPreparedListener { it.start() }
            audio.setOnCompletionListener { completion.complete(Unit) }
            audio.setOnErrorListener { _, _, _ -> completion.completeExceptionally(IllegalStateException("Audio playback failed")); true }
            audio.prepareAsync()
            kotlinx.coroutines.withTimeout(240_000) { completion.await() }
        } finally {
            if (player === audio) { player = null; audio.release() }
        }
    }

    private fun releaseRemote() {
        player?.let { runCatching { it.release() } }
        player = null
        remoteFile?.delete()
        remoteFile = null
    }

    private fun splitText(text: String, limit: Int): List<String> {
        val pieces = ArrayList<String>()
        var start = 0
        while (start < text.length) {
            var end = (start + limit).coerceAtMost(text.length)
            if (end < text.length) {
                val boundary = text.lastIndexOfAny(charArrayOf(' ', '\n', '\t'), end - 1)
                if (boundary > start + limit / 2) end = boundary + 1
                if (end > start && Character.isHighSurrogate(text[end - 1])) end--
            }
            if (end <= start) end = (start + 2).coerceAtMost(text.length)
            pieces.add(text.substring(start, end))
            start = end
        }
        return pieces
    }

    fun stop() {
        revision++
        remoteJob?.cancel()
        remoteJob = null
        releaseRemote()
        networkFailed = false
        engine?.stop()
        lastUtterance = ""
        playing = null
    }

    fun close() {
        closed = true
        stop()
        engine?.shutdown()
        engine = null
    }
}
