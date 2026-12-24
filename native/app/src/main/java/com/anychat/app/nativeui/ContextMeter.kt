package com.anychat.app.nativeui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anychat.app.nativeui.data.ProviderConfig
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

internal fun contextSource(provider: ProviderConfig): String = "${provider.id}:${provider.format}:${provider.model}:${provider.baseUrl.hashCode()}"
internal fun safeTokenSum(first: Long, second: Long): Long = first.coerceAtLeast(0).let { a -> a + second.coerceIn(0, Long.MAX_VALUE - a) }
internal fun estimatedTokens(bytes: Long): Long = bytes.coerceAtLeast(0).let { it / 4 + if (it % 4 == 0L) 0 else 1 }
internal data class ContextBytes(val conversationId: String?, val bytes: Long)
internal data class ContextMeterValue(val tokens: Long, val limit: Long?, val estimated: Boolean, val trimmed: Boolean = false)

@Composable
internal fun currentContextMeter(estimate: ContextMeterValue, live: StateFlow<LiveTurn?>?, draft: String): ContextMeterValue {
    val statistics = remember(live) { live?.map { reply -> reply?.let { it.requestUsage to it.contextTrimmed } }?.distinctUntilChanged() }
    val current = statistics?.collectAsStateWithLifecycle(initialValue = null)?.value
    val draftTokens = remember(draft) { estimatedTokens(draft.toByteArray(Charsets.UTF_8).size.toLong()) }
    val (usage, trimmed) = current ?: return estimate
    val input = usage.input ?: return estimate
    return estimate.copy(tokens = safeTokenSum(safeTokenSum(input, usage.output ?: 0L), draftTokens),
        estimated = draftTokens > 0 || usage.output == null, trimmed = trimmed)
}

@Composable
internal fun ContextMeter(value: ContextMeterValue) {
    var details by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val locale = LocalConfiguration.current.locales[0]
    val formatted = remember(locale, value.tokens) { NumberFormat.getIntegerInstance(locale).format(value.tokens) }
    val label = stringResource(R.string.context_tokens, formatted)
    val ratio = value.limit?.takeIf { it > 0 }?.let { value.tokens.toDouble() / it.toDouble() }
    val color = if (ratio != null && ratio >= .9) scheme.error else scheme.primary
    val center = if (ratio != null) "${(ratio.coerceIn(0.0, 9.99) * 100).roundToInt()}%" else shortTokens(value.tokens)
    Surface(onClick = { details = true }, color = scheme.surfaceContainerHighest, shape = CircleShape,
        modifier = Modifier.size(46.dp).semantics { contentDescription = label }) {
        Box(contentAlignment = Alignment.Center) {
            CircularProgressIndicator(progress = { ratio?.coerceIn(0.0, 1.0)?.toFloat() ?: 0f },
                modifier = Modifier.size(40.dp), color = color, trackColor = scheme.outlineVariant, strokeWidth = 3.dp)
            Text(center, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), maxLines = 1,
                overflow = TextOverflow.Clip, color = color)
        }
    }
    if (details) ContextDetails(value) { details = false }
}

@Composable
internal fun ContextDetails(value: ContextMeterValue, onDismiss: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val ratio = value.fraction
    val scheme = MaterialTheme.colorScheme
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.context_window)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.context_tokens, format.format(value.tokens)), style = MaterialTheme.typography.titleMedium)
                Text(if (value.estimated) stringResource(R.string.context_estimated) else stringResource(R.string.context_reported), style = MaterialTheme.typography.bodyMedium)
                if (value.trimmed) Text(stringResource(R.string.context_history_trimmed), style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant)
                if (value.limit != null && ratio != null) {
                    Text(stringResource(R.string.context_limit_value, format.format(value.limit)))
                    LinearProgressIndicator(progress = { ratio }, modifier = Modifier.fillMaxWidth(), color = if (ratio >= .9f) scheme.error else scheme.primary)
                } else Text(stringResource(R.string.context_limit_unknown), style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } })
}

internal val ContextMeterValue.fraction: Float?
    get() = limit?.takeIf { it > 0 }?.let { (tokens.toDouble() / it).coerceIn(0.0, 1.0).toFloat() }

internal fun shortTokens(tokens: Long): String = when {
    tokens >= 1_000_000 -> String.format(Locale.ROOT, "%.1fM", tokens / 1_000_000.0)
    tokens >= 1_000 -> String.format(Locale.ROOT, "%.1fk", tokens / 1000.0)
    else -> tokens.toString()
}
