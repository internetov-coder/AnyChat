package com.anychat.app.nativeui.visualization

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.anychat.app.nativeui.network.*
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.min

internal data class MapMarker(val lat: Double, val lon: Double, val label: String, val color: Color, val description: String)
private data class MapPlace(val x: Float, val y: Float, val rank: Int, val label: String)
private data class World(val paths: List<List<FloatArray>>, val places: List<MapPlace>)

private object WorldData {
    private val cache = mutableMapOf<String, World>()
    @Synchronized fun load(context: Context, detailed: Boolean, language: String): World {
        val key = "$detailed:$language"
        cache[key]?.let { return it }
        val file = if (detailed) "world-detail.json.gz" else "world-overview.json.gz"
        val root = context.assets.open(file).use { input -> GZIPInputStream(input).bufferedReader().use { JsonParser.parseReader(it).obj() } }
        val polygons = root.field("polygons").arr().map { polygon ->
            polygon.arr().map { ring ->
                val entries = ring.arr()
                var x = 0; var y = 0
                FloatArray(entries.size).also { points ->
                    for (i in entries.indices step 2) {
                        x += entries[i].asInt; y += entries[i+1].asInt
                        points[i] = x / 60_000f
                        points[i+1] = y / 60_000f
                    }
                }
            }
        }
        val places = (root.field("countries").arr() + if (detailed) root.field("cities").arr() else emptyList()).mapNotNull {
            val fields = it.arr()
            if (fields.size < 4) return@mapNotNull null
            val index = when (language) { "ru" -> 4; "uk" -> 5; else -> 3 }
            MapPlace(fields[0].asInt / 60_000f, fields[1].asInt / 60_000f, fields[2].asInt, fields.getOrNull(index)?.asString ?: fields[3].asString)
        }
        return World(polygons, places).also { cache[key] = it }
    }
}

private fun markerPoint(marker: MapMarker) = Offset(((marker.lon + 180) / 360).toFloat(), ((90 - marker.lat) / 180).toFloat())

@Composable
internal fun OfflineMap(markers: List<MapMarker>) {
    val context = LocalContext.current
    val language = LocalConfiguration.current.locales[0].language
    val initial = remember(markers) {
        val points = markers.map(::markerPoint)
        if (points.isEmpty()) Offset(.5f, .5f) to 1f else {
            val xmin = points.minOf { it.x }; val xmax = points.maxOf { it.x }
            val ymin = points.minOf { it.y }; val ymax = points.maxOf { it.y }
            val span = maxOf(xmax-xmin, ymax-ymin, .06f)
            Offset((xmin+xmax)/2, (ymin+ymax)/2) to (.75f/span).coerceIn(1f, 7f)
        }
    }
    var center by remember(markers) { mutableStateOf(initial.first) }
    var zoom by remember(markers) { mutableFloatStateOf(initial.second) }
    var selected by remember(markers) { mutableIntStateOf(-1) }
    val world by produceState<World?>(null, zoom >= 2f, language) {
        value = withContext(Dispatchers.IO) { runCatching { WorldData.load(context.applicationContext, zoom >= 2f, language) }.getOrNull() }
    }
    val scheme = MaterialTheme.colorScheme
    val land = scheme.secondaryContainer
    val water = scheme.surfaceContainerHigh
    Surface(shape = MaterialTheme.shapes.medium, color = water) {
        Canvas(Modifier.fillMaxWidth().height(220.dp)
            .pointerInput(markers) {
                detectTransformGestures { _, pan, scale, _ ->
                    zoom = (zoom * scale).coerceIn(1f, 16f)
                    center = Offset((center.x - pan.x / (size.width * zoom)).coerceIn(0f, 1f),
                        (center.y - pan.y / (size.height * zoom)).coerceIn(0f, 1f))
                }
            }.pointerInput(markers) {
                detectTapGestures { point ->
                    selected = markers.indices.minByOrNull { i ->
                        val p = markerPoint(markers[i])
                        val x = size.width * (.5f + (p.x - center.x) * zoom)
                        val y = size.height * (.5f + (p.y - center.y) * zoom)
                        (point - Offset(x,y)).getDistance()
                    }?.takeIf { i ->
                        val p = markerPoint(markers[i])
                        (point - Offset(size.width * (.5f+(p.x-center.x)*zoom), size.height * (.5f+(p.y-center.y)*zoom))).getDistance() < 26.dp.toPx()
                    } ?: -1
                }
            }) {
            fun projected(x: Float, y: Float) = Offset(size.width * (.5f + (x-center.x)*zoom), size.height * (.5f + (y-center.y)*zoom))
            clipRect {
                drawRect(water)
                world?.paths?.forEach { polygon ->
                    val path = Path().apply {
                        fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
                        polygon.forEach { ring ->
                            if (ring.size >= 4) {
                                val p = projected(ring[0], ring[1])
                                moveTo(p.x, p.y)
                                for (i in 2 until ring.size step 2) {
                                    val next = projected(ring[i], ring[i+1])
                                    lineTo(next.x, next.y)
                                }
                                close()
                            }
                        }
                    }
                    drawPath(path, land)
                    drawPath(path, scheme.outlineVariant, style = Stroke(.65.dp.toPx()))
                }
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = scheme.onSurfaceVariant.toArgb()
                    textSize = 9.dp.toPx()
                }
                val occupied = mutableListOf<Offset>()
                markers.forEach { marker -> markerPoint(marker).let { occupied.add(projected(it.x, it.y)) } }
                var count = 0
                world?.places?.forEach { place ->
                    if (count < 24 && (zoom > 3 || place.rank >= 2)) {
                        val point = projected(place.x, place.y)
                        if (point.x in 5f..size.width && point.y in 8f..size.height && occupied.none { abs(it.x-point.x) < 55.dp.toPx() && abs(it.y-point.y) < 16.dp.toPx() }) {
                            drawContext.canvas.nativeCanvas.drawText(place.label.take(28), point.x, point.y, paint)
                            occupied.add(point); count++
                        }
                    }
                }
                markers.forEachIndexed { i, marker ->
                    val p = markerPoint(marker); val point = projected(p.x, p.y)
                    drawCircle(scheme.surface, if (selected == i) 8.dp.toPx() else 6.dp.toPx(), point)
                    drawCircle(marker.color, if (selected == i) 6.dp.toPx() else 4.dp.toPx(), point)
                }
            }
        }
    }
    markers.getOrNull(selected)?.let { marker ->
        Text(marker.label, style = MaterialTheme.typography.titleSmall)
        if (marker.description.isNotBlank()) Text(marker.description, style = MaterialTheme.typography.bodySmall)
        Text("${displayNumber(marker.lat)}, ${displayNumber(marker.lon)}", style = MaterialTheme.typography.labelSmall)
    }
}
