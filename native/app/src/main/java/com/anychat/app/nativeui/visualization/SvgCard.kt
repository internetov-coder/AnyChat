package com.anychat.app.nativeui.visualization

import android.graphics.Bitmap
import android.graphics.Canvas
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
    val w = svg.documentWidth.takeIf { it.isFinite() && it > 0 } ?: 640f
    val h = svg.documentHeight.takeIf { it.isFinite() && it > 0 } ?: 400f
    val scale = min(1.0f, 1600f / maxOf(w, h))
    val width = (w * scale).toInt().coerceIn(1, 1600)
    val height = (h * scale).toInt().coerceIn(1, 1600)
    svg.documentWidth = width.toFloat()
    svg.documentHeight = height.toFloat()
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { svg.renderToCanvas(Canvas(it)) }
}.getOrNull()

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SvgCard(source: String, code: @Composable () -> Unit) {
    var finished by remember(source) { mutableStateOf(false) }
    val bitmap by produceState<Bitmap?>(null, source) {
        value = withContext(Dispatchers.Default) { rasterize(source) }
        finished = true
    }
    if (finished && bitmap == null) { code(); return }
    VisualizationFrame("", code) {
        bitmap?.let { image ->
            Image(image.asImageBitmap(), null, Modifier.fillMaxWidth().heightIn(max = 440.dp).aspectRatio(image.width.toFloat() / image.height),
                contentScale = ContentScale.Fit)
        } ?: Row(Modifier.padding(8.dp)) {
            LoadingIndicator(Modifier.size(24.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.diagram_loading))
        }
    }
}
