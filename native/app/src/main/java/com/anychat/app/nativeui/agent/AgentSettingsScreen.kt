package com.anychat.app.nativeui.agent

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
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
import com.anychat.app.nativeui.ConversationViewModel
import com.anychat.app.nativeui.R
import com.anychat.app.nativeui.network.*
import com.google.gson.JsonParser

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentSettingsScreen(model: ConversationViewModel) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        PrimaryScrollableTabRow(selectedTabIndex = tab) {
            listOf(R.string.tool_web_search, R.string.skills, R.string.mcp_servers, R.string.workspace, R.string.linux_environment).forEachIndexed { index, label ->
                Tab(selected = tab == index, onClick = { tab = index }, text = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
        }
        when (tab) {
            0 -> SearchSettings(model)
            1 -> SkillSettings(model)
            2 -> McpSettings(model)
            3 -> WorkspaceSettings(model)
            4 -> LinuxSettingsScreen(model)
        }
    }
}

@Composable
private fun SearchSettings(model: ConversationViewModel) {
    val settings by model.agentPreferences.collectAsStateWithLifecycle()
    var provider by rememberSaveable(settings) { mutableStateOf(settings.searchProvider) }
    var enabled by rememberSaveable(settings) { mutableStateOf(settings.searchEnabled) }
    var brave by remember { mutableStateOf("") }
    var exa by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.search_enabled), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Switch(enabled, { enabled = it })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(provider == "brave", { provider = "brave" }, label = { Text("Brave") })
                    FilterChip(provider == "exa", { provider = "exa" }, label = { Text("Exa") })
                }
                OutlinedTextField(brave, { brave = it }, label = { Text("Brave API key") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                    supportingText = { if (settings.braveKey != null) Text(stringResource(R.string.api_key_hint)) })
                OutlinedTextField(exa, { exa = it }, label = { Text("Exa API key") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                    supportingText = { if (settings.exaKey != null) Text(stringResource(R.string.api_key_hint)) })
            }
        }
        Button(onClick = { model.saveSearchSettings(provider, enabled, brave, exa); brave = ""; exa = "" }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.save))
        }
    }
}

@Composable
private fun SkillSettings(model: ConversationViewModel) {
    val skills by model.skills.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Skill?>(null) }
    var deleting by remember { mutableStateOf<Skill?>(null) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::importSkill)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { editing = Skill(name = "", description = "", markdown = "") }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.add_skill))
                }
                OutlinedButton(onClick = { importer.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.skill_import)) }
            }
        }
        items(skills, key = { it.id }) { skill ->
            Card {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(skill.name, style = MaterialTheme.typography.titleMedium)
                        Text(skill.description, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Switch(skill.enabled, { model.saveSkill(skill.copy(enabled = it)) })
                    IconButton(onClick = { editing = skill }) { Icon(Icons.Default.Edit, stringResource(R.string.edit_profile)) }
                }
            }
        }
    }
    editing?.let { skill ->
        var name by rememberSaveable(skill.id) { mutableStateOf(skill.name) }
        var description by rememberSaveable(skill.id) { mutableStateOf(skill.description) }
        var content by rememberSaveable(skill.id) { mutableStateOf(skill.markdown) }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text(stringResource(R.string.skills)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it.take(80) }, label = { Text(stringResource(R.string.skill_name)) }, singleLine = true)
                    OutlinedTextField(description, { description = it.take(300) }, label = { Text(stringResource(R.string.skill_description)) }, maxLines = 3)
                    OutlinedTextField(content, { content = it.take(SkillMarkdown.MAX_CHARS) }, label = { Text(stringResource(R.string.skill_instructions)) },
                        supportingText = { Text(stringResource(R.string.skill_markdown_hint)) }, minLines = 4, maxLines = 10)
                    if (skill.name.isNotBlank()) TextButton(onClick = { editing = null; deleting = skill }) {
                        Text(stringResource(R.string.delete_skill), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { model.saveSkill(skill.copy(name = name, description = description, markdown = content)); editing = null },
                enabled = name.isNotBlank() && content.isNotBlank()) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.cancel)) } })
    }
    deleting?.let { skill ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(stringResource(R.string.delete_skill)) }, text = { Text(skill.name) },
            confirmButton = { TextButton(onClick = { model.deleteSkill(skill.id); deleting = null }) { Text(stringResource(R.string.delete_skill)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun McpSettings(model: ConversationViewModel) {
    val servers by model.mcpServers.collectAsStateWithLifecycle()
    val statuses by model.mcpStatuses.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<McpServer?>(null) }
    var deleting by remember { mutableStateOf<McpServer?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            FilledTonalButton(onClick = { editing = McpServer(name = "", url = "") }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.add_mcp_server))
            }
        }
        items(servers, key = { it.id }) { server ->
            val status = statuses[server.id]
            Card {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(server.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                when {
                                    status?.loading == true -> stringResource(R.string.mcp_connecting)
                                    status?.failed == true -> stringResource(R.string.mcp_connection_failed)
                                    status != null -> stringResource(R.string.mcp_connected, status.tools.size)
                                    else -> stringResource(R.string.mcp_disconnected)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (status?.failed == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(server.enabled, { model.saveMcpServer(server.copy(enabled = it), "") })
                        IconButton(onClick = { model.inspectMcpServer(server) }, enabled = status?.loading != true) {
                            Icon(Icons.Default.Refresh, stringResource(R.string.mcp_test_connection))
                        }
                        IconButton(onClick = { editing = server }) { Icon(Icons.Default.Edit, stringResource(R.string.edit_profile)) }
                    }
                    status?.tools?.take(12)?.forEach { tool ->
                        Text(tool.name, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
    editing?.let { server ->
        var name by rememberSaveable(server.id) { mutableStateOf(server.name) }
        var url by rememberSaveable(server.id) { mutableStateOf(server.url) }
        var transport by rememberSaveable(server.id) { mutableStateOf(server.transport) }
        var command by rememberSaveable(server.id) { mutableStateOf(server.command) }
        var argumentsJson by rememberSaveable(server.id) { mutableStateOf(server.argumentsJson) }
        var key by remember { mutableStateOf("") }
        var json by remember { mutableStateOf("") }
        var invalid by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text(stringResource(R.string.mcp_servers)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.mcp_server_name)) }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(transport == "streamable-http", { transport = "streamable-http" }, label = { Text("HTTP") })
                        FilterChip(transport == "sse", { transport = "sse" }, label = { Text("SSE") })
                        FilterChip(transport == "stdio", { transport = "stdio" }, label = { Text("stdio") })
                    }
                    if (transport == "stdio") {
                        OutlinedTextField(command, { command = it }, label = { Text(stringResource(R.string.mcp_command)) }, singleLine = true)
                        OutlinedTextField(argumentsJson, { argumentsJson = it }, label = { Text(stringResource(R.string.mcp_arguments)) }, minLines = 2, maxLines = 5)
                        Text(stringResource(R.string.mcp_stdio_description), style = MaterialTheme.typography.bodySmall)
                    } else {
                        OutlinedTextField(url, { url = it }, label = { Text(stringResource(R.string.mcp_server_url)) }, singleLine = true)
                        OutlinedTextField(key, { key = it }, label = { Text(stringResource(R.string.mcp_server_key)) }, visualTransformation = PasswordVisualTransformation(),
                            singleLine = true, supportingText = { if (server.encryptedKey != null) Text(stringResource(R.string.api_key_hint)) })
                    }
                    OutlinedTextField(json, { json = it; invalid = false }, label = { Text(stringResource(R.string.mcp_config_json)) }, minLines = 2, maxLines = 5,
                        supportingText = { Text(stringResource(if (invalid) R.string.mcp_invalid_config else R.string.mcp_config_hint)) }, isError = invalid)
                    if (json.isNotBlank()) TextButton(onClick = {
                        runCatching {
                            val raw = json.trim().removePrefix("```json").removeSuffix("```").trim()
                            val root = JsonParser.parseString(raw).obj() ?: error("Invalid config")
                            val wrapped = root.field("mcpServers").obj()
                            val entry = wrapped?.entrySet()?.singleOrNull()
                            val parsed = entry?.value?.obj() ?: root
                            name = parsed.str("name") ?: entry?.key ?: name
                            if (parsed.str("command") != null) {
                                command = parsed.str("command").orEmpty()
                                argumentsJson = parsed.field("args")?.toString() ?: "[]"
                                transport = "stdio"
                            } else {
                                url = parsed.str("url") ?: error("Missing URL")
                                transport = if (parsed.str("transport") == "sse") "sse" else "streamable-http"
                            }
                            invalid = false
                        }.onFailure { invalid = true }
                    }) { Text(stringResource(R.string.save)) }
                    if (server.name.isNotBlank()) TextButton(onClick = { editing = null; deleting = server }) {
                        Text(stringResource(R.string.mcp_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { model.saveMcpServer(server.copy(name = name, url = url, transport = transport, command = command, argumentsJson = argumentsJson), key); editing = null },
                enabled = name.isNotBlank() && (if (transport == "stdio") command.isNotBlank() else url.isNotBlank())) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.cancel)) } })
    }
    deleting?.let { server ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(stringResource(R.string.mcp_delete)) }, text = { Text(server.name) },
            confirmButton = { TextButton(onClick = { model.deleteMcpServer(server.id); deleting = null }) { Text(stringResource(R.string.mcp_delete)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun WorkspaceSettings(model: ConversationViewModel) {
    val preferences by model.agentPreferences.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) model.setAgentWorkspace(uri)
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.workspace), style = MaterialTheme.typography.titleMedium)
                Text(preferences.workspaceUri?.let { android.net.Uri.parse(it).lastPathSegment } ?: stringResource(R.string.workspace_none),
                    style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.workspace_description), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FilledTonalButton(onClick = { picker.launch(null) }) { Text(stringResource(R.string.workspace_select)) }
                if (preferences.workspaceUri != null) TextButton(onClick = { model.setAgentWorkspace(null) }) {
                    Text(stringResource(R.string.workspace_disconnect))
                }
            }
        }
    }
}
