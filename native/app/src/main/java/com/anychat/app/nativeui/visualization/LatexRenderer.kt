package com.anychat.app.nativeui.visualization

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.staticCompositionLocalOf
import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque
import java.util.concurrent.Executors
import kotlin.math.ceil

internal val LocalLatexRenderer = staticCompositionLocalOf<LatexRenderer?> { null }

internal class LatexRenderer(private val context: Context) {
    private data class Work(val formula: String, val display: Boolean, val color: String, val fontSize: Float,
        val result: (Bitmap?) -> Unit)
    private val handler = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()
    private val queue = ArrayDeque<Work>()
    private val cache = object : android.util.LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private var current: Work? = null
    private var web: WebView? = null
    private var source: Pair<String, String>? = null
    private var ready = false
    private var closed = false
    private val timeout = Runnable { discard(); finish(null) }

    fun enqueue(formula: String, display: Boolean, color: String, size: Float, result: (Bitmap?) -> Unit) {
        if (closed || formula.length !in 1..2000 || queue.size >= 32 || !color.matches(Regex("#[A-Fa-f0-9]{6}"))) {
            result(null); return
        }
        val key = "$display:$color:$size:$formula"
        cache.get(key)?.let { result(it); return }
        queue.add(Work(formula, display, color, size.coerceIn(10f, 32f)) { bitmap ->
            if (bitmap != null) cache.put(key, bitmap)
            result(bitmap)
        })
        next()
    }

    private fun next() {
        if (closed || current != null) return
        current = queue.poll() ?: return
        handler.postDelayed(timeout, 12_000)
        if (ready) render()
        else if (source != null) create()
        else loader.execute {
            val assets = runCatching {
                context.assets.open("katex/katex.min.js").bufferedReader().use { it.readText() } to
                    context.assets.open("katex/katex.min.css").bufferedReader().use { it.readText() }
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
            view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            view.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            layout(view, 1200, 600)
            view.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun onPageFinished(view: WebView, url: String) {
                    if (view !== web || ready || closed) return
                    view.evaluateJavascript(assets.first + "\ntrue") { value ->
                        if (view !== web || closed) return@evaluateJavascript
                        ready = value == "true"
                        if (ready) render() else { discard(); failQueue() }
                    }
                }
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    if (web === view) { discard(); finish(null) }
                    return true
                }
            }
            view.loadDataWithBaseURL("https://anychat.invalid/", """<!doctype html><html><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <meta http-equiv="Content-Security-Policy" content="default-src 'none'; font-src data:; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'">
                <style>${assets.second}
                html,body{margin:0;padding:0;background:transparent;}#math{display:inline-block;padding:5px;white-space:nowrap;}
                .katex-display{margin:0;}</style></head><body><div id="math"></div></body></html>""",
                "text/html", "UTF-8", null)
        } catch (_: Exception) { discard(); failQueue() }
    }

    private fun render() {
        val work = current ?: return
        val view = web ?: return
        val escaped = JSONObject.quote(work.formula).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
        val color = JSONObject.quote(work.color)
        view.evaluateJavascript("""
            (function(){window.anyChatMathSize=null;
            try {
              const node=document.getElementById('math');
              node.style.color=$color; node.style.fontSize='${work.fontSize}px';
              katex.render($escaped,node,{displayMode:${work.display},trust:false,throwOnError:true,maxExpand:500,maxSize:12});
              Promise.resolve(document.fonts && document.fonts.ready).then(function(){
                 const rect=node.getBoundingClientRect();
                 window.anyChatMathSize=[Math.ceil(rect.width),Math.ceil(rect.height),window.devicePixelRatio||1];
              },function(){window.anyChatMathSize='!';});
            } catch(e){window.anyChatMathSize='!';} return true;})()
        """.trimIndent()) { poll(view, work) }
    }

    private fun poll(view: WebView, work: Work) {
        if (view !== web || current !== work || closed) return
        view.evaluateJavascript("window.anyChatMathSize") { value ->
            if (view !== web || current !== work || closed) return@evaluateJavascript
            if (value == "null") {
                handler.postDelayed({ poll(view, work) }, 40)
            } else {
                val size = runCatching { JSONArray(value) }.getOrNull()
                if (size == null) { finish(null); return@evaluateJavascript }
                val density = size.optDouble(2, 1.0)
                val width = ceil(size.optDouble(0) * density).toInt()
                val height = ceil(size.optDouble(1) * density).toInt()
                if (width !in 1..2500 || height !in 1..1400) { finish(null); return@evaluateJavascript }
                layout(view, width, height)
                handler.postDelayed({
                    if (view === web && current === work && !closed) {
                        val image = runCatching {
                            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).let { bitmap ->
                                view.draw(Canvas(bitmap))
                                if (hasVisiblePixels(bitmap)) bitmap else { bitmap.recycle(); null }
                            }
                        }.getOrNull()
                        finish(image)
                    }
                }, 80)
            }
        }
    }

    private fun hasVisiblePixels(bitmap: Bitmap): Boolean {
        val row = IntArray(bitmap.width)
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            if (row.any { it ushr 24 != 0 }) return true
        }
        return false
    }

    private fun layout(view: WebView, width: Int, height: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
    }

    private fun finish(bitmap: Bitmap?) {
        handler.removeCallbacks(timeout)
        val work = current
        current = null
        work?.result?.invoke(bitmap)
        next()
    }

    private fun discard() {
        val view = web
        web = null
        ready = false
        view?.destroy()
    }

    private fun failQueue() {
        while (queue.isNotEmpty()) queue.removeFirst().result(null)
        finish(null)
    }

    fun close() {
        closed = true
        discard()
        failQueue()
        handler.removeCallbacksAndMessages(null)
        loader.shutdownNow()
    }
}
