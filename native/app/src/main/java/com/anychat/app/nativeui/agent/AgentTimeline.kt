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
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anychat.app.nativeui.R
import com.anychat.app.nativeui.RichMarkdown
import com.anychat.app.nativeui.network.ModelToolCall

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AgentTimeline(steps: List<AgentStep>, active: Boolean) {
    if (steps.isEmpty()) return
    val checklist = remember(steps) { AgentChecklist.latest(steps) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        steps.forEach { step -> key(step.step) {
            var expanded by rememberSaveable { mutableStateOf(false) }
            if (step.reasoning.isNotBlank()) Surface(onClick = { expanded = !expanded },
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

@Composable
private fun ToolActionDetails(call: ModelToolCall, outcome: ToolOutcome?, pending: Boolean) {
    var details by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val failed = outcome?.failed == true || (outcome == null && !pending)
    Surface(onClick = { details = !details }, color = if (failed || call.name == "run_root_shell") colors.errorContainer else colors.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            val title = if (call.name == "web_search") stringResource(R.string.tool_web_search) else call.name
            Text(when {
                pending -> stringResource(R.string.tool_running) + " · " + title
                failed -> stringResource(R.string.tool_failed) + " · " + title
                else -> stringResource(R.string.tool_used, title)
            }, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            outcome?.search?.let { result ->
                Text(result.query, style = MaterialTheme.typography.bodyMedium)
                val uriHandler = LocalUriHandler.current
                result.hits.filter { it.url.startsWith("https://", true) || it.url.startsWith("http://", true) }.forEach { hit ->
                    TextButton(onClick = { runCatching { uriHandler.openUri(hit.url) } }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text(hit.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (details) {
                Text(stringResource(R.string.tool_arguments), style = MaterialTheme.typography.labelSmall)
                SelectionContainer { Text(call.arguments.take(32_000), style = MaterialTheme.typography.bodySmall) }
                if (outcome != null && outcome.search == null) {
                    Text(stringResource(R.string.tool_output), style = MaterialTheme.typography.labelSmall)
                    SelectionContainer { Text(outcome.output.take(12_000), style = MaterialTheme.typography.bodySmall) }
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
internal fun ToolApprovalDialog(approval: ToolApproval, onDecision: (Boolean) -> Unit) {
    AlertDialog(onDismissRequest = { onDecision(false) }, title = { Text(stringResource(R.string.tool_approval)) },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(approval.title, style = MaterialTheme.typography.titleMedium,
                    color = if (approval.title.startsWith("ROOT")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                approval.preview?.let { SelectionContainer { Text(it, style = MaterialTheme.typography.bodySmall) } }
                SelectionContainer { Text(approval.arguments, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = { Button(onClick = { onDecision(true) }) { Text(stringResource(R.string.approve_tool)) } },
        dismissButton = { TextButton(onClick = { onDecision(false) }) { Text(stringResource(R.string.cancel)) } })
}
