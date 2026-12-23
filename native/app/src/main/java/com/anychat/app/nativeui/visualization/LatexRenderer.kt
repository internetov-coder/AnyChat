package com.anychat.app.nativeui.visualization

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.staticCompositionLocalOf
import org.json.JSONObject
import org.json.JSONTokener
import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream

internal val LocalLatexRenderer = staticCompositionLocalOf<LatexRenderer?> { null }

/** Bundled MathJax generates standalone SVG paths; a local canvas rasterizes the result. */
internal class LatexRenderer(private val context: Context) {
    private data class Work(val formula: String, val display: Boolean, val color: String, val fontSize: Float, val result: (Bitmap?) -> Unit)
    private val handler = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()
    private val queue = ArrayDeque<Work>()
    private val cache = object : android.util.LruCache<String, Bitmap>(8 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }
    private var current: Work? = null
    private var web: WebView? = null
    private var source: Pair<String, String>? = null
    private var ready = false
    private var closed = false
    private val timeout = Runnable { discard(); finish(null) }

    fun enqueue(formula: String, display: Boolean, color: String, size: Float, result: (Bitmap?) -> Unit): () -> Unit {
        if (closed || formula.length !in 1..2000 || queue.size >= 32 || !color.matches(Regex("#[A-Fa-f0-9]{6}"))) {
            result(null); return {}
        }
        val fontSize = size.coerceIn(10f, 48f)
        val key = "$display:$color:$fontSize:$formula"
        cache.get(key)?.let { result(it); return {} }
        val work = Work(formula, display, color, fontSize) { bitmap ->
            if (bitmap != null) cache.put(key, bitmap)
            result(bitmap)
        }
        queue.add(work)
        next()
        return { handler.post { queue.remove(work) } }
    }

    private fun next() {
        if (closed || current != null) return
        current = queue.poll() ?: return
        handler.postDelayed(timeout, 18_000)
        if (ready) render()
        else if (source != null) create()
        else loader.execute {
            val assets = runCatching {
                context.assets.open("mathjax/tex-svg.js.gz").use { GZIPInputStream(it).bufferedReader().use { reader -> reader.readText() } } to
                    context.assets.open("mathjax/render.js").bufferedReader().use { it.readText() }
            }.getOrNull()
            handler.post {
                if (closed) return@post
                source = assets
                if (current != null) if (assets == null) failQueue() else create()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create() {
        val assets = source ?: return
        try {
            val view = WebView(context)
            web = view
            view.settings.apply {
                javaScriptEnabled = true
                blockNetworkLoads = true
                allowFileAccess = false
                allowContentAccess = false
                domStorageEnabled = false
                javaScriptCanOpenWindowsAutomatically = false
            }
            view.measure(View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, 1200, 600)
            view.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun onPageFinished(view: WebView, url: String) {
                    if (view !== web || ready || closed) return
                    val config = """window.MathJax={startup:{typeset:false},options:{enableMenu:false},tex:{packages:{'[-]':['autoload','require','html']},maxBuffer:4096,maxMacros:400},svg:{fontCache:'none'}};"""
                    view.evaluateJavascript(config + assets.first + "\n" + assets.second + "\ntrue") { result ->
                        if (view !== web || closed) return@evaluateJavascript
                        if (result == "true") waitReady(view) else { discard(); failQueue() }
                    }
                }
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    if (web === view) { discard(); finish(null) }
                    return true
                }
            }
            view.loadDataWithBaseURL("https://anychat.invalid/", """<!doctype html><html><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src blob: data:; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'">
                <style>html,body{margin:0;padding:0;}#math{display:inline-block;white-space:nowrap;}</style></head><body><div id="math"></div></body></html>""", "text/html", "UTF-8", null)
        } catch (_: Exception) { discard(); failQueue() }
    }

    private fun waitReady(view: WebView) {
        if (view !== web || closed) return
        view.evaluateJavascript("window.anyChatMathReady") { result ->
            if (view !== web || closed) return@evaluateJavascript
            when (result) {
                "true" -> { ready = true; render() }
                "false" -> { discard(); failQueue() }
                else -> handler.postDelayed({ waitReady(view) }, 50)
            }
        }
    }

    private fun render() {
        val work = current ?: return
        val view = web ?: return
        val escaped = JSONObject.quote(work.formula).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
        view.evaluateJavascript("window.anyChatMathRender($escaped,${work.display},${JSONObject.quote(work.color)},${work.fontSize}); true") { poll(view, work) }
    }

    private fun poll(view: WebView, work: Work) {
        if (view !== web || current !== work || closed) return
        view.evaluateJavascript("window.anyChatMathResult") { value ->
            if (view !== web || current !== work || closed) return@evaluateJavascript
            if (value == "null") { handler.postDelayed({ poll(view, work) }, 40); return@evaluateJavascript }
            loader.execute {
                val bitmap = runCatching {
                    val encoded = JSONTokener(value).nextValue() as String
                    if (encoded.length !in 12..4_000_000) null else Base64.decode(encoded, Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                }.getOrNull()
                handler.post {
                    if (view === web && current === work && !closed) finish(bitmap) else bitmap?.recycle()
                }
            }
        }
    }

    private fun finish(bitmap: Bitmap?) {
        handler.removeCallbacks(timeout)
        val work = current; current = null
        work?.result?.invoke(bitmap)
        next()
    }

    private fun discard() { val view = web; web = null; ready = false; view?.destroy() }
    private fun failQueue() { while (queue.isNotEmpty()) queue.removeFirst().result(null); finish(null) }

    fun close() {
        closed = true; discard(); failQueue(); handler.removeCallbacksAndMessages(null); loader.shutdownNow()
    }
}
