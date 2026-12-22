package com.anychat.app.nativeui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

internal class SpeechOutput(context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var ready = false
    private var closed = false
    var playing by mutableStateOf<Long?>(null)
        private set
    private var lastUtterance = ""

    init {
        engine = TextToSpeech(context.applicationContext) { status ->
            main.post { if (!closed) ready = status == TextToSpeech.SUCCESS }
        }.also { tts ->
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) {
                    main.post { if (lastUtterance == utteranceId) playing = null }
                }
                @Deprecated("Required for Android's TTS listener")
                override fun onError(utteranceId: String?) {
                    main.post { playing = null }
                }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    main.post { playing = null }
                }
            })
        }
    }

    fun speak(id: Long, text: String): Boolean {
        val tts = engine ?: return false
        if (!ready || text.isBlank()) return false
        stop()
        tts.setLanguage(Locale.getDefault())
        val limit = TextToSpeech.getMaxSpeechInputLength().coerceAtMost(3500).coerceAtLeast(1)
        val pieces = text.chunked(limit)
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

    fun stop() {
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
