package com.anychat.app.nativeui.network

import java.io.Reader

object SseDecoder {
    private const val MAX_EVENT_CHARS = 2 * 1024 * 1024

    fun read(reader: Reader, onData: (String) -> Boolean) {
        val input = reader.buffered()
        val line = StringBuilder()
        val data = StringBuilder()
        var skipLf = false
        var first = true

        fun dispatch(): Boolean {
            if (data.isEmpty()) return true
            val payload = data.toString()
            data.clear()
            return onData(payload)
        }

        fun endLine(): Boolean {
            if (line.isEmpty()) return dispatch()
            if (line.startsWith("data:")) {
                if (data.isNotEmpty()) data.append('\n')
                data.append(line.substring(5).removePrefix(" "))
                if (data.length > MAX_EVENT_CHARS) throw ProviderFailure(detail = "Stream event too large")
            }
            line.clear()
            return true
        }

        while (true) {
            val next = input.read()
            if (next < 0) {
                if (line.isNotEmpty() && !endLine()) return
                dispatch()
                return
            }
            val char = next.toChar()
            if (first) {
                first = false
                if (char == '\uFEFF') continue
            }
            if (skipLf) {
                skipLf = false
                if (char == '\n') continue
            }
            if (char == '\r' || char == '\n') {
                skipLf = char == '\r'
                if (!endLine()) return
            } else {
                line.append(char)
                if (line.length > MAX_EVENT_CHARS) throw ProviderFailure(detail = "Stream line too large")
            }
        }
    }
}
