package com.anychat.app.nativeui.agent

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

internal enum class McpFieldKind { TEXT, BOOLEAN, CHOICE, NUMBER }

internal data class McpField(
    val key: String,
    val title: String,
    val description: String?,
    val kind: McpFieldKind,
    val options: List<Pair<String, String>> = emptyList(),
    val required: Boolean = false,
    val defaultValue: String? = null,
    val integer: Boolean = false,
    val minimum: Double? = null,
    val maximum: Double? = null,
)

internal data class McpForm(val id: String, val serverName: String, val message: String, val fields: List<McpField>)

internal class McpElicitations {
    private val lock = Mutex()
    private data class Waiting(val form: McpForm, val answer: CompletableDeferred<Map<String, String>?>)
    private val pending = MutableStateFlow<Waiting?>(null)
    private val mutableForm = MutableStateFlow<McpForm?>(null)
    val form = mutableForm.asStateFlow()

    suspend fun ask(serverName: String, params: JsonObject?): JsonObject? = lock.withLock {
        val fields = parseFields(params)
        val message = params?.get("message")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        val waiting = Waiting(McpForm(UUID.randomUUID().toString(), serverName, message.ifBlank { serverName }, fields), CompletableDeferred())
        pending.value = waiting
        mutableForm.value = waiting.form
        try {
            val values = waiting.answer.await()
            result(waiting.form, values)
        } finally {
            pending.value = null
            mutableForm.value = null
        }
    }

    fun answer(id: String, values: Map<String, String>?) {
        val waiting = pending.value?.takeIf { it.form.id == id } ?: return
        if (values == null) waiting.answer.complete(null)
        else waiting.answer.complete(values)
    }

    private fun parseFields(params: JsonObject?): List<McpField> {
        val schema = params?.get("requestedSchema")?.takeIf { it.isJsonObject }?.asJsonObject ?: return emptyList()
        val required = schema.getAsJsonArray("required")?.mapNotNull { it.takeIf { item -> item.isJsonPrimitive }?.asString }?.toSet().orEmpty()
        val properties = schema.get("properties")?.takeIf { it.isJsonObject }?.asJsonObject ?: return emptyList()
        return properties.entrySet().take(20).mapNotNull { (key, raw) ->
            val property = raw.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val type = property.str("type")
            val enum = property.get("enum")?.takeIf { it.isJsonArray }?.asJsonArray
            val enumNames = property.get("enumNames")?.takeIf { it.isJsonArray }?.asJsonArray
            val options = enum?.mapIndexedNotNull { index, element ->
                val value = element.takeIf { it.isJsonPrimitive }?.asString ?: return@mapIndexedNotNull null
                val label = enumNames?.takeIf { it.size() == enum.size() }?.get(index)?.takeIf { it.isJsonPrimitive }?.asString ?: value
                value to label
            }.orEmpty()
            val kind = when {
                options.isNotEmpty() -> McpFieldKind.CHOICE
                type == "boolean" -> McpFieldKind.BOOLEAN
                type == "number" || type == "integer" -> McpFieldKind.NUMBER
                else -> McpFieldKind.TEXT
            }
            McpField(
                key = key, title = property.str("title") ?: key,
                description = property.str("description"),
                kind = kind, options = options, required = key in required,
                defaultValue = property.get("default")?.takeIf { it.isJsonPrimitive }?.let {
                    if (it.asJsonPrimitive.isBoolean) it.asBoolean.toString() else it.asString
                },
                integer = type == "integer",
                minimum = property.get("minimum")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble,
                maximum = property.get("maximum")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble,
            )
        }
    }

    private fun result(form: McpForm, values: Map<String, String>?): JsonObject =
        if (values == null) JsonObject().apply { addProperty("action", "decline") }
        else JsonObject().apply {
            addProperty("action", "accept")
            add("content", JsonObject().apply {
                for (field in form.fields) {
                    val raw = values[field.key] ?: continue
                    when (field.kind) {
                        McpFieldKind.BOOLEAN -> addProperty(field.key, raw.toBoolean())
                        McpFieldKind.NUMBER -> if (field.integer) raw.toLongOrNull()?.let { addProperty(field.key, it) }
                            else raw.toDoubleOrNull()?.let { addProperty(field.key, it) }
                        else -> addProperty(field.key, raw)
                    }
                }
            })
        }

    private fun JsonObject.str(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.takeIf { it.isNotBlank() }
}
