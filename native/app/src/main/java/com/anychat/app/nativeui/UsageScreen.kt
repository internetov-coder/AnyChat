package com.anychat.app.nativeui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anychat.app.nativeui.data.ModelUsage
import com.anychat.app.nativeui.data.DayUsage
import com.anychat.app.nativeui.visualization.LegendItem
import com.anychat.app.nativeui.visualization.dataPalette
import java.text.NumberFormat
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private enum class UsageRange(val label: Int, val days: Long?) {
    TODAY(R.string.history_today, 1), WEEK(R.string.usage_week, 7), MONTH(R.string.usage_month, 30), ALL(R.string.usage_all, null);

    fun start(today: LocalDate, zone: ZoneId): Long = days?.let { today.minusDays(it - 1).atStartOfDay(zone).toInstant().toEpochMilli() } ?: 0L
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UsageScreen(model: ConversationViewModel) {
    var range by rememberSaveable { mutableStateOf(UsageRange.WEEK) }
    var clearing by rememberSaveable { mutableStateOf(false) }
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val since = range.start(today, zone)
    val records by remember(model, since) { model.modelUsage(since) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val days by remember(model, since) { model.dayUsage(since) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val locale = LocalConfiguration.current.locales[0]
    val numbers = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val formatter = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    fun measured(value: Long, known: Long): String = if (known > 0) numbers.format(value) else "—"
    val totals = remember(records) {
        records.fold(ModelUsage("", "", "", 0, 0, 0, 0, 0)) { total, row ->
            total.copy(responses = safeTokenSum(total.responses, row.responses), input = safeTokenSum(total.input, row.input),
                output = safeTokenSum(total.output, row.output), reasoning = safeTokenSum(total.reasoning, row.reasoning), cached = safeTokenSum(total.cached, row.cached),
                inputKnown = safeTokenSum(total.inputKnown, row.inputKnown), outputKnown = safeTokenSum(total.outputKnown, row.outputKnown),
                reasoningKnown = safeTokenSum(total.reasoningKnown, row.reasoningKnown), cachedKnown = safeTokenSum(total.cachedKnown, row.cachedKnown))
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                UsageRange.entries.forEach { choice ->
                    FilterChip(selected = range == choice, onClick = { range = choice }, label = { Text(stringResource(choice.label)) })
                }
            }
        }
        item {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.usage_reported_responses), style = MaterialTheme.typography.titleSmall)
                    Text(numbers.format(totals.responses), style = MaterialTheme.typography.headlineLarge)
                    HorizontalDivider(color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = .16f))
                    UsageNumber(R.string.usage_input, measured(totals.input, totals.inputKnown))
                    UsageNumber(R.string.usage_output, measured(totals.output, totals.outputKnown))
                    UsageNumber(R.string.usage_reasoning, measured(totals.reasoning, totals.reasoningKnown))
                    UsageNumber(R.string.usage_cached, measured(totals.cached, totals.cachedKnown))
                }
            }
        }
        item { Text(stringResource(R.string.usage_recorded_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) }
        if (records.isEmpty()) item {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.usage_empty), modifier = Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (days.isNotEmpty()) item { DailyUsageChart(days, numbers, formatter) }
        if (records.isNotEmpty()) {
            item { Text(stringResource(R.string.usage_models), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 10.dp, start = 4.dp)) }
            items(records, key = { "model-${it.providerId}\u0000${it.providerName}\u0000${it.model}" }) { row ->
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(row.model.ifBlank { stringResource(R.string.image_model_default) }, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(row.providerName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        UsageNumber(R.string.usage_reported_responses, numbers.format(row.responses))
                        UsageNumber(R.string.usage_input, measured(row.input, row.inputKnown))
                        UsageNumber(R.string.usage_output, measured(row.output, row.outputKnown))
                        if (row.reasoningKnown > 0) UsageNumber(R.string.usage_reasoning, measured(row.reasoning, row.reasoningKnown))
                        if (row.cachedKnown > 0) UsageNumber(R.string.usage_cached, measured(row.cached, row.cachedKnown))
                    }
                }
            }
        }
        item {
            TextButton(onClick = { clearing = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.usage_clear), color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (clearing) AlertDialog(onDismissRequest = { clearing = false }, title = { Text(stringResource(R.string.usage_clear)) },
        text = { Text(stringResource(R.string.usage_clear_description)) },
        confirmButton = { TextButton(onClick = { clearing = false; model.clearUsage() }) { Text(stringResource(R.string.usage_clear)) } },
        dismissButton = { TextButton(onClick = { clearing = false }) { Text(stringResource(R.string.cancel)) } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DailyUsageChart(days: List<DayUsage>, numbers: NumberFormat, formatter: DateTimeFormatter) {
    val chronological = remember(days) { days.asReversed() }
    val max = remember(days) { (days.maxOfOrNull { safeTokenSum(it.input, it.output) } ?: 0L).coerceAtLeast(1) }
    var selectedDay by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = chronological.firstOrNull { it.day == selectedDay } ?: chronological.last()
    val selectedDate = remember(selected.day, formatter) { runCatching { LocalDate.parse(selected.day).format(formatter) }.getOrDefault(selected.day) }
    val scheme = MaterialTheme.colorScheme
    val inputColor = dataPalette[0]
    val outputColor = dataPalette[1]
    Surface(color = scheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.usage_daily), style = MaterialTheme.typography.titleMedium)
            UsageNumberLabel(selectedDate, numbers.format(safeTokenSum(selected.input, selected.output)))
            key(chronological.last().day, chronological.size) {
                val listState = rememberLazyListState(initialFirstVisibleItemIndex = (chronological.size - 7).coerceAtLeast(0))
                LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                    items(chronological, key = { it.day }) { day ->
                        val date = remember(day.day) { runCatching { LocalDate.parse(day.day) }.getOrNull() }
                        val label = date?.format(formatter) ?: day.day
                        val amount = numbers.format(safeTokenSum(day.input, day.output))
                        val inputHeight = 86.dp * (day.input.toDouble() / max).toFloat().coerceIn(0f, 1f)
                        val outputHeight = 86.dp * (day.output.toDouble() / max).toFloat().coerceIn(0f, 1f)
                        val active = day.day == selected.day
                        Column(Modifier.width(36.dp).clip(MaterialTheme.shapes.small).clickable { selectedDay = day.day }
                            .semantics { contentDescription = "$label, $amount" }.padding(vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(Modifier.height(90.dp).width(24.dp).clip(RoundedCornerShape(6.dp))
                                .background(if (active) scheme.primaryContainer else scheme.surfaceContainerHighest), contentAlignment = Alignment.BottomCenter) {
                                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))) {
                                    if (day.output > 0) Box(Modifier.fillMaxWidth().height(outputHeight.coerceAtLeast(1.dp)).background(outputColor))
                                    if (day.input > 0) Box(Modifier.fillMaxWidth().height(inputHeight.coerceAtLeast(1.dp)).background(inputColor))
                                }
                            }
                            Text(date?.dayOfMonth?.toString().orEmpty(), style = MaterialTheme.typography.labelSmall,
                                color = if (active) scheme.primary else scheme.onSurfaceVariant)
                        }
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LegendItem(stringResource(R.string.usage_input), inputColor)
                LegendItem(stringResource(R.string.usage_output), outputColor)
            }
        }
    }
}

@Composable
private fun UsageNumber(label: Int, value: String) = UsageNumberLabel(stringResource(label), value)

@Composable
private fun UsageNumberLabel(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(.65f), textAlign = TextAlign.End)
    }
}
