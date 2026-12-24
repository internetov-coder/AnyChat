package com.anychat.app.nativeui.network

import com.google.gson.Gson
import com.google.gson.JsonParser
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Sink
import okio.Source
import okio.Timeout
import okio.buffer
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal enum class HttpProfile(val nativeId: Int, val connect: Long, val read: Long, val total: Long = 0, val write: Long = 30) {
    CHAT(0, 20, 90), CATALOG(1, 20, 30, 35), IMAGE(2, 20, 210, 240, 90), AGENT(3, 15, 20, 25), EVENTS(4, 15, 0), GALLERY(5, 12, 20, 35),
    VIDEO(6, 20, 60, 600),
}

internal object HttpTransport {
    private val useRust = RustHttpBridge.available
    private val jvmClients by lazy { HttpProfile.entries.associateWith { profile ->
        OkHttpClient.Builder().connectTimeout(profile.connect, TimeUnit.SECONDS)
            .readTimeout(profile.read, TimeUnit.SECONDS).callTimeout(profile.total, TimeUnit.SECONDS)
            .writeTimeout(profile.write, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).build()
    } }

    fun newCall(request: Request, profile: HttpProfile = HttpProfile.CHAT): Call =
        if (useRust) RustHttpCall(request, profile) else jvmClients.getValue(profile).newCall(request)
}

internal object RustHttpBridge {
    val available: Boolean = run {
        val hostLibrary = System.getenv("ANYCHAT_RUST_HTTP_LIBRARY")
        val android = System.getProperty("java.vm.name") == "Dalvik"
        when {
            android -> { System.loadLibrary("anychat_math"); true }
            !hostLibrary.isNullOrBlank() -> { System.load(hostLibrary); true }
            else -> false
        }
    }

    @JvmStatic external fun nativeStart(url: String, method: String, headers: String, body: ByteArray?, profile: Int): Long
    @JvmStatic external fun nativeHeaders(id: Long): String?
    @JvmStatic external fun nativeRead(id: Long): ByteArray?
    @JvmStatic external fun nativeCancel(id: Long)
}

private class RustHttpCall(private val original: Request, private val profile: HttpProfile) : Call {
    private val started = AtomicBoolean()
    private val cancelled = AtomicBoolean()
    private val handle = AtomicLong()

    override fun request(): Request = original
    override fun isExecuted(): Boolean = started.get()
    override fun isCanceled(): Boolean = cancelled.get()
    override fun timeout(): Timeout = Timeout.NONE
    override fun clone(): Call = RustHttpCall(original, profile)

    override fun cancel() { cancelled.set(true); closeHandle() }

    override fun enqueue(responseCallback: Callback) {
        check(started.compareAndSet(false, true)) { "Already executed" }
        workers.execute {
            val response = try { open() } catch (_: Exception) {
                closeHandle()
                responseCallback.onFailure(this, IOException("HTTP transport failed"))
                return@execute
            }
            if (isCanceled()) {
                response.close()
                responseCallback.onFailure(this, IOException("HTTP canceled"))
            } else {
                try { responseCallback.onResponse(this, response) } catch (_: Exception) { response.close() }
            }
        }
    }

    override fun execute(): Response {
        check(started.compareAndSet(false, true)) { "Already executed" }
        return try { open() } catch (_: Exception) { closeHandle(); throw IOException("HTTP transport failed") }
    }

    private fun open(): Response {
        if (isCanceled()) throw IOException("HTTP canceled")
        val headers = original.headers.newBuilder()
        val bytes = original.body?.let { body ->
            val length = body.contentLength()
            require(length <= MAX_UPLOAD)
            body.contentType()?.let { headers.set("Content-Type", it.toString()) }
            val data = Buffer()
            val sink = object : Sink {
                override fun write(source: Buffer, byteCount: Long) {
                    if (isCanceled() || data.size + byteCount > MAX_UPLOAD) throw IOException("Upload canceled or too large")
                    data.write(source, byteCount)
                }
                override fun flush() = Unit
                override fun close() = Unit
                override fun timeout(): Timeout = Timeout.NONE
            }
            sink.buffer().use(body::writeTo)
            data.readByteArray()
        }
        val wireHeaders = headers.build().let { values -> (0 until values.size).map { listOf(values.name(it), values.value(it)) } }
        val id = RustHttpBridge.nativeStart(original.url.toString(), original.method, gson.toJson(wireHeaders), bytes, profile.nativeId)
        if (id == 0L) throw IOException("HTTP transport unavailable")
        handle.set(id)
        if (isCanceled()) { closeHandle(); throw IOException("HTTP canceled") }
        val metadata = RustHttpBridge.nativeHeaders(id)?.let { JsonParser.parseString(it).asJsonObject } ?: throw IOException("No HTTP headers")
        if (metadata.has("error")) throw IOException("HTTP request failed")
        val responseHeaders = Headers.Builder().apply {
            metadata.getAsJsonArray("headers").forEach { entry ->
                val pair = entry.asJsonArray
                addUnsafeNonAscii(pair[0].asString, pair[1].asString)
            }
        }.build()
        val source = object : Source {
            private val pending = Buffer()
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (byteCount == 0L) return 0
                if (isCanceled()) throw IOException("HTTP canceled")
                while (pending.exhausted()) {
                    val chunk = RustHttpBridge.nativeRead(id) ?: return -1
                    pending.write(chunk)
                }
                return pending.read(sink, minOf(byteCount, pending.size))
            }
            override fun timeout(): Timeout = Timeout.NONE
            override fun close() = closeHandle()
        }.buffer()
        val body = object : ResponseBody() {
            override fun contentType(): MediaType? = responseHeaders["Content-Type"]?.toMediaTypeOrNull()
            override fun contentLength(): Long = responseHeaders["Content-Length"]?.toLongOrNull() ?: -1
            override fun source(): BufferedSource = source
        }
        return Response.Builder().request(original).protocol(if (metadata.get("http2").asBoolean) Protocol.HTTP_2 else Protocol.HTTP_1_1).code(metadata.get("code").asInt)
            .message("").headers(responseHeaders).body(body).build()
    }

    private fun closeHandle() { handle.getAndSet(0).takeIf { it != 0L }?.let(RustHttpBridge::nativeCancel) }

    companion object {
        private const val MAX_UPLOAD = 32L * 1024 * 1024
        private val gson = Gson()
        private val workers = Executors.newCachedThreadPool { worker -> Thread(worker, "anychat-http-bridge").apply { isDaemon = true } }
    }
}
