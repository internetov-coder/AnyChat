package com.anychat.app.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileRevisionDiffTest {
    @Test fun changedLineKeepsContext() {
        val diff = lineDiff("one\ntwo\nthree", "one\nTWO\nthree")
        assertEquals(listOf(
            DiffLine(DiffKind.SAME, "one"), DiffLine(DiffKind.REMOVED, "two"), DiffLine(DiffKind.ADDED, "TWO"), DiffLine(DiffKind.SAME, "three"),
        ), diff)
    }

    @Test fun missingSidesAreCreatedOrDeleted() {
        assertTrue(lineDiff(null, "new").all { it.kind == DiffKind.ADDED })
        assertTrue(lineDiff("old", null).all { it.kind == DiffKind.REMOVED })
    }
}
