package com.anychat.app.nativeui

import org.junit.Assert.*
import org.junit.Test

class MarkdownMathTest {
    @Test fun protectsInlineAndDisplayEquations() {
        val source = "The value is \\(\\frac{a}{b}\\).\n\n$$\\begin{matrix}a&b\\\\c&d\\end{matrix}$$"
        val parsed = MarkdownMath.prepare(source)
        assertEquals(2, parsed.math.size)
        assertEquals("\\frac{a}{b}", parsed.math.values.first().body)
        assertFalse(parsed.math.values.first().display)
        assertTrue(parsed.math.values.last().display)
        assertEquals(source, MarkdownMath.marker.replace(parsed.source) { parsed.math.getValue(it.value).raw })
    }

    @Test fun leavesCodeAndUnclosedMathUntouched() {
        val source = "`\$x\$`\n\n```js\nconst text = '\$y\$';\n```\n\n    \$z\$\n\nPrice is \$5, and incomplete \\(x+1"
        val parsed = MarkdownMath.prepare(source)
        assertEquals(source, parsed.source)
        assertTrue(parsed.math.isEmpty())
    }

    @Test fun handlesEscapedDollarAndCurrency() {
        val source = "\\\$5 and \$10 to \$20. Formula: \$x^2\$."
        val parsed = MarkdownMath.prepare(source)
        assertEquals(listOf("x^2"), parsed.math.values.map { it.body })
    }
}
