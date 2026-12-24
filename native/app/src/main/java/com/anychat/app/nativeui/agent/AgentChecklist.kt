package com.anychat.app.nativeui.agent

import com.google.gson.JsonObject
import com.google.gson.JsonParser

internal data class ChecklistItem(val title: String, val state: ChecklistState)
internal enum class ChecklistState { PENDING, IN_PROGRESS, DONE }

internal object AgentChecklist {
    fun parse(args: JsonObject): List<ChecklistItem> {
        val items = args.get("items")?.takeIf { it.isJsonArray }?.asJsonArray ?: error("Missing items")
        require(items.size() in 1..16)
        return items.map { item ->
            val row = item.asJsonObject
            val title = row.get("title")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.trim().orEmpty()
            require(title.length in 1..160)
            val state = when (row.get("status")?.asString) {
                "pending" -> ChecklistState.PENDING
                "in_progress" -> ChecklistState.IN_PROGRESS
                "done" -> ChecklistState.DONE
                else -> error("Unknown checklist status")
            }
            ChecklistItem(title, state)
        }.also { require(it.map(ChecklistItem::title).distinct().size == it.size) }
    }

    fun latest(steps: List<AgentStep>): List<ChecklistItem> {
        for (step in steps.asReversed()) {
            val accepted = step.results().filter { it.name == "update_todo" && !it.failed }.mapTo(hashSetOf()) { it.id }
            for (call in step.calls().asReversed()) if (call.name == "update_todo" && call.id in accepted) {
                runCatching { parse(JsonParser.parseString(call.arguments).asJsonObject) }.getOrNull()?.let { return it }
            }
        }
        return emptyList()
    }
}
