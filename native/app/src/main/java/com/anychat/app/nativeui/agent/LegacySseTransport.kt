package com.anychat.app.nativeui.agent

import com.anychat.app.nativeui.network.SseDecoder
import com.anychat.app.nativeui.network.HttpTransport
import com.anychat.app.nativeui.network.HttpProfile
import com.anychat.app.nativeui.network.obj
import com.anychat.app.nativeui.network.str
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Legacy MCP SSE session; POST targets must remain on the configured origin. */
internal class LegacySseTransport(
    private val endpoint: HttpUrl, private val key: String, private val http: AgentHttp,
    private val onServerRequest: (suspend (String, JsonObject?) -> JsonObject?)? = null,
) {
    private val target = CompletableDeferred<HttpUrl>()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonObject>>()
    private var stream: Call? = null

    suspend fun open() {
        if (stream != null) return
        val request = Request.Builder().url(endpoint).header("Accept", "text/event-stream").apply {
            if (key.isNotBlank()) header("Authorization", "Bearer $key")
        }.get().build()
        stream = HttpTransport.newCall(request, HttpProfile.EVENTS).also { call ->
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { close() }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            require(response.isSuccessful && response.body?.contentType()?.subtype == "event-stream")
                            val body = response.body ?: error("Missing stream")
                            SseDecoder.read(body.charStream()) { data ->
                                require(data.length <= 256 * 1024)
                                val json = runCatching { JsonParser.parseString(data).obj() }.getOrNull()
                                if (json != null) {
                                    val method = json.str("method")
                                    val incomingId = json.get("id")
                                    if (method != null && incomingId != null) {
                                        val params = json.get("params")?.takeIf { it.isJsonObject }?.asJsonObject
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
                                        if (target.isCompleted) {
                                            val url = target.getCompleted()
                                            val post = Request.Builder().url(url)
                                                .header("Accept", "application/json, text/event-stream")
                                                .apply { if (key.isNotBlank()) header("Authorization", "Bearer $key") }
                                                .post(reply.toString().toRequestBody("application/json".toMediaType()))
                                                .build()
                                            runCatching { HttpTransport.newCall(post, HttpProfile.AGENT).execute().use { } }
                                        }
                                    } else json.str("id")?.let { id -> pending.remove(id)?.complete(json) }
                                } else if (!target.isCompleted) {
                                    val candidate = endpoint.resolve(data.trim()) ?: error("Invalid endpoint")
                                    require(candidate.scheme == endpoint.scheme && candidate.host == endpoint.host &&
                                        candidate.port == endpoint.port && candidate.username.isEmpty() && candidate.password.isEmpty() &&
                                        candidate.fragment == null)
                                    target.complete(candidate)
                                }
                                true
                            }
                        } catch (_: Exception) {
                            // Waiting requests observe a closed session below.
                        } finally { close() }
                    }
                }
            })
        }
        withTimeout(20_000) { target.await() }
    }

    suspend fun send(body: JsonObject, id: String?): JsonObject? {
        val url = withTimeout(20_000) { target.await() }
        val result = id?.let { CompletableDeferred<JsonObject>().also { deferred -> pending[it] = deferred } }
        try {
            val reply = http.execute(Request.Builder().url(url).header("Accept", "application/json, text/event-stream").apply {
                if (key.isNotBlank()) header("Authorization", "Bearer $key")
            }.post(body.toString().toRequestBody("application/json".toMediaType())).build(), id)
            if (reply.json != null && reply.json.str("id") == id) return reply.json
            return result?.let { withTimeout(20_000) { it.await() } }
        } finally {
            if (id != null) pending.remove(id)
        }
    }

    fun close() {
        stream?.cancel()
        stream = null
        target.completeExceptionally(IOException("SSE session closed"))
        pending.values.forEach { it.completeExceptionally(IOException("SSE session closed")) }
        pending.clear()
    }
}
