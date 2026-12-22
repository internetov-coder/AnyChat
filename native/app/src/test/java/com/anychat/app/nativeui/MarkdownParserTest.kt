package com.anychat.app.nativeui

import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Heading
import org.junit.Assert.*
import org.junit.Test

class MarkdownParserTest {
    @Test fun incompleteFencedBlockRemainsStreamingTail() {
        val source = "Hello\n\n```python\nprint(42)\n"
        assertEquals("Hello\n\n".length, MarkdownParser.stablePrefix(source))
        assertEquals(source.length + 4, MarkdownParser.stablePrefix(source + "```\n"))
    }
    @Test fun markdownParsesHeadingAndCode() {
        val document = MarkdownParser.parse("# Heading\n\n```json\n{}\n```\n")
        assertTrue(document.firstChild is Heading)
        assertTrue(document.firstChild.next is FencedCodeBlock)
    }
}
