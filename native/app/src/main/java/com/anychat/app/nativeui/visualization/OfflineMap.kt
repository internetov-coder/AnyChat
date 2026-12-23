package com.anychat.app.nativeui.visualization

import android.content.Context
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.anychat.app.nativeui.R
import com.anychat.app.nativeui.network.*
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.zip.GZIPInputStream
import kotlin.math.abs

internal data class MapMarker(val lat: Double, val lon: Double, val label: String, val color: Color, val description: String)
private data class MapPlace(val x: Float, val y: Float, val rank: Int, val labels: List<String>) {
    fun label(language: String): String = labels.getOrNull(when (language) { "ru" -> 1; "uk" -> 2; else -> 0 })?.takeIf(String::isNotBlank) ?: labels.firstOrNull().orEmpty()
}
private data class WorldShape(val path: Path, val bounds: Rect)
private data class World(val paths: List<WorldShape>, val places: List<MapPlace>)

private object WorldData {
    private val cache = mutableMapOf<Boolean, World>()
    @Synchronized fun load(context: Context, detailed: Boolean): World {
        cache[detailed]?.let { return it }
        val file = if (detailed) "world-detail.json.gz" else "world-overview.json.gz"
        val root = context.assets.open(file).use { input -> GZIPInputStream(input).bufferedReader().use { JsonParser.parseReader(it).obj() } }
        val polygons = root.field("polygons").arr().map { polygon ->
            val path = Path().apply {
                fillType = PathFillType.EvenOdd
                polygon.arr().forEach { ring ->
                    val coordinates = ring.arr()
                    if (coordinates.size < 4 || coordinates.size % 2 != 0) return@forEach
                    var x = 0; var y = 0
                    for (i in coordinates.indices step 2) {
                        x += coordinates[i].asInt; y += coordinates[i + 1].asInt
                        if (i == 0) moveTo(x / 60_000f, y / 60_000f) else lineTo(x / 60_000f, y / 60_000f)
                    }
                    close()
                }
            }
            WorldShape(path, path.getBounds())
        }
        val places = (root.field("countries").arr() + if (detailed) root.field("cities").arr() else emptyList()).mapNotNull {
            val fields = it.arr()
            if (fields.size < 4) return@mapNotNull null
            MapPlace(fields[0].asInt / 60_000f, fields[1].asInt / 60_000f, fields[2].asInt, fields.drop(3).take(3).map { value -> value.asString })
        }
        return World(polygons, places).also { cache[detailed] = it }
    }
}

internal fun wrapMapX(x: Float): Float = ((x % 1f) + 1f) % 1f
internal fun mapDeltaX(x: Float, center: Float): Float = wrapMapX(x - center + .5f) - .5f
private fun markerPoint(marker: MapMarker) = Offset(((marker.lon + 180) / 360).toFloat(), ((90 - marker.lat) / 180).toFloat())

internal data class MapViewport(val x: Float, val y: Float, val zoom: Float) {
    fun clamped(width: Float, height: Float): MapViewport {
        val halfHeight = if (width > 0) (height / (width * zoom)).coerceIn(0f, .5f) else .5f
        return MapViewport(wrapMapX(x), y.coerceIn(halfHeight, 1f - halfHeight), zoom.coerceIn(1f, 16f))
    }

    fun project(point: Offset, width: Float, height: Float): Offset = Offset(
        width * .5f + mapDeltaX(point.x, x) * width * zoom,
        height * .5f + (point.y - y) * width * zoom * .5f,
    )

    companion object {
        fun fit(points: List<Offset>, aspect: Float = 2f): MapViewport {
            if (points.isEmpty()) return MapViewport(.5f, .5f, 1f)
            val sorted = points.map { wrapMapX(it.x) }.sorted()
            var largestGap = -1f
            var start = sorted.first()
            sorted.forEachIndexed { i, value ->
                val next = if (i == sorted.lastIndex) sorted.first() + 1f else sorted[i + 1]
                if (next - value > largestGap) { largestGap = next - value; start = next }
            }
            val xSpan = (1f - largestGap).coerceAtLeast(0f)
            val ymin = points.minOf { it.y }; val ymax = points.maxOf { it.y }
            val span = maxOf(xSpan, (ymax - ymin) * aspect * .5f, .07f)
            return MapViewport(wrapMapX(start + xSpan / 2f), (ymin + ymax) / 2f, (.78f / span).coerceIn(1f, 8f))
                .clamped(1f, 1f / aspect.coerceAtLeast(.1f))
        }
    }
}

private data class MarkerGroup(val indices: MutableList<Int>, var center: Offset)
private fun markerGroups(markers: List<MapMarker>, viewport: MapViewport, width: Float, height: Float, threshold: Float): List<MarkerGroup> {
    val groups = mutableListOf<MarkerGroup>()
    markers.forEachIndexed { index, marker ->
        val point = viewport.project(markerPoint(marker), width, height)
        if (point.x !in -threshold..(width + threshold) || point.y !in -threshold..(height + threshold)) return@forEachIndexed
        val group = groups.firstOrNull { (point - it.center).getDistance() <= threshold }
        if (group == null) groups.add(MarkerGroup(mutableListOf(index), point))
        else {
            val count = group.indices.size
            group.center = Offset((group.center.x * count + point.x) / (count + 1), (group.center.y * count + point.y) / (count + 1))
            group.indices.add(index)
        }
    }
    return groups
}

@Composable
internal fun OfflineMap(markers: List<MapMarker>) {
    val context = LocalContext.current
    val language = LocalConfiguration.current.locales[0].language
    val key = remember(markers) { markers.hashCode() }
    val initial = remember(markers) { MapViewport.fit(markers.map(::markerPoint)) }
    var x by rememberSaveable(key) { mutableFloatStateOf(initial.x) }
    var y by rememberSaveable(key) { mutableFloatStateOf(initial.y) }
    var zoom by rememberSaveable(key) { mutableFloatStateOf(initial.zoom) }
    var selected by rememberSaveable(key) { mutableIntStateOf(-1) }
    var full by remember { mutableStateOf(false) }
    val viewport = MapViewport(x, y, zoom)
    fun move(next: MapViewport) { x = next.x; y = next.y; zoom = next.zoom }
    var world by remember { mutableStateOf<World?>(null) }
    LaunchedEffect(zoom >= 2f) {
        val detailed = zoom >= 2f
        val loaded = withContext(Dispatchers.IO) { runCatching { WorldData.load(context.applicationContext, detailed) }.getOrNull() }
        if (loaded != null) world = loaded
    }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth()) {
            MapCanvas(markers, world, language, viewport, selected, Modifier.fillMaxWidth().aspectRatio(1.8f), false, ::move, { selected = it })
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.map_offline), style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = { move(initial); selected = -1 }) { Icon(Icons.Default.Refresh, stringResource(R.string.map_reset), Modifier.size(20.dp)) }
                TextButton(onClick = { full = true }) { Text(stringResource(R.string.visualization_expand)) }
            }
        }
    }
    MarkerDetails(markers.getOrNull(selected))
    if (full) Dialog(onDismissRequest = { full = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.map_offline), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    IconButton(onClick = { move(initial); selected = -1 }) { Icon(Icons.Default.Refresh, stringResource(R.string.map_reset)) }
                    TextButton(onClick = { full = false }) { Text(stringResource(R.string.close)) }
                }
                MapCanvas(markers, world, language, viewport, selected, Modifier.fillMaxWidth().weight(1f), true, ::move, { selected = it })
                MarkerDetails(markers.getOrNull(selected))
            }
        }
    }
}

@Composable
private fun MarkerDetails(marker: MapMarker?) {
    if (marker == null) return
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(marker.label, style = MaterialTheme.typography.titleSmall)
            if (marker.description.isNotBlank()) Text(marker.description, style = MaterialTheme.typography.bodySmall)
            Text("${displayNumber(marker.lat)}, ${displayNumber(marker.lon)}", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun MapCanvas(markers: List<MapMarker>, world: World?, language: String, viewport: MapViewport, selected: Int,
                      modifier: Modifier, fullScreen: Boolean, onViewport: (MapViewport) -> Unit, onSelect: (Int) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val current by rememberUpdatedState(viewport)
    val currentSelection by rememberUpdatedState(selected)
    val move by rememberUpdatedState(onViewport)
    val select by rememberUpdatedState(onSelect)
    Canvas(modifier.pointerInput(markers, fullScreen) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var claimed = false
            var accumulatedPan = Offset.Zero
            var accumulatedZoom = 1f
            do {
                val event = awaitPointerEvent()
                if (!claimed && event.changes.any { it.isConsumed }) break
                val pan = event.calculatePan()
                val scale = event.calculateZoom()
                val pointers = event.changes.count { it.pressed }
                if (!claimed) {
                    accumulatedPan += pan
                    accumulatedZoom *= scale
                    val horizontal = abs(accumulatedPan.x) > abs(accumulatedPan.y)
                    val permitted = pointers > 1 || fullScreen || (current.zoom > 1.01f && horizontal)
                    val pinch = abs(1f - accumulatedZoom) * event.calculateCentroidSize(useCurrent = false)
                    if (permitted && maxOf(accumulatedPan.getDistance(), pinch) > viewConfiguration.touchSlop) claimed = true
                    else if (!permitted && abs(accumulatedPan.y) > viewConfiguration.touchSlop) break
                }
                if (claimed) {
                    val centroid = event.calculateCentroid(useCurrent = false)
                    if (centroid.x.isFinite() && centroid.y.isFinite() && scale.isFinite()) {
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val height = size.height.toFloat().coerceAtLeast(1f)
                        val old = current.clamped(width, height)
                        val nextZoom = (old.zoom * scale).coerceIn(1f, 16f)
                        val worldX = old.x + (centroid.x - width / 2) / (width * old.zoom)
                        val worldY = old.y + (centroid.y - height / 2) / (width * old.zoom * .5f)
                        move(MapViewport(worldX - (centroid.x + pan.x - width / 2) / (width * nextZoom),
                            worldY - (centroid.y + pan.y - height / 2) / (width * nextZoom * .5f), nextZoom).clamped(width, height))
                    }
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            } while (event.changes.any { it.pressed })
        }
    }.pointerInput(markers) {
        detectTapGestures { tap ->
            val width = size.width.toFloat(); val height = size.height.toFloat()
            val view = current.clamped(width, height)
            val groups = markerGroups(markers, view, width, height, 18.dp.toPx())
            val group = groups.minByOrNull { (tap - it.center).getDistance() }?.takeIf { (tap - it.center).getDistance() <= 28.dp.toPx() }
            if (group == null) select(-1)
            else if (group.indices.size > 1 && view.zoom < 15f) {
                val center = markerPoint(markers[group.indices.first()])
                move(MapViewport(center.x, center.y, (view.zoom * 2).coerceAtMost(16f)).clamped(width, height))
                select(group.indices.first())
            } else {
                val next = (group.indices.indexOf(currentSelection) + 1) % group.indices.size
                select(group.indices[next])
            }
        }
    }) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val view = viewport.clamped(size.width, size.height)
        val sx = size.width * view.zoom; val sy = sx * .5f
        val left = view.x - size.width / (2 * sx); val right = view.x + size.width / (2 * sx)
        val top = view.y - size.height / (2 * sy); val bottom = view.y + size.height / (2 * sy)
        clipRect {
            drawRect(scheme.surfaceContainerHigh)
            for (shift in -1..1) {
                withTransform({ translate(size.width / 2 - (view.x - shift) * sx, size.height / 2 - view.y * sy); scale(sx, sy, Offset.Zero) }) {
                    world?.paths?.forEach { shape ->
                        val b = shape.bounds
                        if (b.right + shift >= left && b.left + shift <= right && b.bottom >= top && b.top <= bottom) {
                            drawPath(shape.path, scheme.secondaryContainer)
                            drawPath(shape.path, scheme.outlineVariant, style = Stroke(.65.dp.toPx() / sx))
                        }
                    }
                }
            }
            val groups = markerGroups(markers, view, size.width, size.height, 18.dp.toPx())
            val occupied = groups.map { group -> val radius = 12.dp.toPx(); Rect(group.center.x-radius, group.center.y-radius, group.center.x+radius, group.center.y+radius) }.toMutableList()
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10.sp.toPx(); color = scheme.onSurface.toArgb() }
            fun label(text: String, point: Offset, marker: Boolean): Boolean {
                val content = text.take(32)
                if (content.isBlank()) return false
                val width = paint.measureText(content) + 8.dp.toPx()
                val height = paint.textSize + 5.dp.toPx()
                if (width > size.width || height > size.height) return false
                val gap = 14.dp.toPx()
                val positions = if (marker) listOf(Offset(point.x + gap, point.y - height - gap), Offset(point.x - width - gap, point.y - height - gap),
                    Offset(point.x + gap, point.y + gap), Offset(point.x - width - gap, point.y + gap),
                    Offset(point.x + gap, point.y - height / 2), Offset(point.x - width - gap, point.y - height / 2))
                    else listOf(Offset(point.x - width / 2, point.y - height / 2))
                val rect = positions.map { pos ->
                    val left = pos.x.coerceIn(0f, size.width - width)
                    val top = pos.y.coerceIn(0f, size.height - height)
                    Rect(left, top, left + width, top + height)
                }.firstOrNull { candidate -> occupied.none { it.overlaps(candidate) } } ?: return false
                if (marker) drawRoundRect(scheme.surface.copy(alpha = .95f), rect.topLeft, rect.size, CornerRadius(5.dp.toPx(), 5.dp.toPx()))
                drawContext.canvas.nativeCanvas.drawText(content, rect.left + 4.dp.toPx(), rect.top + paint.textSize, paint)
                occupied.add(rect)
                return true
            }
            groups.sortedByDescending { selected in it.indices }.forEach { group ->
                val markerIndex = selected.takeIf { it in group.indices } ?: group.indices.first()
                val marker = markers[markerIndex]
                val cluster = group.indices.size > 1
                val radius = if (cluster) 10.dp.toPx() else if (selected == markerIndex) 7.dp.toPx() else 5.dp.toPx()
                drawCircle(scheme.surface, radius + 2.dp.toPx(), group.center)
                drawCircle(marker.color, radius, group.center)
                if (cluster) {
                    val count = group.indices.size.toString()
                    val countPaint = Paint(paint).apply { color = if (marker.color.luminance() > .179f) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
                    drawContext.canvas.nativeCanvas.drawText(count, group.center.x - countPaint.measureText(count) / 2,
                        group.center.y - (countPaint.ascent() + countPaint.descent()) / 2, countPaint)
                }
                if (!cluster || selected in group.indices) label(marker.label, group.center, true)
            }
            paint.color = scheme.onSurfaceVariant.toArgb()
            var count = 0
            for (place in world?.places.orEmpty()) {
                if (count >= 32) break
                if (view.zoom <= 3f && place.rank < 2) continue
                val point = view.project(Offset(place.x, place.y), size.width, size.height)
                if (point.x in 5f..size.width && point.y in 5f..size.height && label(place.label(language), point, false)) count++
            }
        }
    }
}
