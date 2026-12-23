package com.anychat.app.nativeui.visualization

import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import kotlinx.coroutines.launch
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.anychat.app.nativeui.R
import com.caverock.androidsvg.SVG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min
import org.xmlpull.v1.XmlPullParser
import android.util.Xml

private fun rasterize(source: String): Bitmap? = runCatching {
    require(source.length in 1..64_000)
    require(!Regex("(?i)<!DOCTYPE|<!ENTITY|<script|<foreignObject|<iframe|<image|<use|<a\\b|@import|url\\s*\\(\\s*[^#]").containsMatchIn(source))
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
    parser.setInput(source.reader())
    var count = 0
    while (parser.next() != XmlPullParser.END_DOCUMENT) {
        if (parser.eventType == XmlPullParser.START_TAG) {
            require(++count <= 2000 && parser.depth <= 30)
            for (i in 0 until parser.attributeCount) {
                val key = parser.getAttributeName(i).lowercase()
                val value = parser.getAttributeValue(i)
                require(!key.startsWith("on") && (key != "href" || value.startsWith("#")))
            }
        }
    }
    val svg = SVG.getFromString(source)
    val viewBox = svg.documentViewBox
    val w = svg.documentWidth.takeIf { it.isFinite() && it > 0 } ?: viewBox?.width()?.takeIf { it.isFinite() && it > 0 } ?: 640f
    val h = svg.documentHeight.takeIf { it.isFinite() && it > 0 } ?: viewBox?.height()?.takeIf { it.isFinite() && it > 0 } ?: 400f
    val scale = minOf(1.0f, 1600f / maxOf(w, h), kotlin.math.sqrt(1_200_000f / (w * h)))
    val width = (w * scale).toInt().coerceIn(1, 1600)
    val height = (h * scale).toInt().coerceIn(1, 1600)
    svg.documentWidth = width.toFloat()
    svg.documentHeight = height.toFloat()
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { svg.renderToCanvas(Canvas(it)) }
}.getOrNull()

private val svgCache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SvgCard(source: String, code: @Composable () -> Unit) {
    var finished by remember(source) { mutableStateOf(false) }
    val bitmap by produceState<Bitmap?>(null, source) {
        value = withContext(Dispatchers.Default) { svgCache.get(source) ?: rasterize(source)?.also { svgCache.put(source, it) } }
        finished = true
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val failed = stringResource(R.string.export_failed)
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val image = bitmap
        if (uri != null && image != null) scope.launch {
            val success = withContext(Dispatchers.IO) { runCatching {
                context.contentResolver.openOutputStream(uri)?.use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) } ?: error("Missing output")
            }.isSuccess }
            if (!success) Toast.makeText(context, failed, Toast.LENGTH_SHORT).show()
        }
    }
    VisualizationFrame("", code, controls = { if (bitmap != null) TextButton(onClick = { export.launch("AnyChat-vector.png") }) { Text(stringResource(R.string.diagram_export)) } }) {
        bitmap?.let { image ->
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val ratio = image.width.toFloat() / image.height.coerceAtLeast(1)
                Image(image.asImageBitmap(), null, Modifier.fillMaxWidth().height((maxWidth / ratio).coerceIn(42.dp,420.dp)), contentScale = ContentScale.Fit)
            }
        } ?: if (finished) Text(stringResource(R.string.diagram_render_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else Row(Modifier.padding(8.dp)) { LoadingIndicator(Modifier.size(24.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.diagram_loading)) }
    }
}
