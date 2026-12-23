package com.anychat.app.nativeui.network

import com.anychat.app.nativeui.data.ProviderFormat
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** Provider-issued continuation data is kept separate from the displayed reasoning. */
data class ReplayItem(val index: Int, val payload: JsonObject)

internal class ReasoningReplay(private val format: ProviderFormat) {
    private val items = sortedMapOf<Int, ReplayItem>()

    fun accept(updates: List<ReplayItem>) {
        for (item in updates) {
            val safe = validatedReplay(format, item) ?: continue
            if (items.size >= MAX_ITEMS && safe.index !in items) continue
            val bytes = items.values.filter { it.index != safe.index }.sumOf { it.payload.toString().length }
            if (bytes + safe.payload.toString().length <= MAX_REPLAY_CHARS) items[safe.index] = safe
        }
    }

    fun snapshot(): List<ReplayItem> = items.values.toList()
}

private const val MAX_ITEMS = 32
private const val MAX_REPLAY_CHARS = 768 * 1024
private const val MAX_ITEM_CHARS = 384 * 1024

internal fun validatedReplay(format: ProviderFormat, item: ReplayItem): ReplayItem? {
    val row = item.payload
    if (item.index !in 0..255 || row.toString().length > MAX_ITEM_CHARS) return null
    val type = row.str("type") ?: return null
    val result = when (format) {
        ProviderFormat.RESPONSES -> when (type) {
            "reasoning" -> {
                val id = row.str("id")?.takeIf { it.isNotBlank() && it.length <= 256 } ?: return null
                val encrypted = row.str("encrypted_content")?.takeIf { it.isNotBlank() } ?: return null
                val summary = row.field("summary").arr().map { part ->
                    val body = part.obj()
                    if (body.str("type") != "summary_text") return null
                    val text = body.str("text") ?: return null
                    jsonObject { addProperty("type", "summary_text"); addProperty("text", text) }
                }
                jsonObject {
                    addProperty("type", type); addProperty("id", id); addProperty("encrypted_content", encrypted)
                    add("summary", jsonArray(summary))
                }
            }
            "message" -> {
                if (row.str("role") != "assistant") return null
                val phase = row.str("phase")?.takeIf { it in listOf("commentary", "final_answer") } ?: return null
                val parts = row.field("content").arr().map { part ->
                    val body = part.obj()
                    when (body.str("type")) {
                        "output_text" -> {
                            val text = body.str("text") ?: return null
                            jsonObject { addProperty("type", "output_text"); addProperty("text", text); add("annotations", jsonArray(emptyList())) }
                        }
                        "refusal" -> {
                            val refusal = body.str("refusal") ?: return null
                            jsonObject { addProperty("type", "refusal"); addProperty("refusal", refusal) }
                        }
                        else -> return null
                    }
                }
                if (parts.isEmpty()) return null
                jsonObject { addProperty("type", "message"); addProperty("role", "assistant"); addProperty("phase", phase); add("content", jsonArray(parts)) }
            }
            else -> return null
        }
        ProviderFormat.ANTHROPIC -> when (type) {
            "thinking" -> {
                val thought = row.str("thinking") ?: return null
                val signature = row.str("signature")?.takeIf { it.isNotBlank() } ?: return null
                jsonObject { addProperty("type", type); addProperty("thinking", thought); addProperty("signature", signature) }
            }
            "redacted_thinking" -> {
                val data = row.str("data")?.takeIf { it.isNotBlank() } ?: return null
                jsonObject { addProperty("type", type); addProperty("data", data) }
            }
            else -> return null
        }
        else -> return null
    }
    return ReplayItem(item.index, result)
}

internal fun encodeReplay(items: List<ReplayItem>): String? = items.takeIf { it.isNotEmpty() }?.let {
    jsonArray(it.map { item -> jsonObject { addProperty("index", item.index); add("payload", item.payload) } }).toString()
}

internal fun decodeReplay(format: ProviderFormat, value: String?): List<ReplayItem> {
    if (value.isNullOrBlank() || value.length > MAX_REPLAY_CHARS + 4096) return emptyList()
    val rows = runCatching { JsonParser.parseString(value).arr() }.getOrDefault(emptyList())
    val buffer = ReasoningReplay(format)
    buffer.accept(rows.take(MAX_ITEMS).mapNotNull { item ->
        val row = item.obj()
        val index = row.long("index")?.takeIf { it <= 255 }?.toInt() ?: return@mapNotNull null
        ReplayItem(index, row.field("payload").obj() ?: return@mapNotNull null)
    })
    return buffer.snapshot()
}

/** Assemble signed Anthropic blocks without repeatedly copying accumulated thought text. */
internal class AnthropicReplayCollector {
    private data class Pending(val type: String, val text: StringBuilder, val signature: StringBuilder) {
        val size get() = text.length + signature.length
    }
    private val pending = mutableMapOf<Int, Pending>()

    fun accept(event: JsonObject): List<ReplayItem> {
        val index = event.long("index")?.takeIf { it <= 255 }?.toInt() ?: return emptyList()
        when (event.str("type")) {
            "content_block_start" -> {
                val block = event.field("content_block").obj()
                val type = block.str("type") ?: return emptyList()
                if (type !in listOf("thinking", "redacted_thinking") || pending.size >= MAX_ITEMS) return emptyList()
                val text = block.str(if (type == "thinking") "thinking" else "data").orEmpty()
                val signature = block.str("signature").orEmpty()
                if (text.length + signature.length <= MAX_ITEM_CHARS && pending.values.sumOf { it.size } + text.length + signature.length <= MAX_REPLAY_CHARS) {
                    pending[index] = Pending(type, StringBuilder(text), StringBuilder(signature))
                }
            }
            "content_block_delta" -> {
                val block = pending[index]?.takeIf { it.type == "thinking" } ?: return emptyList()
                val delta = event.field("delta").obj()
                val target = when (delta.str("type")) {
                    "thinking_delta" -> block.text to delta.str("thinking")
                    "signature_delta" -> block.signature to delta.str("signature")
                    else -> return emptyList()
                }
                val value = target.second ?: return emptyList()
                if (block.size + value.length > MAX_ITEM_CHARS || pending.values.sumOf { it.size } + value.length > MAX_REPLAY_CHARS) pending.remove(index)
                else target.first.append(value)
            }
            "content_block_stop" -> {
                val block = pending.remove(index) ?: return emptyList()
                val item = ReplayItem(index, jsonObject {
                    addProperty("type", block.type)
                    if (block.type == "thinking") {
                        addProperty("thinking", block.text.toString()); addProperty("signature", block.signature.toString())
                    } else addProperty("data", block.text.toString())
                })
                return listOfNotNull(validatedReplay(ProviderFormat.ANTHROPIC, item))
            }
        }
        return emptyList()
    }
}
