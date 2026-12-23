package com.anychat.app.nativeui

import org.junit.Assert.*
import org.junit.Test

class MarkdownBoundaryTest {
    @Test fun appendOnlyStreamingNeverCommitsIncompleteFencesOrDisplayMath() {
        val boundary = MarkdownBoundary()
        val prefix = "Hello\n\n"
        val incomplete = prefix + "> ```mermaid\n> graph TD\n> A --> B\n"
        assertEquals(prefix.length, boundary.update(incomplete))
        val closed = incomplete + "> ```\n"
        assertEquals(closed.length, boundary.update(closed))
        val math = closed + "$$\n\\begin{matrix}\n\na&b\n"
        assertEquals(closed.length, boundary.update(math))
        val complete = math + "\\end{matrix}\n$$\n"
        assertEquals(complete.length, boundary.update(complete))
    }

    @Test fun resetsWhenResponseIsReplaced() {
        val boundary = MarkdownBoundary()
        assertEquals(5, boundary.update("abc\n\n"))
        val revision = boundary.revision
        assertEquals(0, boundary.update("new"))
        assertTrue(boundary.revision > revision)
        assertEquals(5, boundary.update("new\n\n"))
    }

    @Test fun splitFenceAndCrLfAreRecognizedAfterAnUnfinishedLine() {
        val boundary = MarkdownBoundary()
        val prefix = "Hello\r\n\r\n"
        var source = prefix
        for (chunk in listOf("> `", "``mermaid\r", "\n> ", "x".repeat(16_384), "\r", "\n> ``", "`\r")) {
            source += chunk
            assertEquals(prefix.length, boundary.update(source))
        }
        source += "\n"
        assertEquals(source.length, boundary.update(source))
    }

    @Test fun replacementRescansBeforeThePreviousUnfinishedLineCursor() {
        val boundary = MarkdownBoundary()
        assertEquals(0, boundary.update("x".repeat(100)))
        val replacement = "Summary\n\n" + "y".repeat(100)
        assertEquals("Summary\n\n".length, boundary.update(replacement))
        assertEquals(replacement.length + 2, boundary.update(replacement + "\n\n"))
    }
}
