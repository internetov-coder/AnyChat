package com.anychat.app.nativeui.network

import com.anychat.app.nativeui.data.ProviderFormat
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

data class CatalogModel(
    val id: String,
    val label: String,
    val reasoning: Boolean,
    val toolCalls: Boolean?,
    val reasoningSupport: Boolean? = if (reasoning) true else null,
    val contextLimit: Long? = null,
)

data class GenerationOptions(val temperature: Double? = null, val maxOutputTokens: Int? = null) {
    init {
        require(temperature == null || temperature.isFinite() && temperature in 0.0..1.0)
        require(maxOutputTokens == null || maxOutputTokens in 1..262144)
    }
}

data class PromptAttachment(
    val name: String,
    val mime: String,
    val kind: String,
    val text: String? = null,
    val data: String? = null,
)

data class ToolDefinition(val name: String, val description: String, val schema: JsonObject)
data class ModelToolCall(val id: String, val name: String, val arguments: String, val thoughtSignature: String? = null)
data class ToolDelta(val index: Int, val id: String? = null, val name: String? = null, val arguments: String? = null, val snapshot: Boolean = false, val thoughtSignature: String? = null)

data class PromptMessage(
    val role: String,
    val content: String,
    val attachments: List<PromptAttachment> = emptyList(),
    val toolCalls: List<ModelToolCall> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
)
data class TokenUsage(
    val input: Long? = null,
    val output: Long? = null,
    val reasoning: Long? = null,
    val cached: Long? = null,
) {
    fun merge(next: TokenUsage) = TokenUsage(
        next.input ?: input, next.output ?: output, next.reasoning ?: reasoning, next.cached ?: cached,
    )
    operator fun plus(other: TokenUsage) = TokenUsage(
        total(input, other.input), total(output, other.output), total(reasoning, other.reasoning), total(cached, other.cached),
    )
    private fun total(a: Long?, b: Long?): Long? = if (a == null && b == null) null else (a ?: 0L).coerceAtLeast(0).let { first ->
        first + (b ?: 0L).coerceIn(0, Long.MAX_VALUE - first)
    }
}

data class StreamUpdate(
    val text: String = "",
    val thinking: String = "",
    val usage: TokenUsage = TokenUsage(),
    val tools: List<ToolDelta> = emptyList(),
)

class ProviderFailure(val status: Int? = null, val detail: String = "") : Exception("Provider request failed")

internal fun JsonElement?.obj(): JsonObject? = this?.takeIf { it.isJsonObject }?.asJsonObject
internal fun JsonElement?.arr(): List<JsonElement> = this?.takeIf { it.isJsonArray }?.asJsonArray?.toList().orEmpty()
internal fun JsonObject?.field(name: String): JsonElement? = this?.get(name)
internal fun JsonObject?.str(name: String): String? = field(name)?.takeIf {
    it.isJsonPrimitive && it.asJsonPrimitive.isString
}?.asString
internal fun JsonObject?.long(name: String): Long? = field(name)?.takeIf {
    it.isJsonPrimitive && it.asJsonPrimitive.isNumber
}?.asString?.toLongOrNull()?.takeIf { it >= 0 }
internal fun JsonObject?.bool(name: String): Boolean? = field(name)?.takeIf {
    it.isJsonPrimitive && it.asJsonPrimitive.isBoolean
}?.asBoolean

internal fun jsonObject(block: JsonObject.() -> Unit) = JsonObject().apply(block)
internal fun jsonArray(items: Iterable<JsonElement>) = JsonArray().apply { items.forEach { add(it) } }

object ProviderProtocol {
    fun parseModels(source: String, format: ProviderFormat): List<CatalogModel> {
        val root = JsonParser.parseString(source)
        val entries = if (root.isJsonArray) root.arr() else {
            val value = root.obj()?.get("data") ?: root.obj()?.get("models")
            require(value?.isJsonArray == true) { "Invalid model catalog" }
            value.arr()
        }
        return entries.mapNotNull { item ->
            val row = item.obj()
            val rawId = row.str("id") ?: row.str("model") ?: row.str("name")
                ?: item.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                ?: return@mapNotNull null
            if (row.str("status") == "archived" || row.bool("archived") == true) return@mapNotNull null
            val methods = row.field("supportedGenerationMethods").arr().mapNotNull {
                it.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            }
            if (format == ProviderFormat.GEMINI && methods.isNotEmpty() &&
                methods.none { it == "generateContent" || it == "streamGenerateContent" }) return@mapNotNull null
            val id = if (format == ProviderFormat.GEMINI) rawId.removePrefix("models/") else rawId
            if (id.isBlank()) return@mapNotNull null
            val capabilities = row.field("capabilities").obj()
            val parameters = row.field("supported_parameters").arr().mapNotNull { it.takeIf { value -> value.isJsonPrimitive }?.asString }
            val toolHints = listOf(row.bool("tool_call"), row.bool("supports_tool_calls"), capabilities.bool("tool_use"), capabilities.bool("tool_calls"))
            val tools = when {
                false in toolHints -> false
                true in toolHints || "tools" in parameters || "tool_choice" in parameters -> true
                else -> null
            }
            val declarations = listOf(row.field("reasoning"), row.field("supports_reasoning"), capabilities.field("reasoning"))
            val reasoningHints = declarations.flatMap { value ->
                listOfNotNull(
                    value?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean,
                    value.obj().bool("supported"), value.obj().bool("enabled")?.takeIf { it },
                )
            }
            val levels = declarations.flatMap { it.obj().field("supported_efforts").arr() } + row.field("reasoning_efforts").arr()
            val options = row.field("reasoning_options").arr()
            val reasoningSupport: Boolean? = when {
                true in reasoningHints || levels.isNotEmpty() || options.any { it.obj().str("type") == "effort" } -> true
                false in reasoningHints -> false
                "reasoning" in parameters || "reasoning_effort" in parameters || options.any { it.obj().str("type") == "toggle" } ||
                    row.field("capabilities").arr().any { it.isJsonPrimitive && it.asString == "reasoning" } -> true
                else -> true.takeIf { Regex("(?i)(reasoner|thinking|qwen[34]|qwen-[34]|gpt-5|(^|[/ -])o[134](-|$))").containsMatchIn(id) }
            }
            val limits = row.field("limits").obj()
            val contextLimit = listOf(row.long("context_length"), row.long("context_window"), row.long("max_context_length"),
                row.long("contextLength"), row.long("inputTokenLimit"), row.long("max_input_tokens"),
                capabilities.long("context_length"), limits.long("context_window"), limits.long("input_tokens"))
                .firstOrNull { it != null && it > 0 }
            CatalogModel(id, row.str("display_name") ?: row.str("displayName") ?: id, reasoningSupport == true, tools, reasoningSupport, contextLimit)
        }.distinctBy { it.id }
    }

    fun chatRequest(format: ProviderFormat, model: String, messages: List<PromptMessage>, effort: String, includeUsage: Boolean, includeThoughts: Boolean = false, tools: List<ToolDefinition> = emptyList(), options: GenerationOptions = GenerationOptions()): JsonObject {
        val encoded by lazy {
            jsonArray(messages.map { message ->
                jsonObject {
                    addProperty("role", message.role); add("content", encodeContent(format, message))
                    message.toolCallId?.let { addProperty("tool_call_id", it) }
                    if (message.toolCalls.isNotEmpty()) add("tool_calls", jsonArray(message.toolCalls.map { call ->
                        jsonObject { addProperty("id", call.id); addProperty("type", "function")
                            add("function", jsonObject { addProperty("name", call.name); addProperty("arguments", call.arguments) }) }
                    }))
                }
            })
        }
        return when (format) {
            ProviderFormat.OPENAI -> jsonObject {
                addProperty("model", model)
                add("messages", encoded)
                addProperty("stream", true)
                if (includeUsage) add("stream_options", jsonObject { addProperty("include_usage", true) })
                if (effort.isNotBlank()) addProperty("reasoning_effort", effort)
                if (tools.isNotEmpty()) {
                    add("tools", jsonArray(tools.map { tool -> jsonObject {
                        addProperty("type", "function")
                        add("function", jsonObject { addProperty("name", tool.name); addProperty("description", tool.description); add("parameters", tool.schema) })
                    } }))
                    addProperty("tool_choice", "auto")
                }
            }
            ProviderFormat.RESPONSES -> jsonObject {
                addProperty("model", model)
                add("input", jsonArray(messages.flatMap { message ->
                    if (message.role == "tool") listOf(jsonObject {
                        addProperty("type", "function_call_output"); addProperty("call_id", message.toolCallId); addProperty("output", message.content)
                    }) else buildList {
                        if (message.content.isNotBlank() || message.attachments.isNotEmpty() || message.toolCalls.isEmpty()) {
                            add(jsonObject { addProperty("role", message.role); add("content", encodeContent(format, message)) })
                        }
                        message.toolCalls.forEach { call -> add(jsonObject {
                            addProperty("type", "function_call"); addProperty("call_id", call.id)
                            addProperty("name", call.name); addProperty("arguments", call.arguments)
                        }) }
                    }
                }))
                addProperty("stream", true)
                addProperty("store", false)
                if (effort.isNotBlank()) add("reasoning", jsonObject { addProperty("effort", effort) })
                if (tools.isNotEmpty()) add("tools", jsonArray(tools.map { tool -> jsonObject {
                    addProperty("type", "function"); addProperty("name", tool.name); addProperty("description", tool.description); add("parameters", tool.schema)
                } }))
            }
            ProviderFormat.ANTHROPIC -> jsonObject {
                addProperty("model", model)
                addProperty("max_tokens", 8192)
                addProperty("stream", true)
                val system = messages.filter { it.role == "system" }.joinToString("\n") { it.content }
                if (system.isNotEmpty()) addProperty("system", system)
                add("messages", jsonArray(messages.filter { it.role != "system" }.map { message ->
                    jsonObject {
                        addProperty("role", if (message.role == "tool") "user" else message.role)
                        if (message.role == "tool") add("content", jsonArray(listOf(jsonObject {
                            addProperty("type", "tool_result"); addProperty("tool_use_id", message.toolCallId); addProperty("content", message.content)
                        }))) else if (message.toolCalls.isNotEmpty()) {
                            val content = mutableListOf<JsonElement>()
                            if (message.content.isNotBlank()) content.add(jsonObject { addProperty("type", "text"); addProperty("text", message.content) })
                            message.toolCalls.forEach { call -> content.add(jsonObject {
                                addProperty("type", "tool_use"); addProperty("id", call.id); addProperty("name", call.name)
                                add("input", JsonParser.parseString(call.arguments))
                            }) }
                            add("content", jsonArray(content))
                        } else add("content", encodeContent(format, message))
                    }
                }))
                if (tools.isNotEmpty()) add("tools", jsonArray(tools.map { tool -> jsonObject {
                    addProperty("name", tool.name); addProperty("description", tool.description); add("input_schema", tool.schema)
                } }))
            }
            ProviderFormat.GEMINI -> jsonObject {
                val system = messages.filter { it.role == "system" }.joinToString("\n") { it.content }
                if (system.isNotEmpty()) add("systemInstruction", jsonObject {
                    add("parts", jsonArray(listOf(jsonObject { addProperty("text", system) })))
                })
                add("contents", jsonArray(messages.filter { it.role != "system" }.map { message ->
                    jsonObject {
                        addProperty("role", if (message.role == "assistant") "model" else "user")
                        val parts = mutableListOf<JsonElement>()
                        if (message.role == "tool") parts.add(jsonObject { add("functionResponse", jsonObject {
                            addProperty("name", message.toolName); add("response", jsonObject { addProperty("result", message.content) })
                        }) }) else {
                            if (message.content.isNotBlank() || message.attachments.any { it.text != null }) parts.add(jsonObject { addProperty("text", textWithFiles(message)) })
                            message.attachments.filter { it.data != null }.forEach { attachment ->
                                parts.add(jsonObject { add("inlineData", jsonObject { addProperty("mimeType", attachment.mime); addProperty("data", attachment.data) }) })
                            }
                            message.toolCalls.forEach { call -> parts.add(jsonObject {
                                add("functionCall", jsonObject { addProperty("name", call.name); add("args", JsonParser.parseString(call.arguments)) })
                                call.thoughtSignature?.let { addProperty("thoughtSignature", it) }
                            }) }
                        }
                        add("parts", jsonArray(parts))
                    }
                }))
                if (tools.isNotEmpty()) add("tools", jsonArray(listOf(jsonObject {
                    add("functionDeclarations", jsonArray(tools.map { tool -> jsonObject {
                        addProperty("name", tool.name); addProperty("description", tool.description); add("parameters", tool.schema)
                    } }))
                })))
                if (effort.isNotBlank() || includeThoughts) {
                    add("generationConfig", jsonObject {
                        add("thinkingConfig", jsonObject {
                            if (effort.isNotBlank()) {
                                if (model.substringAfterLast('/').startsWith("gemini-3", ignoreCase = true)) {
                                    addProperty("thinkingLevel", effort.uppercase())
                                } else {
                                    val budget = when (effort) { "low" -> 512; "medium" -> 2048; else -> 8192 }
                                    addProperty("thinkingBudget", budget)
                                }
                            }
                            if (includeThoughts) addProperty("includeThoughts", true)
                        })
                    })
                }
            }
        }.apply {
            if (format == ProviderFormat.GEMINI) {
                if (options.temperature != null || options.maxOutputTokens != null) {
                    val generation = getAsJsonObject("generationConfig") ?: jsonObject {}.also { add("generationConfig", it) }
                    options.temperature?.let { generation.addProperty("temperature", it) }
                    options.maxOutputTokens?.let { generation.addProperty("maxOutputTokens", it) }
                }
            } else {
                options.temperature?.let { addProperty("temperature", it) }
                options.maxOutputTokens?.let { limit -> addProperty(when (format) {
                    ProviderFormat.OPENAI -> "max_completion_tokens"
                    ProviderFormat.RESPONSES -> "max_output_tokens"
                    else -> "max_tokens"
                }, limit) }
            }
        }
    }

    private fun textWithFiles(message: PromptMessage): String = buildString {
        append(message.content)
        for (attachment in message.attachments) {
            val text = attachment.text ?: continue
            append("\n\n--- Attached file: ").append(attachment.name.replace("\n", " ")).append(" ---\n")
            append(text)
            append("\n--- End of attached file ---")
        }
    }

    private fun encodeContent(format: ProviderFormat, message: PromptMessage): JsonElement {
        val text = textWithFiles(message)
        val media = message.attachments.filter { it.data != null }
        if (media.isEmpty()) return com.google.gson.JsonPrimitive(text)
        val parts = mutableListOf<JsonElement>()
        if (text.isNotBlank()) parts.add(jsonObject {
            addProperty("type", if (format == ProviderFormat.RESPONSES) "input_text" else "text")
            addProperty("text", text)
        })
        media.forEach { file ->
            val dataUrl = "data:${file.mime};base64,${file.data}"
            val part = when (format) {
                ProviderFormat.OPENAI -> when (file.kind) {
                    "image" -> jsonObject {
                        addProperty("type", "image_url"); add("image_url", jsonObject { addProperty("url", dataUrl) })
                    }
                    "audio" -> jsonObject {
                        addProperty("type", "input_audio"); add("input_audio", jsonObject {
                            addProperty("data", file.data)
                            addProperty("format", if (file.mime in listOf("audio/mpeg", "audio/mp3")) "mp3" else "wav")
                        })
                    }
                    "video" -> jsonObject {
                        addProperty("type", "video_url"); add("video_url", jsonObject { addProperty("url", dataUrl) })
                    }
                    "pdf" -> jsonObject {
                        addProperty("type", "file"); add("file", jsonObject { addProperty("filename", file.name); addProperty("file_data", dataUrl) })
                    }
                    else -> throw ProviderFailure(detail = "Unsupported attachment")
                }
                ProviderFormat.RESPONSES -> when (file.kind) {
                    "image" -> jsonObject { addProperty("type", "input_image"); addProperty("image_url", dataUrl); addProperty("detail", "auto") }
                    "pdf" -> jsonObject { addProperty("type", "input_file"); addProperty("filename", file.name); addProperty("file_data", dataUrl) }
                    else -> throw ProviderFailure(detail = "Unsupported attachment")
                }
                ProviderFormat.ANTHROPIC -> jsonObject {
                    addProperty("type", when (file.kind) {
                        "image" -> "image"; "pdf" -> "document"; else -> throw ProviderFailure(detail = "Unsupported attachment")
                    })
                    add("source", jsonObject { addProperty("type", "base64"); addProperty("media_type", file.mime); addProperty("data", file.data) })
                }
                ProviderFormat.GEMINI -> throw ProviderFailure(detail = "Incorrect attachment encoding")
            }
            parts.add(part)
        }
        return jsonArray(parts)
    }

    fun imageRequest(model: String, prompt: String, size: String): JsonObject = jsonObject {
        if (model.isNotBlank()) addProperty("model", model)
        addProperty("prompt", prompt)
        addProperty("n", 1)
        if (size.isNotBlank()) addProperty("size", size)
    }
}

class ProtocolStream(private val format: ProviderFormat) {
    private var hasText = false
    private var hasReasoning = false
    var completed = false
        private set
    var truncatedTools = false
        private set

    fun accept(payload: String, plainJson: Boolean = false): StreamUpdate {
        if (payload.trim() == "[DONE]") {
            completed = true
            return StreamUpdate()
        }
        val root = JsonParser.parseString(payload).obj() ?: throw ProviderFailure(detail = "Invalid response")
        val error = root.field("error").obj()
        if (error != null || root.str("type") == "error") {
            throw providerError(error ?: root)

        }
        val update = when (format) {
            ProviderFormat.OPENAI -> openAi(root, plainJson)
            ProviderFormat.RESPONSES -> responses(root, plainJson)
            ProviderFormat.ANTHROPIC -> anthropic(root, plainJson)
            ProviderFormat.GEMINI -> gemini(root, plainJson)
        }
        hasText = hasText || update.text.isNotEmpty()
        hasReasoning = hasReasoning || update.thinking.isNotEmpty()
        if (plainJson) completed = true
        return update
    }

    private fun openAi(root: JsonObject, plain: Boolean): StreamUpdate {
        val choice = root.field("choices").arr().firstOrNull().obj()
        val streamed = choice.field("delta").obj()
        val delta = if (plain) choice.field("message").obj() else streamed ?: choice.field("message").obj()
        val content = if (!plain && streamed == null && hasText) "" else
            delta.str("content") ?: delta.field("content").arr().joinToString("") { it.obj().str("text").orEmpty() }
        val reasoning = if (!plain && streamed == null && hasReasoning) "" else delta.str("reasoning_content") ?: delta.str("reasoning")
            ?: delta.field("reasoning_details").arr().joinToString("") { it.obj().str("text").orEmpty() }
        val finish = choice.str("finish_reason")
        if (finish != null) completed = true
        if (finish == "length") truncatedTools = true
        if (finish == "content_filter") throw ProviderFailure(detail = "Content filtered by provider")
        val usage = root.field("usage").obj()
        val calls = delta.field("tool_calls").arr().mapIndexedNotNull { index, item ->
            val call = item.obj()
            val function = call.field("function").obj()
            ToolDelta(call.long("index")?.toInt() ?: index, call.str("id"), function.str("name"), function.str("arguments"), plain || streamed == null)
        }
        return StreamUpdate(content, reasoning, TokenUsage(
            usage.long("prompt_tokens"), usage.long("completion_tokens"),
            usage.field("completion_tokens_details").obj().long("reasoning_tokens") ?: usage.long("reasoning_tokens"),
            usage.field("prompt_tokens_details").obj().long("cached_tokens")
                ?: usage.long("prompt_cache_hit_tokens") ?: usage.long("cached_tokens"),
        ), calls)
    }

    private fun responses(root: JsonObject, plain: Boolean): StreamUpdate {
        val type = root.str("type")
        val response = root.field("response").obj() ?: root
        if (type == "response.failed" || response.str("status") == "failed") {
            throw providerError(response.field("error").obj() ?: response)
        }
        var text = if (type in listOf("response.output_text.delta", "response.refusal.delta")) root.str("delta").orEmpty() else ""
        var thinking = if (type in listOf("response.reasoning_summary_text.delta", "response.reasoning_text.delta")) root.str("delta").orEmpty() else ""
        if (plain || type == "response.completed" || type == "response.incomplete") {
            completed = true
            if (type == "response.incomplete" || response.str("status") == "incomplete") truncatedTools = true
            if (!hasText) text = response.field("output").arr().joinToString("") { item ->
                item.obj().field("content").arr().joinToString("") { part ->
                    part.obj().str("text") ?: part.obj().str("refusal") ?: ""
                }
            }.ifEmpty { response.str("output_text").orEmpty() }
            if (!hasReasoning) thinking = response.field("output").arr().filter { it.obj().str("type") == "reasoning" }
                .joinToString("") { item -> item.obj().field("summary").arr().joinToString("") { it.obj().str("text").orEmpty() } }
        }
        val calls = mutableListOf<ToolDelta>()
        val index = root.long("output_index")?.toInt() ?: 0
        val item = root.field("item").obj()
        if (type in listOf("response.output_item.added", "response.output_item.done") && item.str("type") == "function_call") {
            calls.add(ToolDelta(index, item.str("call_id"), item.str("name"), item.str("arguments"), type == "response.output_item.done"))
        } else if (type == "response.function_call_arguments.delta") {
            calls.add(ToolDelta(index, arguments = root.str("delta")))
        } else if (type == "response.function_call_arguments.done") {
            calls.add(ToolDelta(index, arguments = root.str("arguments"), snapshot = true))
        }
        if (plain || type == "response.completed" || type == "response.incomplete") {
            response.field("output").arr().forEachIndexed { i, output ->
                val row = output.obj()
                if (row.str("type") == "function_call") calls.add(ToolDelta(i, row.str("call_id"), row.str("name"), row.str("arguments"), true))
            }
        }
        val usage = response.field("usage").obj()
        return StreamUpdate(text, thinking, TokenUsage(usage.long("input_tokens"), usage.long("output_tokens"),
            usage.field("output_tokens_details").obj().long("reasoning_tokens"),
            usage.field("input_tokens_details").obj().long("cached_tokens") ?: usage.long("cached_tokens")), calls)
    }

    private fun anthropic(root: JsonObject, plain: Boolean): StreamUpdate {
        val type = root.str("type")
        val blocks = if (plain) root.field("content").arr() else listOfNotNull(root.field("content_block"), root.field("delta"))
        val text = blocks.filter { it.obj().str("type") in listOf("text", "text_delta") }
            .joinToString("") { it.obj().str("text").orEmpty() }
        val thinking = blocks.filter { it.obj().str("type") in listOf("thinking", "thinking_delta") }
            .joinToString("") { it.obj().str("thinking").orEmpty() }
        if (type == "message_stop") completed = true
        if (root.field("delta").obj().str("stop_reason") == "max_tokens" || root.str("stop_reason") == "max_tokens") truncatedTools = true
        val usage = root.field("usage").obj() ?: root.field("message").obj().field("usage").obj()
        val input = usage.long("input_tokens")?.let { it + (usage.long("cache_read_input_tokens") ?: 0) + (usage.long("cache_creation_input_tokens") ?: 0) }
        val calls = mutableListOf<ToolDelta>()
        blocks.forEachIndexed { i, item ->
            val row = item.obj()
            val index = root.long("index")?.toInt() ?: i
            when (row.str("type")) {
                "tool_use" -> calls.add(ToolDelta(index, row.str("id"), row.str("name"),
                    row.field("input").obj()?.takeIf { it.size() > 0 || plain }?.toString(), plain))
                "input_json_delta" -> calls.add(ToolDelta(index, arguments = row.str("partial_json")))
            }
        }
        return StreamUpdate(text, thinking, TokenUsage(input, usage.long("output_tokens"),
            usage.field("output_tokens_details").obj().long("thinking_tokens"), usage.long("cache_read_input_tokens")), calls)
    }

    private fun providerError(error: JsonObject): ProviderFailure {
        val codes = listOf(error.str("type"), error.str("code"), error.str("status"))
        val status = (error.long("code") ?: error.long("status"))?.toInt() ?: when {
            codes.any { it in listOf("rate_limit_error", "rate_limit_exceeded", "insufficient_quota", "RESOURCE_EXHAUSTED") } -> 429
            codes.any { it in listOf("overloaded_error", "server_error", "UNAVAILABLE", "no_available_workers") } -> 503
            else -> null
        }
        return ProviderFailure(status, error.str("message").orEmpty())
    }

    private fun gemini(root: JsonObject, plain: Boolean): StreamUpdate {
        root.field("promptFeedback").obj().str("blockReason")?.let { throw ProviderFailure(detail = "Prompt blocked: $it") }
        val candidate = root.field("candidates").arr().firstOrNull().obj()
        candidate.str("finishReason")?.let {
            completed = true
            if (it == "MAX_TOKENS") truncatedTools = true
            if (it in listOf("SAFETY", "BLOCKLIST", "PROHIBITED_CONTENT")) throw ProviderFailure(detail = "Content filtered by provider")
        }
        val parts = candidate.field("content").obj().field("parts").arr()
        val text = parts.filter { it.obj().bool("thought") != true }.joinToString("") { it.obj().str("text").orEmpty() }
        val thinking = parts.filter { it.obj().bool("thought") == true }.joinToString("") { it.obj().str("text").orEmpty() }
        val usage = root.field("usageMetadata").obj()
        val calls = parts.mapIndexedNotNull { i, item ->
            val call = item.obj().field("functionCall").obj() ?: return@mapIndexedNotNull null
            ToolDelta(i, call.str("id"), call.str("name"), call.field("args").obj()?.toString() ?: "{}", true,
                item.obj().str("thoughtSignature"))
        }
        return StreamUpdate(text, thinking, TokenUsage(usage.long("promptTokenCount"), usage.long("candidatesTokenCount"),
            usage.long("thoughtsTokenCount"), usage.long("cachedContentTokenCount")), calls)
    }
}
