package com.anychat.app.nativeui.visualization

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anychat.app.nativeui.R
import com.anychat.app.nativeui.network.*
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.*

object NativeMath {
    private val available = runCatching { System.loadLibrary("anychat_math") }.isSuccess
    @JvmStatic external fun sample(formula: String, names: String, values: DoubleArray, left: Double, right: Double, points: Int): DoubleArray?
    fun evaluate(formula: String, coefficients: Map<String, Double>, left: Double, right: Double, points: Int): DoubleArray? =
        if (!available) null else runCatching {
            sample(formula, coefficients.keys.joinToString(","), coefficients.values.toDoubleArray(), left, right, points)
        }.getOrNull()
}

private data class Curve(val label: String, val formula: String, val color: Color)
private data class Coefficient(val name: String, val min: Double, val max: Double, val value: Double)
private data class MathPoint(val x: Double, val y: Double, val label: String?, val color: Color)
private data class Shape(val vertices: List<Pair<Double, Double>>, val closed: Boolean, val color: Color)
private data class Plane(val title: String, val left: Double, val right: Double, val bottom: Double, val top: Double,
    val curves: List<Curve>, val coefficients: List<Coefficient>, val points: List<MathPoint>, val shapes: List<Shape>)

private fun parsePlane(source: String): Plane? = runCatching {
    require(source.length <= 24_000)
    val root = JsonParser.parseString(source).obj() ?: error("Invalid plot")
    fun numeric(value: com.google.gson.JsonElement?): Double = value!!.asDouble.also { require(it.isFinite() && abs(it) <= 1e9) }
    val bounds = root.field("bounds").arr().map(::numeric)
    require(bounds.size == 4 && bounds[1] - bounds[0] >= 1e-9 && bounds[3] - bounds[2] >= 1e-9)
    val curves = root.field("functions").arr().take(8).mapIndexed { i, item ->
        val row = item.obj()
        val formula = row.str("formula") ?: error("Missing formula")
        require(formula.length in 1..512)
        Curve(row.str("label")?.take(100) ?: formula, formula,
            dataColor(row.str("color")) ?: dataPalette[i % dataPalette.size])
    }
    val coefficients = root.field("coefficients").arr().take(12).map { item ->
        val row = item.obj()
        val name = row.str("name") ?: error("Missing coefficient")
        require(name.matches(Regex("[a-zA-Z][a-zA-Z0-9_]{0,15}")) && name !in setOf("x", "pi", "e"))
        val a = numeric(row.field("min")); val b = numeric(row.field("max")); val value = numeric(row.field("value"))
        require(a < b && a.toFloat() < b.toFloat() && value in a..b)
        Coefficient(name, a, b, value)
    }
    require(coefficients.map { it.name }.distinct().size == coefficients.size)
    val points = root.field("points").arr().take(40).mapIndexed { i, item ->
        val row = item.obj()
        MathPoint(numeric(row.field("x")), numeric(row.field("y")), row.str("label")?.take(50),
            dataColor(row.str("color")) ?: dataPalette[(i + curves.size) % dataPalette.size])
    }
    fun point(value: com.google.gson.JsonElement): Pair<Double, Double> {
        val coordinates = value.arr()
        require(coordinates.size == 2)
        return numeric(coordinates[0]) to numeric(coordinates[1])
    }
    val shapes = root.field("shapes").arr().take(20).mapIndexed { i, item ->
        val row = item.obj()
        val color = dataColor(row.str("color")) ?: dataPalette[(i + curves.size + points.size) % dataPalette.size]
        when (row.str("type")) {
            "circle", "ellipse" -> {
                val center = point(row.field("center") ?: error("No center"))
                val rx = numeric(row.field("radius") ?: row.field("rx"))
                val ry = numeric(row.field("radius") ?: row.field("ry"))
                require(rx > 0 && ry > 0)
                Shape(List(72) { n -> center.first + rx * cos(n * PI / 36) to center.second + ry * sin(n * PI / 36) }, true, color)
            }
            "segment", "polyline", "polygon" -> {
                val vertices = row.field("vertices").arr().take(40).map(::point)
                require(vertices.size >= if (row.str("type") == "polygon") 3 else 2)
                Shape(vertices, row.str("type") == "polygon", color)
            }
            else -> error("Invalid shape")
        }
    }
    require(curves.isNotEmpty() || points.isNotEmpty() || shapes.isNotEmpty())
    Plane(root.str("title").orEmpty().take(140), bounds[0], bounds[1], bounds[2], bounds[3], curves, coefficients, points, shapes)
}.getOrNull()

internal fun plotTickStep(range: Double, target: Int): Double {
    require(range.isFinite() && range > 0)
    val raw = range / target.coerceIn(2, 12)
    val power = 10.0.pow(floor(log10(raw)))
    return listOf(1.0, 2.0, 5.0, 10.0).first { it * power >= raw } * power
}

@Composable
internal fun MathPlaneCard(source: String, code: @Composable () -> Unit) {
    val plane = remember(source) { parsePlane(source) }
    if (plane == null) { code(); return }
    var values by rememberSaveable(source.hashCode()) { mutableStateOf(plane.coefficients.map { it.value }.toDoubleArray()) }
    val coefficients = remember(plane, values) { plane.coefficients.mapIndexed { index, coefficient -> coefficient.name to values[index] }.toMap() }
    val samples by produceState<List<DoubleArray?>>(emptyList(), plane, coefficients) {
        delay(32)
        value = withContext(Dispatchers.Default) {
            plane.curves.map { NativeMath.evaluate(it.formula, coefficients, plane.left, plane.right, 500) }
        }
    }
    var hidden by rememberSaveable(source.hashCode()) { mutableStateOf(BooleanArray(plane.curves.size)) }
    val scheme = MaterialTheme.colorScheme
    val title = plane.title.takeUnless { title -> plane.curves.size == 1 && (title == plane.curves[0].label || title == plane.curves[0].formula) }.orEmpty()
    VisualizationFrame(title, code) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(1.08f)) {
            val tickPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = scheme.onSurfaceVariant.toArgb(); textSize = 10.sp.toPx() }
            val labelPaint = android.graphics.Paint(tickPaint).apply { color = scheme.onSurface.toArgb() }
            val rangeX = plane.right - plane.left
            val rangeY = plane.top - plane.bottom
            val left = maxOf(34.dp.toPx(), tickPaint.measureText(displayNumber(plane.bottom).take(12)), tickPaint.measureText(displayNumber(plane.top).take(12))) + 6.dp.toPx()
            val right = size.width - 18.dp.toPx()
            val top = 12.dp.toPx()
            val bottom = size.height - maxOf(26.dp.toPx(), tickPaint.textSize * 1.7f)
            if (right - left <= 20.dp.toPx() || bottom - top <= 20.dp.toPx()) return@Canvas
            fun x(value: Double) = (left + (value - plane.left) / rangeX * (right - left)).toFloat()
            fun y(value: Double) = (bottom - (value - plane.bottom) / rangeY * (bottom - top)).toFloat()
            val dx = plotTickStep(rangeX, ((right - left) / maxOf(46.dp.toPx(), tickPaint.textSize * 4)).toInt())
            val dy = plotTickStep(rangeY, ((bottom - top) / maxOf(34.dp.toPx(), tickPaint.textSize * 2.5f)).toInt())
            fun ticks(minimum: Double, maximum: Double, step: Double, limit: Int = 80, draw: (Double) -> Unit) {
                var value = ceil(minimum / step) * step
                repeat(limit) { if (value > maximum + step * 1e-6) return; draw(value); value += step }
            }
            val dxPixels = (dx / rangeX * (right - left)).toFloat()
            val dyPixels = (dy / rangeY * (bottom - top)).toFloat()
            val xDivisions = if (dxPixels >= 70.dp.toPx()) 5 else if (dxPixels >= 34.dp.toPx()) 2 else 1
            val yDivisions = if (dyPixels >= 70.dp.toPx()) 5 else if (dyPixels >= 34.dp.toPx()) 2 else 1
            if (xDivisions > 1) ticks(plane.left, plane.right, dx / xDivisions) { value ->
                val pos = x(value); drawLine(scheme.outlineVariant.copy(alpha = .45f), Offset(pos, top), Offset(pos, bottom), .65.dp.toPx())
            }
            if (yDivisions > 1) ticks(plane.bottom, plane.top, dy / yDivisions) { value ->
                val pos = y(value); drawLine(scheme.outlineVariant.copy(alpha = .45f), Offset(left, pos), Offset(right, pos), .65.dp.toPx())
            }
            tickPaint.textAlign = android.graphics.Paint.Align.CENTER
            ticks(plane.left, plane.right, dx, 32) { value ->
                val pos = x(value)
                drawLine(scheme.outlineVariant, Offset(pos, top), Offset(pos, bottom), 1.dp.toPx())
                val text = displayNumber(if (abs(value) < dx * 1e-7) 0.0 else value)
                val halfWidth = tickPaint.measureText(text) / 2
                if (halfWidth * 2 <= size.width) drawContext.canvas.nativeCanvas.drawText(text, pos.coerceIn(halfWidth, size.width-halfWidth), bottom + tickPaint.textSize + 4.dp.toPx(), tickPaint)
            }
            tickPaint.textAlign = android.graphics.Paint.Align.RIGHT
            ticks(plane.bottom, plane.top, dy, 32) { value ->
                val pos = y(value)
                drawLine(scheme.outlineVariant, Offset(left, pos), Offset(right, pos), 1.dp.toPx())
                drawContext.canvas.nativeCanvas.drawText(displayNumber(if (abs(value) < dy * 1e-7) 0.0 else value), left - 5.dp.toPx(), pos + tickPaint.textSize / 3, tickPaint)
            }
            val arrow = 5.dp.toPx()
            labelPaint.textAlign = android.graphics.Paint.Align.LEFT
            if (0.0 in plane.left..plane.right) {
                val px = x(0.0)
                drawLine(scheme.onSurface, Offset(px, bottom), Offset(px, top), 1.5.dp.toPx())
                drawLine(scheme.onSurface, Offset(px, top), Offset(px - arrow, top + arrow * 1.5f), 1.5.dp.toPx())
                drawLine(scheme.onSurface, Offset(px, top), Offset(px + arrow, top + arrow * 1.5f), 1.5.dp.toPx())
                drawContext.canvas.nativeCanvas.drawText("Y", px + 6.dp.toPx(), top + labelPaint.textSize, labelPaint)
            }
            if (0.0 in plane.bottom..plane.top) {
                val py = y(0.0)
                drawLine(scheme.onSurface, Offset(left, py), Offset(right, py), 1.5.dp.toPx())
                drawLine(scheme.onSurface, Offset(right, py), Offset(right - arrow * 1.5f, py - arrow), 1.5.dp.toPx())
                drawLine(scheme.onSurface, Offset(right, py), Offset(right - arrow * 1.5f, py + arrow), 1.5.dp.toPx())
                drawContext.canvas.nativeCanvas.drawText("X", right + 3.dp.toPx(), py - 5.dp.toPx(), labelPaint)
            }
            clipRect(left, top, right, bottom) {
                samples.forEachIndexed { i, sample ->
                    if (sample == null || hidden.getOrElse(i) { false }) return@forEachIndexed
                    var previous: Offset? = null
                    sample.forEachIndexed { pos, value ->
                        val px = plane.left + rangeX * pos / (sample.size - 1)
                        val point = if (value.isFinite() && abs(value) < 1e12) Offset(x(px), y(value)) else null
                        if (point != null && previous != null && abs(point.y - previous!!.y) < (bottom - top) * 1.5f) drawLine(plane.curves[i].color, previous!!, point, 2.dp.toPx())
                        previous = point
                    }
                }
                plane.shapes.forEach { shape ->
                    val offsets = shape.vertices.map { Offset(x(it.first), y(it.second)) }
                    for (i in 1 until offsets.size) drawLine(shape.color, offsets[i-1], offsets[i], 2.dp.toPx())
                    if (shape.closed) drawLine(shape.color, offsets.last(), offsets.first(), 2.dp.toPx())
                }
                val points = plane.points.map { it to Offset(x(it.x), y(it.y)) }.filter { (_, p) -> p.x in left..right && p.y in top..bottom }
                val pointRadius = 6.dp.toPx()
                val occupied = points.map { (_, p) -> Rect(p.x-pointRadius,p.y-pointRadius,p.x+pointRadius,p.y+pointRadius) }.toMutableList()
                points.forEach { (point, position) -> drawCircle(point.color, 4.dp.toPx(), position) }
                fun crossesCurve(rect: Rect): Boolean = samples.anyIndexed { index, sample ->
                    if (sample == null || hidden.getOrElse(index) { false }) false else {
                        val first = floor((rect.left-left)/(right-left)*(sample.size-1)).toInt().coerceIn(0,sample.lastIndex)
                        val last = ceil((rect.right-left)/(right-left)*(sample.size-1)).toInt().coerceIn(first,sample.lastIndex)
                        (first..last).any { i -> sample[i].isFinite() && y(sample[i]) in (rect.top-2.dp.toPx())..(rect.bottom+2.dp.toPx()) }
                    }
                }
                points.forEach { (point, position) ->
                    val label = point.label?.takeIf { it.isNotBlank() } ?: return@forEach
                    val width = labelPaint.measureText(label) + 8.dp.toPx()
                    val height = labelPaint.textSize + 6.dp.toPx()
                    val gap = 8.dp.toPx()
                    val candidates = listOf(Offset(position.x+gap,position.y-height-gap), Offset(position.x-width-gap,position.y-height-gap),
                        Offset(position.x+gap,position.y+gap), Offset(position.x-width-gap,position.y+gap), Offset(position.x-width/2,position.y-height-gap), Offset(position.x-width/2,position.y+gap))
                        .map { Rect(it.x,it.y,it.x+width,it.y+height) }
                        .filter { r -> r.left >= left && r.right <= right && r.top >= top && r.bottom <= bottom && occupied.none { it.overlaps(r) } }
                    val rect = candidates.firstOrNull { !crossesCurve(it) } ?: candidates.firstOrNull() ?: return@forEach
                    drawRoundRect(scheme.surface.copy(alpha = .94f), rect.topLeft, rect.size, CornerRadius(4.dp.toPx(),4.dp.toPx()))
                    drawContext.canvas.nativeCanvas.drawText(label,rect.left+4.dp.toPx(),rect.top+labelPaint.textSize+2.dp.toPx(),labelPaint)
                    occupied.add(rect)
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            plane.curves.forEachIndexed { i, curve -> LegendItem(curve.label, curve.color, onClick = { hidden = hidden.copyOf().also { it[i] = !it[i] } }, enabled = !hidden[i]) }
            plane.points.filter { !it.label.isNullOrBlank() }.forEach { point -> LegendItem("${point.label} (${displayNumber(point.x)}, ${displayNumber(point.y)})", point.color) }
        }
        if (samples.isNotEmpty() && samples.any { it == null }) Text(stringResource(R.string.calculation_invalid), style = MaterialTheme.typography.bodySmall, color = scheme.error)
        plane.coefficients.forEachIndexed { index, parameter ->
            val value = values[index]
            Text("${parameter.name} = ${displayNumber(value)}", style = MaterialTheme.typography.labelMedium)
            Slider(value.toFloat(), { next -> values = values.copyOf().also { it[index] = next.toDouble() } }, valueRange = parameter.min.toFloat()..parameter.max.toFloat())
        }
    }
}

private inline fun <T> List<T>.anyIndexed(predicate: (Int, T) -> Boolean): Boolean {
    forEachIndexed { index, value -> if (predicate(index, value)) return true }
    return false
}
