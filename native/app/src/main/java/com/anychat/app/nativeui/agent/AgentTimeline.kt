package com.anychat.app.nativeui.agent

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.anychat.app.nativeui.R
import com.anychat.app.nativeui.RichMarkdown
import com.anychat.app.nativeui.network.ModelToolCall
import com.google.gson.JsonObject
import com.google.gson.JsonParser

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AgentTimeline(steps: List<AgentStep>, active: Boolean) {
    if (steps.isEmpty()) return
    val checklist = remember(steps) { AgentChecklist.latest(steps) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        steps.forEachIndexed { index, step -> key(step.step) {
            var expanded by rememberSaveable { mutableStateOf(false) }
            val previousReasoning = steps.getOrNull(index - 1)?.reasoning
            if (step.reasoning.isNotBlank() && step.reasoning != previousReasoning) Surface(onClick = { expanded = !expanded },
                color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    Text(stringResource(if (expanded) R.string.hide_reasoning else R.string.show_reasoning), style = MaterialTheme.typography.labelMedium)
                    if (expanded) RichMarkdown(step.reasoning, false)
                }
            }
            if (step.text.isNotBlank()) RichMarkdown(step.text, false)
            val calls = remember(step.callsJson) { step.calls() }
            val results = remember(step.resultsJson) { step.results().associateBy { it.id } }
            calls.filter { it.name == "ask_user" }.forEach { call -> key(call.id) { SavedQuestion(call.arguments, results[call.id]) } }
            val actions = remember(calls) { calls.filterNot { it.name in setOf("ask_user", "show_ui", "update_todo") } }
            val stepActive = active && step.step == steps.lastOrNull()?.step
            if (actions.isNotEmpty()) ToolActionGroup(actions, results, stepActive)
        } }
        if (checklist.isNotEmpty()) ChecklistCard(checklist, active)
    }
}

@Composable
private fun ChecklistCard(items: List<ChecklistItem>, active: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val pendingLabel = stringResource(R.string.checklist_pending)
    val done = items.count { it.state == ChecklistState.DONE }
    val progress = if (items.isEmpty()) 0f else done.toFloat() / items.size
    val showItems = expanded || active
    val angle by animateFloatAsState(if (showItems) 180f else 0f, tween(200), label = "Checklist chevron")
    val colors = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable(onClickLabel = if (showItems) stringResource(R.string.collapse_text) else stringResource(R.string.expand_text)) {
                    expanded = !expanded
                }.padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.size(36.dp),
                        strokeWidth = 3.dp,
                        color = if (done == items.size) colors.primary else colors.tertiary,
                        trackColor = colors.outlineVariant,
                    )
                    Text("$done", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    stringResource(R.string.agent_checklist, done, items.size),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Icon(Icons.Default.ArrowDropDown, null, Modifier.size(22.dp).rotate(angle))
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
                color = if (done == items.size) colors.primary else colors.tertiary,
                trackColor = colors.outlineVariant,
            )
            if (showItems) Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                items.forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            shape = CircleShape,
                            color = when (item.state) {
                                ChecklistState.DONE -> colors.primaryContainer
                                ChecklistState.IN_PROGRESS -> colors.tertiaryContainer
                                ChecklistState.PENDING -> colors.surfaceContainerHighest
                            },
                            contentColor = when (item.state) {
                                ChecklistState.DONE -> colors.onPrimaryContainer
                                ChecklistState.IN_PROGRESS -> colors.onTertiaryContainer
                                ChecklistState.PENDING -> colors.onSurfaceVariant
                            },
                            modifier = Modifier.size(26.dp),
                        ) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                when (item.state) {
                                    ChecklistState.DONE -> Icon(Icons.Default.Check, stringResource(R.string.checklist_done), Modifier.size(16.dp))
                                    ChecklistState.IN_PROGRESS -> Icon(Icons.Default.Info, stringResource(R.string.checklist_working), Modifier.size(16.dp))
                                    ChecklistState.PENDING -> Box(Modifier.size(7.dp).background(colors.onSurfaceVariant, CircleShape).semantics { contentDescription = pendingLabel })
                                }
                            }
                        }
                        Text(
                            item.title,
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (item.state == ChecklistState.DONE) colors.onSurfaceVariant else colors.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ToolActionGroup(calls: List<ModelToolCall>, results: Map<String, ToolOutcome>, active: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val pending = active && calls.any { it.id !in results }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(horizontal = 0.dp)) {
            if (pending) LoadingIndicator(Modifier.size(20.dp)) else Icon(Icons.Default.Info, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(pluralStringResource(R.plurals.tool_actions_count, calls.size, calls.size))
            Icon(Icons.Default.ArrowDropDown, null, Modifier.size(20.dp))
        }
        if (expanded) calls.forEach { call -> key(call.id) { ToolActionDetails(call, results[call.id], active && call.id !in results) } }
    }
}

private fun toolLabel(name: String): String {
    val words = name.replace('_', ' ').trim().ifEmpty { name }
    return words.replaceFirstChar { it.uppercaseChar() }
}

private fun toolIcon(name: String): ImageVector = when (name) {
    "web_search", "read_file", "list_files" -> Icons.Default.Search
    "write_file", "delete_file", "make_directory", "install_package" -> Icons.Default.Edit
    "run_shell", "run_root_shell", "generate_video" -> Icons.Default.PlayArrow
    "generate_image" -> Icons.Default.Face
    "update_todo", "show_ui" -> Icons.Default.Check
    else -> Icons.Default.Info
}

private fun commandFromArguments(arguments: String): String? = runCatching {
    val root = JsonParser.parseString(arguments).asJsonObject
    root.get("command")?.takeIf { it.isJsonPrimitive }?.asString
}.getOrNull()

private val ansiDecoration = Regex("\\u001B(?:\\[[0-?]*[ -/]*[@-~]|\\][^\\u0007\\u001B]*(?:\\u0007|\\u001B\\\\))|\\r(?!\\n)")

private fun formatCommandOutput(output: String): String? {
    val root = runCatching { JsonParser.parseString(output).asJsonObject }.getOrNull() ?: return null
    val exit = root.get("exitCode")?.takeIf { it.isJsonPrimitive }?.asInt ?: return null
    fun text(key: String): String {
        val value = root.get(key) ?: return ""
        return if (value.isJsonPrimitive && value.asJsonPrimitive.isString) value.asString else ""
    }
    val stdout = text("stdout").trimEnd().replace(ansiDecoration, "")
    val stderr = text("stderr").trimEnd().replace(ansiDecoration, "")
    val timedOut = root.get("timedOut")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean == true
    val truncated = root.get("truncated")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean == true
    return buildList {
        if (timedOut) add("Command timed out")
        add("Exit code: $exit")
        if (stdout.isNotEmpty()) add(stdout)
        if (stderr.isNotEmpty()) add(stderr)
        if (truncated) add("Output truncated")
    }.joinToString("\n")
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ToolActionDetails(call: ModelToolCall, outcome: ToolOutcome?, pending: Boolean) {
    var details by rememberSaveable(call.id) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val failed = outcome?.failed == true || (outcome == null && !pending)
    val root = call.name == "run_root_shell"
    val shell = call.name == "run_shell" || root
    val command = remember(call.arguments) { commandFromArguments(call.arguments) }
    val formattedOutput = remember(call.name, outcome?.output) { outcome?.output?.let(::formatCommandOutput) }
    val angle by animateFloatAsState(if (details) 180f else 0f, tween(180), label = "Tool details chevron")
    Surface(onClick = { details = !details }, color = if (failed || root) colors.errorContainer else colors.surfaceContainerLow,
        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                if (pending) LoadingIndicator(Modifier.size(19.dp))
                else Icon(toolIcon(call.name), null, Modifier.size(19.dp),
                    tint = if (failed || root) colors.onErrorContainer else colors.primary)
                Text(when {
                    pending -> stringResource(R.string.tool_running) + " · " + toolLabel(call.name)
                    failed -> stringResource(R.string.tool_failed) + " · " + toolLabel(call.name)
                    else -> stringResource(R.string.tool_used, toolLabel(call.name))
                }, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Default.ArrowDropDown, null, Modifier.size(20.dp).rotate(angle))
            }
            if (shell && command != null) {
                Surface(shape = MaterialTheme.shapes.small, color = if (root) colors.errorContainer else colors.surfaceContainerHighest) {
                    SelectionContainer {
                        Text(command, Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            maxLines = if (details) 12 else 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            outcome?.search?.let { result ->
                Text(result.query, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                val uriHandler = LocalUriHandler.current
                result.hits.filter { it.url.startsWith("https://", true) || it.url.startsWith("http://", true) }.take(if (details) 5 else 3).forEach { hit ->
                    val host = runCatching { java.net.URI(hit.url).host }.getOrNull()?.removePrefix("www.").orEmpty()
                    TextButton(onClick = { runCatching { uriHandler.openUri(hit.url) } }, contentPadding = PaddingValues(horizontal = 4.dp),
                        modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(hit.title, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                            if (host.isNotBlank()) Text(host, style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (details) {
                Text(stringResource(R.string.tool_arguments), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                SelectionContainer { Text(call.arguments.take(32_000), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)) }
                if (outcome != null && outcome.search == null) {
                    Text(stringResource(R.string.tool_output), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    SelectionContainer {
                        Text((formattedOutput ?: outcome.output).take(12_000), Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                    }
                }
            }
        }
    }
}

@Composable
internal fun AnswerSources(steps: List<AgentStep>) {
    val sources = remember(steps) {
        steps.flatMap { it.results() }.flatMap { it.search?.hits.orEmpty() }.mapNotNull { hit ->
            val uri = runCatching { java.net.URI(hit.url) }.getOrNull() ?: return@mapNotNull null
            val host = uri.host?.takeIf { uri.scheme.equals("https", true) || uri.scheme.equals("http", true) }
            host?.let { Triple(hit.url, hit.title, it.removePrefix("www.")) }
        }.distinctBy { it.first }.take(12)
    }
    if (sources.isEmpty()) return
    val uriHandler = LocalUriHandler.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(stringResource(R.string.answer_sources), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            sources.forEachIndexed { index, (url, title, host) ->
                val label = stringResource(R.string.answer_source_title, title, host)
                AssistChip(onClick = { runCatching { uriHandler.openUri(url) } },
                    modifier = Modifier.semantics { contentDescription = label },
                    label = { Text("${index + 1} · $host", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp)) })
            }
        }
    }
}

internal fun suggestedReplies(steps: List<AgentStep>): List<String> {
    val outcome = steps.asReversed().firstNotNullOfOrNull { step ->
        step.results().lastOrNull { it.name == "show_ui" && !it.failed }
    } ?: return emptyList()
    return runCatching {
        QuestionOptions.parseChoices(com.google.gson.JsonObject().apply { add("choices", com.google.gson.JsonParser.parseString(outcome.output)) })
    }.getOrDefault(emptyList())
}

@Composable
private fun SavedQuestion(arguments: String, outcome: ToolOutcome?) {
    if (outcome == null || outcome.failed) return
    val options = remember(arguments) { parseSavedQuestion(arguments) } ?: return
    val answer = remember(outcome.output) { parseSavedAnswer(outcome.output) }
    Column(Modifier.padding(vertical = 6.dp)) {
        Text(options.question, style = MaterialTheme.typography.labelLarge)
        Text(answer ?: stringResource(R.string.agent_question_skip), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun parseSavedQuestion(arguments: String) = runCatching {
    QuestionOptions.parse(com.google.gson.JsonParser.parseString(arguments).asJsonObject)
}.getOrNull()

private fun parseSavedAnswer(output: String) = runCatching {
    com.google.gson.JsonParser.parseString(output).asJsonObject.get("answer")?.asString
}.getOrNull()

@Composable
internal fun AgentMcpFormCard(form: McpForm, onAnswer: (Map<String, String>?) -> Unit) {
    var values by remember(form.id) {
        mutableStateOf(form.fields.associate { field ->
            field.key to (field.defaultValue ?: when (field.kind) {
                McpFieldKind.BOOLEAN -> "false"
                McpFieldKind.CHOICE -> field.options.firstOrNull()?.first.orEmpty()
                else -> ""
            })
        })
    }
    val valid = form.fields.filter { it.required }.all { field ->
        field.kind == McpFieldKind.BOOLEAN || !values[field.key].isNullOrBlank()
    }
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(form.serverName, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(form.message, style = MaterialTheme.typography.titleMedium)
            form.fields.forEach { field ->
                key(field.key) {
                    val current = values[field.key].orEmpty()
                    when (field.kind) {
                        McpFieldKind.BOOLEAN -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(field.title, style = MaterialTheme.typography.bodyMedium)
                                field.description?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                            Switch(checked = current.toBoolean(), onCheckedChange = { values = values + (field.key to it.toString()) })
                        }
                        McpFieldKind.CHOICE -> {
                            Text(field.title, style = MaterialTheme.typography.labelLarge)
                            field.description?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                field.options.forEach { (value, label) ->
                                    FilterChip(selected = current == value, onClick = { values = values + (field.key to value) },
                                        label = { Text(label, maxLines = 1) })
                                }
                            }
                        }
                        else -> OutlinedTextField(
                            value = current,
                            onValueChange = { values = values + (field.key to it.take(4000)) },
                            label = { Text(field.title) },
                            supportingText = field.description?.let { { Text(it) } },
                            singleLine = field.kind == McpFieldKind.NUMBER,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onAnswer(null) }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.mcp_form_decline)) }
                Button(onClick = { onAnswer(values) }, enabled = valid, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.mcp_form_continue)) }
            }
        }
    }
}

@Composable
internal fun AgentQuestionCard(question: AgentQuestion, onAnswer: (Int?) -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.heightIn(max = 224.dp).verticalScroll(rememberScrollState()).padding(14.dp)) {
            Text(question.options.question, style = MaterialTheme.typography.titleMedium)
            question.options.choices.forEachIndexed { index, label ->
                FilledTonalButton(onClick = { onAnswer(index) }, modifier = Modifier.fillMaxWidth()) { Text(label) }
            }
            TextButton(onClick = { onAnswer(null) }) { Text(stringResource(R.string.agent_question_skip)) }
        }
    }
}

@Composable
internal fun ToolApprovalDialog(approval: ToolApproval, onAlwaysAllow: (() -> Unit)? = null, onDecision: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val root = approval.tool == "run_root_shell" || approval.title.startsWith("ROOT")
    val shell = approval.tool == "run_shell" || root
    val command = remember(approval.arguments, approval.preview) {
        if (shell) commandFromArguments(approval.arguments) ?: approval.preview else null
    }
    val fileChange = remember(approval.tool, approval.preview) {
        when (approval.tool) {
            "delete_file" -> approval.preview?.let { "" to it }
            "write_file" -> splitFilePreview(approval.preview)
            else -> null
        }
    }
    AlertDialog(
        onDismissRequest = { onDecision(false) },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(toolIcon(approval.tool.orEmpty()), null, Modifier.size(22.dp),
                    tint = if (root) colors.error else colors.primary)
                Text(stringResource(R.string.tool_approval))
            }
        },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(shape = MaterialTheme.shapes.small,
                    color = if (root) colors.errorContainer else colors.secondaryContainer) {
                    Text(approval.title, Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (root) colors.onErrorContainer else colors.onSecondaryContainer)
                }
                when {
                    shell && command != null -> {
                        Surface(shape = MaterialTheme.shapes.medium, color = colors.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
                            SelectionContainer {
                                Text(command, Modifier.fillMaxWidth().padding(12.dp),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
                            }
                        }
                        Text(stringResource(if (root) R.string.root_shell_description else R.string.linux_confirm_commands),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    fileChange != null -> DiffPreview(fileChange.first, fileChange.second)
                    else -> {
                        approval.preview?.takeIf { it.isNotBlank() }?.let { preview ->
                            Surface(shape = MaterialTheme.shapes.medium, color = colors.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
                                SelectionContainer {
                                    Text(preview.take(12_000), Modifier.fillMaxWidth().padding(12.dp),
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                }
                            }
                        }
                        if (approval.arguments.isNotBlank()) {
                            Text(stringResource(R.string.tool_arguments), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                            Surface(shape = MaterialTheme.shapes.medium, color = colors.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                                SelectionContainer {
                                    Text(approval.arguments.take(12_000), Modifier.fillMaxWidth().padding(10.dp),
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onAlwaysAllow != null) {
                    TextButton(onClick = onAlwaysAllow) { Text(stringResource(R.string.phone_always_allow)) }
                }
                Button(onClick = { onDecision(true) }) { Text(stringResource(R.string.approve_tool)) }
            }
        },
        dismissButton = { TextButton(onClick = { onDecision(false) }) { Text(stringResource(R.string.cancel)) } },
    )
}

private fun splitFilePreview(preview: String?): Pair<String, String>? {
    if (preview == null) return null
    val marker = "+++ Proposed: "
    val index = preview.indexOf(marker)
    if (index < 0) return null
    val prefix = preview.substring(0, index)
    val next = preview.substring(index + marker.length).substringAfter('\n', "")
    val previous = if (prefix.startsWith("--- Previous: ")) {
        val newline = prefix.indexOf('\n')
        if (newline >= 0) prefix.substring(newline + 1).removeSuffix("\n") else ""
    } else ""
    return previous to next
}

@Composable
private fun DiffPreview(previous: String, next: String) {
    val colors = MaterialTheme.colorScheme
    val noChanges = stringResource(R.string.tool_no_changes)
    val old = remember(previous) { if (previous.isEmpty()) emptyList() else previous.split('\n') }
    val updated = remember(next) { if (next.isEmpty()) emptyList() else next.split('\n') }
    var start = 0
    while (start < old.size && start < updated.size && old[start] == updated[start]) start++
    var oldEnd = old.size
    var newEnd = updated.size
    while (oldEnd > start && newEnd > start && old[oldEnd - 1] == updated[newEnd - 1]) {
        oldEnd--
        newEnd--
    }
    val content = remember(previous, next, noChanges, colors.error, colors.primary, colors.onSurfaceVariant) {
        buildAnnotatedString {
            if (start == oldEnd && start == newEnd) {
                withStyle(SpanStyle(color = colors.onSurfaceVariant)) { append(noChanges) }
            } else {
                if (start > 0) {
                    withStyle(SpanStyle(color = colors.onSurfaceVariant)) { append("  ${old[start - 1]}\n") }
                }
                for (line in start until oldEnd) {
                    withStyle(SpanStyle(color = colors.error)) { append("- ${old[line]}\n") }
                }
                for (line in start until newEnd) {
                    withStyle(SpanStyle(color = colors.primary)) { append("+ ${updated[line]}\n") }
                }
                if (oldEnd < old.size) {
                    withStyle(SpanStyle(color = colors.onSurfaceVariant)) { append("  ${old[oldEnd]}") }
                }
            }
        }
    }
    Surface(shape = MaterialTheme.shapes.medium, color = colors.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()).padding(10.dp)) {
            SelectionContainer {
                Text(content, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
            }
        }
    }
}
