package com.anychat.app.nativeui.visualization

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.anychat.app.nativeui.R
import com.anychat.app.nativeui.network.*
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

internal val LocalMermaidRenderer = staticCompositionLocalOf<NativeMermaidRenderer?> { null }

internal fun normalizeMermaid(source: String): String {
    var clean = source.trim()
    if (clean.startsWith("---\n") || clean.startsWith("---\r\n")) {
        val lines = clean.lines()
        val close = lines.drop(1).indexOfFirst { it.trim() == "---" }
        if (close >= 0) clean = lines.drop(close + 2).joinToString("\n").trim()
    }
    // The renderer controls security level, fonts and theme. Model-supplied init directives cannot override them.
    clean = clean.replace(Regex("(?s)%%\\{.*?\\}%%"), "").trim()
    return clean
}

private data class DiagramRender(val finished: Boolean = false, val bytes: ByteArray? = null, val bitmap: android.graphics.Bitmap? = null)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MermaidCard(raw: String, code: @Composable () -> Unit) {
    val renderer = LocalMermaidRenderer.current
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.4f
    val input = remember(raw) {
        val parsed = runCatching { JsonParser.parseString(raw).obj() }.getOrNull()
        val source = normalizeMermaid(parsed?.str("source") ?: raw)
        val specified = parsed.field("colors").arr().mapNotNull { value -> if (value.isJsonPrimitive && value.asJsonPrimitive.isString) dataColor(value.asString) else null }
        source to List(12) { i -> specified.getOrNull(i) ?: dataPalette[i % dataPalette.size] }
    }
    val hex = remember(input) { input.second.map { "#%06X".format(it.toArgb() and 0xffffff) } }
    var attempt by remember(raw) { mutableIntStateOf(0) }
    val result by produceState(DiagramRender(), input, dark, renderer, attempt) {
        value = DiagramRender()
        val bytes = renderer?.let {
            suspendCancellableCoroutine { continuation ->
                val cancel = it.enqueue(input.first, dark, hex) { output -> if (continuation.isActive) continuation.resume(output) }
                continuation.invokeOnCancellation { cancel() }
            }
        }
        val image = bytes?.let { withContext(Dispatchers.IO) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(it, 0, it.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1440) sample *= 2
            BitmapFactory.decodeByteArray(it, 0, it.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } }
        value = DiagramRender(true, bytes, image)
    }
    val bitmap = result.bitmap
    var full by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val errorMessage = stringResource(R.string.export_failed)
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val bytes = result.bytes
        if (uri != null && bytes != null) scope.launch {
            val success = withContext(Dispatchers.IO) { runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("Missing output")
            }.isSuccess }
            if (!success) Toast.makeText(context, errorMessage, Toast.LENGTH_SHORT).show()
        }
    }
    VisualizationFrame("", code, controls = {
        if (bitmap != null) TextButton(onClick = { full = true }) { Text(stringResource(R.string.visualization_expand)) }
        else if (result.finished) TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.retry)) }
    }) {
        if (bitmap != null) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val ratio = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
                val height = (maxWidth / ratio).coerceIn(42.dp, 420.dp)
                Image(bitmap.asImageBitmap(), stringResource(R.string.open_diagram), Modifier.fillMaxWidth().height(height).clickable { full = true }, contentScale = ContentScale.Fit)
            }
            TextButton(onClick = { export.launch("AnyChat-diagram.png") }) { Text(stringResource(R.string.diagram_export)) }
        } else if (!result.finished) Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            LoadingIndicator(Modifier.size(28.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.diagram_loading))
        } else Text(stringResource(R.string.diagram_render_failed), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
    if (full && bitmap != null) Dialog(onDismissRequest = { full = false }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val expanded by produceState(bitmap, result.bytes) {
            value = result.bytes?.let { data -> withContext(Dispatchers.IO) { BitmapFactory.decodeByteArray(data, 0, data.size) } } ?: bitmap
        }
        val fullImage = expanded ?: bitmap
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { export.launch("AnyChat-diagram.png") }) { Text(stringResource(R.string.diagram_export)) }
                    TextButton(onClick = { full = false }) { Text(stringResource(R.string.close)) }
                }
                var zoom by remember { mutableFloatStateOf(1f) }
                var pan by remember { mutableStateOf(Offset.Zero) }
                var viewport by remember { mutableStateOf(IntSize.Zero) }
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().onSizeChanged { viewport = it }.pointerInput(bitmap) {
                    detectTransformGestures { centroid, motion, scale, _ ->
                        if (viewport.width <= 0 || viewport.height <= 0 || !scale.isFinite()) return@detectTransformGestures
                        val previous = zoom
                        zoom = (zoom * scale).coerceIn(1f, 8f)
                        val center = Offset(viewport.width / 2f, viewport.height / 2f)
                        val proposed = (pan - (centroid-center)) * (zoom / previous) + (centroid-center) + motion
                        val fit = minOf(viewport.width.toFloat() / fullImage.width, viewport.height.toFloat() / fullImage.height)
                        val maxX = ((fullImage.width * fit * zoom - viewport.width) / 2).coerceAtLeast(0f)
                        val maxY = ((fullImage.height * fit * zoom - viewport.height) / 2).coerceAtLeast(0f)
                        pan = Offset(proposed.x.coerceIn(-maxX,maxX), proposed.y.coerceIn(-maxY,maxY))
                    }
                }, contentAlignment = Alignment.Center) {
                    Image(fullImage.asImageBitmap(), null, Modifier.fillMaxSize().graphicsLayer {
                        scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y; clip = true
                    }, contentScale = ContentScale.Fit)
                }
            }
        }
    }
}
