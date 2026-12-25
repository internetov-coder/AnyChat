package com.anychat.app.nativeui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anychat.app.nativeui.visualization.ChartCard
import com.anychat.app.nativeui.visualization.LocalLatexRenderer
import com.anychat.app.nativeui.visualization.MathPlaneCard
import com.anychat.app.nativeui.visualization.InteractiveUiCard
import com.anychat.app.nativeui.visualization.MermaidCard
import com.anychat.app.nativeui.visualization.SvgCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlinx.coroutines.withContext
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.*
import org.commonmark.ext.footnotes.FootnoteDefinition
import org.commonmark.ext.footnotes.FootnoteReference
import org.commonmark.ext.footnotes.FootnotesExtension
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import org.commonmark.node.Heading
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.OrderedList
import org.commonmark.node.ThematicBreak
import org.commonmark.node.HtmlBlock
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Code
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Emphasis
import org.commonmark.node.Link
import org.commonmark.node.HtmlInline
import org.commonmark.parser.Parser

internal object MarkdownParser {
    private val parser = Parser.builder().extensions(listOf(TablesExtension.create(), StrikethroughExtension.create(),
        org.commonmark.ext.task.list.items.TaskListItemsExtension.create(), FootnotesExtension.create()))
        .customDelimiterProcessor(HighlightDelimiter).customBlockParserFactory(DetailsBlockFactory).build()
    fun parse(source: String): Node = parser.parse(source)

    fun stablePrefix(source: String): Int = MarkdownBoundary().update(source)

}

private fun Node.children(): Sequence<Node> = sequence {
    var child = firstChild
    while (child != null) {
        yield(child)
        child = child.next
    }
}

private data class MarkdownNote(val number: Int, val definition: FootnoteDefinition)
private val LocalMarkdownNotes = staticCompositionLocalOf { emptyMap<String, MarkdownNote>() }

private data class ParsedMarkdown(val source: String, val tree: Node, val math: Map<String, MathExpression>, val notes: Map<String, MarkdownNote>)

private fun markdownNotes(tree: Node): Map<String, MarkdownNote> {
    val definitions = linkedMapOf<String, FootnoteDefinition>()
    val references = linkedSetOf<String>()
    fun collect(node: Node, depth: Int) {
        if (depth > 20) return
        when (node) {
            is FootnoteDefinition -> definitions.putIfAbsent(node.label, node)
            is FootnoteReference -> references.add(node.label)
        }
        node.children().forEach { collect(it, depth + 1) }
    }
    collect(tree, 0)
    return (references + definitions.keys).mapNotNull { label -> definitions[label]?.let { label to it } }
        .mapIndexed { index, (label, definition) -> label to MarkdownNote(index + 1, definition) }.toMap()
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun RichMarkdown(text: String, streaming: Boolean, modifier: Modifier = Modifier) {
    val boundary = remember { MarkdownBoundary() }
    val stable = if (streaming) boundary.update(text) else text.length
    val prefix = if (streaming) remember(stable, boundary.revision) { text.substring(0, stable) } else text
    val latestPrefix = rememberUpdatedState(prefix)
    val parsed by produceState<ParsedMarkdown?>(null) {
        // Let each parse finish. While it runs, snapshotFlow coalesces updates to the latest prefix.
        snapshotFlow { latestPrefix.value }.collect { source ->
            value = if (source.isEmpty()) null else withContext(Dispatchers.Default) {
                runCatching {
                    val prepared = MarkdownMath.prepare(source)
                    val tree = MarkdownParser.parse(prepared.source)
                    ParsedMarkdown(source, tree, prepared.math, markdownNotes(tree))
                }.getOrNull()
            }
        }
    }
    val document = parsed?.takeIf { text.startsWith(it.source) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        document?.let { current ->
            CompositionLocalProvider(LocalMarkdownNotes provides current.notes) { MarkdownDocument(current.tree, current.math) }
        }
        val tail = text.substring(document?.source?.length ?: 0)
        if (tail.isNotEmpty()) {
            if (streaming && pendingVisualTail(tail)) {
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LoadingIndicator(Modifier.size(22.dp))
                        Text(stringResource(R.string.generating), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else SelectionContainer { Text(tail, style = MaterialTheme.typography.bodyLarge) }
        }
    }
}

private fun pendingVisualTail(tail: String): Boolean {
    val fences = Regex("```").findAll(tail).toList()
    if (fences.size % 2 == 1) {
        val info = tail.substring(fences.last().range.last + 1).takeWhile { !it.isWhitespace() }.lowercase()
        if (info in setOf("anychat-chart", "anychat-math", "anychat-plot", "anychat-ui", "mermaid", "svg")) return true
    }
    val trimmed = tail.trimStart()
    if (trimmed.startsWith("$$")) return Regex("\\$\\$").findAll(tail).count() % 2 == 1
    if (trimmed.startsWith("\\[")) return tail.contains("\\[") && !tail.contains("\\]")
    return false
}

@Composable
private fun MarkdownDocument(tree: Node, math: Map<String, MathExpression>) {
    tree.children().filterNot { it is FootnoteDefinition }.forEachIndexed { index, node ->
        key(index, node.javaClass.name, blockIdentity(node)) { MarkdownBlock(node, math) }
    }
    val notes = LocalMarkdownNotes.current
    if (notes.isNotEmpty()) {
        HorizontalDivider()
        Text(stringResource(R.string.markdown_footnotes), style = MaterialTheme.typography.labelLarge)
        notes.values.forEach { note ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${note.number}.", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    note.definition.children().forEach { MarkdownBlock(it, math, 1) }
                }
            }
        }
    }
}

private fun blockIdentity(node: Node): String = when (node) {
    is FencedCodeBlock -> node.info.orEmpty() + node.literal.hashCode()
    is IndentedCodeBlock -> node.literal.hashCode().toString()
    else -> node.javaClass.simpleName
}

@Composable
private fun MarkdownBlock(node: Node, math: Map<String, MathExpression>, depth: Int = 0) {
    if (depth > 12) return
    val colors = MaterialTheme.colorScheme
    when (node) {
        is Paragraph -> {
            val image = node.firstChild as? org.commonmark.node.Image
            if (image != null && image.next == null) {
                when (markdownMediaKind(image.destination.orEmpty())) {
                    MarkdownMediaKind.AUDIO -> MarkdownAudioBlock(image)
                    MarkdownMediaKind.VIDEO -> MarkdownVideoBlock(image)
                    else -> MarkdownImageBlock(image)
                }
            } else SelectionContainer { MathText(node, math, style = MaterialTheme.typography.bodyLarge) }
        }
        is Heading -> SelectionContainer {
            MathText(node, math, style = when (node.level) {
                1 -> MaterialTheme.typography.headlineSmall
                2 -> MaterialTheme.typography.titleLarge
                else -> MaterialTheme.typography.titleMedium
            }, fontWeight = FontWeight.SemiBold)
        }
        is FencedCodeBlock -> {
            val language = node.info.orEmpty().trim().substringBefore(' ').substringBefore('\t').lowercase()
            when (language) {
                "anychat-chart" -> ChartCard(node.literal) { CodeBlock(node.literal, language) }
                "anychat-math", "anychat-plot" -> MathPlaneCard(node.literal) { CodeBlock(node.literal, language) }
                "anychat-ui" -> InteractiveUiCard(node.literal) { CodeBlock(node.literal, language) }
                "mermaid" -> MermaidCard(node.literal) { CodeBlock(node.literal, language) }
                "svg" -> SvgCard(node.literal) { CodeBlock(node.literal, language) }
                else -> CodeBlock(node.literal, language)
            }
        }
        is IndentedCodeBlock -> CodeBlock(node.literal, "")
        is BlockQuote -> if (remember(node) { MarkdownCallout.header(node) } != null) {
            CalloutBlock(node, math, depth)
        } else Surface(color = colors.surfaceContainerLow, shape = MaterialTheme.shapes.medium) {
            Row(Modifier.fillMaxWidth()) {
                Surface(color = colors.primary, modifier = Modifier.width(4.dp).heightIn(min = 40.dp)) {}
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    node.children().forEach { MarkdownBlock(it, math, depth + 1) }
                }
            }
        }
        is BulletList, is OrderedList -> Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            val start = if (node is OrderedList) node.markerStartNumber ?: 1 else 1
            node.children().forEachIndexed { index, child ->
                val task = child.children().filterIsInstance<org.commonmark.ext.task.list.items.TaskListItemMarker>().firstOrNull()
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (task != null) androidx.compose.material3.Checkbox(checked = task.isChecked, onCheckedChange = null, modifier = Modifier.padding(top = 2.dp))
                    else Text(if (node is OrderedList) "${start + index}." else "•", style = MaterialTheme.typography.bodyLarge,
                        color = colors.primary)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        child.children().forEach { MarkdownBlock(it, math, depth + 1) }
                    }
                }
            }
        }
        is TableBlock -> MarkdownTable(node, math)
        is ThematicBreak -> HorizontalDivider()
        is MarkdownDetailsBlock -> DetailsBlock(node.literal, math, depth)
        is FootnoteDefinition -> Unit
        is HtmlBlock -> SelectionContainer { Text(node.literal, style = MaterialTheme.typography.bodyMedium) }
        else -> node.children().forEach { MarkdownBlock(it, math, depth + 1) }
    }
}

private enum class MarkdownMediaKind { IMAGE, AUDIO, VIDEO }

private fun markdownMediaKind(url: String): MarkdownMediaKind {
    val path = url.trim().substringBefore('?').substringBefore('#').lowercase()
    val extension = path.substringAfterLast('.', "")
    return when (extension) {
        "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac" -> MarkdownMediaKind.AUDIO
        "mp4", "m4v", "webm", "mkv", "3gp" -> MarkdownMediaKind.VIDEO
        else -> MarkdownMediaKind.IMAGE
    }
}

private fun markdownAlt(node: org.commonmark.node.Image): String = buildString {
    fun collect(item: Node?) {
        var current = item
        while (current != null) {
            if (current is org.commonmark.node.Text) append(current.literal)
            else collect(current.firstChild)
            current = current.next
        }
    }
    collect(node.firstChild)
}.trim()

private fun markdownMediaTitle(node: org.commonmark.node.Image, url: String): Pair<String, String?> {
    val alt = markdownAlt(node)
    val raw = node.title.orEmpty().trim()
    val bar = raw.indexOf('|')
    val head = if (bar >= 0) raw.substring(0, bar) else raw
    val tail = if (bar >= 0) raw.substring(bar + 1).trim().takeIf { it.isNotEmpty() } else null
    val clean = head.split(Regex("\\s+")).filterNot {
        it.equals("compact", true) || it.startsWith("cover=", true) || it.startsWith("poster=", true)
    }.joinToString(" ").trim()
    val fallback = url.trim().substringBefore('?').substringAfterLast('/').ifBlank { "Media" }
    return when {
        bar >= 0 -> alt.ifBlank { clean.ifBlank { fallback } } to tail
        alt.isNotBlank() -> alt to clean.takeIf { it.isNotBlank() && it != alt }
        clean.isNotBlank() -> clean to null
        else -> fallback to null
    }
}

@Composable
private fun MarkdownAudioBlock(node: org.commonmark.node.Image) {
    val url = node.destination.orEmpty().trim()
    if (!url.startsWith("https://", true) && !url.startsWith("http://", true)) {
        SelectionContainer { Text(listOf(markdownAlt(node), url).filter { it.isNotBlank() }.joinToString("\n"), style = MaterialTheme.typography.bodyMedium) }
        return
    }
    val context = LocalContext.current
    val (title, subtitle) = remember(node, url) { markdownMediaTitle(node, url) }
    var player by remember(url) { mutableStateOf<MediaPlayer?>(null) }
    var prepared by remember(url) { mutableStateOf(false) }
    var playing by remember(url) { mutableStateOf(false) }
    var failed by remember(url) { mutableStateOf(false) }
    DisposableEffect(url) {
        val media = MediaPlayer()
        runCatching {
            media.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            media.setDataSource(context, Uri.parse(url))
            media.setOnPreparedListener { prepared = true }
            media.setOnCompletionListener { playing = false; runCatching { media.seekTo(0) } }
            media.setOnErrorListener { _, _, _ -> failed = true; playing = false; true }
            media.prepareAsync()
        }.onFailure { failed = true }
        player = media
        onDispose { runCatching { media.release() }; player = null }
    }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilledIconButton(onClick = {
                val media = player ?: return@FilledIconButton
                if (media.isPlaying) { media.pause(); playing = false }
                else if (prepared) { media.start(); playing = true }
            }, enabled = prepared && !failed) {
                if (playing) Icon(painterResource(R.drawable.ic_pause), stringResource(R.string.pause_video))
                else Icon(Icons.Default.PlayArrow, stringResource(R.string.play_video))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
                if (failed) Text(stringResource(R.string.open_file_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun MarkdownVideoBlock(node: org.commonmark.node.Image) {
    val url = node.destination.orEmpty().trim()
    if (!url.startsWith("https://", true) && !url.startsWith("http://", true)) {
        SelectionContainer { Text(listOf(markdownAlt(node), url).filter { it.isNotBlank() }.joinToString("\n"), style = MaterialTheme.typography.bodyMedium) }
        return
    }
    val (title, subtitle) = remember(node, url) { markdownMediaTitle(node, url) }
    var player by remember(url) { mutableStateOf<VideoView?>(null) }
    var playing by remember(url) { mutableStateOf(false) }
    var failed by remember(url) { mutableStateOf(false) }
    var controls by remember(url) { mutableStateOf(true) }
    DisposableEffect(url) { onDispose { player?.stopPlayback() } }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black), contentAlignment = Alignment.Center) {
                AndroidView(factory = { ctx ->
                    VideoView(ctx).apply {
                        setVideoURI(Uri.parse(url))
                        setOnPreparedListener { media ->
                            media.isLooping = true
                            runCatching { seekTo(1) }
                            player = this
                        }
                        setOnErrorListener { _, _, _ -> failed = true; playing = false; true }
                        setOnCompletionListener { playing = false }
                    }
                }, modifier = Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().clickable { controls = !controls })
                if (controls || !playing) {
                    FilledIconButton(onClick = {
                        val view = player ?: return@FilledIconButton
                        if (view.isPlaying) { view.pause(); playing = false } else { view.start(); playing = true }
                        controls = true
                    }, enabled = !failed, modifier = Modifier.size(54.dp)) {
                        if (playing) Icon(painterResource(R.drawable.ic_pause), stringResource(R.string.pause_video), Modifier.size(26.dp))
                        else Icon(Icons.Default.PlayArrow, stringResource(R.string.play_video), Modifier.size(28.dp))
                    }
                }
                if (failed) Text(stringResource(R.string.open_file_failed), color = Color.White,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp))
            }
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
            }
        }
    }
}

@Composable
private fun MarkdownImageBlock(node: org.commonmark.node.Image) {
    val url = node.destination.orEmpty().trim()
    val title = node.title.orEmpty().trim()
    val alt = remember(node) {
        buildString {
            fun collect(item: Node?) {
                var current = item
                while (current != null) {
                    if (current is org.commonmark.node.Text) append(current.literal)
                    else collect(current.firstChild)
                    current = current.next
                }
            }
            collect(node.firstChild)
        }.trim()
    }
    if (!url.startsWith("https://", true) && !url.startsWith("http://", true)) {
        SelectionContainer { Text(listOf(alt, url).filter { it.isNotBlank() }.joinToString("\n"), style = MaterialTheme.typography.bodyMedium) }
        return
    }
    val bitmap by produceState<Bitmap?>(null, url) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val client = okhttp3.OkHttpClient.Builder()
                    .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                    .followRedirects(true).followSslRedirects(true).build()
                val request = okhttp3.Request.Builder().url(url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36")
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@runCatching null
                    val body = response.body ?: return@runCatching null
                    if (body.contentLength() > 12L * 1024 * 1024) return@runCatching null
                    val source = body.source()
                    if (source.request(12L * 1024 * 1024 + 1)) return@runCatching null
                    val bytes = source.readByteArray(12L * 1024 * 1024 + 1)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
            }.getOrNull()
        }
    }
    val image = bitmap
    if (image == null) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                Text(alt.ifBlank { url }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2)
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Image(
                image.asImageBitmap(),
                contentDescription = alt.ifBlank { null },
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large),
            )
            if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DetailsBlock(literal: String, math: Map<String, MathExpression>, depth: Int) {
    val details = remember(literal) { markdownDetails(literal) }
    if (details == null) {
        val source = remember(literal, math) { MarkdownMath.marker.replace(literal) { math[it.value]?.raw ?: it.value } }
        SelectionContainer { Text(source, style = MaterialTheme.typography.bodyMedium) }
        return
    }
    var expanded by rememberSaveable(details.title, details.open) { mutableStateOf(details.open) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Column {
            Surface(onClick = { expanded = !expanded }, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.ArrowDropDown, stringResource(if (expanded) R.string.markdown_collapse else R.string.markdown_expand),
                        Modifier.rotate(if (expanded) 180f else 0f))
                    val heading = stringResource(R.string.markdown_details)
                    val title = remember(details.title) { details.title.takeIf(String::isNotBlank)?.let(MarkdownParser::parse) }
                    if (title?.firstChild != null) MathText(title.firstChild, math, style = MaterialTheme.typography.titleSmall)
                    else Text(heading, style = MaterialTheme.typography.titleSmall)
                }
            }
            AnimatedVisibility(expanded) {
                val body by produceState<Node?>(null, details.body) {
                    value = withContext(Dispatchers.Default) { MarkdownParser.parse(details.body) }
                }
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    body?.children()?.forEach { MarkdownBlock(it, math, depth + 1) }
                }
            }
        }
    }
}

private enum class MarkdownCallout(val title: Int) {
    NOTE(R.string.callout_note), TIP(R.string.callout_tip), IMPORTANT(R.string.callout_important),
    WARNING(R.string.callout_warning), CAUTION(R.string.callout_caution);

    companion object {
        private val marker = Regex("""\[!([a-z]+)]([+-])?(?:\s+(.*))?""", RegexOption.IGNORE_CASE)

        fun header(node: BlockQuote): CalloutHeading? {
            val line = (node.firstChild as? Paragraph)?.children()?.takeWhile { it !is SoftLineBreak && it !is HardLineBreak }?.toList() ?: return null
            val match = marker.matchEntire(plainCalloutLine(line).trim()) ?: return null
            val kind = entries.firstOrNull { it.name.equals(match.groupValues[1], ignoreCase = true) } ?: return null
            return CalloutHeading(kind, match.groupValues[3], match.groupValues[2].firstOrNull())
        }
    }
}

private data class CalloutHeading(val kind: MarkdownCallout, val title: String, val fold: Char?)

@Composable
private fun CalloutBlock(node: BlockQuote, math: Map<String, MathExpression>, depth: Int) {
    val heading = remember(node) { MarkdownCallout.header(node) } ?: return
    val kind = heading.kind
    val colors = MaterialTheme.colorScheme
    val color = when (kind) {
        MarkdownCallout.WARNING, MarkdownCallout.CAUTION -> colors.errorContainer
        MarkdownCallout.TIP -> colors.tertiaryContainer
        else -> colors.secondaryContainer
    }
    val body = remember(node) {
        val paragraph = node.firstChild as? Paragraph
        val firstLine = paragraph?.children()?.dropWhile { it !is SoftLineBreak && it !is HardLineBreak }?.drop(1)?.toList().orEmpty()
        firstLine to node.children().drop(1).toList()
    }
    val title = heading.title.ifBlank { stringResource(kind.title) }
    var expanded by rememberSaveable(heading) { mutableStateOf(heading.fold != '-') }
    Surface(color = color, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Column {
            if (heading.fold == null) Text(title, Modifier.padding(12.dp), style = MaterialTheme.typography.labelLarge)
            else Surface(onClick = { expanded = !expanded }, color = color, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.ArrowDropDown, stringResource(if (expanded) R.string.markdown_collapse else R.string.markdown_expand),
                        Modifier.rotate(if (expanded) 180f else 0f))
                    Text(title, style = MaterialTheme.typography.labelLarge)
                }
            }
            AnimatedVisibility(expanded && (body.first.isNotEmpty() || body.second.isNotEmpty())) {
                Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (body.first.isNotEmpty()) SelectionContainer { MathText(node.firstChild, math, style = MaterialTheme.typography.bodyLarge, skipFirstLine = true) }
                    body.second.forEach { MarkdownBlock(it, math, depth + 1) }
                }
            }
        }
    }
}

private fun plainCalloutLine(parts: List<Node>): String = buildString {
    fun add(part: Node, depth: Int) {
        if (depth > 20) return
        when (part) {
            is org.commonmark.node.Text -> append(part.literal)
            is Code -> append(part.literal)
            is SoftLineBreak, is HardLineBreak -> append('\n')
            else -> part.children().forEach { add(it, depth + 1) }
        }
    }
    parts.forEach { add(it, 0) }
}

@Composable
private fun inline(node: Node, math: Map<String, MathExpression>, rendered: Set<String>, skipFirstLine: Boolean, onNote: (String) -> Unit): AnnotatedString {
    val colors = MaterialTheme.colorScheme
    val notes = LocalMarkdownNotes.current
    return buildAnnotatedString {
        fun appendChildren(parent: Node, depth: Int) {
            if (depth > 20) return
            val children = parent.children().let { parts ->
                if (depth == 0 && skipFirstLine) parts.dropWhile { it !is SoftLineBreak && it !is HardLineBreak }.drop(1) else parts
            }
            children.forEach { child ->
                when (child) {
                    is org.commonmark.node.Text -> {
                        var from = 0
                        MarkdownMath.marker.findAll(child.literal).forEach { match ->
                            append(child.literal.substring(from, match.range.first))
                            val expression = math[match.value]
                            if (expression != null && match.value in rendered) appendInlineContent(match.value, expression.raw)
                            else append(expression?.raw ?: match.value)
                            from = match.range.last + 1
                        }
                        append(child.literal.substring(from))
                    }
                    is SoftLineBreak -> append(" ")
                    is HardLineBreak -> append("\n")
                    is Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = colors.surfaceContainerHighest, color = colors.primary)) {
                        append(child.literal)
                    }
                    is StrongEmphasis -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { appendChildren(child, depth + 1) }
                    is Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { appendChildren(child, depth + 1) }
                    is Strikethrough -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { appendChildren(child, depth + 1) }
                    is MarkdownHighlight -> withStyle(SpanStyle(background = colors.tertiaryContainer, color = colors.onTertiaryContainer)) {
                        appendChildren(child, depth + 1)
                    }
                    is FootnoteReference -> {
                        val note = notes[child.label]
                        if (note == null) append("[^${child.label}]") else {
                            val start = length
                            append("[${note.number}]")
                            addLink(LinkAnnotation.Clickable(child.label, TextLinkStyles(style = SpanStyle(color = colors.primary,
                                baselineShift = BaselineShift.Superscript))) { onNote(child.label) }, start, length)
                        }
                    }
                    is Link -> {
                        val url = child.destination.orEmpty()
                        if (url.startsWith("https://", true) || url.startsWith("http://", true)) {
                            val start = length
                            appendChildren(child, depth + 1)
                            if (length > start) addLink(LinkAnnotation.Url(url, TextLinkStyles(style = SpanStyle(color = colors.primary, textDecoration = TextDecoration.Underline))), start, length)
                        } else appendChildren(child, depth + 1)
                    }
                    is org.commonmark.node.Image -> appendChildren(child, depth + 1)
                    is HtmlInline -> append(child.literal)
                    else -> appendChildren(child, depth + 1)
                }
            }
        }
        appendChildren(node, 0)
    }
}

private fun mathIn(node: Node, math: Map<String, MathExpression>): Map<String, MathExpression> {
    if (math.isEmpty()) return emptyMap()
    val found = linkedMapOf<String, MathExpression>()
    fun collect(parent: Node, depth: Int) {
        if (depth > 20) return
        parent.children().forEach { child ->
            if (child is org.commonmark.node.Text) MarkdownMath.marker.findAll(child.literal).forEach { match ->
                math[match.value]?.let { found[match.value] = it }
            } else if (child !is Code) collect(child, depth + 1)
        }
    }
    collect(node, 0)
    return found
}

@Composable
private fun MathText(node: Node, math: Map<String, MathExpression>, modifier: Modifier = Modifier,
                     style: TextStyle, fontWeight: FontWeight? = null, skipFirstLine: Boolean = false) {
    val expressions = remember(node, math) { mathIn(node, math) }
    val renderer = LocalLatexRenderer.current
     val density = LocalDensity.current
    val notes = LocalMarkdownNotes.current
    var openedNote by remember { mutableStateOf<String?>(null) }
    val color = MaterialTheme.colorScheme.onSurface
    val hex = "#%06X".format(java.util.Locale.ROOT, color.toArgb() and 0xFFFFFF)
    val size = style.fontSize.value.takeIf { it.isFinite() } ?: 16f
    val bitmaps by produceState<Map<String, Bitmap>>(emptyMap(), expressions, renderer, hex, size, density.fontScale) {
        value = emptyMap()
        if (renderer != null) expressions.forEach { (id, expression) ->
            val bitmap = suspendCancellableCoroutine<Bitmap?> { continuation ->
                val cancel = renderer.enqueue(expression.body, expression.display, hex, size * density.fontScale) {
                    if (continuation.isActive) continuation.resume(it)
                }
                continuation.invokeOnCancellation { cancel() }
            }
            if (bitmap != null) value = value + (id to bitmap)
        }
    }
    val only = (node.firstChild as? org.commonmark.node.Text)?.let { child ->
        if (child.next == null) expressions[child.literal.trim()]?.takeIf { it.display }?.let { child.literal.trim() } else null
    }
    val display = only?.let { bitmaps[it] }
    if (display != null) {
        val width = with(density) { display.width.toDp() }
        val height = with(density) { display.height.toDp() }
        Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.Center) {
            Image(display.asImageBitmap(), only?.let { expressions[it]?.raw }, Modifier.size(width, height))
        }
    } else {
        val contents = bitmaps.mapValues { (_, bitmap) ->
            val w = with(density) { bitmap.width.toFloat().toSp().value }
            val h = with(density) { bitmap.height.toFloat().toSp().value }
            val scale = minOf(1f, 280f / w.coerceAtLeast(1f))
            InlineTextContent(Placeholder((w * scale).sp, (h * scale).sp, PlaceholderVerticalAlign.Center)) { raw ->
                Image(bitmap.asImageBitmap(), raw, Modifier.fillMaxSize())
            }
        }
        Text(inline(node, math, bitmaps.keys, skipFirstLine) { openedNote = it }, modifier, style = style, fontWeight = fontWeight, inlineContent = contents)
    }
    openedNote?.let(notes::get)?.let { note ->
        AlertDialog(onDismissRequest = { openedNote = null }, title = { Text(stringResource(R.string.markdown_footnote_number, note.number)) },
            text = { Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CompositionLocalProvider(LocalMarkdownNotes provides emptyMap()) {
                    note.definition.children().forEach { MarkdownBlock(it, math, 1) }
                }
            } }, confirmButton = { TextButton(onClick = { openedNote = null }) { Text(stringResource(R.string.close)) } })
    }
}

@Composable
private fun MarkdownTable(node: TableBlock, math: Map<String, MathExpression>) {
    val rows = remember(node) { node.children().flatMap { it.children() }.filterIsInstance<TableRow>().take(100).toList() }
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.horizontalScroll(rememberScrollState())) {
            rows.forEach { row ->
                Row(verticalAlignment = Alignment.Top) {
                    row.children().filterIsInstance<TableCell>().take(24).forEach { cell ->
                        Surface(color = if (cell.isHeader) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent) {
                            SelectionContainer {
                                MathText(cell, math, Modifier.width(132.dp).padding(10.dp), style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (cell.isHeader) FontWeight.SemiBold else FontWeight.Normal)
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
internal fun CodeBlock(code: String, language: String) {
    val context = LocalContext.current
    val copied = stringResource(R.string.code_copied)
    val failed = stringResource(R.string.export_failed)
    val long = code.count { it == '\n' } > 22 || code.length > 4000
    var expanded by rememberSaveable(code.hashCode()) { mutableStateOf(false) }
    val visible = if (long && !expanded) code.lineSequence().take(22).joinToString("\n").take(4000) else code
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(code) }
                ?: error("Missing stream")
        }.onFailure { Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() }
    }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(language.ifBlank { stringResource(R.string.code_language_plain) }, modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("AnyChat", code))
                    Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                }) { Text(stringResource(R.string.code_copy)) }
                TextButton(onClick = {
                    val extension = when (language) {
                        "kotlin" -> "kt"; "python" -> "py"; "javascript" -> "js"; "typescript" -> "ts"; "rust" -> "rs"; "bash" -> "sh"
                        else -> language.takeIf { it.matches(Regex("[a-z0-9]{1,10}")) } ?: "txt"
                    }
                    launcher.launch("AnyChat-code.$extension")
                }) { Text(stringResource(R.string.code_export)) }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SelectionContainer {
                Text(highlight(visible), Modifier.horizontalScroll(rememberScrollState()).padding(12.dp),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), softWrap = false)
            }
            if (long) TextButton(onClick = { expanded = !expanded }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(if (expanded) R.string.code_collapse else R.string.code_show_all))
            }
        }
    }
}

@Composable
private fun highlight(source: String): AnnotatedString {
    val colors = MaterialTheme.colorScheme
    return remember(source, colors) {
        val token = Regex("""//[^\n]*|#[^\n]*|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|\b(?:fun|val|var|class|def|return|if|else|for|while|import|from|const|let|fn|pub|struct|enum|true|false|null|None|async|await|SELECT|FROM|WHERE)\b|\b\d+(?:\.\d+)?\b""")
        buildAnnotatedString {
            var offset = 0
            token.findAll(source).forEach { match ->
                append(source.substring(offset, match.range.first))
                val value = match.value
                val color = when {
                    value.startsWith("//") || value.startsWith("#") -> colors.onSurfaceVariant
                    value.startsWith('"') || value.startsWith('\'') -> colors.tertiary
                    value.firstOrNull()?.isDigit() == true -> colors.secondary
                    else -> colors.primary
                }
                withStyle(SpanStyle(color = color)) { append(value) }
                offset = match.range.last + 1
            }
            append(source.substring(offset))
        }
    }
}
