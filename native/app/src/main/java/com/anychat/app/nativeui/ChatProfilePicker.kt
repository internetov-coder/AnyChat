package com.anychat.app.nativeui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anychat.app.nativeui.data.AssistantProfile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatProfilePicker(profiles: List<AssistantProfile>, selected: String?, onDismiss: () -> Unit, onChoose: (String?) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(stringResource(R.string.choose_profile), Modifier.padding(start = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.titleLarge)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp).selectableGroup(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 20.dp)) {
            item { ChatProfileOption(null, selected == null) { onChoose(null) } }
            items(profiles, key = { it.id }) { profile -> ChatProfileOption(profile, selected == profile.id) { onChoose(profile.id) } }
        }
    }
}

@Composable
private fun ChatProfileOption(profile: AssistantProfile?, selected: Boolean, onChoose: () -> Unit) {
    Surface(color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onChoose).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AnyChatMark(36.dp, profile = profile)
            Text(profile?.name ?: stringResource(R.string.default_profile), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            RadioButton(selected, onClick = null)
        }
    }
}
