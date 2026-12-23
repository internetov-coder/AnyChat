package com.anychat.app.nativeui

import com.anychat.app.nativeui.data.StoredAttachment
import com.anychat.app.nativeui.data.Turn

data class ChatMarkdownLabels(val user: String, val assistant: String, val tool: String, val system: String, val files: String)

internal fun Appendable.writeChatMarkdown(
    title: String,
    turns: List<Turn>,
    attachments: Map<Long?, List<StoredAttachment>>,
    labels: ChatMarkdownLabels,
) {
    append("# ").appendLine(title.markdownLabel())
    for (turn in turns) {
        appendLine()
        append("## ").appendLine(when (turn.role) {
            "user" -> labels.user
            "assistant" -> labels.assistant
            "tool" -> labels.tool
            else -> labels.system
        }.markdownLabel())
        appendLine()
        if (turn.content.isNotBlank()) appendLine(turn.content)
        val names = attachments[turn.id].orEmpty().map { it.name } + listOfNotNull(turn.imagePath?.substringAfterLast('/'))
        if (names.isNotEmpty()) {
            appendLine()
            append("**").append(labels.files.markdownLabel()).appendLine("**")
            for (name in names) append("- ").appendLine(name.markdownLabel())
        }
    }
}

private fun String.markdownLabel(): String = buildString {
    for (char in this@markdownLabel) when (char) {
        '\n', '\r' -> append(' ')
        '\\', '`', '*', '_', '[', ']', '<', '>', '#', '!', '~', '&' -> append('\\').append(char)
        else -> append(char)
    }
}
