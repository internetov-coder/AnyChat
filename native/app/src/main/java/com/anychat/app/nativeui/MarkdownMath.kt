package com.anychat.app.nativeui

internal data class MathExpression(val body: String, val raw: String, val display: Boolean)
internal data class PreparedMarkdown(val source: String, val math: Map<String, MathExpression>)

/** Protect math delimiters from CommonMark's escape and emphasis handling. */
internal object MarkdownMath {
    val marker = Regex("\uE100[0-9]+\uE101")

    fun prepare(source: String): PreparedMarkdown {
        if ('\uE100' in source) return PreparedMarkdown(source, emptyMap())
        val math = linkedMapOf<String, MathExpression>()
        val result = StringBuilder(source.length)
        var index = 0
        var fence: Char? = null
        var fenceLength = 0
        var codeLength = 0
        while (index < source.length) {
            if (index == 0 || source[index - 1] == '\n') {
                val end = source.indexOf('\n', index).let { if (it == -1) source.length else it + 1 }
                val line = source.substring(index, end)
                val trimmed = markdownLineContent(line)
                val first = trimmed.firstOrNull()
                val run = if (first == '`' || first == '~') trimmed.takeWhile { it == first }.length else 0
                if (fence != null || (codeLength == 0 && run >= 3)) {
                    if (fence == null) { fence = first; fenceLength = run }
                    else if (first == fence && run >= fenceLength && trimmed.drop(run).isBlank()) fence = null
                    result.append(line)
                    index = end
                    continue
                }
                if (codeLength == 0 && (line.startsWith("    ") || line.startsWith('\t'))) {
                    result.append(line)
                    index = end
                    continue
                }
            }
            if (source[index] == '`') {
                var end = index + 1
                while (end < source.length && source[end] == '`') end++
                val run = end - index
                if (codeLength == 0) codeLength = run else if (codeLength == run) codeLength = 0
                result.append(source, index, end)
                index = end
                continue
            }
            if (codeLength == 0 && math.size < 64 && !isEscaped(source, index)) {
                val delimiters = when {
                    source.startsWith("$$", index) -> "$$" to "$$"
                    source.startsWith("\\[", index) -> "\\[" to "\\]"
                    source.startsWith("\\(", index) -> "\\(" to "\\)"
                    source[index] == '$' && source.getOrNull(index + 1)?.isWhitespace() == false -> "$" to "$"
                    else -> null
                }
                if (delimiters != null) {
                    val (open, close) = delimiters
                    val display = open == "$$" || open == "\\["
                    val start = index + open.length
                    var end = start
                    val maximum = minOf(source.length - close.length, start + 2000)
                    while (end <= maximum && (!source.startsWith(close, end) || isEscaped(source, end))) end++
                    if (end > maximum) end = -1
                    if (end > start && end - start <= 2000) {
                        val body = source.substring(start, end)
                        val valid = body.isNotBlank() && (display || '\n' !in body) &&
                            (open != "$" || (!body.last().isWhitespace() && source.getOrNull(end + 1)?.isDigit() != true &&
                                !(body.first().isDigit() && body.contains(' '))))
                        if (valid) {
                            val raw = source.substring(index, end + close.length)
                            val id = "\uE100${math.size}\uE101"
                            math[id] = MathExpression(body.trim(), raw, display)
                            result.append(id)
                            index = end + close.length
                            continue
                        }
                    }
                }
            }
            result.append(source[index++])
        }
        return PreparedMarkdown(result.toString(), math)
    }

    private fun isEscaped(source: String, index: Int): Boolean {
        var preceding = index - 1
        while (preceding >= 0 && source[preceding] == '\\') preceding--
        return (index - 1 - preceding) % 2 != 0
    }
}
