package com.anychat.app.nativeui.agent

import com.anychat.app.nativeui.linux.NativeLinuxEnvironment
import com.anychat.app.nativeui.network.*
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

internal class StdioMcpClient(
    private val server: McpServer, private val distro: String, private val linux: NativeLinuxEnvironment,
    private val onServerRequest: (suspend (String, JsonObject?) -> JsonObject?)? = null,
) : McpConnection {
    private var process: Process? = null
    private var output: java.io.BufferedWriter? = null
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonObject>>()
    private val lock = Any()
    override var serverInstructions: String? = null
        private set

    override suspend fun connect(): List<McpTool> {
        val arguments = JsonParser.parseString(server.argumentsJson).arr().map { it.asString }
        val running = linux.openStdio(distro, server.command, arguments)
        process = running
        output = running.outputStream.bufferedWriter(Charsets.UTF_8)
        thread(isDaemon = true, name = "anychat-mcp-stdout") {
            try {
                running.inputStream.bufferedReader(Charsets.UTF_8).use { input ->
                    val line = StringBuilder()
                    while (true) {
                        val char = input.read()
                        if (char < 0) break
                        if (char == '\n'.code) {
                            val value = runCatching { JsonParser.parseString(line.toString()).obj() }.getOrNull()
                            val method = value?.str("method")
                            val incomingId = value?.get("id")
                            if (value != null && method != null && incomingId != null) {
                                val params = value.get("params")?.takeIf { it.isJsonObject }?.asJsonObject
                                val result = kotlinx.coroutines.runBlocking {
                                    kotlinx.coroutines.withTimeoutOrNull(120_000) { onServerRequest?.invoke(method, params) }
                                }
                                val reply = JsonObject().apply {
                                    addProperty("jsonrpc", "2.0")
                                    add("id", incomingId)
                                    if (result != null) add("result", result)
                                    else add("error", JsonObject().apply {
                                        addProperty("code", -32601); addProperty("message", "Unsupported server request")
                                    })
                                }
                                kotlinx.coroutines.runBlocking { runCatching { emit(reply) } }
                            } else value?.str("id")?.let { id -> pending.remove(id)?.complete(value) }
                            line.clear()
                        } else {
                            line.append(char.toChar())
                            require(line.length <= 256 * 1024)
                        }
                    }
                }
            } catch (_: Exception) {
                // Pending requests fail below when the server exits.
            } finally { close() }
        }
        thread(isDaemon = true, name = "anychat-mcp-stderr") {
            runCatching { running.errorStream.use { source ->
                val buffer = ByteArray(4096)
                while (source.read(buffer) >= 0) { /* Drain server diagnostics. */ }
            } }
        }
        val initialized = rpc("initialize", jsonObject {
            addProperty("protocolVersion", "2025-06-18")
            add("capabilities", JsonObject())
            add("clientInfo", jsonObject { addProperty("name", "AnyChat"); addProperty("version", "1.0") })
        })
        require(initialized.str("protocolVersion") in setOf("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05"))
        serverInstructions = initialized.str("instructions")?.trim()?.takeIf { it.isNotEmpty() }?.take(6000)
        emit(jsonObject { addProperty("jsonrpc", "2.0"); addProperty("method", "notifications/initialized") })
        val tools = mutableListOf<McpTool>()
        var cursor: String? = null
        repeat(3) {
            val page = rpc("tools/list", jsonObject { cursor?.let { addProperty("cursor", it) } })
            for (value in page.field("tools").arr()) {
                val row = value.obj()
                val name = row.str("name")?.takeIf { it.length in 1..128 } ?: continue
                val schema = row.field("inputSchema").obj()?.takeIf { it.str("type") == "object" && it.toString().length <= 16_000 } ?: continue
                tools.add(McpTool(name, row.str("description").orEmpty().take(600), schema))
                if (tools.size >= 32) return tools
            }
            cursor = page.str("nextCursor")
            if (cursor == null) return tools
        }
        return tools
    }

    override suspend fun invoke(name: String, arguments: JsonObject): String =
        rpc("tools/call", jsonObject { addProperty("name", name); add("arguments", arguments) }).toString().take(32_000)

    private suspend fun rpc(method: String, params: JsonObject): JsonObject {
        val id = UUID.randomUUID().toString()
        val response = CompletableDeferred<JsonObject>()
        pending[id] = response
        try {
            emit(jsonObject { addProperty("jsonrpc", "2.0"); addProperty("id", id); addProperty("method", method); add("params", params) })
            val payload = withTimeout(20_000) { response.await() }
            require(payload.str("jsonrpc") == "2.0" && payload.str("id") == id && payload.field("error") == null)
            return payload.field("result").obj() ?: error("Invalid MCP response")
        } finally { pending.remove(id) }
    }

    private suspend fun emit(message: JsonObject) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val writer = output ?: error("MCP server unavailable")
            writer.write(message.toString())
            writer.newLine()
            writer.flush()
        }
    }

    override fun close() {
        val running = synchronized(lock) {
            val old = process
            process = null
            output = null
            old
        }
        running?.let(linux::closeStdio)
        pending.values.forEach { it.completeExceptionally(IOException("MCP server closed")) }
        pending.clear()
    }
}
