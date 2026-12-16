package com.anychat.app

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

internal class ChatMedia(private val activity: Activity) {
    private val pdfWorker = Executors.newSingleThreadExecutor()
    private var dictation: MethodChannel.Result? = null
    private var speaker: TextToSpeech? = null
    private var speechReady = false
    private var startingSpeech: MethodChannel.Result? = null

    fun handle(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "pdfText", "pdfPage" -> pdf(call, result)
            "dictate" -> dictate(call.argument<String>("locale"), result)
            "speak" -> speak(
                call.argument<String>("text").orEmpty(),
                call.argument<String>("locale"),
                result,
            )
            "stopSpeaking" -> {
                speaker?.stop()
                result.success(null)
            }
            else -> result.notImplemented()
        }
    }

    private fun pdf(call: MethodCall, result: MethodChannel.Result) {
        val bytes = call.argument<ByteArray>("bytes")
        if (bytes == null || bytes.isEmpty() || bytes.size > 20 * 1024 * 1024) {
            result.error("pdf_invalid", null, null)
            return
        }
        if (call.method == "pdfText" && Build.VERSION.SDK_INT < 35) {
            result.error("pdf_android_15", null, null)
            return
        }
        val pageNumber = call.argument<Int>("page") ?: 1
        pdfWorker.execute {
            val answer = runCatching {
                val file = File.createTempFile("preview-", ".pdf", activity.cacheDir)
                try {
                    file.writeBytes(bytes)
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).let { fd ->
                        val renderer = try { PdfRenderer(fd) } catch (error: Exception) {
                            fd.close()
                            throw error
                        }
                        renderer.use {
                            if (call.method == "pdfText" && Build.VERSION.SDK_INT >= 35) {
                                require(it.pageCount <= 120)
                                val text = StringBuilder()
                                for (index in 0 until it.pageCount) {
                                    it.openPage(index).use { page ->
                                        val contents = page.textContents
                                            .joinToString("\n") { block -> block.text }.trim()
                                        if (contents.isNotEmpty()) {
                                            text.append("### Page ${index + 1}\n")
                                            text.append(contents).append("\n\n")
                                        }
                                        require(text.length <= 96 * 1024)
                                    }
                                }
                                text.toString()
                            } else {
                                require(pageNumber in 1..it.pageCount)
                                it.openPage(pageNumber - 1).use { page ->
                                    val scale = 1080.0 / maxOf(page.height, page.width)
                                    val bitmap = Bitmap.createBitmap(
                                        (page.width * scale).roundToInt().coerceAtLeast(1),
                                        (page.height * scale).roundToInt().coerceAtLeast(1),
                                        Bitmap.Config.ARGB_8888,
                                    )
                                    try {
                                        bitmap.eraseColor(Color.WHITE)
                                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        val output = ByteArrayOutputStream()
                                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                                        mapOf("bytes" to output.toByteArray(), "pages" to it.pageCount)
                                    } finally {
                                        bitmap.recycle()
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    file.delete()
                }
            }
            activity.runOnUiThread {
                answer.fold(
                    onSuccess = { result.success(it) },
                    onFailure = { result.error("pdf_invalid", null, null) },
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun dictate(locale: String?, result: MethodChannel.Result) {
        if (dictation != null) {
            result.error("dictation_busy", null, null)
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        if (!locale.isNullOrBlank()) intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale)
        dictation = result
        try {
            activity.startActivityForResult(intent, DICTATION_REQUEST)
        } catch (_: android.content.ActivityNotFoundException) {
            dictation = null
            result.error("speech_unavailable", null, null)
        }
    }

    fun picked(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != DICTATION_REQUEST) return false
        val result = dictation
        dictation = null
        val text = if (resultCode == Activity.RESULT_OK) {
            data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        } else null
        result?.success(text)
        return true
    }

    private fun speak(text: String, locale: String?, result: MethodChannel.Result) {
        fun play() {
            val engine = speaker
            if (engine == null) {
                result.error("speech_unavailable", null, null)
                return
            }
            val language = locale?.let(Locale::forLanguageTag) ?: Locale.getDefault()
            val status = engine.setLanguage(language)
            if (status < 0) {
                result.error("speech_unavailable", null, null)
                return
            }
            val maxLength = TextToSpeech.getMaxSpeechInputLength()
            var start = 0
            while (start < text.length) {
                var end = minOf(start + maxLength, text.length)
                if (end < text.length) {
                    val space = text.lastIndexOf(' ', end - 1)
                    if (space > start + maxLength / 2) end = space + 1
                    if (text[end].isLowSurrogate()) end -= 1
                }
                val queue = if (start == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                if (engine.speak(text.substring(start, end), queue, null, "anychat-$start") != TextToSpeech.SUCCESS) {
                    engine.stop()
                    result.error("speech_unavailable", null, null)
                    return
                }
                start = end
            }
            result.success(null)
        }

        if (speechReady) {
            play()
        } else if (startingSpeech != null) {
            result.error("speech_busy", null, null)
        } else {
            startingSpeech = result
            speaker = TextToSpeech(activity.applicationContext) { status ->
                activity.runOnUiThread {
                    if (startingSpeech == result) {
                        startingSpeech = null
                        speechReady = status == TextToSpeech.SUCCESS
                        if (speechReady) play() else {
                            speaker?.shutdown()
                            speaker = null
                            result.error("speech_unavailable", null, null)
                        }
                    }
                }
            }
        }
    }

    fun close() {
        dictation?.success(null)
        dictation = null
        startingSpeech?.error("speech_unavailable", null, null)
        startingSpeech = null
        speaker?.shutdown()
        speaker = null
        pdfWorker.shutdownNow()
    }

    companion object {
        private const val DICTATION_REQUEST = 8023
    }
}
