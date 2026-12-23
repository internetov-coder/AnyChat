package com.anychat.app.nativeui

import com.anychat.app.nativeui.network.ModelToolCall
import com.anychat.app.nativeui.network.PromptMessage
import org.junit.Assert.*
import org.junit.Test

class ContextBudgetTest {
    @Test fun retainsTheLatestCompleteUserTurnWhenEarlierTurnsDoNotFit() {
        val roles = listOf("user", "assistant", "user", "assistant", "tool", "assistant", "user")
        val sizes = listOf(1000L, 1000L, 10L, 10L, 10L, 10L, 20L)
        assertEquals(2, recentContextStart(roles, sizes, 60))
        assertEquals(6, recentContextStart(roles, sizes, 59))
        assertEquals(6, recentContextStart(roles, sizes, 0))
        assertEquals(0, recentContextStart(roles, sizes, 10000))
        assertEquals(0, recentContextStart(emptyList(), emptyList(), 0))
    }

    @Test fun keepsSystemPromptAndActiveToolResultsEvenWhenTheyExceedBudget() {
        val messages = listOf(PromptMessage("system", "instructions"), PromptMessage("user", "old".repeat(100)),
            PromptMessage("assistant", "older response"), PromptMessage("user", "now"),
            PromptMessage("assistant", "", toolCalls = listOf(ModelToolCall("a", "search", "{}"), ModelToolCall("b", "search", "{}"))),
            PromptMessage("tool", "first", toolCallId = "a"), PromptMessage("tool", "second", toolCallId = "b"))
        val retained = boundPromptHistory(messages, 1)
        assertTrue(retained.trimmed)
        assertEquals(listOf(messages.first()) + messages.drop(3), retained.messages)
        val informed = addTrimmedContextNotice(retained.messages, retained.trimmed)
        assertTrue(informed.first().content.startsWith("instructions"))
        assertEquals(retained.messages.drop(1), informed.drop(1))
        assertEquals(messages, boundPromptHistory(messages, 8192).messages)
    }

    @Test fun historyBudgetReservesOutputAndBoundsUnknownOrHugeWindows() {
        assertEquals(12288L, contextByteBudget(4096, null))
        assertEquals(8192L, contextByteBudget(4096, 2048))
        assertEquals(0L, contextByteBudget(4096, 8192))
        assertTrue(contextByteBudget(null, null) <= 4L * 1024 * 1024)
        assertEquals(contextByteBudget(null, null), contextByteBudget(Long.MAX_VALUE, null))
    }
}
