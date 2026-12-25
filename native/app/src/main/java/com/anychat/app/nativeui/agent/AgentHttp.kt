package com.anychat.app.nativeui.agent

import com.anychat.app.nativeui.network.SseDecoder
import com.anychat.app.nativeui.network.HttpTransport
import com.anychat.app.nativeui.network.HttpProfile
import com.anychat.app.nativeui.network.obj
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class AgentHttpResult(val json: JsonObject?, val sessionId: String?)

internal class McpUnauthorizedException(val resourceMetadataUrl: String?) : java.io.IOException("MCP authorization required")

internal class AgentHttp {
    suspend fun execute(request: Request, rpcId: String? = null,
                        onServerRequest: ((JsonObject) -> JsonObject?)? = null): AgentHttpResult =
        suspendCancellableCoroutine { continuation ->
            val call = HttpTransport.newCall(request, HttpProfile.AGENT)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(IOException("Tool connection failed"))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            if (response.code == 401) {
                                val challenge = response.header("WWW-Authenticate").orEmpty()
                                val metadata = Regex("resource_metadata=\"([^\"]+)\"").find(challenge)?.groupValues?.get(1)
                                throw McpUnauthorizedException(metadata)
                            }
                            if (!response.isSuccessful) error("Tool HTTP ${response.code}")
                            val body = response.body
                            val session = response.header("Mcp-Session-Id")
                            var payload: JsonObject? = null
                            if (body != null && body.contentLength() != 0L) {
                                if (body.contentType()?.subtype == "event-stream") {
                                    if (rpcId != null) {
                                        SseDecoder.read(body.charStream()) { data ->
                                            require(data.length <= MAX_BODY)
                                            val event = runCatching { JsonParser.parseString(data).obj() }.getOrNull()
                                            val method = event?.get("method")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                                            val eventId = event?.get("id")?.takeIf { it.isJsonPrimitive }?.asString
                                            if (event != null && method != null && event.get("id") != null) {
                                                sendServerResponse(request, event, session, onServerRequest)
                                                true
                                            } else if (event != null && rpcId != null && eventId == rpcId) {
                                                payload = event
                                                false
                                            } else true
                                        }
                                    }
                                } else {
                                    val source = body.source()
                                    require(!source.request(MAX_BODY.toLong() + 1))
                                    val raw = source.readUtf8()
                                    if (raw.isNotBlank()) payload = JsonParser.parseString(raw).obj()
                                }
                            }
                            if (continuation.isActive) continuation.resume(AgentHttpResult(payload, session))
                        } catch (failure: McpUnauthorizedException) {
                            if (continuation.isActive) continuation.resumeWithException(failure)
                        } catch (_: Exception) {
                            if (continuation.isActive) continuation.resumeWithException(IOException("Invalid or unsuccessful tool response"))
                        }
                    }
                }
            })
        }

    private fun sendServerResponse(original: Request, event: JsonObject, session: String?,
                                   onServerRequest: ((JsonObject) -> JsonObject?)?) {
        val result = runCatching { onServerRequest?.invoke(event) }.getOrNull()
        val reply = JsonObject().apply {
            addProperty("jsonrpc", "2.0")
            add("id", event.get("id"))
            if (result != null) add("result", result)
            else add("error", JsonObject().apply {
                addProperty("code", -32601)
                addProperty("message", "Unsupported server request")
            })
        }
        val builder = Request.Builder().url(original.url)
            .header("Accept", "application/json, text/event-stream")
            .post(reply.toString().toRequestBody("application/json".toMediaType()))
        original.header("Authorization")?.let { builder.header("Authorization", it) }
        original.header("MCP-Protocol-Version")?.let { builder.header("MCP-Protocol-Version", it) }
        (session ?: original.header("Mcp-Session-Id"))?.let { builder.header("Mcp-Session-Id", it) }
        runCatching {
            HttpTransport.newCall(builder.build(), HttpProfile.AGENT).execute().use { }
        }
    }

    companion object { private const val MAX_BODY = 256 * 1024 }
}
