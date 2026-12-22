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
)

data class PromptMessage(val role: String, val content: String)
data class TokenUsage(
    val input: Long? = null,
    val output: Long? = null,
    val reasoning: Long? = null,
    val cached: Long? = null,
) {
    fun merge(next: TokenUsage) = TokenUsage(
        next.input ?: input, next.output ?: output, next.reasoning ?: reasoning, next.cached ?: cached,
    )
}

data class StreamUpdate(
    val text: String = "",
    val thinking: String = "",
    val usage: TokenUsage = TokenUsage(),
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
            val toolHints = listOf(row.bool("tool_call"), row.bool("supports_tool_calls"), capabilities.bool("tool_use"), capabilities.bool("tools"))
            val tools = when {
                false in toolHints -> false
                true in toolHints -> true
                else -> null
            }
            val reasoningHints = listOf(row.bool("reasoning"), row.bool("supports_reasoning"), capabilities.bool("reasoning"))
            val levels = row.field("reasoning").obj().field("supported_efforts").arr()
            val reasoning = when {
                false in reasoningHints -> false
                true in reasoningHints || levels.isNotEmpty() || row.field("reasoning_efforts").arr().isNotEmpty() -> true
                else -> Regex("(?i)(reasoner|thinking|qwen[34]|qwen-[34]|gpt-5|(^|[/ -])o[134](-|$))").containsMatchIn(id)
            }
            CatalogModel(id, row.str("display_name") ?: row.str("displayName") ?: id, reasoning, tools)
        }.distinctBy { it.id }
    }

    fun chatRequest(format: ProviderFormat, model: String, messages: List<PromptMessage>, effort: String, includeUsage: Boolean): JsonObject {
        val encoded = jsonArray(messages.map { message ->
            jsonObject { addProperty("role", message.role); addProperty("content", message.content) }
        })
        return when (format) {
            ProviderFormat.OPENAI -> jsonObject {
                addProperty("model", model)
                add("messages", encoded)
                addProperty("stream", true)
                if (includeUsage) add("stream_options", jsonObject { addProperty("include_usage", true) })
                if (effort.isNotBlank()) addProperty("reasoning_effort", effort)
            }
            ProviderFormat.RESPONSES -> jsonObject {
                addProperty("model", model)
                add("input", encoded)
                addProperty("stream", true)
                addProperty("store", false)
                if (effort.isNotBlank()) add("reasoning", jsonObject { addProperty("effort", effort) })
            }
            ProviderFormat.ANTHROPIC -> jsonObject {
                addProperty("model", model)
                addProperty("max_tokens", 8192)
                addProperty("stream", true)
                val system = messages.filter { it.role == "system" }.joinToString("\n") { it.content }
                if (system.isNotEmpty()) addProperty("system", system)
                add("messages", jsonArray(messages.filter { it.role != "system" }.map { message ->
                    jsonObject { addProperty("role", message.role); addProperty("content", message.content) }
                }))
            }
            ProviderFormat.GEMINI -> jsonObject {
                val system = messages.filter { it.role == "system" }.joinToString("\n") { it.content }
                if (system.isNotEmpty()) add("systemInstruction", jsonObject {
                    add("parts", jsonArray(listOf(jsonObject { addProperty("text", system) })))
                })
                add("contents", jsonArray(messages.filter { it.role != "system" }.map { message ->
                    jsonObject {
                        addProperty("role", if (message.role == "assistant") "model" else "user")
                        add("parts", jsonArray(listOf(jsonObject { addProperty("text", message.content) })))
                    }
                }))
            }
        }
    }

    fun imageRequest(model: String, prompt: String, size: String): JsonObject = jsonObject {
        addProperty("model", model)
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

    fun accept(payload: String, plainJson: Boolean = false): StreamUpdate {
        if (payload.trim() == "[DONE]") {
            completed = true
            return StreamUpdate()
        }
        val root = JsonParser.parseString(payload).obj() ?: throw ProviderFailure(detail = "Invalid response")
        val error = root.field("error").obj()
        if (error != null || root.str("type") == "error") {
            val type = error.str("type") ?: root.str("type")
            val code = error.long("code")?.toInt() ?: when (type) {
                "rate_limit_error" -> 429
                "overloaded_error" -> 503
                else -> null
            }
            throw ProviderFailure(code, error.str("message") ?: root.str("message") ?: "")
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
        val delta = choice.field(if (plain) "message" else "delta").obj() ?: choice.field("message").obj()
        val content = delta.str("content") ?: delta.field("content").arr().joinToString("") { it.obj().str("text").orEmpty() }
        val reasoning = delta.str("reasoning_content") ?: delta.str("reasoning")
            ?: delta.field("reasoning_details").arr().joinToString("") { it.obj().str("text").orEmpty() }
        val finish = choice.str("finish_reason")
        if (finish != null) completed = true
        if (finish == "content_filter") throw ProviderFailure(detail = "Content filtered by provider")
        val usage = root.field("usage").obj()
        return StreamUpdate(content, reasoning, TokenUsage(
            usage.long("prompt_tokens"), usage.long("completion_tokens"),
            usage.field("completion_tokens_details").obj().long("reasoning_tokens"),
            usage.field("prompt_tokens_details").obj().long("cached_tokens")
                ?: usage.long("prompt_cache_hit_tokens") ?: usage.long("cached_tokens"),
        ))
    }

    private fun responses(root: JsonObject, plain: Boolean): StreamUpdate {
        val type = root.str("type")
        val response = root.field("response").obj() ?: root
        if (type == "response.failed" || response.str("status") == "failed") {
            throw ProviderFailure(detail = response.field("error").obj().str("message").orEmpty())
        }
        var text = if (type in listOf("response.output_text.delta", "response.refusal.delta")) root.str("delta").orEmpty() else ""
        var thinking = if (type in listOf("response.reasoning_summary_text.delta", "response.reasoning_text.delta")) root.str("delta").orEmpty() else ""
        if (plain || type == "response.completed" || type == "response.incomplete") {
            completed = true
            if (!hasText) text = response.field("output").arr().joinToString("") { item ->
                item.obj().field("content").arr().joinToString("") { part ->
                    part.obj().str("text") ?: part.obj().str("refusal") ?: ""
                }
            }.ifEmpty { response.str("output_text").orEmpty() }
            if (!hasReasoning) thinking = response.field("output").arr().filter { it.obj().str("type") == "reasoning" }
                .joinToString("") { item -> item.obj().field("summary").arr().joinToString("") { it.obj().str("text").orEmpty() } }
        }
        val usage = response.field("usage").obj()
        return StreamUpdate(text, thinking, TokenUsage(usage.long("input_tokens"), usage.long("output_tokens"),
            usage.field("output_tokens_details").obj().long("reasoning_tokens"),
            usage.field("input_tokens_details").obj().long("cached_tokens") ?: usage.long("cached_tokens")))
    }

    private fun anthropic(root: JsonObject, plain: Boolean): StreamUpdate {
        val type = root.str("type")
        val blocks = if (plain) root.field("content").arr() else listOfNotNull(root.field("content_block"), root.field("delta"))
        val text = blocks.filter { it.obj().str("type") in listOf("text", "text_delta") }
            .joinToString("") { it.obj().str("text").orEmpty() }
        val thinking = blocks.filter { it.obj().str("type") in listOf("thinking", "thinking_delta") }
            .joinToString("") { it.obj().str("thinking").orEmpty() }
        if (type == "message_stop") completed = true
        val usage = root.field("usage").obj() ?: root.field("message").obj().field("usage").obj()
        val input = usage.long("input_tokens")?.let { it + (usage.long("cache_read_input_tokens") ?: 0) + (usage.long("cache_creation_input_tokens") ?: 0) }
        return StreamUpdate(text, thinking, TokenUsage(input, usage.long("output_tokens"),
            usage.field("output_tokens_details").obj().long("thinking_tokens"), usage.long("cache_read_input_tokens")))
    }

    private fun gemini(root: JsonObject, plain: Boolean): StreamUpdate {
        root.field("promptFeedback").obj().str("blockReason")?.let { throw ProviderFailure(detail = "Prompt blocked: $it") }
        val candidate = root.field("candidates").arr().firstOrNull().obj()
        candidate.str("finishReason")?.let {
            completed = true
            if (it in listOf("SAFETY", "BLOCKLIST", "PROHIBITED_CONTENT")) throw ProviderFailure(detail = "Content filtered by provider")
        }
        val parts = candidate.field("content").obj().field("parts").arr()
        val text = parts.filter { it.obj().bool("thought") != true }.joinToString("") { it.obj().str("text").orEmpty() }
        val thinking = parts.filter { it.obj().bool("thought") == true }.joinToString("") { it.obj().str("text").orEmpty() }
        val usage = root.field("usageMetadata").obj()
        return StreamUpdate(text, thinking, TokenUsage(usage.long("promptTokenCount"), usage.long("candidatesTokenCount"),
            usage.long("thoughtsTokenCount"), usage.long("cachedContentTokenCount")))
    }
}
