package com.anychat.app.nativeui.agent

import com.anychat.app.nativeui.network.SseDecoder
import com.anychat.app.nativeui.network.obj
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class AgentHttpResult(val json: JsonObject?, val sessionId: String?)

internal class AgentHttp {
    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()

    suspend fun execute(request: Request, rpcId: String? = null): AgentHttpResult =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(IOException("Tool connection failed"))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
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
                                            if (event?.get("id")?.let { it.isJsonPrimitive && it.asString == rpcId } == true) {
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
                        } catch (_: Exception) {
                            if (continuation.isActive) continuation.resumeWithException(IOException("Invalid or unsuccessful tool response"))
                        }
                    }
                }
            })
        }

    companion object { private const val MAX_BODY = 256 * 1024 }
}
