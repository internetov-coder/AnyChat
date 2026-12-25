package com.anychat.app.nativeui.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.anychat.app.nativeui.R
import com.anychat.app.nativeui.openAssistantRole
import kotlin.math.roundToInt

@Composable
internal fun AssistantSettingsScreen() {
    val context = LocalContext.current
    var state by remember { mutableStateOf(AssistantInvocationStore.load(context)) }
    fun update(change: (AssistantInvocation) -> AssistantInvocation) {
        state = change(state)
        AssistantInvocationStore.save(context, state)
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Section(stringResource(R.string.assistant_settings_look))
        Card {
            ChoiceCard(
                title = stringResource(R.string.assistant_settings_layout),
                summary = stringResource(
                    if (state.layout == AssistantLayout.COMPACT) R.string.assistant_settings_layout_compact_hint
                    else R.string.assistant_settings_layout_panel_hint,
                ),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceChip(stringResource(R.string.assistant_settings_layout_panel), state.layout == AssistantLayout.PANEL) {
                        update { it.copy(layout = AssistantLayout.PANEL) }
                    }
                    ChoiceChip(stringResource(R.string.assistant_settings_layout_compact), state.layout == AssistantLayout.COMPACT) {
                        update { it.copy(layout = AssistantLayout.COMPACT) }
                    }
                }
            }
            if (state.layout == AssistantLayout.COMPACT) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.assistant_settings_orb)) },
                    supportingContent = { Text(stringResource(R.string.assistant_settings_orb_hint)) },
                    trailingContent = {
                        Switch(checked = state.showOrb, onCheckedChange = { value -> update { it.copy(showOrb = value) } })
                    },
                )
            }
        }

        Section(stringResource(R.string.assistant_settings_glow))
        Card {
            ChoiceCard(
                title = stringResource(R.string.assistant_settings_glow_title),
                summary = null,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceChip(stringResource(R.string.assistant_settings_glow_off), state.glow == AssistantGlow.OFF) {
                        update { it.copy(glow = AssistantGlow.OFF) }
                    }
                    ChoiceChip(stringResource(R.string.assistant_settings_glow_accent), state.glow == AssistantGlow.ACCENT) {
                        update { it.copy(glow = AssistantGlow.ACCENT) }
                    }
                    ChoiceChip(stringResource(R.string.assistant_settings_glow_rainbow), state.glow == AssistantGlow.RAINBOW) {
                        update { it.copy(glow = AssistantGlow.RAINBOW) }
                    }
                }
            }
            if (state.glow != AssistantGlow.OFF) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.assistant_settings_glow_grid)) },
                    supportingContent = { Text(stringResource(R.string.assistant_settings_glow_grid_hint)) },
                    trailingContent = {
                        Switch(checked = state.glowGrid, onCheckedChange = { value -> update { it.copy(glowGrid = value) } })
                    },
                )
                SliderCard(
                    title = stringResource(R.string.assistant_settings_thickness),
                    valueLabel = stringResource(R.string.assistant_settings_percent, (state.glowThickness * 100f).roundToInt()),
                    value = state.glowThickness,
                    range = AssistantInvocation.MIN_GLOW_THICKNESS..AssistantInvocation.MAX_GLOW_THICKNESS,
                    onChange = { value -> update { it.copy(glowThickness = value) } },
                )
                SliderCard(
                    title = stringResource(R.string.assistant_settings_duration),
                    valueLabel = stringResource(R.string.assistant_settings_seconds, state.glowSeconds),
                    value = state.glowSeconds,
                    range = AssistantInvocation.MIN_GLOW_SECONDS..AssistantInvocation.MAX_GLOW_SECONDS,
                    onChange = { value -> update { it.copy(glowSeconds = (value * 10f).roundToInt() / 10f) } },
                )
            }
        }

        Section(stringResource(R.string.assistant_settings_lock))
        Card {
            ChoiceCard(
                title = stringResource(R.string.assistant_settings_lock_title),
                summary = stringResource(when (state.lockGuard) {
                    LockGuard.BIOMETRIC -> R.string.assistant_settings_lock_biometric_hint
                    LockGuard.UNLOCK -> R.string.assistant_settings_lock_unlock_hint
                    LockGuard.OFF -> R.string.assistant_settings_lock_off_hint
                }),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceChip(stringResource(R.string.assistant_settings_lock_biometric), state.lockGuard == LockGuard.BIOMETRIC) {
                        update { it.copy(lockGuard = LockGuard.BIOMETRIC) }
                    }
                    ChoiceChip(stringResource(R.string.assistant_settings_lock_unlock), state.lockGuard == LockGuard.UNLOCK) {
                        update { it.copy(lockGuard = LockGuard.UNLOCK) }
                    }
                    ChoiceChip(stringResource(R.string.assistant_settings_lock_off), state.lockGuard == LockGuard.OFF) {
                        update { it.copy(lockGuard = LockGuard.OFF) }
                    }
                }
            }
        }

        Section(stringResource(R.string.assistant_settings_system))
        Card {
            ListItem(
                headlineContent = { Text(stringResource(R.string.assistant_settings_system_title)) },
                supportingContent = { Text(stringResource(R.string.assistant_settings_system_hint)) },
            )
            OutlinedButton(
                onClick = { openAssistantRole(context) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(stringResource(R.string.assistant_settings_open_system))
            }
        }
        Text(
            stringResource(R.string.setup_assistant_detail),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp, top = 8.dp))
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column { content() }
    }
}

@Composable
private fun ChoiceCard(title: String, summary: String?, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (summary != null) Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
private fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label, maxLines = 1) })
}

@Composable
private fun SliderCard(title: String, valueLabel: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text(valueLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}
