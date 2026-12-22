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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.anychat.app.nativeui.R
import com.anychat.app.nativeui.network.*
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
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
    require(bounds.size == 4 && bounds[0] < bounds[1] && bounds[2] < bounds[3])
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
        require(a < b && value in a..b)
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

@Composable
internal fun MathPlaneCard(source: String, code: @Composable () -> Unit) {
    val plane = remember(source) { parsePlane(source) }
    if (plane == null) { code(); return }
    val values = remember(plane) { mutableStateMapOf<String, Double>().apply { plane.coefficients.forEach { put(it.name, it.value) } } }
    val coefficients = plane.coefficients.associate { it.name to (values[it.name] ?: it.value) }
    val samples by produceState<List<DoubleArray?>>(emptyList(), plane, coefficients) {
        value = withContext(Dispatchers.Default) {
            plane.curves.map { NativeMath.evaluate(it.formula, coefficients, plane.left, plane.right, 500) }
        }
    }
    val hidden = remember(plane) { mutableStateMapOf<Int, Boolean>() }
    val scheme = MaterialTheme.colorScheme
    VisualizationFrame(plane.title, code) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(1.08f)) {
            val padding = 24.dp.toPx()
            val left = padding
            val right = size.width - padding
            val top = 8.dp.toPx()
            val bottom = size.height - padding
            fun x(value: Double) = (left + (value - plane.left) / (plane.right - plane.left) * (right - left)).toFloat()
            fun y(value: Double) = (bottom - (value - plane.bottom) / (plane.top - plane.bottom) * (bottom - top)).toFloat()
            fun step(range: Double): Double {
                val raw = range / 6
                val power = 10.0.pow(floor(log10(raw)))
                return listOf(1.0, 2.0, 5.0, 10.0).first { it * power >= raw } * power
            }
            val dx = step(plane.right - plane.left)
            val dy = step(plane.top - plane.bottom)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = scheme.onSurfaceVariant.toArgb(); textSize = 10.dp.toPx() }
            var xx = ceil(plane.left / dx) * dx
            repeat(32) {
                if (xx <= plane.right) {
                    val pos = x(xx)
                    drawLine(scheme.outlineVariant, Offset(pos, top), Offset(pos, bottom), 1.dp.toPx())
                    drawContext.canvas.nativeCanvas.drawText(displayNumber(xx), pos, bottom + 14.dp.toPx(), paint)
                    xx += dx
                }
            }
            var yy = ceil(plane.bottom / dy) * dy
            repeat(32) {
                if (yy <= plane.top) {
                    val pos = y(yy)
                    drawLine(scheme.outlineVariant, Offset(left, pos), Offset(right, pos), 1.dp.toPx())
                    drawContext.canvas.nativeCanvas.drawText(displayNumber(yy).take(5), 0f, pos, paint)
                    yy += dy
                }
            }
            if (0.0 in plane.left..plane.right) {
                drawLine(scheme.onSurface, Offset(x(0.0), bottom), Offset(x(0.0), top), 1.5.dp.toPx())
                drawContext.canvas.nativeCanvas.drawText("Y", x(0.0) + 3.dp.toPx(), top + 10.dp.toPx(), paint)
            }
            if (0.0 in plane.bottom..plane.top) {
                drawLine(scheme.onSurface, Offset(left, y(0.0)), Offset(right, y(0.0)), 1.5.dp.toPx())
                drawContext.canvas.nativeCanvas.drawText("X", right + 4.dp.toPx(), y(0.0), paint)
            }
            clipRect(left, top, right, bottom) {
                samples.forEachIndexed { i, sample ->
                    if (sample == null || hidden[i] == true) return@forEachIndexed
                    var previous: Offset? = null
                    sample.forEachIndexed { pos, value ->
                        val px = plane.left + (plane.right - plane.left) * pos / (sample.size - 1)
                        val point = if (value.isFinite() && abs(value) < 1e12) Offset(x(px), y(value)) else null
                        if (point != null && previous != null && abs(point.y - previous!!.y) < (bottom - top) * 1.5f)
                            drawLine(plane.curves[i].color, previous!!, point, 2.dp.toPx())
                        previous = point
                    }
                }
                plane.shapes.forEach { shape ->
                    val offsets = shape.vertices.map { Offset(x(it.first), y(it.second)) }
                    for (i in 1 until offsets.size) drawLine(shape.color, offsets[i-1], offsets[i], 2.dp.toPx())
                    if (shape.closed) drawLine(shape.color, offsets.last(), offsets.first(), 2.dp.toPx())
                }
                plane.points.forEach { point ->
                    val pos = Offset(x(point.x), y(point.y))
                    drawCircle(point.color, 4.dp.toPx(), pos)
                    point.label?.let { drawContext.canvas.nativeCanvas.drawText(it, pos.x + 6.dp.toPx(), pos.y - 6.dp.toPx(), paint) }
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            plane.curves.forEachIndexed { i, curve -> LegendItem(curve.label, curve.color, onClick = { hidden[i] = hidden[i] != true }, enabled = hidden[i] != true) }
        }
        if (samples.isNotEmpty() && samples.any { it == null }) Text(stringResource(R.string.calculation_invalid), style = MaterialTheme.typography.bodySmall, color = scheme.error)
        plane.coefficients.forEach { parameter ->
            val value = values[parameter.name] ?: parameter.value
            Text("${parameter.name} = ${displayNumber(value)}", style = MaterialTheme.typography.labelMedium)
            Slider(value.toFloat(), { values[parameter.name] = it.toDouble() }, valueRange = parameter.min.toFloat()..parameter.max.toFloat())
        }
    }
}
