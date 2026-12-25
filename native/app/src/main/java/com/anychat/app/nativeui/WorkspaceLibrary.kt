package com.anychat.app.nativeui

import androidx.compose.foundation.layout.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anychat.app.nativeui.data.AssistantProfile
import com.anychat.app.nativeui.data.ProfileTool
import com.anychat.app.nativeui.data.ChatProject
import kotlinx.coroutines.launch

@Composable
internal fun ProjectManager(projects: List<ChatProject>, model: ConversationViewModel) {
    var editing by remember { mutableStateOf<ChatProject?>(null) }
    var deleting by remember { mutableStateOf<ChatProject?>(null) }
    val providers by model.providers.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            FilledTonalButton(onClick = { editing = ChatProject(name = "") }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.create_project))
            }
        }
        items(projects, key = { it.id }) { project ->
            Card(onClick = { editing = project }, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    Text(project.name, style = MaterialTheme.typography.titleMedium)
                    val preferred = providers.firstOrNull { it.id == project.preferredProviderId }
                    if (preferred != null) Text(listOfNotNull(preferred.name, project.preferredModel?.takeIf { it.isNotBlank() }).joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (project.instructions.isNotBlank()) Text(project.instructions, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    editing?.let { project ->
        var name by rememberSaveable(project.id) { mutableStateOf(project.name) }
        var instructions by rememberSaveable(project.id) { mutableStateOf(project.instructions) }
        var preferredProvider by rememberSaveable(project.id) { mutableStateOf(project.preferredProviderId) }
        var preferredModel by rememberSaveable(project.id) { mutableStateOf(project.preferredModel.orEmpty()) }
        var providerMenu by remember { mutableStateOf(false) }
        val documents by remember(project.id) { model.projectDocuments(project.id) }.collectAsStateWithLifecycle(initialValue = emptyList())
        val importing by model.importingAttachments.collectAsStateWithLifecycle()
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            model.addAttachments(uris, project.id)
        }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(if (project.name.isBlank()) R.string.create_project else R.string.edit_project)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.project_name)) },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(instructions, { instructions = it }, label = { Text(stringResource(R.string.project_instructions)) },
                        minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth())
                    HorizontalDivider()
                    Text(stringResource(R.string.project_default_model), style = MaterialTheme.typography.titleSmall)
                    Box {
                        OutlinedButton(onClick = { providerMenu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(providers.firstOrNull { it.id == preferredProvider }?.name ?: stringResource(R.string.project_inherit_model),
                                Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Icon(Icons.Default.ArrowDropDown, null)
                        }
                        DropdownMenu(providerMenu, { providerMenu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.project_inherit_model)) }, onClick = {
                                preferredProvider = null; preferredModel = ""; providerMenu = false
                            })
                            providers.forEach { provider -> DropdownMenuItem(text = { Text(provider.name) }, onClick = {
                                if (preferredProvider != null || preferredModel.isBlank()) preferredModel = provider.model
                                preferredProvider = provider.id; providerMenu = false
                            }) }
                        }
                    }
                    if (preferredProvider != null || preferredModel.isNotBlank()) OutlinedTextField(preferredModel,
                        { preferredModel = it.take(200) }, label = { Text(stringResource(R.string.model_id)) },
                        supportingText = if (preferredProvider == null) ({ Text(stringResource(R.string.project_imported_model_hint)) }) else null,
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (project.name.isNotBlank()) {
                        Text(stringResource(R.string.project_documents), style = MaterialTheme.typography.titleSmall)
                        AttachmentStrip(documents, onRemove = model::removeAttachment)
                        FilledTonalButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !importing) {
                            Icon(Icons.Default.Add, null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.add_document))
                        }
                        if (importing) LinearProgressIndicator(Modifier.fillMaxWidth())
                        TextButton(onClick = { deleting = project; editing = null }, enabled = !importing) {
                            Text(stringResource(R.string.delete_project), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { model.saveProject(project.copy(name = name, instructions = instructions, preferredProviderId = preferredProvider,
                preferredModel = preferredModel.trim().takeIf { it.isNotBlank() })); editing = null }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.save))
            } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    deleting?.let { project ->
        AlertDialog(onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_project_title)) }, text = { Text(project.name) },
            confirmButton = { TextButton(onClick = { model.removeProject(project.id); deleting = null }) { Text(stringResource(R.string.delete_project)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileManager(profiles: List<AssistantProfile>, active: String?, model: ConversationViewModel, enabled: Boolean, onBack: () -> Unit) {
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var copying by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<AssistantProfile?>(null) }
    val providers by model.providers.collectAsStateWithLifecycle()
    val voiceEndpoint by model.voiceProviders.output.collectAsStateWithLifecycle()
    val defaultProfile by model.defaultProfileId.collectAsStateWithLifecycle()
    val voiceScope = rememberCoroutineScope()
    var memoryProfile by rememberSaveable { mutableStateOf<String?>(null) }
    val original = profiles.firstOrNull { it.id == editingId }
    val newProfileId = rememberSaveable(editingId, creating, copying) { java.util.UUID.randomUUID().toString() }
    val copySuffix = stringResource(R.string.profile_copy_suffix)
    fun closeEditor() { editingId = null; creating = false; copying = false }
    val editing = when {
        creating -> AssistantProfile(id = newProfileId, name = "", memoryEnabled = true)
        copying -> original?.let { it.copy(id = newProfileId, name = "${it.name} $copySuffix", memory = "", memoryEnabled = true) }
        else -> original
    }
    val memoryTarget = profiles.firstOrNull { it.id == memoryProfile }
    if (memoryTarget != null) {
        BackHandler { memoryProfile = null }
        ProfileMemoryScreen(memoryTarget, model) { memoryProfile = null }
        return
    }
    if (editing == null) Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, stringResource(R.string.back)) }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                Text(stringResource(R.string.agents_title), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(horizontal = 8.dp))
                Text(stringResource(R.string.agents_description), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp))
                Text(stringResource(R.string.agents_section), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 12.dp, top = 14.dp, bottom = 8.dp))
            }
            item {
                AgentListCard(model, active == null, null, stringResource(R.string.default_profile), stringResource(R.string.profile_default_new_chat),
                    enabled = enabled, onChoose = { model.chooseProfile(null) }, onEdit = null, onMemory = null)
            }
            items(profiles, key = { it.id }) { profile ->
                AgentListCard(model, profile.id == active, profile, profile.name,
                    if (profile.id == defaultProfile) stringResource(R.string.profile_default_new_chat)
                    else profile.preferredModel.takeIf { it.isNotBlank() } ?: profile.instructions.lines().firstOrNull().orEmpty(),
                    enabled = enabled, onChoose = { model.chooseProfile(profile.id) }, onEdit = { editingId = profile.id }, onMemory = { memoryProfile = profile.id })
            }
            item {
                Surface(onClick = { creating = true }, enabled = enabled, shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Surface(shape = androidx.compose.foundation.shape.CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.size(44.dp)) {
                            Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Add, null, Modifier.size(22.dp)) }
                        }
                        Text(stringResource(R.string.new_agent), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
    editing?.let { profile ->
        val isNew = creating || copying
        BackHandler { closeEditor() }
        var name by rememberSaveable(profile.id) { mutableStateOf(profile.name) }
        var instructions by rememberSaveable(profile.id) { mutableStateOf(profile.instructions) }
        var speechVoice by rememberSaveable(profile.id) { mutableStateOf(profile.speechVoice.orEmpty()) }
        var voicePicker by remember(profile.id) { mutableStateOf(false) }
        var voiceChoices by remember(profile.id) { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
        var loadingVoices by remember(profile.id) { mutableStateOf(false) }
        var memory by rememberSaveable(profile.id) { mutableStateOf(profile.memory) }
        var memoryEnabled by rememberSaveable(profile.id) { mutableStateOf(profile.memoryEnabled) }
        var shape by rememberSaveable(profile.id) { mutableStateOf(profile.badgeShape) }
        var tone by rememberSaveable(profile.id) { mutableStateOf(profile.badgeTone) }
        var animateBadge by rememberSaveable(profile.id) { mutableStateOf(false) }
        var preferredProvider by rememberSaveable(profile.id) { mutableStateOf(profile.preferredProviderId) }
        var preferredModel by rememberSaveable(profile.id) { mutableStateOf(profile.preferredModel) }
        var providerMenu by remember { mutableStateOf(false) }
        var tools by rememberSaveable(profile.id) { mutableIntStateOf(profile.toolMask) }
        var temperature by rememberSaveable(profile.id) { mutableStateOf(profile.temperature?.toString().orEmpty()) }
        var maxOutput by rememberSaveable(profile.id) { mutableStateOf(profile.maxOutputTokens?.toString().orEmpty()) }
        val parsedTemperature = temperature.replace(',', '.').toDoubleOrNull()
        val parsedMaxOutput = maxOutput.toIntOrNull()
        val valid = name.isNotBlank() && (temperature.isBlank() || parsedTemperature != null && parsedTemperature in 0.0..1.0) &&
            (maxOutput.isBlank() || parsedMaxOutput != null && parsedMaxOutput in 1..262144)
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0), modifier = Modifier.imePadding(),
            topBar = { Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp)) {
                IconButton(onClick = { closeEditor() }) { Icon(Icons.Default.ArrowBack, stringResource(R.string.back)) }
            } },
            bottomBar = {
                Button(onClick = {
                    model.saveProfile(profile.copy(name = name, instructions = instructions, memory = memory, memoryEnabled = memoryEnabled,
                        preferredProviderId = preferredProvider, preferredModel = preferredModel.trim(), toolMask = tools,
                         temperature = parsedTemperature, maxOutputTokens = parsedMaxOutput, badgeShape = shape, badgeTone = tone,
                         speechVoice = speechVoice.trim().ifBlank { null }))
                    closeEditor()
                }, enabled = valid && enabled, modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text(stringResource(R.string.save)) }
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(name.ifBlank { stringResource(R.string.new_agent) }, style = MaterialTheme.typography.headlineLarge,
                        modifier = Modifier.padding(horizontal = 8.dp))
                    Box(Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
                        AnyChatMark(132.dp, profile = profile.copy(badgeShape = shape, badgeTone = tone), working = animateBadge,
                            lively = true, onPress = { animateBadge = !animateBadge })
                    }
                    OutlinedTextField(name, { name = it.take(80) }, label = { Text(stringResource(R.string.profile_name)) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), singleLine = true,
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp))
                    Text(stringResource(R.string.profile_shape), style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp, top = 10.dp))
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        ProfileBadgeShape.entries.chunked(6).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEach { option ->
                                    val selected = (shape ?: ProfileBadgeShape.DEFAULT.name) == option.name
                                    Surface(onClick = { shape = option.name }, shape = androidx.compose.foundation.shape.CircleShape,
                                        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                        border = if (selected) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                                        modifier = Modifier.size(46.dp)) {
                                        Box(contentAlignment = Alignment.Center) {
                                            AnyChatMark(36.dp, profile = profile.copy(badgeShape = option.name, badgeTone = tone))
                                        }
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                            ProfileBadgeTone.entries.forEach { option ->
                                val selected = (tone ?: ProfileBadgeTone.DEFAULT.name) == option.name
                                Surface(onClick = { tone = option.name }, shape = androidx.compose.foundation.shape.CircleShape,
                                    color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = if (selected) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                                    modifier = Modifier.size(38.dp)) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Surface(shape = androidx.compose.foundation.shape.CircleShape, color = when (option) {
                                            ProfileBadgeTone.DEFAULT -> MaterialTheme.colorScheme.primary
                                            ProfileBadgeTone.SECONDARY -> MaterialTheme.colorScheme.secondary
                                            ProfileBadgeTone.TERTIARY -> MaterialTheme.colorScheme.tertiary
                                        }, modifier = Modifier.size(20.dp)) {}
                                    }
                                }
                            }
                        }
                    }
                     OutlinedTextField(instructions, { instructions = it }, label = { Text(stringResource(R.string.profile_instructions)) },
                         modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 8)
                     Text(stringResource(R.string.profile_prompt_variables), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                     OutlinedTextField(speechVoice, { speechVoice = it.take(100) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                         label = { Text(stringResource(R.string.voice_voice_id)) }, supportingText = { Text(stringResource(R.string.profile_voice_hint)) })
                     if (voiceEndpoint != null) {
                         val endpoint = voiceEndpoint
                         Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                             Text("${endpoint.format.name} · ${endpoint.model}", style = MaterialTheme.typography.bodySmall,
                                 color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                             TextButton(enabled = !loadingVoices, onClick = {
                                 loadingVoices = true
                                 voiceScope.launch {
                                     voiceChoices = model.voiceProviders.listVoices(endpoint.url, endpoint.model, endpoint.format)
                                     loadingVoices = false
                                     voicePicker = true
                                 }
                             }) { Text(stringResource(R.string.voice_pick_voice)) }
                         }
                     } else {
                         Text(stringResource(R.string.voice_use_android), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                     }
                     if (voicePicker) AlertDialog(onDismissRequest = { voicePicker = false },
                         title = { Text(stringResource(R.string.voice_pick_voice)) },
                         text = { Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                             TextButton(onClick = { speechVoice = ""; voicePicker = false }, modifier = Modifier.fillMaxWidth()) {
                                 Text("${stringResource(R.string.voice_use_android)} / default")
                             }
                             voiceChoices.forEach { (id, label) ->
                                 TextButton(onClick = { speechVoice = id; voicePicker = false }, modifier = Modifier.fillMaxWidth()) {
                                     Text(if (id == label) label else "$label ($id)", maxLines = 2)
                                 }
                             }
                         } },
                         confirmButton = { TextButton(onClick = { voicePicker = false }) { Text(stringResource(R.string.close)) } })
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.profile_memory_enabled), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Switch(memoryEnabled, { memoryEnabled = it })
                    }
                    OutlinedTextField(memory, { memory = it }, label = { Text(stringResource(R.string.profile_memory)) },
                        supportingText = { Text(stringResource(R.string.profile_memory_hint)) }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 6)
                    HorizontalDivider()
                    Text(stringResource(R.string.profile_model_settings), style = MaterialTheme.typography.titleSmall)
                    Box {
                        OutlinedButton(onClick = { providerMenu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(providers.firstOrNull { it.id == preferredProvider }?.name ?: stringResource(R.string.profile_current_provider), Modifier.weight(1f))
                            Icon(Icons.Default.ArrowDropDown, null)
                        }
                        DropdownMenu(providerMenu, { providerMenu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.profile_current_provider)) }, onClick = {
                                preferredProvider = null; preferredModel = ""; providerMenu = false
                            })
                            providers.forEach { provider -> DropdownMenuItem(text = { Text(provider.name) }, onClick = {
                                preferredProvider = provider.id; preferredModel = provider.model; providerMenu = false
                            }) }
                        }
                    }
                    if (preferredProvider != null) OutlinedTextField(preferredModel, { preferredModel = it.take(200) },
                        label = { Text(stringResource(R.string.model_id)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(temperature, { temperature = it.take(5) }, label = { Text(stringResource(R.string.profile_temperature)) },
                        supportingText = { Text(stringResource(R.string.profile_temperature_hint)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = temperature.isNotBlank() && (parsedTemperature == null || parsedTemperature !in 0.0..1.0), singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(maxOutput, { maxOutput = it.filter(Char::isDigit).take(6) }, label = { Text(stringResource(R.string.profile_max_output)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = maxOutput.isNotBlank() && (parsedMaxOutput == null || parsedMaxOutput !in 1..262144),
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    HorizontalDivider()
                    Text(stringResource(R.string.profile_allowed_tools), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.profile_tool_policy_hint), style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                        ProfileTool.entries.forEach { tool ->
                            FilterChip(selected = tools and tool.bit != 0, onClick = { tools = tools xor tool.bit },
                                label = { Text(stringResource(when (tool) {
                                    ProfileTool.SKILLS -> R.string.skills
                                    ProfileTool.WEB -> R.string.tool_web_search
                                    ProfileTool.FILES -> R.string.profile_files_tool
                                    ProfileTool.SHELL -> R.string.profile_linux_tool
                                    ProfileTool.ROOT -> R.string.profile_root_tool
                                    ProfileTool.MCP -> R.string.mcp_servers
                                    ProfileTool.MEMORY -> R.string.profile_memory
                                })) })
                        }
                    }
                    if (!isNew) {
                        HorizontalDivider()
                        TextButton(onClick = { model.setDefaultProfile(if (profile.id == defaultProfile) null else profile.id) }, enabled = enabled) {
                            Text(stringResource(if (profile.id == defaultProfile) R.string.profile_clear_default else R.string.profile_set_default))
                        }
                        TextButton(onClick = { copying = true }, enabled = enabled) { Text(stringResource(R.string.profile_duplicate)) }
                        TextButton(onClick = { deleting = profile }, enabled = enabled) {
                            Text(stringResource(R.string.delete_profile), color = MaterialTheme.colorScheme.error)
                        }
                    }
            }
        }
    }
    deleting?.let { profile ->
        AlertDialog(onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_profile_title)) }, text = { Text(profile.name) },
            confirmButton = { TextButton(onClick = { model.removeProfile(profile.id); deleting = null; closeEditor() }) { Text(stringResource(R.string.delete_profile)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } })
    }
}


@Composable
private fun AgentListCard(
    model: ConversationViewModel, selected: Boolean, profile: AssistantProfile?, name: String, subtitle: String,
    enabled: Boolean, onChoose: () -> Unit, onEdit: (() -> Unit)?, onMemory: (() -> Unit)?,
) {
    Surface(onClick = onChoose, enabled = enabled, shape = MaterialTheme.shapes.extraLarge,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            AnyChatMark(44.dp, profile = profile, lively = selected)
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (onEdit != null) IconButton(onClick = onEdit, enabled = enabled, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Edit, stringResource(R.string.edit_profile), Modifier.size(18.dp))
            }
            if (onMemory != null) IconButton(onClick = onMemory, enabled = enabled, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.List, stringResource(R.string.profile_memory), Modifier.size(18.dp))
            }
            RadioButton(selected = selected, onClick = null, enabled = enabled)
        }
    }
}
