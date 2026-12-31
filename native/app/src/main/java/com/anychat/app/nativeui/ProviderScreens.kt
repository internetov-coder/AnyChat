package com.anychat.app.nativeui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anychat.app.nativeui.data.ProviderConfig
import com.anychat.app.nativeui.data.ProviderFormat
import com.anychat.app.nativeui.network.CatalogModel
import com.anychat.app.nativeui.network.isGrokImageModel

@Composable
internal fun ProvidersScreen(providers: List<ProviderConfig>, selected: String?, onAdd: () -> Unit, onEdit: (ProviderConfig) -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            FilledTonalButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.add_provider))
            }
        }
        if (providers.isEmpty()) item {
            Text(stringResource(R.string.provider_list_empty), Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(providers, key = { it.id }) { provider ->
            Card(onClick = { onEdit(provider) }, modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = if (selected == provider.id) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(provider.name, style = MaterialTheme.typography.titleMedium)
                    Text(formatName(provider.wireFormat), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (provider.model.isNotBlank()) Text(provider.model, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
internal fun ProviderEditor(initial: ProviderConfig?, onSave: (ProviderConfig, String) -> Unit, onDelete: (String) -> Unit, canDelete: Boolean = initial != null) {
    var name by rememberSaveable { mutableStateOf(initial?.name.orEmpty()) }
    var url by rememberSaveable { mutableStateOf(initial?.baseUrl.orEmpty()) }
    var model by rememberSaveable { mutableStateOf(initial?.model.orEmpty()) }
    var imageModel by rememberSaveable { mutableStateOf(initial?.imageModel.orEmpty()) }
    var videoModel by rememberSaveable { mutableStateOf(initial?.videoModel.orEmpty()) }
    var contextLimit by rememberSaveable { mutableStateOf(initial?.contextLimit?.toString().orEmpty()) }
    var key by rememberSaveable { mutableStateOf("") }
    var agent by rememberSaveable { mutableStateOf(initial?.userAgent.orEmpty()) }
    var format by rememberSaveable { mutableStateOf(initial?.wireFormat ?: ProviderFormat.OPENAI) }
    var header by rememberSaveable { mutableStateOf(initial?.apiKeyHeader ?: false) }
    var clearKey by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.provider_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Box {
                    OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(formatName(format), modifier = Modifier.weight(1f))
                        Icon(Icons.Default.ArrowDropDown, stringResource(R.string.api_format))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        ProviderFormat.entries.forEach { type ->
                            DropdownMenuItem(text = { Text(formatName(type)) }, onClick = { format = type; menu = false })
                        }
                    }
                }
                OutlinedTextField(url, { url = it }, label = { Text(stringResource(R.string.api_base_url)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("https://api.example.com/v1") })
                OutlinedTextField(key, { key = it; clearKey = false }, label = { Text(stringResource(R.string.api_key)) },
                    supportingText = { if (initial?.encryptedKey != null) Text(stringResource(R.string.api_key_hint)) },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                if (initial?.encryptedKey != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(clearKey, onCheckedChange = { clearKey = it; if (it) key = "" })
                    Text(stringResource(R.string.clear_api_key), style = MaterialTheme.typography.bodyMedium)
                }
                if (format in listOf(ProviderFormat.OPENAI, ProviderFormat.RESPONSES)) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.api_key_header), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(header, { header = it })
                }
                if (url.trim().startsWith("http://", ignoreCase = true)) Text(stringResource(R.string.cleartext_provider),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(model, { if (model != it) contextLimit = ""; model = it }, label = { Text(stringResource(R.string.model_id)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(contextLimit, { contextLimit = it.filter(Char::isDigit).take(12) }, singleLine = true,
                    label = { Text(stringResource(R.string.context_window)) }, supportingText = { Text(stringResource(R.string.context_limit_hint)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                if (format.supportsImageGeneration) {
                    OutlinedTextField(imageModel, { imageModel = it }, label = { Text(stringResource(R.string.image_model)) },
                        supportingText = { Text(stringResource(if (format == ProviderFormat.GEMINI) R.string.image_model_gemini_hint else R.string.image_model_hint)) }, singleLine = true,
                        modifier = Modifier.fillMaxWidth())
                }
                if (format.supportsVideoGeneration) {
                    OutlinedTextField(videoModel, { videoModel = it }, label = { Text(stringResource(R.string.video_model)) },
                        supportingText = { Text(stringResource(R.string.video_model_hint)) }, singleLine = true,
                        modifier = Modifier.fillMaxWidth())
                }
                OutlinedTextField(agent, { agent = it }, label = { Text(stringResource(R.string.user_agent)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        }
        Button(
            onClick = {
                val base = initial ?: ProviderConfig(name = "", baseUrl = "", model = "")
                onSave(base.copy(name = name, baseUrl = url, model = model, imageModel = imageModel, videoModel = videoModel, userAgent = agent, format = format.name,
                    apiKeyHeader = header, encryptedKey = if (clearKey) null else base.encryptedKey,
                    reasoningSupported = if (base.model == model && base.wireFormat == format && base.baseUrl == url) base.reasoningSupported else null,
                    toolCallsSupported = if (base.model == model && base.wireFormat == format && base.baseUrl == url) base.toolCallsSupported else null,
                    contextLimit = contextLimit.toLongOrNull()?.takeIf { it > 0 },
                    reasoningLevels = if (base.model == model && base.wireFormat == format && base.baseUrl == url) base.reasoningLevels else "",
                    inputModalities = if (base.model == model && base.wireFormat == format && base.baseUrl == url) base.inputModalities else null,
                    chatSupported = if (base.model == model && base.wireFormat == format && base.baseUrl == url) base.chatSupported else null,
                    reasoningEffort = if (base.model == model && base.wireFormat == format) base.reasoningEffort else ""), key)
            },
            enabled = name.isNotBlank() && url.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.save)) }
        if (canDelete && initial != null) TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.delete_provider), color = MaterialTheme.colorScheme.error)
        }
    }
    if (confirmDelete && initial != null) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.provider_delete_title)) },
        text = { Text(initial.name) },
        confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete(initial.id) }) { Text(stringResource(R.string.delete_provider)) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ModelPicker(model: ConversationViewModel, onDismiss: () -> Unit, onAddProvider: () -> Unit, applyToConversation: Boolean = true,
                         initialImageSelection: Boolean = false, initialVideoSelection: Boolean = false) {
    val providers by model.providers.collectAsStateWithLifecycle()
    val current by model.provider.collectAsStateWithLifecycle()
    val catalog by model.catalog.collectAsStateWithLifecycle()
    val profiles by model.profiles.collectAsStateWithLifecycle()
    val activeProfile by model.activeProfileId.collectAsStateWithLifecycle()
    val imageQuality by model.imageQuality.collectAsStateWithLifecycle()
    val imageAspect by model.imageAspect.collectAsStateWithLifecycle()
    val imageResolution by model.imageResolution.collectAsStateWithLifecycle()
    val imageSize by model.imageSize.collectAsStateWithLifecycle()
    val videoSeconds by model.videoSeconds.collectAsStateWithLifecycle()
    val videoAspect by model.videoAspect.collectAsStateWithLifecycle()
    val videoResolution by model.videoResolution.collectAsStateWithLifecycle()
    var pickerTab by rememberSaveable { mutableStateOf(0) }
    var search by rememberSaveable { mutableStateOf("") }
    var mediaSelection by rememberSaveable { mutableStateOf(if (initialVideoSelection) 2 else if (initialImageSelection) 1 else 0) }
    var optionsOpen by rememberSaveable { mutableStateOf(false) }
    val imageSelection = mediaSelection == 1
    val videoSelection = mediaSelection == 2
    var showAll by rememberSaveable(current?.id, mediaSelection) { mutableStateOf(false) }
    var visionOnly by rememberSaveable(current?.id, mediaSelection) { mutableStateOf(false) }
    var reasoningOnly by rememberSaveable(current?.id, mediaSelection) { mutableStateOf(false) }
    var imageOutputOnly by rememberSaveable(current?.id, mediaSelection) { mutableStateOf(false) }
    var toolsOnly by rememberSaveable(current?.id, mediaSelection) { mutableStateOf(false) }
    var manual by rememberSaveable(current?.id, mediaSelection) {
        mutableStateOf(when (mediaSelection) { 2 -> current?.videoModel.orEmpty(); 1 -> current?.imageModel.orEmpty(); else -> current?.model.orEmpty() })
    }
    val chosen = when (mediaSelection) { 2 -> current?.videoModel; 1 -> current?.imageModel; else -> current?.model }
    LaunchedEffect(current?.id) {
        current?.let { config ->
            if (!config.wireFormat.supportsImageGeneration && mediaSelection == 1) mediaSelection = 0
            if (!config.wireFormat.supportsVideoGeneration && mediaSelection == 2) mediaSelection = 0
            model.loadModels()
        }
    }
    val catalogModels = if (WorkspaceUiPolicy.catalogBelongsTo(current?.id, catalog.providerId) || catalog.providerId == null) catalog.models else emptyList()
    val catalogLoading = catalog.loading || (current != null && catalog.providerId != null && catalog.providerId != current?.id)
    val matches = remember(catalogModels, search, mediaSelection, showAll, visionOnly, reasoningOnly, imageOutputOnly, toolsOnly) {
        val candidates = if (showAll) catalogModels else if (videoSelection) {
            val known = catalogModels.filter { it.videoGeneration == true }
            if (known.isNotEmpty()) known else catalogModels.filter { it.id.contains("video", true) }
        } else if (imageSelection) {
            val known = catalogModels.filter { it.imageGeneration == true }
            if (known.isNotEmpty()) known else catalogModels.filter { it.imageGeneration != false }
        } else catalogModels.filter { it.chatSupported != false }
        val words = search.split(' ').filter(String::isNotBlank)
        candidates.filter { entry ->
            (!visionOnly || entry.acceptsImages()) &&
                (!reasoningOnly || entry.reasoning) &&
                (!toolsOnly || entry.toolCalls == true) &&
                (!imageOutputOnly || entry.imageGeneration == true) &&
                words.all { entry.id.contains(it, true) || entry.label.contains(it, true) }
        }
    }
    val levels = remember(current) { current?.let { com.anychat.app.nativeui.network.reasoningLevels(it) }.orEmpty() }
    val grokImage = current?.imageModel?.let(::isGrokImageModel) == true
    val optionsSummary = when (mediaSelection) {
        1 -> listOfNotNull(
            stringResource(R.string.image_quality, imageQualityLabel(imageQuality)),
            if (grokImage) stringResource(R.string.image_aspect, imageAspect) else stringResource(R.string.image_size) + ": " + stringResource(sizeLabel(imageSize)),
            if (grokImage) stringResource(R.string.image_resolution, imageResolution) else null,
        ).joinToString(" · ")
        2 -> listOf(
            stringResource(R.string.video_duration, videoSeconds),
            stringResource(R.string.video_aspect, videoAspect),
            stringResource(R.string.video_resolution, videoResolution),
        ).joinToString(" · ")
        else -> stringResource(R.string.reasoning_effort) + ": " + effortLabel(current?.reasoningEffort.orEmpty())
    }
    val orderedMatches = remember(matches, chosen) {
        if (chosen == null) matches else matches.sortedBy { if (it.id == chosen) 0 else 1 }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.92f).padding(horizontal = 16.dp).navigationBarsPadding().imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val showAgents = applyToConversation
            if (showAgents) PrimaryTabRow(selectedTabIndex = pickerTab, containerColor = androidx.compose.ui.graphics.Color.Transparent) {
                Tab(selected = pickerTab == 0, onClick = { pickerTab = 0 }, text = { Text(stringResource(R.string.picker_model)) })
                Tab(selected = pickerTab == 1, onClick = { pickerTab = 1 }, text = { Text(stringResource(R.string.picker_agents)) })
            }
            if (showAgents && pickerTab == 1) {
                LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)) {
                    item {
                        Surface(onClick = { model.chooseProfile(null); onDismiss() }, shape = MaterialTheme.shapes.extraLarge,
                            color = if (activeProfile == null) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                AnyChatMark(40.dp)
                                Text(stringResource(R.string.default_profile), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                RadioButton(activeProfile == null, null)
                            }
                        }
                    }
                    items(profiles, key = { it.id }) { profile ->
                        val selected = profile.id == activeProfile
                        Surface(onClick = { model.chooseProfile(profile.id); onDismiss() }, shape = MaterialTheme.shapes.extraLarge,
                            color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                AnyChatMark(40.dp, profile = profile)
                                Column(Modifier.weight(1f)) {
                                    Text(profile.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (profile.preferredModel.isNotBlank()) Text(profile.preferredModel, style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                RadioButton(selected, null)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                return@ModalBottomSheet
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (catalogLoading && catalogModels.isEmpty()) stringResource(R.string.models_loading) else stringResource(R.string.models_count, catalogModels.size),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                IconButton(onClick = { model.loadModels(force = true) }, enabled = !catalogLoading, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Refresh, stringResource(R.string.refresh_models), Modifier.size(19.dp))
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                providers.forEach { provider ->
                    FilterChip(selected = provider.id == current?.id, onClick = { search = ""; model.selectProvider(provider.id) },
                        label = { Text(provider.name, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
                AssistChip(onClick = onAddProvider, label = { Text(stringResource(R.string.add_provider)) }, leadingIcon = { Icon(Icons.Default.Add, null) })
            }
            val supportsImage = current?.wireFormat?.supportsImageGeneration == true
            val supportsVideo = current?.wireFormat?.supportsVideoGeneration == true
            val mediaOptions = buildList {
                add(0 to R.string.chat_models)
                if (supportsImage) add(1 to R.string.image_models)
                if (supportsVideo) add(2 to R.string.video_models)
            }
            if (mediaOptions.size > 1) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                mediaOptions.forEachIndexed { index, (value, label) ->
                    SegmentedButton(selected = mediaSelection == value, onClick = { mediaSelection = value; search = "" },
                        shape = SegmentedButtonDefaults.itemShape(index, mediaOptions.size),
                        label = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
            }
            TextField(search, { search = it }, placeholder = { Text(stringResource(R.string.search_models)) },
                leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(20.dp)) },
                singleLine = true, textStyle = MaterialTheme.typography.bodyMedium, shape = CircleShape,
                colors = TextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent),
                modifier = Modifier.fillMaxWidth().height(48.dp))
            if (mediaSelection == 0) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = showAll, onClick = { showAll = !showAll }, label = { Text(stringResource(R.string.all_models)) })
                FilterChip(selected = visionOnly, onClick = { visionOnly = !visionOnly }, label = { Text(stringResource(R.string.model_vision_supported)) })
                FilterChip(selected = reasoningOnly, onClick = { reasoningOnly = !reasoningOnly }, label = { Text(stringResource(R.string.model_reasoning_filter)) })
                FilterChip(selected = toolsOnly, onClick = { toolsOnly = !toolsOnly }, label = { Text(stringResource(R.string.model_tools_filter)) })
            }
            Surface(onClick = { optionsOpen = true }, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Default.Settings, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("${stringResource(R.string.model_options)} · $optionsSummary", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Default.ArrowDropDown, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (catalogLoading) item {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        LoadingIndicator(Modifier.size(28.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(stringResource(R.string.models_loading))
                    }
                } else if (catalog.failed) item {
                    Text(stringResource(R.string.model_catalog_failed), Modifier.padding(10.dp), color = MaterialTheme.colorScheme.error)
                } else if (matches.isEmpty()) item {
                    Text(stringResource(R.string.no_models_found), Modifier.padding(10.dp))
                }
                items(orderedMatches, key = { it.id }, contentType = { "model" }) { entry ->
                    val selected = entry.id == chosen
                    Surface(
                        onClick = {
                            when (mediaSelection) {
                                1 -> model.setImageModel(entry.id)
                                2 -> model.setVideoModel(entry.id)
                                else -> model.setModel(entry.id, applyToConversation)
                            }
                            onDismiss()
                        },
                        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.heightIn(min = 52.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Surface(shape = androidx.compose.foundation.shape.CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor = if (selected) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(34.dp)) {
                                Box(contentAlignment = Alignment.Center) { AnyChatMark(26.dp) }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(entry.label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                val metadata = listOfNotNull(
                                    if (entry.id != entry.label) entry.id else null,
                                    if (entry.reasoning) stringResource(R.string.model_reasoning_filter) else null,
                                    if (entry.acceptsImages()) stringResource(R.string.model_vision_supported) else null,
                                    if (entry.imageGeneration == true) stringResource(R.string.model_image_output_filter) else null,
                                    if (entry.videoGeneration == true) stringResource(R.string.model_video_output_filter) else null,
                                    if (entry.toolCalls == true) stringResource(R.string.model_tools_supported) else null,
                                    entry.contextLimit?.let { stringResource(R.string.context_limit_value, it.toString()) },
                                )
                                if (metadata.isNotEmpty()) Text(metadata.joinToString(" · "), style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (selected) Icon(Icons.Default.Check, stringResource(R.string.model_selected), Modifier.size(18.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    if (optionsOpen) AlertDialog(
        onDismissRequest = { optionsOpen = false },
        title = { Text(stringResource(R.string.model_options)) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (mediaSelection == 1) {
                    Text(stringResource(R.string.image_quality_label), style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("auto", "low", "medium", "high").forEach { value ->
                            FilterChip(selected = imageQuality == value, onClick = { model.setImageQuality(value) }, label = { Text(imageQualityLabel(value)) })
                        }
                    }
                    if (grokImage) {
                        Text(stringResource(R.string.image_aspect_label), style = MaterialTheme.typography.labelLarge)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("auto", "1:1", "16:9", "9:16", "4:3", "3:4", "3:2", "2:3", "21:9", "5:2").forEach { value ->
                                FilterChip(selected = imageAspect == value, onClick = { model.setImageAspect(value) }, label = { Text(value) })
                            }
                        }
                        Text(stringResource(R.string.image_resolution_label), style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("1k", "2k").forEach { value ->
                                FilterChip(selected = imageResolution == value, onClick = { model.setImageResolution(value) }, label = { Text(value) })
                            }
                        }
                    } else {
                        Text(stringResource(R.string.image_size), style = MaterialTheme.typography.labelLarge)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("", "1024x1024", "1024x1536", "1536x1024").forEach { value ->
                                FilterChip(selected = imageSize == value, onClick = { model.setImageSize(value) }, label = { Text(stringResource(sizeLabel(value))) })
                            }
                        }
                    }
                } else if (mediaSelection == 2) {
                    Text(stringResource(R.string.video_duration_label), style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(2, 4, 6, 8, 10, 12, 15).forEach { value ->
                            FilterChip(selected = videoSeconds == value, onClick = { model.setVideoSeconds(value) },
                                label = { Text(stringResource(R.string.video_duration, value)) })
                        }
                    }
                    Text(stringResource(R.string.video_aspect_label), style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("16:9", "9:16", "1:1", "4:3", "3:4", "3:2", "2:3", "21:9", "5:2").forEach { value ->
                            FilterChip(selected = videoAspect == value, onClick = { model.setVideoAspect(value) }, label = { Text(value) })
                        }
                    }
                    Text(stringResource(R.string.video_resolution_label), style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("480p", "720p", "1080p").forEach { value ->
                            FilterChip(selected = videoResolution == value, onClick = { model.setVideoResolution(value) }, label = { Text(value) })
                        }
                    }
                } else if (levels.isNotEmpty() || current?.reasoningEffort?.isNotBlank() == true) {
                    Text(stringResource(R.string.reasoning_effort), style = MaterialTheme.typography.labelLarge)
                    val effortOptions = listOf("").plus(levels).distinct()
                    if (effortOptions.size in 2..5) {
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            effortOptions.forEachIndexed { index, level ->
                                SegmentedButton(selected = current?.reasoningEffort.orEmpty() == level, onClick = { model.setEffort(level) },
                                    shape = SegmentedButtonDefaults.itemShape(index, effortOptions.size),
                                    label = { Text(effortLabel(level), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                            }
                        }
                    } else Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        effortOptions.forEach { level ->
                            FilterChip(selected = current?.reasoningEffort.orEmpty() == level, onClick = { model.setEffort(level) },
                                label = { Text(effortLabel(level), maxLines = 1) })
                        }
                    }
                }
                HorizontalDivider()
                Text(stringResource(R.string.model_id), style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(manual, { manual = it }, modifier = Modifier.weight(1f), singleLine = true,
                        shape = MaterialTheme.shapes.large)
                    Button(onClick = {
                        when (mediaSelection) {
                            1 -> model.setImageModel(manual)
                            2 -> model.setVideoModel(manual)
                            else -> model.setModel(manual, applyToConversation)
                        }
                        optionsOpen = false
                        onDismiss()
                    }, enabled = current != null && (mediaSelection != 0 || manual.isNotBlank())) { Text(stringResource(R.string.save)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { optionsOpen = false }) { Text(stringResource(R.string.close)) } },
    )
}

private fun CatalogModel.acceptsImages(): Boolean = "image" in (inputModalities.orEmpty() + modalityHints)

private fun formatName(format: ProviderFormat): String = when (format) {
    ProviderFormat.OPENAI -> "OpenAI Chat Completions"
    ProviderFormat.RESPONSES -> "OpenAI Responses"
    ProviderFormat.ANTHROPIC -> "Anthropic"
    ProviderFormat.GEMINI -> "Gemini"
}
