package com.anychat.app.nativeui

import com.anychat.app.nativeui.network.PromptMessage

private const val MAX_HISTORY_BYTES = 4L * 1024 * 1024

/** Approximate text capacity, reserving space for the answer before retaining older turns. */
internal fun contextByteBudget(contextLimit: Long?, maxOutputTokens: Int?): Long {
    val tokens = contextLimit?.takeIf { it > 0 }?.coerceAtMost(MAX_HISTORY_BYTES / 4) ?: MAX_HISTORY_BYTES / 4
    val reserved = maxOutputTokens?.toLong() ?: minOf(8192, tokens / 4)
    return ((tokens - reserved).coerceAtLeast(0) * 4).coerceAtMost(MAX_HISTORY_BYTES)
}

internal fun textBytes(text: String?): Long = text?.toByteArray(Charsets.UTF_8)?.size?.toLong() ?: 0L

/** Keep complete user turns, including every assistant/tool message in the newest turn. */
internal fun recentContextStart(roles: List<String>, sizes: List<Long>, budget: Long): Int {
    require(roles.size == sizes.size)
    var start = roles.size
    var used = 0L
    var group = 0L
    for (index in roles.indices.reversed()) {
        group = safeTokenSum(group, sizes[index])
        if (roles[index] == "user" || index == 0) {
            if (start < roles.size && group > (budget - used).coerceAtLeast(0)) break
            start = index
            used = safeTokenSum(used, group)
            group = 0L
        }
    }
    return start
}

private fun promptBytes(message: PromptMessage): Long {
    val text = textBytes(message.content) + textBytes(message.reasoning) + 64
    val media = message.attachments.sumOf { attachment ->
        textBytes(attachment.name) + textBytes(attachment.text) + if (attachment.data == null) 0 else when (attachment.kind) {
            "image" -> 8192L
            else -> minOf(attachment.data.length.toLong(), 256 * 1024L)
        }
    }
    val tools = message.toolCalls.sumOf { textBytes(it.id) + textBytes(it.name) + textBytes(it.arguments) + textBytes(it.thoughtSignature) }
    val replay = message.replay.sumOf { textBytes(it.payload.toString()) }
    return text + media + tools + replay
}

internal data class BoundedPrompt(val messages: List<PromptMessage>, val trimmed: Boolean)

internal fun boundPromptHistory(messages: List<PromptMessage>, budget: Long): BoundedPrompt {
    val system = messages.takeWhile { it.role == "system" }
    val history = messages.drop(system.size)
    val available = (budget - system.sumOf(::promptBytes)).coerceAtLeast(0)
    val start = recentContextStart(history.map { it.role }, history.map(::promptBytes), available)
    if (start == 0) return BoundedPrompt(messages, false)
    return BoundedPrompt(system + history.drop(start), true)
}

internal fun addTrimmedContextNotice(messages: List<PromptMessage>, trimmed: Boolean): List<PromptMessage> {
    if (!trimmed) return messages
    val notice = "The request contains the most recent conversation turns that fit the context budget. Earlier messages remain in local history. Do not assume omitted details; ask the user when needed."
    val first = messages.firstOrNull()
    return if (first?.role == "system") listOf(first.copy(content = first.content + "\n\n" + notice)) + messages.drop(1)
        else listOf(PromptMessage("system", notice)) + messages
}
