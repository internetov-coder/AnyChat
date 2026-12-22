package com.anychat.app.nativeui.visualization

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

internal val LocalMermaidRenderer = staticCompositionLocalOf<NativeMermaidRenderer?> { null }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MermaidCard(raw: String, code: @Composable () -> Unit) {
    val renderer = LocalMermaidRenderer.current
    val dark = MaterialTheme.colorScheme.surface.luminanceValue() < 0.4f
    val input = remember(raw) {
        val parsed = runCatching { JsonParser.parseString(raw).obj() }.getOrNull()
        val source = parsed?.str("source") ?: raw
        val specified = parsed.field("colors").arr().mapNotNull { dataColor(it.asString) }
        source.trim() to List(12) { i -> specified.getOrNull(i) ?: dataPalette[i % dataPalette.size] }
    }
    val hex = remember(input) { input.second.map { "#%06X".format(it.toArgb() and 0xffffff) } }
    var finished by remember(raw, dark) { mutableStateOf(false) }
    val bytes by produceState<ByteArray?>(null, input, dark, renderer) {
        value = renderer?.let {
            suspendCancellableCoroutine { continuation ->
                it.enqueue(input.first, dark, hex) { result ->
                    if (continuation.isActive) continuation.resume(result)
                }
            }
        }
        finished = true
    }
    val bitmap by produceState<android.graphics.Bitmap?>(null, bytes) {
        value = bytes?.let { data -> withContext(Dispatchers.IO) { BitmapFactory.decodeByteArray(data, 0, data.size) } }
    }
    if (finished && bytes == null) { code(); return }
    var full by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val errorMessage = stringResource(R.string.export_failed)
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null && bytes != null) runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes!!) } ?: error("Missing output")
        }.onFailure { Toast.makeText(context, errorMessage, Toast.LENGTH_SHORT).show() }
    }
    VisualizationFrame("", code, controls = {
        TextButton(onClick = { full = true }, enabled = bitmap != null) { Text(stringResource(R.string.visualization_expand)) }
    }) {
        bitmap?.let { image ->
            val ratio = image.width.toFloat() / image.height.coerceAtLeast(1)
            Image(image.asImageBitmap(), stringResource(R.string.open_diagram),
                Modifier.fillMaxWidth().heightIn(max = 440.dp).aspectRatio(ratio.coerceIn(0.4f, 5f)))
            TextButton(onClick = { export.launch("AnyChat-diagram.png") }, enabled = bytes != null) { Text(stringResource(R.string.diagram_export)) }
        } ?: Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            LoadingIndicator(Modifier.size(28.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.diagram_loading))
        }
    }
    if (full && bitmap != null) Dialog(onDismissRequest = { full = false }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { export.launch("AnyChat-diagram.png") }) { Text(stringResource(R.string.diagram_export)) }
                    TextButton(onClick = { full = false }) { Text(stringResource(R.string.close)) }
                }
                var zoom by remember { mutableFloatStateOf(1f) }
                var pan by remember { mutableStateOf(Offset.Zero) }
                Box(Modifier.weight(1f).fillMaxWidth().pointerInput(Unit) {
                    detectTransformGestures { _, motion, scale, _ ->
                        zoom = (zoom * scale).coerceIn(1f, 6f)
                        pan = if (zoom == 1f) Offset.Zero else pan + motion
                    }
                }, contentAlignment = Alignment.Center) {
                    Image(bitmap!!.asImageBitmap(), null, Modifier.fillMaxWidth().graphicsLayer {
                        scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y
                    })
                }
            }
        }
    }
}

private fun androidx.compose.ui.graphics.Color.luminanceValue(): Float = red * .2126f + green * .7152f + blue * .0722f
