package com.anychat.app.nativeui

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import java.util.UUID

internal data class IncomingShare(val id: String = UUID.randomUUID().toString(), val text: String, val files: List<Uri>) {
    companion object {
        fun from(intent: Intent): IncomingShare? {
            if (intent.action !in setOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE, Intent.ACTION_PROCESS_TEXT)) return null
            val text = if (intent.action == Intent.ACTION_PROCESS_TEXT) intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
                else intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
            val files = buildList {
                if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                    addAll(IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty())
                } else IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(::add)
                intent.clipData?.let { clip ->
                    for (index in 0 until minOf(clip.itemCount, 16)) clip.getItemAt(index).uri?.let(::add)
                }
            }.filter { it.scheme == "content" }.distinct().take(16)
            val content = (text ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text)?.toString()?.take(64_000).orEmpty()
            return if (content.isNotBlank() || files.isNotEmpty()) IncomingShare(text = content, files = files) else null
        }
    }
}
