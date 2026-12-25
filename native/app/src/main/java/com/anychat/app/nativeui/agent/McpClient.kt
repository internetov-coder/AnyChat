package com.anychat.app.nativeui.agent

import com.anychat.app.nativeui.network.*
import com.google.gson.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID

data class McpTool(val name: String, val description: String, val schema: JsonObject)

internal interface McpConnection {
    val serverInstructions: String? get() = null
    suspend fun connect(): List<McpTool>
    suspend fun invoke(name: String, arguments: JsonObject): String
    fun close()
}

internal class McpClient(
    private val server: McpServer,
    private val key: String,
    private val http: AgentHttp,
    private val onServerRequest: (suspend (String, JsonObject?) -> JsonObject?)? = null,
) : McpConnection {
    private val endpoint = server.url.toHttpUrlOrNull()?.takeIf {
        it.username.isEmpty() && it.password.isEmpty() && it.fragment == null &&
            (it.isHttps || it.host in setOf("127.0.0.1", "localhost", "::1"))
    } ?: error("Invalid MCP endpoint")
    private val legacy = if (server.transport == "sse") LegacySseTransport(endpoint, key, http, onServerRequest) else null
    private var session: String? = null
    private var protocol: String? = null
    override var serverInstructions: String? = null
        private set

    override suspend fun connect(): List<McpTool> {
        legacy?.open()
        val initialized = rpc("initialize", jsonObject {
            addProperty("protocolVersion", if (legacy != null) "2024-11-05" else "2025-06-18")
            add("capabilities", JsonObject())
            add("clientInfo", jsonObject { addProperty("name", "AnyChat"); addProperty("version", "1.0") })
        })
        protocol = initialized.str("protocolVersion")?.takeIf {
            it in setOf("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05")
        } ?: error("Unsupported MCP protocol")
        serverInstructions = initialized.str("instructions")?.trim()?.takeIf { it.isNotEmpty() }?.take(6000)
        notifyInitialized()
        val tools = mutableListOf<McpTool>()
        var cursor: String? = null
        repeat(3) {
            val result = rpc("tools/list", jsonObject { cursor?.let { addProperty("cursor", it) } })
            for (item in result.field("tools").arr()) {
                val row = item.obj()
                val name = row.str("name")?.takeIf { it.length in 1..128 } ?: continue
                val schema = row.field("inputSchema").obj()?.takeIf { it.str("type") == "object" && it.toString().length <= 16_000 } ?: continue
                tools.add(McpTool(name, row.str("description").orEmpty().take(600), schema))
                if (tools.size >= 32) return tools
            }
            cursor = result.str("nextCursor")
            if (cursor == null) return tools
        }
        return tools
    }

    override suspend fun invoke(name: String, arguments: JsonObject): String {
        val response = rpc("tools/call", jsonObject { addProperty("name", name); add("arguments", arguments) })
        return response.toString().take(32_000)
    }

    private suspend fun notifyInitialized() {
        val notification = jsonObject { addProperty("jsonrpc", "2.0"); addProperty("method", "notifications/initialized") }
        if (legacy != null) legacy.send(notification, null) else http.execute(request(notification))
    }

    private suspend fun rpc(method: String, parameters: JsonObject): JsonObject {
        val id = UUID.randomUUID().toString()
        val body = jsonObject {
            addProperty("jsonrpc", "2.0"); addProperty("id", id); addProperty("method", method); add("params", parameters)
        }
        val payload = if (legacy != null) legacy.send(body, id) else {
            val result = http.execute(request(body), id) { event ->
                val method = event.get("method")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                val params = event.get("params")?.takeIf { it.isJsonObject }?.asJsonObject
                if (method == null) null else kotlinx.coroutines.runBlocking {
                    kotlinx.coroutines.withTimeoutOrNull(120_000) { onServerRequest?.invoke(method, params) }
                }
            }
            result.sessionId?.let { session = it.take(512) }
            result.json
        } ?: error("Missing MCP response")
        require(payload.str("jsonrpc") == "2.0" && payload.str("id") == id)
        if (payload.field("error") != null) error("MCP method failed")
        return payload.field("result").obj() ?: error("Invalid MCP result")
    }

    override fun close() { legacy?.close() }

    private fun request(body: JsonObject): Request = Request.Builder().url(endpoint)
        .header("Accept", "application/json, text/event-stream")
        .apply {
            if (key.isNotBlank()) header("Authorization", "Bearer $key")
            session?.let { header("Mcp-Session-Id", it) }
            protocol?.let { header("MCP-Protocol-Version", it) }
        }.post(body.toString().toRequestBody("application/json".toMediaType())).build()
}
