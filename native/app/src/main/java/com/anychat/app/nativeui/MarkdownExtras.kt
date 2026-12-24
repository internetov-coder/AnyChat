package com.anychat.app.nativeui

import org.commonmark.node.CustomBlock
import org.commonmark.node.CustomNode
import org.commonmark.node.Node
import org.commonmark.parser.SourceLine
import org.commonmark.parser.block.AbstractBlockParser
import org.commonmark.parser.block.AbstractBlockParserFactory
import org.commonmark.parser.block.BlockContinue
import org.commonmark.parser.block.BlockStart
import org.commonmark.parser.block.MatchedBlockParser
import org.commonmark.parser.block.ParserState
import org.commonmark.parser.delimiter.DelimiterProcessor
import org.commonmark.parser.delimiter.DelimiterRun

internal class MarkdownHighlight : CustomNode()

internal object HighlightDelimiter : DelimiterProcessor {
    override fun getOpeningCharacter() = '='
    override fun getClosingCharacter() = '='
    override fun getMinLength() = 2

    override fun process(openingRun: DelimiterRun, closingRun: DelimiterRun): Int {
        if (openingRun.length() != 2 || closingRun.length() != 2) return 0
        val start = openingRun.opener
        val end = closingRun.closer
        if (start.next === end) return 0
        val highlight = MarkdownHighlight()
        var child: Node? = start.next
        while (child != null && child !== end) {
            val next = child.next
            highlight.appendChild(child)
            child = next
        }
        start.insertAfter(highlight)
        return 2
    }
}

internal data class MarkdownDetails(val title: String, val body: String, val open: Boolean)
internal class MarkdownDetailsBlock : CustomBlock() { var literal: String = "" }

private val detailsOpening = Regex("""^[ ]{0,3}<details(?:\s+(open))?\s*>""", RegexOption.IGNORE_CASE)
private val detailsClosing = Regex("""</details\s*>\s*$""", RegexOption.IGNORE_CASE)
private val detailsSummary = Regex("""^\s*<summary\s*>([\s\S]*?)</summary\s*>""", RegexOption.IGNORE_CASE)
private val detailsTag = Regex("""<details(?:\s+open)?\s*>|</details\s*>""", RegexOption.IGNORE_CASE)
private val detailsFence = Regex("""^[ ]{0,3}(`{3,}|~{3,})(.*)$""")

internal class DetailsTracker {
    private var depth = 0
    private var fence: String? = null
    val active get() = depth > 0

    fun accept(line: String): Boolean {
        if (!active && !detailsOpening.containsMatchIn(line)) return false
        val run = detailsFence.matchEntire(line)
        val previousFence = fence
        if (previousFence != null) {
            if (run != null && run.groupValues[1].startsWith(previousFence) && run.groupValues[2].isBlank()) fence = null
        } else if (run != null) fence = run.groupValues[1]
        else for (tag in detailsTag.findAll(line)) {
            depth += if (tag.value.startsWith("</")) -1 else 1
            if (depth == 0) break
        }
        return true
    }
}

internal object DetailsBlockFactory : AbstractBlockParserFactory() {
    override fun tryStart(state: ParserState, matchedBlockParser: MatchedBlockParser): BlockStart {
        val line = state.line.content
        if (state.indent >= 4 || state.nextNonSpaceIndex >= line.length || line[state.nextNonSpaceIndex] != '<') return BlockStart.none()
        if (!detailsOpening.containsMatchIn(line.subSequence(state.nextNonSpaceIndex, line.length))) return BlockStart.none()
        return BlockStart.of(DetailsBlockParser()).atIndex(state.index)
    }
}

private class DetailsBlockParser : AbstractBlockParser() {
    private val details = MarkdownDetailsBlock()
    private val tracker = DetailsTracker()
    private val content = StringBuilder()

    override fun getBlock() = details
    override fun tryContinue(state: ParserState): BlockContinue = if (tracker.active) BlockContinue.atIndex(state.index) else BlockContinue.none()

    override fun addLine(line: SourceLine) {
        val text = line.content.toString()
        tracker.accept(text)
        if (content.isNotEmpty()) content.append('\n')
        content.append(text)
    }

    override fun closeBlock() { details.literal = content.toString() }
}

internal fun markdownDetails(source: String): MarkdownDetails? {
    val start = detailsOpening.find(source) ?: return null
    val end = detailsClosing.find(source, start.range.last + 1) ?: return null
    val inner = source.substring(start.range.last + 1, end.range.first)
    val summary = detailsSummary.find(inner)
    val title = summary?.groupValues?.get(1)?.trim().orEmpty()
    val body = if (summary == null) inner else inner.substring(summary.range.last + 1)
    return MarkdownDetails(title, body.trim('\r', '\n'), start.groupValues[1].isNotEmpty())
}
