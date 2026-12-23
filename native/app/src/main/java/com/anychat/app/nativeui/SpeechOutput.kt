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
    var available by mutableStateOf<Boolean?>(null)
        private set
    private val defaultLocale = context.resources.configuration.locales[0]
    private var closed = false
    var playing by mutableStateOf<Long?>(null)
        private set
    private var lastUtterance = ""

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

    fun speak(id: Long, text: String, language: Locale = defaultLocale): Boolean {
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
