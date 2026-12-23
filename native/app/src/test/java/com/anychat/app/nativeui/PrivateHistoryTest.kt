package com.anychat.app.nativeui

import org.junit.Assert.*
import org.junit.Test

class PrivateHistoryTest {
    @Test fun privateHistoryUsesSelectedAnswerAndNeverIncludesImageRequestsOrTools() {
        val user = PrivateUser(1, "hello", emptyList(), false, "")
        val assistant = PrivateAssistant(2, listOf(PrivateAnswer(content = "old"), PrivateAnswer(content = "new")), 1)
        val image = PrivateUser(3, "draw", emptyList(), true, "")
        val generated = PrivateAssistant(4, listOf(PrivateAnswer(image = "/cache/image.png")), 0)
        val messages = privateTextHistory(listOf(user, assistant, image, generated), emptyMap())
        assertEquals(listOf("system", "user", "assistant"), messages.map { it.role })
        assertEquals("new", messages.last().content)
        assertTrue(messages.all { it.toolCalls.isEmpty() })
    }
}
