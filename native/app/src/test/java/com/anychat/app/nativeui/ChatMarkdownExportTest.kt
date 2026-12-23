package com.anychat.app.nativeui

import com.anychat.app.nativeui.data.StoredAttachment
import com.anychat.app.nativeui.data.Turn
import org.junit.Assert.*
import org.junit.Test

class ChatMarkdownExportTest {
    @Test fun preservesMessageMarkdownButEscapesAttachmentNamesAndOmitsHiddenReasoning() {
        val answer = "```kotlin\nprintln(1)\n```"
        val turns = listOf(Turn(id = 1, conversationId = "chat", role = "user", content = "Hello"),
            Turn(id = 2, conversationId = "chat", role = "assistant", content = answer, reasoning = "internal thought"))
        val file = StoredAttachment(id = "a", name = "[source](x).txt", mime = "text/plain", size = 1, path = "/private/source", kind = "text", turnId = 1)
        val result = buildString {
            writeChatMarkdown("One\nTwo", turns, mapOf<Long?, List<StoredAttachment>>(1L to listOf(file)),
                ChatMarkdownLabels("User", "Assistant", "Tool", "System", "Files"))
        }
        assertTrue(result.startsWith("# One Two\n\n## User"))
        assertTrue(result.contains("- \\[source\\](x).txt"))
        assertTrue(result.contains("## Assistant\n\n$answer"))
        assertFalse(result.contains("internal thought"))
        assertFalse(result.contains("/private/source"))
    }
}
