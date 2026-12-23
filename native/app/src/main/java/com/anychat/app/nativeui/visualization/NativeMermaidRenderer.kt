package com.anychat.app.nativeui.visualization

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream

/** Runs the bundled renderer in a network-disabled WebView and returns a PNG. */
internal class NativeMermaidRenderer(private val context: Context) {
    private data class Work(
        val source: String,
        val dark: Boolean,
        val colors: List<String>,
        val result: (ByteArray?) -> Unit,
    )

    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val pending = ArrayDeque<Work>()
    private var view: WebView? = null
    private var current: Work? = null
    private var scripts: Pair<String, String>? = null
    private var initialized = false
    private var closed = false
    private val timeout = Runnable {
        discardView()
        finish(null)
    }

    private val cache = object : android.util.LruCache<String, ByteArray>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }

    fun enqueue(source: String, dark: Boolean, colors: List<String>, callback: (ByteArray?) -> Unit): () -> Unit {
        val prefix = source.lineSequence().firstOrNull { it.isNotBlank() && !it.trimStart().startsWith("%%") }?.trimStart().orEmpty()
        val supported = Regex("^(flowchart|graph|sequenceDiagram|classDiagram|erDiagram|mindmap|stateDiagram(?:-v2)?)\\b")
        if (closed || source.length !in 1..12000 || !supported.containsMatchIn(prefix) ||
            source.contains("%%{") || source.lineSequence().take(401).count() > 400 || pending.size >= 12 ||
            colors.size != 12 || colors.any { !it.matches(Regex("#[a-fA-F0-9]{6}")) }) {
            callback(null)
            return {}
        }
        val key = "$dark:${colors.joinToString(",")}:$source"
        cache.get(key)?.let { callback(it); return {} }
        val work = Work(source, dark, colors) { bytes ->
            if (bytes != null) cache.put(key, bytes)
            callback(bytes)
        }
        pending.add(work)
        runNext()
        return { handler.post { pending.remove(work) } }
    }

    private fun runNext() {
        if (closed || current != null) return
        current = pending.poll() ?: return
        handler.postDelayed(timeout, 18000)
        if (initialized) {
            render()
        } else if (scripts != null) {
            createView()
        } else {
            worker.execute {
                val source = runCatching {
                    val main = context.assets.open("mermaid-11.17.2.js.gz").use {
                        GZIPInputStream(it).bufferedReader().use { input -> input.readText() }
                    }
                    val bridge = context.assets.open("mermaid_renderer.js")
                        .bufferedReader().use { it.readText() }
                    main to bridge
                }.getOrNull()
                handler.post {
                    if (closed) return@post
                    scripts = source
                    if (current != null) {
                        if (source == null) failQueue() else createView()
                    }
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createView() {
        val payload = scripts ?: return
        try {
            val web = WebView(context)
            view = web
            web.settings.apply {
                javaScriptEnabled = true
                blockNetworkLoads = true
                allowFileAccess = false
                allowContentAccess = false
                domStorageEnabled = false
                javaScriptCanOpenWindowsAutomatically = false
            }
            web.measure(
                View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY),
            )
            web.layout(0, 0, 960, 640)
            web.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

                override fun onPageFinished(webView: WebView, url: String) {
                    if (view !== webView || initialized) return
                    webView.evaluateJavascript(payload.first + "\n" + payload.second + "\ntrue") {
                        if (view === webView && !closed) {
                            initialized = it == "true"
                            if (initialized) render() else {
                                discardView()
                                failQueue()
                            }
                        }
                    }
                }

                override fun onRenderProcessGone(webView: WebView, detail: RenderProcessGoneDetail): Boolean {
                    if (view === webView) {
                        discardView()
                        finish(null)
                    }
                    return true
                }
            }
            web.loadDataWithBaseURL(
                "https://anychat.invalid/",
                """<!doctype html><html><head><meta charset="utf-8"><meta
                    http-equiv="Content-Security-Policy" content="default-src 'none'; img-src blob: data:; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'">
                    </head><body></body></html>""".trimIndent(),
                "text/html", "UTF-8", null,
            )
        } catch (_: Exception) {
            discardView()
            failQueue()
        }
    }

    private fun render() {
        val job = current ?: return
        val web = view ?: return
        val encoded = JSONObject.quote(job.source).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
        val palette = JSONArray(job.colors).toString()
        web.evaluateJavascript("window.anyChatRender($encoded, ${job.dark}, $palette); true") {
            if (current === job && view === web) poll(web, job)
        }
    }

    private fun poll(web: WebView, job: Work) {
        if (current !== job || view !== web) return
        web.evaluateJavascript("window.anyChatResult") { value ->
            if (current !== job || view !== web) return@evaluateJavascript
            if (value == "null") {
                handler.postDelayed({ poll(web, job) }, 80)
            } else {
                val png = runCatching {
                    val encoded = JSONTokener(value).nextValue() as String
                    if (encoded.length !in 12..5_000_000) null
                    else Base64.decode(encoded, Base64.DEFAULT)
                }.getOrNull()
                finish(png)
            }
        }
    }

    private fun discardView() {
        val previous = view
        view = null
        initialized = false
        previous?.destroy()
    }

    private fun finish(bytes: ByteArray?) {
        handler.removeCallbacks(timeout)
        val job = current
        current = null
        job?.result?.invoke(bytes)
        runNext()
    }

    private fun failQueue() {
        while (pending.isNotEmpty()) pending.removeFirst().result(null)
        finish(null)
    }

    fun close() {
        closed = true
        discardView()
        failQueue()
        handler.removeCallbacksAndMessages(null)
        worker.shutdownNow()
    }
}
