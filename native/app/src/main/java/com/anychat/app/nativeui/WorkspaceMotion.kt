package com.anychat.app.nativeui

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val TAB_HOST = "workspace_tabs"
internal val LocalWorkspaceHaptics = staticCompositionLocalOf { true }

@Composable
internal fun rememberKeyboardVisible(): Boolean {
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val visible by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    return visible
}

@Composable
internal fun workspaceHaptic(): (HapticFeedbackType) -> Unit {
    val platform = LocalHapticFeedback.current
    val enabled = LocalWorkspaceHaptics.current
    return remember(platform, enabled) { { type -> if (enabled) platform.performHapticFeedback(type) } }
}

@Composable
internal fun workspaceToolbarScroll(onExpanded: (Boolean) -> Unit): NestedScrollConnection {
    val threshold = with(LocalDensity.current) { 42.dp.toPx() }
    val update by rememberUpdatedState(onExpanded)
    return remember(threshold) {
        object : NestedScrollConnection {
            private var accumulated = 0f
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val distance = consumed.y
                if (distance == 0f) return Offset.Zero
                if (accumulated * distance < 0f) accumulated = 0f
                accumulated += distance
                if (abs(accumulated) >= threshold) {
                    update(accumulated > 0f)
                    accumulated = 0f
                }
                return Offset.Zero
            }
        }
    }
}

@Composable
internal fun AnimatedWorkspaceBody(
    route: String,
    allowTabSwipe: Boolean,
    onTabSwipe: (WorkspaceTab) -> Unit,
    content: @Composable (String) -> Unit,
) {
    val selected = WorkspaceTab.entries.firstOrNull { it.route == route }
    val holder = rememberSaveableStateHolder()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val currentContent by rememberUpdatedState(content)
    AnimatedContent(
        targetState = if (selected == null) route else TAB_HOST,
        modifier = Modifier.fillMaxSize(),
        label = "Workspace destination",
        transitionSpec = {
            val returning = targetState == TAB_HOST || initialState == "edit" ||
                (targetState == "providers" && initialState != TAB_HOST)
            val direction = (if (returning) -1 else 1) * (if (rtl) -1 else 1)
            val enter = fadeIn(tween(190, delayMillis = 30)) +
                slideInHorizontally(tween(305, easing = FastOutSlowInEasing)) { direction * it / (if (returning) 9 else 4) }
            val exit = fadeOut(tween(155)) +
                slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { -direction * it / (if (returning) 4 else 9) }
            enter togetherWith exit
        },
    ) { destination ->
        if (destination == TAB_HOST) {
            // Retain the settled tab during the exit animation and when returning from a chat.
            holder.SaveableStateProvider(TAB_HOST) {
                WorkspacePager(selected, allowTabSwipe && selected != null, onTabSwipe) { tab ->
                    key(tab.route) { currentContent(tab.route) }
                }
            }
        } else if (destination == "private") {
            if (route == destination) currentContent(destination)
        } else if (destination != "playground" || route == destination) {
            currentContent(destination)
        }
    }
}

@Composable
private fun WorkspacePager(selected: WorkspaceTab?, gestures: Boolean, onTabSwipe: (WorkspaceTab) -> Unit, content: @Composable (WorkspaceTab) -> Unit) {
    val tabs = WorkspaceTab.entries
    val pager = rememberPagerState(initialPage = selected?.ordinal ?: 0) { tabs.size }
    val callback by rememberUpdatedState(onTabSwipe)
    val currentSelection by rememberUpdatedState(selected)
    val haptics = workspaceHaptic()
    LaunchedEffect(selected) {
        if (selected != null && pager.settledPage != selected.ordinal) pager.animateScrollToPage(selected.ordinal)
    }
    LaunchedEffect(pager, haptics) {
        // A selection callback is only sent after an actual user drag, never on tab animation.
        var dragging = false
        pager.interactionSource.interactions.collect { event ->
            when (event) {
                is DragInteraction.Start -> dragging = true
                is DragInteraction.Cancel -> dragging = false
                is DragInteraction.Stop -> if (dragging) {
                    dragging = false
                    launch {
                        snapshotFlow { !pager.isScrollInProgress }.first { it }
                        val settled = tabs[pager.settledPage]
                        if (currentSelection != null && settled != currentSelection) {
                            haptics(HapticFeedbackType.SegmentTick)
                            callback(settled)
                        }
                    }
                }
                else -> Unit
            }
        }
    }
    HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = gestures, beyondViewportPageCount = 0, key = { tabs[it].route }) { content(tabs[it]) }
}

@Composable
internal fun workspaceBackMotion(enabled: Boolean, onBack: () -> Unit): Modifier {
    var progress by remember { mutableFloatStateOf(0f) }
    var edge by remember { mutableFloatStateOf(1f) }
    val settle = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val latestBack by rememberUpdatedState(onBack)
    PredictiveBackHandler(enabled) { events ->
        try {
            events.collect {
                edge = if (it.swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
                progress = it.progress
            }
            progress = 0f
            latestBack()
        } catch (cancelled: CancellationException) {
            val from = progress
            progress = 0f
            if (from > 0f) scope.launch { settle.snapTo(from); settle.animateTo(0f, spring(stiffness = 420f)) }
            throw cancelled
        }
    }
    return Modifier.graphicsLayer {
        val amount = maxOf(progress, settle.value)
        scaleX = 1f - .075f * amount
        scaleY = scaleX
        translationX = size.width * .035f * amount * edge
    }
}
