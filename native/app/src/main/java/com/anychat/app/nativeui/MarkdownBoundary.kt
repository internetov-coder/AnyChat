package com.anychat.app.nativeui

/** Tracks completed Markdown blocks in append-only model streams. */
internal class MarkdownBoundary {
    private var lineStart = 0
    private var searchFrom = 0
    private var stable = 0
    private var previousLength = 0
    private var first = ""
    private var last = ""
    private var fence: Char? = null
    private var fenceLength = 0
    private var displayMath: String? = null
    private var details = DetailsTracker()
    var revision = 0L
        private set

    fun update(source: String): Int {
        // Model snapshots are append-only except when a response or tool step is replaced.
        if (source.length < previousLength || !source.startsWith(first) ||
            (last.isNotEmpty() && !source.regionMatches(previousLength - last.length, last, 0, last.length))) reset()
        while (searchFrom < source.length) {
            val newline = source.indexOf('\n', searchFrom)
            if (newline == -1) {
                // Only search the appended text next time, but keep the whole unfinished line.
                searchFrom = source.length
                break
            }
            val next = newline + 1
            val line = markdownLineContent(source.substring(lineStart, newline).trimEnd('\r'))
            val char = line.firstOrNull()
            val run = if (char == '`' || char == '~') line.takeWhile { it == char }.length else 0
            if (fence != null) {
                if (char == fence && run >= fenceLength && line.drop(run).isBlank()) { fence = null; stable = next }
            } else if (displayMath != null) {
                val delimiter = displayMath!!
                if (line.contains(delimiter)) { displayMath = null; stable = next }
            } else if (details.accept(line)) {
                if (!details.active) stable = next
            } else if (run >= 3) {
                fence = char; fenceLength = run
            } else if (line.startsWith("$$")) {
                if (line.indexOf("$$", 2) < 0) displayMath = "$$" else stable = next
            } else if (line.startsWith("\\[")) {
                if (line.indexOf("\\]", 2) < 0) displayMath = "\\]" else stable = next
            } else if (line.isBlank()) stable = next
            lineStart = next
            searchFrom = next
        }
        previousLength = source.length
        first = source.take(64)
        last = source.takeLast(64)
        return stable
    }

    private fun reset() {
        lineStart = 0; searchFrom = 0; stable = 0; fence = null; fenceLength = 0; displayMath = null
        details = DetailsTracker()
        revision++
    }
}

private val listFencePrefix = Regex("^(?:[-+*]|[0-9]{1,9}[.)])[ \t]+\\s*(?=[`~]{3})")

internal fun markdownLineContent(raw: String): String {
    var line = raw.trimStart()
    while (line.startsWith('>')) line = line.drop(1).trimStart()
    val bullet = listFencePrefix.find(line)
    return if (bullet != null) line.drop(bullet.value.length) else line
}
