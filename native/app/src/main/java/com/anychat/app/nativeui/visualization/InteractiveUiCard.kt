package com.anychat.app.nativeui.visualization

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.anychat.app.nativeui.R
import com.anychat.app.nativeui.network.*
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.TimeUnit
import kotlin.math.round
import kotlin.coroutines.resume

private sealed interface UiNode {
    data class Text(val value: String) : UiNode
    data class Group(val title: String, val card: Boolean, val children: List<UiNode>) : UiNode
    data class Tabs(val items: List<Pair<String, UiNode>>) : UiNode
    data class Slider(val id: String, val label: String, val min: Double, val max: Double, val value: Double, val step: Double?) : UiNode
    data class Toggle(val id: String, val label: String, val value: Boolean) : UiNode
    data class Input(val id: String, val label: String, val value: String, val numeric: Boolean) : UiNode
    data class Button(val label: String, val action: String, val target: String?, val value: String?) : UiNode
    data class Table(val columns: List<String>, val rows: List<List<String>>) : UiNode
    data class Progress(val label: String, val value: Double, val binding: String?) : UiNode
    data class Calculator(val title: String, val formula: String, val inputs: List<UiNode>) : UiNode
    data class Quiz(val question: String, val options: List<String>, val answer: Int, val explanation: String) : UiNode
    data class Gallery(val title: String, val images: List<Pair<String, String>>) : UiNode
    data class Map(val title: String, val markers: List<MapMarker>) : UiNode
}

private data class UiDocument(val root: UiNode, val defaults: Map<String, String>)

private class UiReader {
    private var count = 0
    val defaults = linkedMapOf<String, String>()
    private val targets = mutableListOf<String>()

    fun read(source: String): UiDocument? = runCatching {
        require(source.length <= 36_000)
        val root = JsonParser.parseString(source).obj() ?: error("Invalid UI")
        require(root.long("version") == 1L)
        val node = node(root.field("root").obj() ?: error("Missing root"), 0)
        require(targets.all { it in defaults })
        UiDocument(node, defaults.toMap())
    }.getOrNull()

    private fun node(row: JsonObject, depth: Int): UiNode {
        require(depth <= 10 && ++count <= 100)
        fun label(key: String, max: Int = 180) = row.str(key).orEmpty().take(max)
        fun number(key: String, fallback: Double? = null): Double =
            (row.field(key)?.asDouble ?: fallback ?: error("Missing value")).also { require(it.isFinite() && kotlin.math.abs(it) <= 1e9) }
        fun id(value: String): String {
            val name = row.str("id") ?: error("Missing ID")
            require(name.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,31}")) && defaults.size < 40)
            require(defaults.put(name, value) == null)
            return name
        }
        fun children(key: String) = row.field(key).arr().also { require(it.size <= 30) }.map {
            node(it.obj() ?: error("Invalid child"), depth + 1)
        }
        return when (val type = row.str("type")) {
            "text" -> UiNode.Text(label("text", 4000))
            "card", "column", "list", "form" -> UiNode.Group(label("title"), type == "card", children("children"))
            "tabs" -> UiNode.Tabs(row.field("tabs").arr().take(10).map {
                val tab = it.obj() ?: error("Invalid tab")
                tab.str("label").orEmpty().take(80) to node(tab.field("child").obj() ?: error("Missing tab child"), depth + 1)
            }.also { require(it.isNotEmpty()) })
            "slider" -> {
                val min = number("min"); val max = number("max"); val value = number("value")
                val step = row.field("step")?.asDouble
                require(min < max && min.toFloat() < max.toFloat() && value in min..max && (step == null || step.isFinite() && step > 0))
                UiNode.Slider(id(value.toString()), label("label"), min, max, value, step)
            }
            "toggle" -> {
                val value = row.bool("value") ?: false
                UiNode.Toggle(id(value.toString()), label("label"), value)
            }
            "input" -> {
                val value = row.field("value")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty().take(1000)
                UiNode.Input(id(value), label("label"), value, row.bool("numeric") == true)
            }
            "button" -> {
                val action = row.field("action").obj() ?: error("Missing action")
                val kind = action.str("type") ?: error("Missing action type")
                require(kind in setOf("reset", "set", "copy"))
                val target = action.str("target")
                if (kind == "set") targets.add(target ?: error("Missing target"))
                UiNode.Button(label("label"), kind, target, action.field("value")?.takeIf { it.isJsonPrimitive }?.asString?.take(4000))
            }
            "table" -> UiNode.Table(row.field("columns").arr().take(20).map { it.asString.take(80) },
                row.field("rows").arr().take(100).map { line -> line.arr().take(20).map { it.asString.take(180) } })
            "progress" -> {
                val binding = row.str("binding")
                if (binding != null) targets.add(binding)
                UiNode.Progress(label("label"), number("value", 0.0).coerceIn(0.0, 1.0), binding)
            }
            "calculator", "simulation" -> {
                val formula = label("formula", 512)
                require(formula.isNotBlank())
                val inputs = children("inputs")
                require(inputs.all { it is UiNode.Slider || it is UiNode.Input && it.numeric })
                UiNode.Calculator(label("title"), formula, inputs)
            }
            "quiz" -> {
                val options = row.field("options").arr().take(12).map { it.asString.take(300) }
                val answer = number("answer").toInt()
                require(answer in options.indices && options.size >= 2)
                UiNode.Quiz(label("question", 600), options, answer, label("explanation", 1000))
            }
            "gallery" -> UiNode.Gallery(label("title"), row.field("images").arr().take(12).map {
                val image = it.obj()
                val url = image.str("url") ?: error("Missing URL")
                require(url.toHttpUrlOrNull()?.isHttps == true)
                url to image.str("label").orEmpty().take(120)
            })
            "map" -> UiNode.Map(label("title"), row.field("markers").arr().take(60).mapIndexed { index, item ->
                val marker = item.obj()
                val lat = marker.field("lat")!!.asDouble
                val lon = marker.field("lon")!!.asDouble
                require(lat in -90.0..90.0 && lon in -180.0..180.0)
                MapMarker(lat, lon, marker.str("label").orEmpty().take(100),
                    dataColor(marker.str("color")) ?: dataPalette[index % dataPalette.size], marker.str("description").orEmpty().take(300))
            })
            else -> error("Unsupported component")
        }
    }
}

@Composable
internal fun InteractiveUiCard(source: String, code: @Composable () -> Unit) {
    val document = remember(source) { UiReader().read(source) }
    if (document == null) { code(); return }
    val gson = remember { Gson() }
    var stateJson by rememberSaveable(source.hashCode()) { mutableStateOf(gson.toJson(document.defaults)) }
    val values: Map<String, String> = remember(stateJson) {
        runCatching { gson.fromJson<Map<String, String>>(stateJson, object : TypeToken<Map<String, String>>() {}.type) }
            .getOrDefault(document.defaults)
    }
    val update: (String, String) -> Unit = { id, value -> if (id in document.defaults) stateJson = gson.toJson(values + (id to value)) }
    VisualizationFrame("", code) {
        UiRenderer(document.root, values, update, reset = { stateJson = gson.toJson(document.defaults) })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UiRenderer(node: UiNode, values: Map<String, String>, change: (String, String) -> Unit, reset: () -> Unit) {
    when (node) {
        is UiNode.Text -> Text(node.value, style = MaterialTheme.typography.bodyMedium)
        is UiNode.Group -> {
            val body: @Composable () -> Unit = {
                Column(Modifier.fillMaxWidth().padding(if (node.card) 12.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    if (node.title.isNotBlank()) Text(node.title, style = MaterialTheme.typography.titleMedium)
                    node.children.forEachIndexed { i, child -> key(i) { UiRenderer(child, values, change, reset) } }
                }
            }
            if (node.card) Card { body() } else body()
        }
        is UiNode.Tabs -> {
            var selected by rememberSaveable { mutableIntStateOf(0) }
            ScrollableTabRow(selectedTabIndex = selected.coerceIn(node.items.indices)) {
                node.items.forEachIndexed { i, tab -> Tab(selected == i, { selected = i }, text = { Text(tab.first) }) }
            }
            UiRenderer(node.items[selected.coerceIn(node.items.indices)].second, values, change, reset)
        }
        is UiNode.Slider -> {
            val value = values[node.id]?.toDoubleOrNull()?.takeIf(Double::isFinite)?.coerceIn(node.min, node.max) ?: node.value
            Text("${node.label} · ${displayNumber(value)}", style = MaterialTheme.typography.labelMedium)
            Slider(value = value.toFloat(), onValueChange = {
                val adjusted = node.step?.let { step -> node.min + round((it - node.min) / step) * step } ?: it.toDouble()
                change(node.id, adjusted.coerceIn(node.min, node.max).toString())
            }, valueRange = node.min.toFloat()..node.max.toFloat())
        }
        is UiNode.Toggle -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(node.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(values[node.id]?.toBooleanStrictOrNull() ?: node.value, { change(node.id, it.toString()) })
        }
        is UiNode.Input -> OutlinedTextField(values[node.id] ?: node.value, { value ->
            if (value.length <= 1000 && (!node.numeric || value.matches(Regex("[-+]?[0-9]*[.,]?[0-9]*")))) change(node.id, value)
        }, label = { Text(node.label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        is UiNode.Button -> {
            val context = LocalContext.current
            FilledTonalButton(onClick = {
                when (node.action) {
                    "reset" -> reset()
                    "set" -> if (node.target != null && node.value != null) change(node.target, node.value)
                    "copy" -> {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("AnyChat", node.value.orEmpty()))
                    }
                }
            }) { Text(node.label) }
        }
        is UiNode.Table -> Column(Modifier.horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            (listOf(node.columns) + node.rows).forEachIndexed { i, row ->
                Row {
                    row.forEach { cell -> Text(cell, Modifier.width(124.dp).padding(8.dp),
                        style = if (i == 0) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium) }
                }
                HorizontalDivider()
            }
        }
        is UiNode.Progress -> {
            val amount = (node.binding?.let { values[it]?.toDoubleOrNull()?.takeIf(Double::isFinite) } ?: node.value).coerceIn(0.0, 1.0).toFloat()
            Text("${node.label} · ${(amount * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
            LinearProgressIndicator(progress = { amount }, modifier = Modifier.fillMaxWidth())
        }
        is UiNode.Calculator -> {
            if (node.title.isNotBlank()) Text(node.title, style = MaterialTheme.typography.titleMedium)
            node.inputs.forEach { UiRenderer(it, values, change, reset) }
            val variables = node.inputs.mapNotNull {
                when (it) {
                    is UiNode.Slider -> it.id to (values[it.id]?.toDoubleOrNull()?.takeIf(Double::isFinite)?.coerceIn(it.min, it.max) ?: it.value)
                    is UiNode.Input -> it.id to (values[it.id]?.replace(',', '.')?.toDoubleOrNull()?.takeIf(Double::isFinite) ?: 0.0)
                    else -> null
                }
            }.toMap()
            val result = remember(node.formula, variables) { NativeMath.evaluate(node.formula, variables, 0.0, 1.0, 2)?.firstOrNull() }
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
                Text(if (result != null && result.isFinite()) displayNumber(result) else stringResource(R.string.calculation_invalid),
                    Modifier.padding(16.dp), style = MaterialTheme.typography.headlineSmall)
            }
        }
        is UiNode.Quiz -> {
            var choice by rememberSaveable { mutableIntStateOf(-1) }
            Text(node.question, style = MaterialTheme.typography.titleMedium)
            node.options.forEachIndexed { i, label ->
                Surface(onClick = { choice = i }, color = if (choice == i) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    shape = MaterialTheme.shapes.medium) {
                    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(choice == i, onClick = null)
                        Spacer(Modifier.width(8.dp))
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (choice >= 0) {
                Text(stringResource(if (choice == node.answer) R.string.quiz_correct else R.string.quiz_incorrect), color = if (choice == node.answer) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                if (node.explanation.isNotBlank()) Text(node.explanation, style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { choice = -1 }) { Text(stringResource(R.string.reset)) }
            }
        }
        is UiNode.Gallery -> {
            if (node.title.isNotBlank()) Text(node.title, style = MaterialTheme.typography.titleMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                node.images.forEach { (url, label) -> GalleryImage(url, label) }
            }
        }
        is UiNode.Map -> {
            if (node.title.isNotBlank()) Text(node.title, style = MaterialTheme.typography.titleMedium)
            OfflineMap(node.markers)
        }
    }
}

private val imageClient = OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
    .followRedirects(false).followSslRedirects(false).build()

private val galleryCache = object : android.util.LruCache<String, android.graphics.Bitmap>(8 * 1024 * 1024) {
    override fun sizeOf(key: String, value: android.graphics.Bitmap) = value.byteCount
}
private data class GalleryResult(val finished: Boolean = false, val bitmap: android.graphics.Bitmap? = null)

@Composable
private fun GalleryImage(url: String, label: String) {
    var attempt by rememberSaveable(url) { mutableIntStateOf(0) }
    val result by produceState(GalleryResult(), attempt, url) {
        value = GalleryResult()
        if (attempt == 0) return@produceState
        val cached = galleryCache.get(url)
        val bitmap = cached ?: kotlinx.coroutines.suspendCancellableCoroutine<android.graphics.Bitmap?> { continuation ->
            val call = imageClient.newCall(Request.Builder().url(url).build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) { if (continuation.isActive) continuation.resume(null) }
                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    val image = runCatching {
                        response.use { reply ->
                            val body = reply.body ?: return@use null
                            val source = body.source()
                            if (!reply.isSuccessful || source.request(6L * 1024 * 1024 + 1)) return@use null
                            val bytes = source.readByteArray()
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@use null
                            var sample = 1
                            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 800) sample *= 2
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                        }
                    }.getOrNull()
                    if (image != null) galleryCache.put(url, image)
                    if (continuation.isActive) continuation.resume(image)
                }
            })
        }
        value = GalleryResult(true, bitmap)
    }
    val uri = LocalUriHandler.current
    Card(Modifier.width(180.dp)) {
        val image = result.bitmap
        if (image != null) Image(image.asImageBitmap(), label, Modifier.fillMaxWidth().height(140.dp), contentScale = ContentScale.Fit)
        else if (attempt > 0 && !result.finished) Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) }
        else FilledTonalButton(onClick = { attempt++ }, modifier = Modifier.padding(8.dp)) { Text(stringResource(if (attempt == 0) R.string.open_attachment else R.string.retry)) }
        if (attempt > 0 && result.finished && image == null) Text(stringResource(R.string.diagram_render_failed), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { runCatching { uri.openUri(url) } }) { Text(label.ifBlank { stringResource(R.string.markdown_link) }) }
    }
}
