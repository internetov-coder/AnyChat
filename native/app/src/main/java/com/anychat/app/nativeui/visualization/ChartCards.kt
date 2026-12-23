package com.anychat.app.nativeui.visualization

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import com.anychat.app.nativeui.R
import com.anychat.app.nativeui.network.*
import com.google.gson.JsonParser
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import java.text.NumberFormat
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import kotlin.math.atan2
import kotlin.math.PI

internal val dataPalette = listOf(
    Color(0xFF2275CC), Color(0xFFE16A2D), Color(0xFF13A077), Color(0xFF9C5BCC),
    Color(0xFFD14368), Color(0xFFB49A22), Color(0xFF0097A7), Color(0xFF746BF0),
)

internal fun dataColor(value: String?): Color? {
    val raw = value?.trim()?.removePrefix("#") ?: return null
    val hex = if (raw.length == 3) raw.map { "$it$it" }.joinToString("") else raw
    if (!hex.matches(Regex("[0-9a-fA-F]{6}"))) return null
    return Color(0xff000000 or hex.toLong(16))
}

internal fun displayNumber(value: Double): String = if (value != 0.0 && (abs(value) < .001 || abs(value) >= 10_000_000)) {
    DecimalFormat("0.###E0", DecimalFormatSymbols.getInstance()).format(value)
} else NumberFormat.getNumberInstance().apply { maximumFractionDigits = 4 }.format(value)

internal fun dataForeground(background: Color): Color = if (background.luminance() > .179f) Color.Black else Color.White


@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun VisualizationFrame(title: String, source: @Composable () -> Unit, controls: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    var code by rememberSaveable { mutableStateOf(false) }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.widthIn(max = 280.dp)) {
                    SegmentedButton(selected = !code, onClick = { code = false }, shape = SegmentedButtonDefaults.itemShape(0, 2),
                        label = { Text(stringResource(R.string.visualization_view), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    SegmentedButton(selected = code, onClick = { code = true }, shape = SegmentedButtonDefaults.itemShape(1, 2),
                        label = { Text(stringResource(R.string.visualization_code), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
                if (!code) controls?.invoke()
            }
            if (code) source() else content()
        }
    }
}

private data class Series(val name: String, val values: List<Double>, val color: Color?)
private data class Chart(val type: String, val title: String, val labels: List<String>, val series: List<Series>,
    val xs: List<Double>?, val colors: List<Color>, val yMin: Double?, val yMax: Double?, val xMin: Double?, val xMax: Double?,
    val heatMin: Double? = null, val heatMax: Double? = null)

private fun parseChart(source: String): Chart? = runCatching {
    require(source.length <= 24_000)
    val root = JsonParser.parseString(source).obj() ?: error("Invalid chart")
    val type = root.str("type") ?: error("Missing chart type")
    require(type in setOf("line", "bar", "pie", "scatter", "histogram", "heatmap"))
    val title = root.str("title").orEmpty().take(140)
    fun numbers(elements: List<com.google.gson.JsonElement>): List<Double> = elements.map {
        it.asDouble.also { value -> require(value.isFinite() && abs(value) < 1e15) }
    }
    var labels = root.field("labels").arr().map { it.asString.take(72) }
    var series = root.field("series").arr().map {
        val row = it.obj() ?: error("Invalid series")
        Series(row.str("name").orEmpty().take(72), numbers(row.field("values").arr()), dataColor(row.str("color")))
    }
    require(series.isNotEmpty() && series.size <= if (type == "heatmap") 12 else 4)
    if (type == "histogram" && labels.isEmpty()) {
        val samples = series.flatMap { it.values }
        require(samples.isNotEmpty() && samples.size <= 4096)
        val low = samples.minOrNull()!!
        val high = max(low + 1e-6, samples.maxOrNull()!!)
        val bins = (root.long("bins") ?: 10).toInt().coerceIn(2, 32)
        val step = (high - low) / bins
        labels = List(bins) { i -> displayNumber(low + i * step) }
        series = series.map { row ->
            val counts = DoubleArray(bins)
            row.values.forEach { counts[floor((it - low) / step).toInt().coerceIn(0, bins - 1)]++ }
            row.copy(values = counts.toList())
        }
    }
    require(labels.isNotEmpty() && labels.size <= 64 && series.all { it.values.size == labels.size })
    if (type == "pie") require(series.size == 1 && labels.size <= 12 && series[0].values.all { it >= 0 } && series[0].values.any { it > 0 })
    val xs = root.field("x").arr().takeIf { it.isNotEmpty() }?.let(::numbers)
    require(xs == null || xs.size == labels.size)
    if (type == "scatter") require(xs != null)
    fun axis(name: String, key: String) = root.field(name).obj().field(key)?.let { it.asDouble.takeIf(Double::isFinite) }
    fun palette(values: List<com.google.gson.JsonElement>) = values.mapNotNull { if (it.isJsonPrimitive && it.asJsonPrimitive.isString) dataColor(it.asString) else null }
    val scale = root.field("colorScale").obj()
    val colors = if (type == "heatmap") palette(scale.field("colors").arr()).ifEmpty { palette(root.field("colors").arr()) }
        .ifEmpty { listOfNotNull(dataColor(scale.str("startColor") ?: root.str("startColor")), dataColor(scale.str("midColor") ?: root.str("midColor")), dataColor(scale.str("endColor") ?: root.str("endColor"))) }
        else palette(root.field("colors").arr())
    Chart(type, title, labels, series, xs, colors,
        axis("yAxis", "min"), axis("yAxis", "max"), axis("xAxis", "min"), axis("xAxis", "max"),
        axis("colorScale", "min"), axis("colorScale", "max"))
}.getOrNull()

@Composable
internal fun ChartCard(source: String, code: @Composable () -> Unit) {
    val chart = remember(source) { parseChart(source) }
    if (chart == null) { code(); return }
    var data by rememberSaveable(source.hashCode()) { mutableStateOf(false) }
    VisualizationFrame(chart.title, code, controls = {
        TextButton(onClick = { data = true }) { Text(stringResource(R.string.visualization_data)) }
    }) {
        if (chart.type == "heatmap") Heatmap(chart) else Plot(chart)
    }
    if (data) AlertDialog(onDismissRequest = { data = false }, title = { Text(stringResource(R.string.visualization_data)) },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                chart.labels.forEachIndexed { i, label ->
                    Text(label, style = MaterialTheme.typography.labelLarge)
                    chart.series.forEach { row -> Text("${row.name}: ${displayNumber(row.values[i])}", style = MaterialTheme.typography.bodyMedium) }
                    HorizontalDivider(Modifier.padding(vertical = 5.dp))
                }
            }
        }, confirmButton = { TextButton(onClick = { data = false }) { Text(stringResource(R.string.close)) } })
}

private fun Chart.seriesColor(index: Int) = series[index].color ?: colors.getOrNull(index) ?: dataPalette[index % dataPalette.size]

@Composable
private fun Plot(chart: Chart) {
    var selected by rememberSaveable(chart.hashCode()) { mutableIntStateOf(-1) }
    var hidden by rememberSaveable(chart.hashCode()) { mutableStateOf(BooleanArray(chart.series.size)) }
    val scheme = MaterialTheme.colorScheme
    if (chart.type == "pie") {
        val values = chart.series.first().values
        val sum = values.sum()
        Canvas(Modifier.fillMaxWidth().height(208.dp).padding(12.dp).pointerInput(chart) {
            detectTapGestures { point ->
                val center = Offset(size.width / 2f, size.height / 2f)
                if ((point - center).getDistance() > min(size.width, size.height) / 2f) selected = -1
                else {
                    val angle = ((atan2((point.y-center.y).toDouble(), (point.x-center.x).toDouble()) * 180 / PI + 90 + 360) % 360)
                    var cumulative = 0.0
                    selected = values.indices.firstOrNull { index -> cumulative += values[index] / sum * 360; angle < cumulative } ?: values.lastIndex
                }
            }
        }) {
            val side = min(size.width, size.height)
            val origin = Offset((size.width - side) / 2, (size.height - side) / 2)
            var angle = -90f
            values.forEachIndexed { index, value ->
                val sweep = (value / sum * 360).toFloat()
                drawArc((chart.colors.getOrNull(index) ?: dataPalette[index % dataPalette.size]).let { color -> if (selected >= 0 && selected != index) color.copy(alpha = .45f) else color }, angle, sweep, true, origin, Size(side, side))
                angle += sweep
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            chart.labels.forEachIndexed { i, label ->
                LegendItem(label + " · " + displayNumber(values[i] / sum * 100) + "%", chart.colors.getOrNull(i) ?: dataPalette[i % dataPalette.size], onClick = { selected = if (selected == i) -1 else i }, enabled = selected < 0 || selected == i)
            }
        }
        if (selected in chart.labels.indices) Text("${chart.labels[selected]}: ${displayNumber(values[selected])}", style = MaterialTheme.typography.labelMedium)
        return
    }
    val values = chart.series.flatMap { it.values }
    val bars = chart.type in listOf("bar", "histogram")
    val actualMin = if (bars) min(0.0, values.minOrNull()!!) else values.minOrNull()!!
    val actualMax = if (bars) max(0.0, values.maxOrNull()!!) else values.maxOrNull()!!
    val yMin = chart.yMin ?: actualMin
    val yMax = (chart.yMax ?: actualMax).takeIf { it > yMin } ?: yMin + 1
    val xs = chart.xs ?: chart.labels.indices.map { it.toDouble() }
    val xMin = chart.xMin ?: (xs.minOrNull() ?: 0.0)
    val xMax = (chart.xMax ?: xs.maxOrNull() ?: 1.0).takeIf { it > xMin } ?: xMin + 1
    Canvas(Modifier.fillMaxWidth().heightIn(max = 280.dp).aspectRatio(1.48f).pointerInput(chart) {
        detectTapGestures { point ->
            val left = 42.dp.toPx()
            val right = size.width - 8.dp.toPx()
            val fraction = ((point.x - left) / (right - left).coerceAtLeast(1f)).coerceIn(0f, 1f)
            val target = xMin + fraction * (xMax - xMin)
            selected = if (bars) (fraction * chart.labels.size).toInt().coerceIn(chart.labels.indices) else xs.indices.minByOrNull { abs(xs[it] - target) } ?: 0
        }
    }) {
        val left = 42.dp.toPx()
        val right = size.width - 8.dp.toPx()
        val top = 10.dp.toPx()
        val bottom = size.height - 30.dp.toPx()
        fun xp(value: Double) = (left + (value - xMin) / (xMax - xMin) * (right - left)).toFloat()
        fun yp(value: Double) = (bottom - (value - yMin) / (yMax - yMin) * (bottom - top)).toFloat()
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = scheme.onSurfaceVariant.toArgb(); textSize = 10.sp.toPx() }
        for (i in 0..4) {
            val value = yMin + (yMax - yMin) * i / 4
            val y = yp(value)
            drawLine(scheme.outlineVariant, Offset(left, y), Offset(right, y), 1.dp.toPx())
            drawContext.canvas.nativeCanvas.drawText(displayNumber(value).take(8), 0f, y + 3.dp.toPx(), paint)
        }
        val interval = ceil(chart.labels.size / 6.0).toInt().coerceAtLeast(1)
        chart.labels.forEachIndexed { i, label ->
            if (i % interval == 0) {
                val x = if (bars) left + (i + 0.5f) * (right - left) / chart.labels.size else xp(xs[i])
                drawContext.canvas.nativeCanvas.drawText(label.take(8), (x - 9.dp.toPx()).coerceAtLeast(left), bottom + 16.dp.toPx(), paint)
            }
        }
        clipRect(left, top, right, bottom) {
            val visible = chart.series.indices.filterNot { hidden[it] }
            visible.forEachIndexed { visibleIndex, index ->
                val row = chart.series[index]
                val color = chart.seriesColor(index)
                if (bars) {
                    val group = (right - left) / chart.labels.size
                    val width = group * 0.76f / visible.size
                    row.values.forEachIndexed { i, value ->
                        val base = yp(0.0)
                        val y = yp(value)
                        drawRect(color, Offset(left + group * i + group * 0.12f + width * visibleIndex, min(base, y)), Size(width * 0.9f, abs(base - y)))
                    }
                } else {
                    val offsets = row.values.mapIndexed { i, value -> Offset(xp(xs[i]), yp(value)) }
                    if (chart.type == "line") {
                        for (i in 1 until offsets.size) drawLine(color, offsets[i - 1], offsets[i], 2.dp.toPx())
                    }
                    offsets.forEachIndexed { i, point -> drawCircle(color, if (i == selected) 5.dp.toPx() else 3.dp.toPx(), point) }
                }
            }
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        chart.series.forEachIndexed { i, row -> LegendItem(row.name, chart.seriesColor(i), onClick = { hidden = hidden.copyOf().also { it[i] = !it[i] } }, enabled = !hidden[i]) }
    }
    if (selected in chart.labels.indices) {
        Text(chart.labels[selected] + " · " + chart.series.filterIndexed { index, _ -> !hidden[index] }.joinToString("  ") { "${it.name}: ${displayNumber(it.values[selected])}" },
            style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun LegendItem(label: String, color: Color, onClick: (() -> Unit)? = null, enabled: Boolean = true) {
    Row(Modifier.then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick)).padding(3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(modifier = Modifier.size(10.dp), shape = MaterialTheme.shapes.small,
            color = if (enabled) color else MaterialTheme.colorScheme.outlineVariant) {}
        Text(label, style = MaterialTheme.typography.labelMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Heatmap(chart: Chart) {
    val values = chart.series.flatMap { it.values }
    val actualLow = values.minOrNull() ?: 0.0
    val actualHigh = values.maxOrNull() ?: 1.0
    val low = chart.heatMin ?: actualLow
    val high = (chart.heatMax ?: actualHigh).takeIf { it >= low } ?: actualHigh.coerceAtLeast(low)
    val specified = chart.colors.ifEmpty { chart.series.mapNotNull { it.color }.distinct() }
    val gradient = when (specified.size) {
        0 -> listOf(Color(0xFFECEFF4), Color(0xFF2874CD), Color(0xFF193B74))
        1 -> listOf(Color(0xFFECEFF4), specified.first())
        else -> specified
    }
    fun shade(value: Double): Color {
        val t = if (high > low) ((value - low) / (high - low)).toFloat().coerceIn(0f, 1f) else .5f
        val position = t * (gradient.size - 1)
        val index = floor(position).toInt().coerceAtMost(gradient.lastIndex - 1)
        return lerp(gradient[index], gradient[index + 1], position - index)
    }
    var selectedRow by rememberSaveable(chart.hashCode()) { mutableIntStateOf(-1) }
    var selectedColumn by rememberSaveable(chart.hashCode()) { mutableIntStateOf(-1) }
    val fontScale = LocalDensity.current.fontScale.coerceIn(1f, 1.7f)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val labelWidth = (74 * fontScale).dp
        val available = (maxWidth - labelWidth - (chart.labels.size * 3).dp) / chart.labels.size.coerceAtLeast(1)
        val cellWidth = available.coerceIn((48 * fontScale).dp, (96 * fontScale).dp)
        val cellHeight = (cellWidth.value * .72f).dp.coerceIn((36 * fontScale).dp, (64 * fontScale).dp)
        Column(Modifier.horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Spacer(Modifier.width(labelWidth))
                chart.labels.forEach { Text(it, Modifier.width(cellWidth), style = MaterialTheme.typography.labelSmall, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            }
            chart.series.forEachIndexed { rowIndex, row ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(row.name, Modifier.width(labelWidth), style = MaterialTheme.typography.labelSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    row.values.forEachIndexed { column, value ->
                        val color = shade(value)
                        Surface(onClick = { selectedRow = rowIndex; selectedColumn = column }, shape = MaterialTheme.shapes.small, color = color,
                            modifier = Modifier.size(cellWidth, cellHeight), border = if (selectedRow == rowIndex && selectedColumn == column)
                                androidx.compose.foundation.BorderStroke(2.dp, dataForeground(color)) else null) {
                            Box(contentAlignment = Alignment.Center) { Text(displayNumber(value), style = MaterialTheme.typography.labelSmall,
                                color = dataForeground(color), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(displayNumber(low), style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f).height(10.dp).background(androidx.compose.ui.graphics.Brush.horizontalGradient(gradient), MaterialTheme.shapes.small))
        Spacer(Modifier.width(6.dp))
        Text(displayNumber(high), style = MaterialTheme.typography.labelSmall)
    }
    if (selectedRow in chart.series.indices && selectedColumn in chart.labels.indices) {
        Text("${chart.series[selectedRow].name} · ${chart.labels[selectedColumn]}: ${displayNumber(chart.series[selectedRow].values[selectedColumn])}", style = MaterialTheme.typography.labelMedium)
    }
}
