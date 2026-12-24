package com.anychat.app.nativeui

import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Heading
import org.commonmark.node.Code
import org.commonmark.node.StrongEmphasis
import org.commonmark.ext.footnotes.FootnoteReference
import org.commonmark.ext.footnotes.FootnoteDefinition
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

    @Test fun highlightComposesWithMarkdownButLeavesCodeLiteral() {
        val paragraph = MarkdownParser.parse("==**important**== and `==literal==`").firstChild
        val highlight = paragraph.firstChild as MarkdownHighlight
        assertTrue(highlight.firstChild is StrongEmphasis)
        assertEquals("==literal==", (paragraph.lastChild as Code).literal)
    }

    @Test fun footnoteReferenceAndDefinitionAreParsedWithoutReplacingCode() {
        val document = MarkdownParser.parse("Fact[^ref] and `[^ref]`.\n\n[^ref]: A **source**.\n")
        assertEquals("ref", (document.firstChild.firstChild.next as FootnoteReference).label)
        assertEquals("ref", (document.lastChild as FootnoteDefinition).label)
    }

    @Test fun detailsWaitForTheRealCloseAndKeepMarkdownInside() {
        val before = "Intro\n\n"
        val details = "<details open>\n<summary>Example</summary>\n\n**Bold**\n\n```text\n</details>\n```\n"
        assertEquals(before.length, MarkdownParser.stablePrefix(before + details))
        val document = MarkdownParser.parse(before + details + "</details>\n\n# After\n")
        val parsed = markdownDetails((document.firstChild.next as MarkdownDetailsBlock).literal)!!
        assertTrue(parsed.open)
        assertEquals("Example", parsed.title)
        assertTrue(parsed.body.contains("**Bold**"))
        assertTrue(parsed.body.contains("</details>"))
        assertTrue(document.lastChild is Heading)
    }
}
