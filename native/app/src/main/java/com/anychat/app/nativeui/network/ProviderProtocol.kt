package com.anychat.app.nativeui.network

import com.anychat.app.nativeui.data.ProviderFormat
import com.anychat.app.nativeui.data.ProviderConfig
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
    val reasoningEfforts: List<String> = emptyList(),
    val inputModalities: Set<String>? = null,
    val modalityHints: Set<String> = emptySet(),
    val imageGeneration: Boolean? = null,
    val chatSupported: Boolean? = null,
    val videoGeneration: Boolean? = null,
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
data class ModelToolCall(val id: String, val name: String, val arguments: String, val thoughtSignature: String? = null, val syntheticId: Boolean = false)
data class ToolDelta(val index: Int, val id: String? = null, val name: String? = null, val arguments: String? = null, val snapshot: Boolean = false, val thoughtSignature: String? = null)

data class PromptMessage(
    val role: String,
    val content: String,
    val attachments: List<PromptAttachment> = emptyList(),
    val toolCalls: List<ModelToolCall> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
    val reasoning: String? = null,
    val replay: List<ReplayItem> = emptyList(),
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
    val replay: List<ReplayItem> = emptyList(),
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

private val reasoningFamilyPattern = Regex("(?i)(reasoner|thinking|qwen[34]|qwen-[34]|gpt-5|deepseek-(r1|v4|flash)|-r1|qwq|glm-4[.][567]|gemini-(2[.]5|3)|(^|[/ -])o[134](-|$))")
private val adaptiveClaude = Regex("(?i)claude[-.](?:(?:opus|sonnet|haiku|fable|mythos)[-.])?(?:4[-.][6-9]|[5-9])(?:[-.]|$)")
private val legacyThinkingClaude = Regex("(?i)claude[-.](?:3[-.]7|(?:opus|sonnet)[-.]4|haiku[-.]4[-.]5)(?:[-.]|$)")
private fun usesAdaptiveThinking(model: String) = adaptiveClaude.containsMatchIn(model) || model.contains("claude-mythos-preview", true)
internal fun isReasoningFamily(model: String): Boolean = reasoningFamilyPattern.containsMatchIn(model) || usesAdaptiveThinking(model) || legacyThinkingClaude.containsMatchIn(model)

internal fun reasoningLevels(provider: ProviderConfig): List<String> {
    if (provider.reasoningSupported == false || provider.model.isBlank()) return emptyList()
    val declared = provider.reasoningLevels.split(',').filter { it.matches(Regex("[a-z][a-z0-9_-]{0,23}")) }.distinct()
    if (declared.isNotEmpty()) return declared
    val family = provider.model.lowercase().substringAfterLast('/')
    val host = provider.baseUrl.toHttpUrlOrNull()?.host.orEmpty()
    return when (provider.wireFormat) {
        ProviderFormat.GEMINI -> when {
            family.contains("image") || family.contains("audio") || family.contains("tts") -> emptyList()
            family.startsWith("gemini-3-pro") -> listOf("low", "high")
            isReasoningFamily(family) || provider.reasoningSupported == true -> listOf("low", "medium", "high")
            else -> emptyList()
        }
        ProviderFormat.OPENAI, ProviderFormat.RESPONSES -> when {
            host == "api.deepseek.com" && family.contains("deepseek") -> listOf("none", "low", "high", "max")
            provider.reasoningSupported == true || isReasoningFamily(family) || host.isNotEmpty() && host != "api.openai.com" -> listOf("low", "medium", "high")
            else -> emptyList()
        }
        ProviderFormat.ANTHROPIC -> when {
            usesAdaptiveThinking(family) -> listOf("low", "medium", "high") +
                if (Regex("(?i)claude[-.](?:opus|sonnet)[-.]4[-.]6(?:[-.]|$)").containsMatchIn(family) || family.contains("mythos-preview")) listOf("max") else listOf("xhigh", "max")
            legacyThinkingClaude.containsMatchIn(family) || provider.reasoningSupported == true -> listOf("none", "low", "medium", "high")
            else -> emptyList()
        }
    }
}

private fun normalizedModality(raw: String): String? = when (raw.trim().lowercase()) {
    "text", "text_input", "text_output" -> "text"
    "image", "vision", "image_input", "image_output" -> "image"
    "audio", "audio_input", "audio_output", "speech" -> "audio"
    "video", "video_input", "video_output" -> "video"
    "pdf", "document", "file", "pdf_input" -> "pdf"
    "embedding", "embeddings" -> "embedding"
    else -> null
}

private fun groupToolMessages(messages: List<PromptMessage>): List<List<PromptMessage>> {
    val groups = arrayListOf<MutableList<PromptMessage>>()
    for (message in messages) {
        if (message.role == "tool" && groups.lastOrNull()?.firstOrNull()?.role == "tool") groups.last().add(message)
        else groups.add(arrayListOf(message))
    }
    return groups
}

private fun providerHasId(call: ModelToolCall): Boolean = !call.syntheticId && !Regex("call_[a-fA-F0-9-]{36}").matches(call.id)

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
            val options = row.field("reasoning_options").arr()
            val declaredLevels = declarations.flatMap { it.obj().field("supported_efforts").arr() } + row.field("reasoning_efforts").arr() +
                options.filter { it.obj().str("type") == "effort" }.flatMap { it.obj().field("values").arr() }
            val levels = declaredLevels.mapNotNull { value -> (value.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                ?: value.obj().str("value") ?: value.obj().str("id"))?.trim()?.lowercase()
                ?.takeIf { it.matches(Regex("[a-z][a-z0-9_-]{0,23}")) } }.distinct()
            val reasoningSupport: Boolean? = when {
                true in reasoningHints || levels.isNotEmpty() -> true
                false in reasoningHints -> false
                "reasoning" in parameters || "reasoning_effort" in parameters || options.any { it.obj().str("type") in setOf("toggle", "effort") } ||
                    row.field("capabilities").arr().any { it.isJsonPrimitive && it.asString == "reasoning" } -> true
                else -> true.takeIf { isReasoningFamily(id) }
            }
            val limits = row.field("limits").obj()
            fun positive(value: JsonElement?): Long? = value?.takeIf { it.isJsonPrimitive && (it.asJsonPrimitive.isNumber || it.asJsonPrimitive.isString) }
                ?.asString?.trim()?.let { raw -> raw.toLongOrNull() ?: runCatching { raw.toBigDecimal().longValueExact() }.getOrNull() }?.takeIf { it > 0 }
            val contextLimit = listOf(row.field("context_length"), row.field("context_window"), row.field("max_context_length"),
                row.field("contextLength"), row.field("inputTokenLimit"), row.field("max_input_tokens"), row.field("context_size"),
                capabilities.field("context_length"), limits.field("context_window"), limits.field("input_tokens"))
                .firstNotNullOfOrNull(::positive)
            val architecture = row.field("architecture").obj()
            val modalities = row.field("modalities").obj()
            fun modalityList(value: JsonElement?): Set<String>? = value?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull {
                it.takeIf { item -> item.isJsonPrimitive && item.asJsonPrimitive.isString }?.asString?.lowercase()?.let(::normalizedModality)
            }?.toSet()
            val inputs = listOf(row.field("input_modalities"), modalities.field("input"), architecture.field("input_modalities"), capabilities.field("input"))
                .firstNotNullOfOrNull(::modalityList)
                ?: architecture.str("modality")?.takeIf { "->" in it }?.substringBefore("->")?.split('+', ',')?.mapNotNull(::normalizedModality)?.toSet()
            val outputs = listOf(row.field("output_modalities"), modalities.field("output"), architecture.field("output_modalities"), capabilities.field("output"))
                .firstNotNullOfOrNull(::modalityList)
                ?: architecture.str("modality")?.takeIf { "->" in it }?.substringAfter("->")?.split('+', ',')?.mapNotNull(::normalizedModality)?.toSet()
            val hints = buildSet {
                addAll(inputs.orEmpty())
                addAll(modalityList(row.field("modalities")).orEmpty())
                addAll(modalityList(row.field("capabilities")).orEmpty())
                for ((kind, flags) in mapOf("image" to listOf("vision", "image", "supports_vision", "image_input", "supports_image_input"),
                    "audio" to listOf("audio", "audio_input", "supports_audio"), "video" to listOf("video", "video_input", "supports_video"),
                    "pdf" to listOf("pdf", "pdf_input", "supports_pdf"))) {
                    if (flags.any { row.bool(it) == true || capabilities.bool(it) == true }) add(kind)
                }
            }
            val lower = id.lowercase()
            val knownImage = Regex("(^|[/_-])(gpt-image|dall-e|imagen|flux|stable-diffusion|sdxl|nano-banana)([-/. _]|$)").containsMatchIn(lower) ||
                lower.contains("gemini") && (lower.contains("-image") || lower.contains("nano-banana"))
            val imageGeneration = listOf(row.bool("image_generation"), row.bool("supports_image_generation"), capabilities.bool("image_generation"), capabilities.bool("image_output"))
                .let { flags -> when { false in flags -> false; true in flags -> true; outputs != null -> "image" in outputs; knownImage -> true; else -> null } }
            val knownVideo = Regex("(^|[/_-])(grok-imagine-video|sora|veo|video|kling|runway)([-/. _]|$)").containsMatchIn(lower)
            val videoGeneration = listOf(row.bool("video_generation"), row.bool("supports_video_generation"), capabilities.bool("video_generation"), capabilities.bool("video_output"))
                .let { flags -> when { false in flags -> false; true in flags -> true; outputs != null -> "video" in outputs; knownVideo -> true; else -> null } }
            val knownOther = Regex("(^|[/_-])(embedding|embed|rerank|whisper|tts|text-embedding)([-/. _]|$)").containsMatchIn(lower)
            val chatSupported = when { outputs != null -> "text" in outputs; row.str("type") in setOf("embedding", "rerank", "image", "audio", "video") -> false
                knownOther || knownImage || knownVideo -> false; row.str("type") == "chat" -> true; else -> null }
            CatalogModel(id, row.str("display_name") ?: row.str("displayName") ?: id, reasoningSupport == true, tools, reasoningSupport, contextLimit,
                levels, inputs, hints, imageGeneration, chatSupported, videoGeneration)
        }.distinctBy { it.id }
    }

    fun chatRequest(format: ProviderFormat, model: String, messages: List<PromptMessage>, effort: String, includeUsage: Boolean, includeThoughts: Boolean = false, tools: List<ToolDefinition> = emptyList(), options: GenerationOptions = GenerationOptions()): JsonObject {
        val encoded by lazy {
            jsonArray(messages.map { message ->
                jsonObject {
                    addProperty("role", message.role); add("content", encodeContent(format, message))
                    if (format == ProviderFormat.OPENAI && message.role == "assistant" && tools.isNotEmpty() && model.contains("deepseek", true)) {
                        addProperty("reasoning_content", message.reasoning.orEmpty())
                    }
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
                        val replay = if (message.role == "assistant") message.replay.mapNotNull { validatedReplay(format, it) }.sortedBy { it.index } else emptyList()
                        val replayedText = replay.filter { it.payload.str("type") == "message" }.joinToString("") { item ->
                            item.payload.field("content").arr().joinToString("") { part -> part.obj().str("text") ?: part.obj().str("refusal").orEmpty() }
                        }
                        val matches = replayedText.isNotEmpty() && replayedText == message.content
                        addAll(replay.filter { it.payload.str("type") == "reasoning" || matches }.map { it.payload })
                        if (!matches && (message.content.isNotBlank() || message.attachments.isNotEmpty() || message.toolCalls.isEmpty() && replay.isEmpty())) {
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
                val limit = options.maxOutputTokens ?: 8192
                addProperty("max_tokens", limit)
                addProperty("stream", true)
                if (effort.isNotBlank()) {
                    if (usesAdaptiveThinking(model)) {
                        if (effort != "none") {
                            add("thinking", jsonObject { addProperty("type", "adaptive") })
                            val level = when (effort) { "minimal" -> "low"; "ultra" -> "max"; else -> effort }
                            add("output_config", jsonObject { addProperty("effort", level) })
                        }
                    } else if (effort == "none") add("thinking", jsonObject { addProperty("type", "disabled") })
                    else {
                        if (limit <= 1024) throw ProviderFailure(detail = "Extended thinking needs more than 1024 output tokens")
                        val budget = when (effort) { "minimal", "low" -> 1024; "medium" -> 2048; "high" -> 4096; else -> 8192 }
                        add("thinking", jsonObject { addProperty("type", "enabled"); addProperty("budget_tokens", minOf(budget, limit - 1)) })
                    }
                }
                val system = messages.filter { it.role == "system" }.joinToString("\n") { it.content }
                if (system.isNotEmpty()) addProperty("system", system)
                add("messages", jsonArray(groupToolMessages(messages.filter { it.role != "system" }).map { group ->
                    val message = group.first()
                    jsonObject {
                        addProperty("role", if (message.role == "assistant") "assistant" else "user")
                        if (message.role == "tool") add("content", jsonArray(group.map { result -> jsonObject {
                            addProperty("type", "tool_result"); addProperty("tool_use_id", result.toolCallId); addProperty("content", result.content)
                        } })) else if (message.role == "assistant" && (message.toolCalls.isNotEmpty() || message.replay.isNotEmpty())) {
                            val content = mutableListOf<JsonElement>()
                            content.addAll(message.replay.mapNotNull { validatedReplay(format, it) }.sortedBy { it.index }.map { it.payload })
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
                val callIds = messages.flatMap { it.toolCalls }.filter(::providerHasId).mapTo(hashSetOf()) { it.id }
                add("contents", jsonArray(groupToolMessages(messages.filter { it.role != "system" }).map { group ->
                    val message = group.first()
                    jsonObject {
                        addProperty("role", if (message.role == "assistant") "model" else "user")
                        val parts = mutableListOf<JsonElement>()
                        if (message.role == "tool") group.forEach { result -> parts.add(jsonObject { add("functionResponse", jsonObject {
                            result.toolCallId?.takeIf { it in callIds }?.let { addProperty("id", it) }
                            addProperty("name", result.toolName); add("response", jsonObject { addProperty("result", result.content) })
                        }) }) } else {
                            if (message.content.isNotBlank() || message.attachments.any { it.text != null }) parts.add(jsonObject { addProperty("text", textWithFiles(message)) })
                            message.attachments.filter { it.data != null }.forEach { attachment ->
                                parts.add(jsonObject { add("inlineData", jsonObject { addProperty("mimeType", attachment.mime); addProperty("data", attachment.data) }) })
                            }
                            message.toolCalls.forEach { call -> parts.add(jsonObject {
                                add("functionCall", jsonObject { if (providerHasId(call)) addProperty("id", call.id); addProperty("name", call.name); add("args", JsonParser.parseString(call.arguments)) })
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
                                    addProperty("thinkingLevel", when (effort) { "none", "minimal" -> "MINIMAL"; "max", "ultra" -> "XHIGH"; else -> effort.uppercase() })
                                } else {
                                    val budget = when (effort) { "none" -> 0; "minimal" -> 128; "low" -> 512; "medium" -> 2048; "xhigh", "max", "ultra" -> 24576; else -> 8192 }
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
                if (format != ProviderFormat.ANTHROPIC || !usesAdaptiveThinking(model) && (effort.isBlank() || effort == "none")) {
                    options.temperature?.let { addProperty("temperature", it) }
                }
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

    fun imageRequest(model: String, prompt: String, size: String): JsonObject = imageRequest(model, prompt, decodePhotoOptions(size))

    internal fun imageRequest(model: String, prompt: String, options: PhotoOptions): JsonObject = jsonObject {
        if (model.isNotBlank()) addProperty("model", model)
        addProperty("prompt", prompt)
        addProperty("n", 1)
        if (isGrokImageModel(model)) {
            if (options.aspect.isNotBlank() && options.aspect != "auto") addProperty("aspect_ratio", options.aspect)
            if (options.resolution.isNotBlank() && options.resolution != "auto") addProperty("resolution", options.resolution)
            if (options.quality.isNotBlank() && options.quality != "auto") addProperty("quality", options.quality)
        } else {
            if (options.size.isNotBlank() && options.size != "auto") addProperty("size", options.size)
            if (options.quality.isNotBlank() && options.quality != "auto") addProperty("quality", options.quality)
        }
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
            if (!hasText) text = response.field("output").arr().filter { it.obj().str("type") in listOf(null, "message") }.joinToString("") { item ->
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
        val replay = if (plain || type == "response.completed" || type == "response.incomplete") {
            response.field("output").arr().mapIndexedNotNull { i, output -> output.obj()?.let { validatedReplay(format, ReplayItem(i, it)) } }
        } else if (type == "response.output_item.done" && item != null) listOfNotNull(validatedReplay(format, ReplayItem(index, item))) else emptyList()
        val usage = response.field("usage").obj()
        return StreamUpdate(text, thinking, TokenUsage(usage.long("input_tokens"), usage.long("output_tokens"),
            usage.field("output_tokens_details").obj().long("reasoning_tokens"),
            usage.field("input_tokens_details").obj().long("cached_tokens") ?: usage.long("cached_tokens")), calls, replay)
    }

    private val anthropicReasoning = AnthropicReplayCollector()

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
        val replay = if (plain) blocks.mapIndexedNotNull { i, block -> block.obj()?.let { validatedReplay(format, ReplayItem(i, it)) } }
            else anthropicReasoning.accept(root)
        return StreamUpdate(text, thinking, TokenUsage(input, usage.long("output_tokens"),
            usage.field("output_tokens_details").obj().long("thinking_tokens"), usage.long("cache_read_input_tokens")), calls, replay)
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

    private var nextGeminiIndex = 0
    private val geminiIds = hashMapOf<String, Int>()
    private val geminiFingerprints = mutableListOf<Pair<String, Int>>()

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
        val seen = hashSetOf<Int>()
        val terminal = candidate.str("finishReason") != null
        val calls = parts.mapNotNull { item ->
            val call = item.obj().field("functionCall").obj() ?: return@mapNotNull null
            val id = call.str("id")
            val name = call.str("name")
            val args = call.field("args").obj()?.toString() ?: "{}"
            val signature = item.obj().str("thoughtSignature")
            val fingerprint = "$name:$args:${signature.orEmpty()}"
            val prior = id?.let(geminiIds::get) ?: if (terminal) geminiFingerprints.firstOrNull { it.first == fingerprint && it.second !in seen }?.second else null
            val index = prior ?: run {
                val fresh = nextGeminiIndex++
                if (id != null) geminiIds[id] = fresh
                geminiFingerprints.add(fingerprint to fresh)
                fresh
            }
            seen.add(index)
            ToolDelta(index, id, name, args, true, signature)
        }
        return StreamUpdate(text, thinking, TokenUsage(usage.long("promptTokenCount"), usage.long("candidatesTokenCount"),
            usage.long("thoughtsTokenCount"), usage.long("cachedContentTokenCount")), calls)
    }
}
