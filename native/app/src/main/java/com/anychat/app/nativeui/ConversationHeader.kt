package com.anychat.app.nativeui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anychat.app.nativeui.data.Conversation
import com.anychat.app.nativeui.data.ProviderConfig
import com.anychat.app.nativeui.data.ProviderFormat
import kotlinx.coroutines.flow.StateFlow
import java.text.NumberFormat

private enum class HeaderSlot { CHROME, BODY }

@Composable
internal fun displayedChatModel(provider: ProviderConfig?, images: Boolean, videos: Boolean = false): String {
    val model = provider?.let {
        when {
            videos -> it.videoModel.ifBlank { it.model }
            images -> it.imageModel.ifBlank {
                if (it.wireFormat == ProviderFormat.GEMINI) it.model else stringResource(R.string.image_model_default)
            }
            else -> it.model
        }
    }
    return model?.takeIf { it.isNotBlank() } ?: stringResource(R.string.select_model)
}

@Composable
internal fun ConversationViewport(
    overlay: Boolean,
    header: @Composable () -> Unit,
    content: @Composable (Dp) -> Unit,
) {
    if (!overlay) {
        Column(Modifier.fillMaxSize()) {
            header()
            Box(Modifier.weight(1f)) { content(0.dp) }
        }
        return
    }
    SubcomposeLayout(Modifier.fillMaxSize()) { constraints ->
        val chrome = subcompose(HeaderSlot.CHROME) { Box { header() } }
            .single().measure(constraints.copy(minHeight = 0))
        val body = subcompose(HeaderSlot.BODY) { Box { content(chrome.height.toDp()) } }
            .single().measure(constraints)
        layout(body.width, body.height) {
            body.placeRelative(0, 0)
            chrome.placeRelative(0, 0)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationHeader(
    style: ChatHeaderStyle,
    contextDisplay: ChatContextDisplay,
    chat: Conversation?,
    modelLabel: String,
    contextEstimate: ContextMeterValue?,
    live: StateFlow<LiveTurn?>?,
    draft: String,
    draftFlow: StateFlow<String>? = null,
    draftIncludedInEstimate: Boolean = true,
    privateChat: Boolean,
    videoInput: Boolean = false,
    canSwitchModel: Boolean,
    onBack: () -> Unit,
    onPickModel: () -> Unit,
    onTogglePrivate: (() -> Unit)?,
    onRename: (() -> Unit)?,
    onAppearance: (() -> Unit)?,
    menuItems: (@Composable (close: () -> Unit) -> Unit)?,
    privateToggleEnabled: Boolean = true,
) {
    val title = chat?.title ?: stringResource(if (privateChat) R.string.private_chat else R.string.new_chat)
    var showContext by rememberSaveable(chat?.id) { mutableStateOf(false) }
    val menu: @Composable (Boolean) -> Unit = { compact ->
        if (menuItems != null) key(chat?.id, privateChat) {
            HeaderMenu(if (compact) chat else null, onAppearance) { close ->
                if (contextDisplay == ChatContextDisplay.MENU) {
                    HeaderContextMenuItem(
                        contextEstimate = contextEstimate, live = live, draftFlow = draftFlow, draft = draft,
                        draftIncludedInEstimate = draftIncludedInEstimate,
                    ) { close(); showContext = true }
                }
                menuItems(close)
            }
        }
    }
    if (style == ChatHeaderStyle.CLASSIC) {
        TopAppBar(
            navigationIcon = { HeaderBack(onBack, tonal = false) },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (chat != null) HeaderBadge(chat, onClick = onAppearance, onHold = null)
                    HeaderTitle(title, privateChat, onRename, Modifier.weight(1f, fill = false))
                }
            },
            actions = {
                if (chat == null) {
                    HeaderModelButton(modelLabel, canSwitchModel, tonal = true, onPickModel, Modifier.widthIn(max = 158.dp).padding(end = 4.dp))
                }
                HeaderContextSlot(
                    contextEstimate = contextEstimate, live = live, draftFlow = draftFlow, draft = draft,
                    draftIncludedInEstimate = draftIncludedInEstimate, contextDisplay = contextDisplay,
                ) { showContext = true }
                menu(false)
                if (onTogglePrivate != null) PrivateHeaderButton(privateChat, onTogglePrivate, privateToggleEnabled)
            },
        )
    } else {
        val surface = MaterialTheme.colorScheme.surface
        Row(
            Modifier.fillMaxWidth().drawBehind {
                val fadeEnd = size.height + 26.dp.toPx()
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to surface.copy(alpha = .99f),
                        (size.height / fadeEnd) to surface.copy(alpha = .91f),
                        1f to surface.copy(alpha = 0f),
                        endY = fadeEnd,
                    ),
                    size = Size(size.width, fadeEnd),
                )
            }.statusBarsPadding().heightIn(min = 60.dp).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) { HeaderBack(onBack, tonal = true) }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                HeaderTitle(title, privateChat, onRename)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HeaderModelButton(modelLabel, canSwitchModel, tonal = chat == null, onPickModel, Modifier.weight(1f, fill = false))
                    HeaderContextSlot(
                        contextEstimate = contextEstimate, live = live, draftFlow = draftFlow, draft = draft,
                        draftIncludedInEstimate = draftIncludedInEstimate, contextDisplay = contextDisplay,
                        separator = true,
                    ) { showContext = true }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (menuItems != null) menu(true)
                if (onTogglePrivate != null) PrivateHeaderButton(privateChat, onTogglePrivate, privateToggleEnabled)
            }
        }
    }
    if (showContext) {
        HeaderContextDetails(
            contextEstimate = contextEstimate, live = live, draftFlow = draftFlow, draft = draft,
            draftIncludedInEstimate = draftIncludedInEstimate,
        ) { showContext = false }
    }
}

private fun adjustedContextEstimate(
    contextEstimate: ContextMeterValue?,
    live: StateFlow<LiveTurn?>?,
    draft: String,
    draftIncludedInEstimate: Boolean,
): ContextMeterValue? {
    if (contextEstimate == null) return null
    val draftTokens = estimatedTokens(draft.toByteArray(Charsets.UTF_8).size.toLong())
    return if (draftIncludedInEstimate || live != null || draftTokens == 0L) contextEstimate
    else contextEstimate.copy(tokens = safeTokenSum(contextEstimate.tokens, draftTokens), estimated = true)
}

/** Collects the draft only here, so typing does not recompose the whole conversation header. */
@Composable
private fun HeaderContextSlot(
    contextEstimate: ContextMeterValue?,
    live: StateFlow<LiveTurn?>?,
    draftFlow: StateFlow<String>?,
    draft: String,
    draftIncludedInEstimate: Boolean,
    contextDisplay: ChatContextDisplay,
    separator: Boolean = false,
    onClick: () -> Unit,
) {
    if (contextDisplay == ChatContextDisplay.MENU) return
    val collectedDraft = draftFlow?.collectAsStateWithLifecycle()?.value ?: draft
    val adjusted = remember(contextEstimate, live, collectedDraft, draftIncludedInEstimate) {
        adjustedContextEstimate(contextEstimate, live, collectedDraft, draftIncludedInEstimate)
    }
    val meter = adjusted?.let { currentContextMeter(it, live, collectedDraft) }
    if (meter != null) {
        if (separator) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("·", color = MaterialTheme.colorScheme.onSurfaceVariant)
                HeaderContextButton(meter, contextDisplay == ChatContextDisplay.NUMBERS, onClick)
            }
        } else HeaderContextButton(meter, contextDisplay == ChatContextDisplay.NUMBERS, onClick)
    }
}

@Composable
private fun HeaderContextMenuItem(
    contextEstimate: ContextMeterValue?,
    live: StateFlow<LiveTurn?>?,
    draftFlow: StateFlow<String>?,
    draft: String,
    draftIncludedInEstimate: Boolean,
    onClick: () -> Unit,
) {
    val collectedDraft = draftFlow?.collectAsStateWithLifecycle()?.value ?: draft
    val adjusted = remember(contextEstimate, live, collectedDraft, draftIncludedInEstimate) {
        adjustedContextEstimate(contextEstimate, live, collectedDraft, draftIncludedInEstimate)
    }
    val meter = adjusted?.let { currentContextMeter(it, live, collectedDraft) }
    if (meter != null) {
        DropdownMenuItem(
            onClick = onClick,
            leadingIcon = { HeaderContextRing(meter, Modifier.size(20.dp)) },
            text = { HeaderMenuLabel(stringResource(R.string.context_window), shortTokens(meter.tokens)) },
        )
    }
}

@Composable
private fun HeaderContextDetails(
    contextEstimate: ContextMeterValue?,
    live: StateFlow<LiveTurn?>?,
    draftFlow: StateFlow<String>?,
    draft: String,
    draftIncludedInEstimate: Boolean,
    onDismiss: () -> Unit,
) {
    val collectedDraft = draftFlow?.collectAsStateWithLifecycle()?.value ?: draft
    val adjusted = remember(contextEstimate, live, collectedDraft, draftIncludedInEstimate) {
        adjustedContextEstimate(contextEstimate, live, collectedDraft, draftIncludedInEstimate)
    }
    val meter = adjusted?.let { currentContextMeter(it, live, collectedDraft) }
    if (meter != null) ContextDetails(meter, onDismiss)
}

@Composable
internal fun HeaderMenuLabel(title: String, subtitle: String) {
    Column {
        Text(title)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun HeaderBack(onBack: () -> Unit, tonal: Boolean) {
    val label = stringResource(R.string.back)
    if (tonal) FilledTonalIconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, label) }
    else IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, label) }
}

@Composable
private fun PrivateHeaderButton(active: Boolean, onClick: () -> Unit, enabled: Boolean = true) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer,
            contentColor = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Icon(painterResource(R.drawable.ic_private_chat), stringResource(if (active) R.string.private_exit else R.string.private_chat))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HeaderTitle(title: String, privateChat: Boolean, onRename: (() -> Unit)?, modifier: Modifier = Modifier) {
    val haptic = workspaceHaptic()
    val gesture = if (onRename != null) Modifier.clip(MaterialTheme.shapes.small).combinedClickable(
        onClick = {},
        onLongClickLabel = stringResource(R.string.rename_chat),
        hapticFeedbackEnabled = false,
        onLongClick = { haptic(HapticFeedbackType.LongPress); onRename() },
    ) else Modifier
    Row(modifier.then(gesture), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        if (privateChat) Icon(painterResource(R.drawable.ic_private_chat), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        HeaderAnimatedLabel(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false))
    }
}

@Composable
private fun HeaderModelButton(label: String, enabled: Boolean, tonal: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val action = stringResource(R.string.select_model)
    val colors = MaterialTheme.colorScheme
    val tint = colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else .65f)
    Surface(modifier, shape = CircleShape, color = if (tonal) colors.surfaceContainerHigh else Color.Transparent) {
        Row(
            Modifier.clickable(enabled = enabled, onClickLabel = action, role = Role.Button, onClick = onClick)
                .padding(start = 9.dp, end = if (tonal) 4.dp else 9.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HeaderAnimatedLabel(label, MaterialTheme.typography.labelMedium, Modifier.weight(1f, fill = false), tint)
            if (tonal) Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp), tint = tint)
        }
    }
}

@Composable
private fun HeaderAnimatedLabel(
    label: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
) {
    AnimatedContent(label, modifier, contentAlignment = Alignment.Center, label = "Conversation label", transitionSpec = {
        (fadeIn(tween(160, delayMillis = 35)) togetherWith fadeOut(tween(95))).using(SizeTransform(clip = true))
    }) { value ->
        Text(value, color = color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HeaderBadge(chat: Conversation, onClick: (() -> Unit)?, onHold: (() -> Unit)?, opensMenu: Boolean = false) {
    val name = stringResource(if (opensMenu) R.string.chat_options else R.string.chat_badge_title)
    val appearance = stringResource(R.string.chat_badge_title)
    val haptic = workspaceHaptic()
    val interaction = when {
        onClick == null -> Modifier
        onHold == null -> Modifier.clickable(role = Role.Button, onClick = onClick)
        else -> Modifier.combinedClickable(
            role = Role.Button, onClick = onClick, onLongClickLabel = appearance, hapticFeedbackEnabled = false,
            onLongClick = { haptic(HapticFeedbackType.LongPress); onHold() },
        )
    }
    Box(Modifier.size(48.dp).clip(CircleShape).then(interaction).semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
        ConversationBadge(chat, 40.dp)
    }
}

@Composable
private fun HeaderMenu(chat: Conversation?, onAppearance: (() -> Unit)?, items: @Composable (close: () -> Unit) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        if (chat != null) HeaderBadge(chat, onClick = { open = true }, onHold = onAppearance, opensMenu = true)
        else IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.chat_options)) }
        DropdownMenu(open, onDismissRequest = { open = false }) { items { open = false } }
    }
}

@Composable
private fun HeaderContextButton(meter: ContextMeterValue, showTokens: Boolean, onClick: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val number = remember(locale, meter.tokens) { NumberFormat.getIntegerInstance(locale).format(meter.tokens) }
    val label = stringResource(R.string.context_tokens, number)
    Row(
        Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }.padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderContextRing(meter, Modifier.size(13.dp))
        if (showTokens) Text(shortTokens(meter.tokens), style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
private fun HeaderContextRing(meter: ContextMeterValue, modifier: Modifier) {
    val ratio = meter.fraction ?: 0f
    val colors = MaterialTheme.colorScheme
    CircularProgressIndicator(
        progress = { ratio }, modifier = modifier, strokeWidth = 2.dp,
        color = if (ratio >= .9f) colors.error else colors.primary, trackColor = colors.outlineVariant,
    )
}
