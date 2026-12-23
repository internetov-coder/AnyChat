package com.anychat.app.nativeui.network

import com.google.gson.JsonParser
import java.util.UUID

internal class ToolCallCollector {
    private data class Partial(var id: String = "", var name: String = "", val arguments: StringBuilder = StringBuilder(), var signature: String? = null)
    private val pending = sortedMapOf<Int, Partial>()

    fun accept(deltas: List<ToolDelta>) {
        for (delta in deltas) {
            require(delta.index in 0..63 && (pending.size < 32 || pending.containsKey(delta.index)))
            val call = pending.getOrPut(delta.index) { Partial() }
            delta.id?.takeIf { it.isNotBlank() }?.let { id ->
                if (delta.snapshot || call.id.isEmpty()) call.id = id
                else if (call.id != id) call.id += id
            }
            delta.name?.takeIf { it.isNotBlank() }?.let { name ->
                if (delta.snapshot || call.name.isEmpty()) call.name = name
                else if (call.name != name) call.name += name
            }
            delta.arguments?.let { args ->
                if (delta.snapshot) call.arguments.clear()
                call.arguments.append(args)
            }
            delta.thoughtSignature?.let { require(it.length <= 64_000); call.signature = it }
            require(call.id.length <= 256 && call.name.length <= 128 && call.arguments.length <= 32_000)
        }
    }

    fun hasCalls() = pending.isNotEmpty()

    fun finish(): List<ModelToolCall> {
        val calls = pending.values.map { call ->
            require(call.name.matches(Regex("[A-Za-z0-9_-]{1,64}")))
            val args = call.arguments.toString().ifBlank { "{}" }
            require(JsonParser.parseString(args).isJsonObject)
            ModelToolCall(call.id.ifBlank { "call_${UUID.randomUUID()}" }, call.name, args, call.signature, syntheticId = call.id.isBlank())
        }
        require(calls.map { it.id }.distinct().size == calls.size)
        return calls
    }
}
