package com.anychat.app.nativeui

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anychat.app.nativeui.data.AssistantProfile
import com.anychat.app.nativeui.data.ChatProject
import com.anychat.app.nativeui.data.ChatFolder
import com.anychat.app.nativeui.data.Conversation
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

internal val WorkspaceNavigationClearance = 88.dp

internal enum class WorkspaceTab(val route: String, val label: Int) {
    CHATS("home", R.string.history_chats), FILES("files", R.string.file_library), SETTINGS("settings", R.string.settings),
}

@Composable
internal fun WorkspaceNavigation(
    selected: WorkspaceTab, expanded: Boolean, canCreate: Boolean, onSelect: (WorkspaceTab) -> Unit, onNewChat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = workspaceHaptic()
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = CircleShape, color = colors.primaryContainer, shadowElevation = 4.dp) {
            Row(Modifier.padding(6.dp).selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                WorkspaceTab.entries.forEach { tab ->
                    val label = stringResource(tab.label)
                    val active = tab == selected
                    val labeled = active && expanded
                    val tint by animateColorAsState(if (active) colors.onPrimary else colors.onPrimaryContainer, tween(180), label = "Tab icon")
                    val background by animateColorAsState(if (active) colors.primary else colors.primaryContainer, tween(180), label = "Selected tab")
                    Row(Modifier.height(48.dp).clip(CircleShape).background(background)
                        .selectable(selected = active, role = Role.Tab, onClick = {
                            haptics(HapticFeedbackType.SegmentTick)
                            onSelect(tab)
                        }).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        when (tab) {
                            WorkspaceTab.CHATS -> Icon(painterResource(R.drawable.ic_chat_outline), label.takeUnless { labeled }, tint = tint)
                            WorkspaceTab.FILES -> Icon(painterResource(R.drawable.ic_folder_outline), label.takeUnless { labeled }, tint = tint)
                            WorkspaceTab.SETTINGS -> Icon(Icons.Default.Settings, label.takeUnless { labeled }, tint = tint)
                        }
                        AnimatedVisibility(labeled, enter = expandHorizontally(spring(dampingRatio = .8f, stiffness = 420f)) + fadeIn(tween(190)),
                            exit = shrinkHorizontally(tween(210)) + fadeOut(tween(120))) {
                            Text(label, color = tint, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp).widthIn(max = 92.dp))
                        }
                    }
                }
            }
        }
        FilledIconButton(onClick = { haptics(HapticFeedbackType.VirtualKey); onNewChat() }, enabled = canCreate, modifier = Modifier.size(56.dp),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer)) {
            Icon(Icons.Default.Edit, stringResource(R.string.new_chat))
        }
    }
}

@Composable
internal fun HomeHistoryDrawer(
    folders: List<ChatFolder>, selected: String?, onFolder: (String?) -> Unit,
    onSection: (HistorySection) -> Unit, onProfiles: () -> Unit,
    onProjects: () -> Unit, onFolders: () -> Unit, onPrivate: () -> Unit, canOpenPrivate: Boolean,
) {
    LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        item {
            Text(stringResource(R.string.chat_folders), Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.titleMedium)
            NavigationDrawerItem(label = { Text(stringResource(R.string.history_chats)) }, selected = selected == null, onClick = { onFolder(null) },
                icon = { Icon(painterResource(R.drawable.ic_chat_outline), null) })
        }
        itemsIndexed(folders, key = { _, folder -> folder.id }) { _, folder ->
            NavigationDrawerItem(label = { Text(folder.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }, selected = selected == folder.id,
                onClick = { onFolder(folder.id) }, icon = { Icon(painterResource(R.drawable.ic_folder_outline), null) })
        }
        item {
            NavigationDrawerItem(label = { Text(stringResource(R.string.chat_folders)) }, selected = false, onClick = onFolders, icon = { Icon(Icons.Default.Add, null) })
            HorizontalDivider(Modifier.padding(vertical = 10.dp, horizontal = 16.dp))
            listOf(HistorySection.ARCHIVE to Icons.Default.List, HistorySection.TRASH to Icons.Default.Delete).forEach { (section, icon) ->
                NavigationDrawerItem(label = { Text(stringResource(section.label)) }, selected = false, onClick = { onSection(section) }, icon = { Icon(icon, null) })
            }
            NavigationDrawerItem(label = { Text(stringResource(R.string.projects)) }, selected = false, onClick = onProjects,
                icon = { Icon(painterResource(R.drawable.ic_folder_outline), null) })
            NavigationDrawerItem(label = { Text(stringResource(R.string.assistant_profiles)) }, selected = false, onClick = onProfiles, icon = { Icon(Icons.Default.Person, null) })
            if (canOpenPrivate) NavigationDrawerItem(label = { Text(stringResource(R.string.private_chat)) }, selected = false, onClick = onPrivate,
                icon = { Icon(painterResource(R.drawable.ic_private_chat), null) })
        }
    }
}

@Composable
internal fun ChatHistoryScreen(
    model: ConversationViewModel, section: HistorySection, chats: List<Conversation>, projects: List<ChatProject>,
    folders: List<ChatFolder>, folderFilter: String?, projectFilter: String?, state: LazyListState, marks: Set<String>, busy: Boolean, activeChat: String?, activeChats: Set<String> = emptySet(),
    bottomSpace: Dp, onQuery: (String) -> Unit, onFilter: (String?) -> Unit, onClear: () -> Unit,
    onSelectAll: (Set<String>) -> Unit, onToggle: (String) -> Unit, onOpen: (Conversation, Long?) -> Unit,
    onRename: (Conversation) -> Unit, onAssign: (Conversation) -> Unit, onExport: (Conversation, Boolean) -> Unit,
    onFolder: (String?) -> Unit, onManageFolders: () -> Unit, onMoveToFolder: (Set<String>) -> Unit,
    onArchive: (Set<String>) -> Unit, onTrash: (Set<String>) -> Unit, onRestore: (Set<String>) -> Unit, onDelete: (Set<String>) -> Unit,
) {
    val query by model.search.collectAsStateWithLifecycle()
    val listScope = rememberCoroutineScope()
    val (resolvedQuery, previews) = model.historyPreviews.collectAsStateWithLifecycle().value
    val startSwipe by model.startSwipe.collectAsStateWithLifecycle()
    val endSwipe by model.endSwipe.collectAsStateWithLifecycle()
    val term = query.trim()
    val pendingSearch = term.isNotEmpty() && term != resolvedQuery
    val visibleQuery = if (term.isEmpty()) "" else resolvedQuery
    val included = remember(chats, section, projectFilter, folderFilter, visibleQuery, if (visibleQuery.isBlank()) null else previews.keys) {
        chats.filter { section.contains(it) && (projectFilter == null || it.projectId == projectFilter) &&
            (folderFilter == null || it.folderId == folderFilter) &&
            (visibleQuery.isEmpty() || previews.containsKey(it.id)) }
    }
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val groups = remember(included, today, zone) {
        included.groupBy { chat ->
            val date = Instant.ofEpochMilli(chat.updatedAt).atZone(zone).toLocalDate()
            when {
                !date.isBefore(today) -> R.string.history_today
                date == today.minusDays(1) -> R.string.history_yesterday
                !date.isBefore(today.minusDays(7)) -> R.string.history_week
                else -> R.string.history_older
            }
        }
    }
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val locale = configuration.locales[0]
    val timeFormat = remember(context, configuration) { DateFormat.getTimeFormat(context) }
    val dateFormat = remember(locale) { java.text.SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "MMMd"), locale) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().imePadding()) {
        TextField(query, { next ->
            val wasBlank = query.isBlank()
            onQuery(next)
            if (next.isBlank() != wasBlank) listScope.launch { state.scrollToItem(0) }
        }, singleLine = true, placeholder = { Text(stringResource(R.string.search_history)) },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = if (query.isNotEmpty()) ({ IconButton(onClick = { onQuery("") }) { Icon(Icons.Default.Close, stringResource(R.string.cancel)) } }) else null,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), shape = CircleShape,
            colors = TextFieldDefaults.colors(focusedContainerColor = colors.surfaceContainerHighest, unfocusedContainerColor = colors.surfaceContainerHighest,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
        if (section == HistorySection.CHATS) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = folderFilter == null, onClick = { onFolder(null) }, shape = CircleShape,
                    label = { Text(stringResource(R.string.all_models)) })
                folders.forEach { folder ->
                    FilterChip(selected = folderFilter == folder.id, onClick = { onFolder(folder.id) }, shape = CircleShape,
                        leadingIcon = { Icon(painterResource(R.drawable.ic_folder_outline), null, Modifier.size(18.dp)) },
                        label = { Text(folder.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp)) })
                }
                AssistChip(onClick = onManageFolders, shape = CircleShape, leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(18.dp)) },
                    label = { Text(stringResource(R.string.chat_folders)) })
            }
        }
        if (section == HistorySection.CHATS && projects.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = projectFilter == null, onClick = { onFilter(null) }, shape = CircleShape,
                    label = { Text(stringResource(R.string.all_models)) })
                projects.forEach { project ->
                    FilterChip(selected = projectFilter == project.id, onClick = { onFilter(project.id) }, shape = CircleShape,
                        leadingIcon = { Icon(painterResource(R.drawable.ic_folder_outline), null, Modifier.size(18.dp)) },
                        label = { Text(project.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp)) })
                }
            }
        }
        val single = marks.singleOrNull()?.let { id -> included.firstOrNull { it.id == id } }
        if (marks.isNotEmpty()) HistorySelectionBar(section, marks.size, !busy,
            onClear = onClear, onSelectAll = { onSelectAll(included.mapTo(mutableSetOf()) { it.id }) },
            onArchive = { onArchive(marks) }, onTrash = { onTrash(marks) }, onRestore = { onRestore(marks) }, onDelete = { onDelete(marks) },
            singleActions = if (section != HistorySection.TRASH) ({ close ->
                DropdownMenuItem(text = { Text(stringResource(R.string.folder_move)) }, onClick = { close(); onMoveToFolder(marks) })
                if (single != null) ChatManagementItems(onRename = { close(); onRename(single) }, onAssign = { close(); onAssign(single) },
                    onExport = { close(); onExport(single, false) }, onExportMarkdown = { close(); onExport(single, true) })
            }) else null)
        val latestMarks by rememberUpdatedState(marks)
        val latestToggle by rememberUpdatedState(onToggle)
        val dragSelect = if (marks.isNotEmpty() && !busy) Modifier.pointerInput(state, section) {
            var origin = Offset.Zero
            val visited = hashSetOf<String>()
            fun chatAt(y: Float): String? = state.layoutInfo.visibleItemsInfo.firstOrNull {
                y >= it.offset && y < it.offset + it.size
            }?.key?.let { it as? String }?.takeUnless { it.startsWith("heading-") }
            detectDragGesturesAfterLongPress(onDragStart = { point ->
                origin = point
                visited.clear()
                chatAt(point.y)?.let { id -> visited.add(id); if (id !in latestMarks) latestToggle(id) }
            }, onDrag = { change, delta ->
                change.consume()
                val next = origin + delta
                val from = minOf(origin.y, next.y)
                val to = maxOf(origin.y, next.y)
                state.layoutInfo.visibleItemsInfo.forEach { item ->
                    val id = (item.key as? String)?.takeUnless { it.startsWith("heading-") } ?: return@forEach
                    if (item.offset <= to && item.offset + item.size > from && visited.add(id) && id !in latestMarks) latestToggle(id)
                }
                origin = next
            })
        } else Modifier
        LazyColumn(state = state, modifier = Modifier.weight(1f).then(dragSelect),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomSpace), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (included.isEmpty() && !pendingSearch) item {
                Text(stringResource(when {
                    term.isNotEmpty() || projectFilter != null || folderFilter != null -> R.string.no_results
                    section == HistorySection.ARCHIVE -> R.string.history_archive_empty
                    section == HistorySection.TRASH -> R.string.history_trash_empty
                    else -> R.string.history_empty
                }), Modifier.padding(12.dp), color = colors.onSurfaceVariant)
            }
            groups.entries.forEachIndexed { groupIndex, (label, group) ->
                item(key = "heading-$label") {
                    Text(stringResource(label), Modifier.padding(start = 12.dp, top = if (groupIndex == 0) 12.dp else 24.dp, bottom = 10.dp),
                        style = MaterialTheme.typography.labelLarge, color = colors.primary)
                }
                itemsIndexed(group, key = { _, chat -> chat.id }) { index, chat ->
                    val top = if (index == 0) 28.dp else 8.dp
                    val bottom = if (index == group.lastIndex) 28.dp else 8.dp
                    val date = Date(chat.updatedAt)
                    val result = previews[chat.id].takeIf { visibleQuery == resolvedQuery }
                    val rawPreview = result?.preview
                    val preview = remember(rawPreview, resolvedQuery) {
                        rawPreview?.let { text ->
                            if (resolvedQuery.isNotEmpty()) text.replace('\n', ' ').trim()
                            else text.lineSequence().map { it.trim().trimStart('#', '>', '*', '`').trim() }.firstOrNull { it.isNotEmpty() }
                        }?.takeIf { it.isNotEmpty() }
                    }
                    val shape = RoundedCornerShape(top, top, bottom, bottom)
                    val archive = { onArchive(setOf(chat.id)) }
                    val trash = { onTrash(setOf(chat.id)) }
                    val restore = { onRestore(setOf(chat.id)) }
                    SwipeHistoryRow(section, shape, startSwipe, endSwipe, enabled = !busy && marks.isEmpty(), onArchive = archive, onTrash = trash, onRestore = restore,
                        modifier = Modifier.animateItem()) {
                        HistoryChatRow(chat, enabled = true, actionsEnabled = !busy, section = section, running = chat.id in activeChats,
                            title = remember(chat.title, visibleQuery, colors.primary) { highlighted(chat.title, visibleQuery, colors.primary) },
                            preview = remember(preview, visibleQuery, colors.primary) { preview?.let { highlighted(it, visibleQuery, colors.primary) } },
                            timestamp = if (label == R.string.history_today) timeFormat.format(date) else dateFormat.format(date), shape = shape,
                            selectionMode = marks.isNotEmpty(), checked = chat.id in marks, onToggle = { onToggle(chat.id) },
                            onOpen = { onOpen(chat, result?.matchId.takeUnless { pendingSearch }) })
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeHistoryRow(
    section: HistorySection, shape: RoundedCornerShape, startSwipe: HistorySwipe, endSwipe: HistorySwipe, enabled: Boolean,
    onArchive: () -> Unit, onTrash: () -> Unit, onRestore: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit,
) {
    val state = remember { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, positionalThreshold = { it * .35f }) }
    val startAction = if (section == HistorySection.TRASH) HistorySwipe.ARCHIVE else startSwipe
    val endAction = if (section == HistorySection.TRASH) HistorySwipe.NONE else endSwipe
    val handleSwipe by rememberUpdatedState<(SwipeToDismissBoxValue) -> Unit> { direction ->
        val action = when (direction) {
            SwipeToDismissBoxValue.StartToEnd -> startAction
            SwipeToDismissBoxValue.EndToStart -> endAction
            SwipeToDismissBoxValue.Settled -> HistorySwipe.NONE
        }
        if (enabled) when (action) {
            HistorySwipe.ARCHIVE -> if (section == HistorySection.TRASH) onRestore() else onArchive()
            HistorySwipe.TRASH -> onTrash()
            HistorySwipe.NONE -> Unit
        }
    }
    LaunchedEffect(state.settledValue) {
        if (state.settledValue != SwipeToDismissBoxValue.Settled) {
            handleSwipe(state.settledValue)
            state.reset()
        }
    }
    val colors = MaterialTheme.colorScheme
    SwipeToDismissBox(state, modifier = modifier.clip(shape), gesturesEnabled = enabled,
        enableDismissFromStartToEnd = startAction != HistorySwipe.NONE,
        enableDismissFromEndToStart = endAction != HistorySwipe.NONE,
        backgroundContent = {
            val towardStart = state.dismissDirection == SwipeToDismissBoxValue.EndToStart
            val toTrash = (if (towardStart) endAction else startAction) == HistorySwipe.TRASH
            Box(Modifier.fillMaxSize().background(if (toTrash) colors.errorContainer else colors.tertiaryContainer)
                .padding(horizontal = 24.dp), contentAlignment = if (towardStart) Alignment.CenterEnd else Alignment.CenterStart) {
                Icon(if (toTrash) Icons.Default.Delete else Icons.Default.Check, null,
                    tint = if (toTrash) colors.onErrorContainer else colors.onTertiaryContainer)
            }
        }) { content() }
}

private fun highlighted(text: String, term: String, color: Color): AnnotatedString = buildAnnotatedString {
    append(text)
    if (term.isNotEmpty()) {
        var index = text.indexOf(term, ignoreCase = true)
        while (index >= 0) {
            addStyle(SpanStyle(color = color), index, index + term.length)
            index = text.indexOf(term, startIndex = index + term.length, ignoreCase = true)
        }
    }
}

@Composable
internal fun ConversationBadge(chat: Conversation, size: Dp, override: ChatBadge? = null) {
    val appearance = override ?: remember(chat.id, chat.title, chat.badge) { ChatBadge.forChat(chat) }
    val colors = MaterialTheme.colorScheme
    val (background, foreground) = when (appearance.tone) {
        0 -> Color(0xFF184F72) to Color(0xFFB7E5FF)
        1 -> Color(0xFF45417B) to Color(0xFFE0D9FF)
        2 -> Color(0xFF763C58) to Color(0xFFFFD8EA)
        3 -> Color(0xFF235744) to Color(0xFFB1F1D2)
        4 -> Color(0xFF70451F) to Color(0xFFFFDEB6)
        5 -> colors.primaryContainer to colors.onPrimaryContainer
        6 -> Color(0xFF175A62) to Color(0xFFABF1EE)
        7 -> Color(0xFF5C4E18) to Color(0xFFFFEA98)
        8 -> Color(0xFF694274) to Color(0xFFF9D1FF)
        9 -> Color(0xFF394954) to Color(0xFFCFE9F7)
        10 -> Color(0xFF7A2E4A) to Color(0xFFFFD8E4)
        11 -> Color(0xFF3F5B20) to Color(0xFFD9F5A8)
        else -> colors.primaryContainer to colors.onPrimaryContainer
    }
    val shape = when (appearance.shape) {
        0 -> CircleShape
        1 -> RoundedCornerShape(34)
        2 -> RoundedCornerShape(topStartPercent = 48, topEndPercent = 24, bottomEndPercent = 48, bottomStartPercent = 24)
        3 -> RoundedCornerShape(topStartPercent = 16, topEndPercent = 48, bottomEndPercent = 16, bottomStartPercent = 48)
        4 -> RoundedCornerShape(18)
        5 -> RoundedCornerShape(topStartPercent = 50, topEndPercent = 50, bottomEndPercent = 12, bottomStartPercent = 50)
        6 -> RoundedCornerShape(topStartPercent = 50, topEndPercent = 12, bottomEndPercent = 50, bottomStartPercent = 50)
        7 -> RoundedCornerShape(topStartPercent = 12, topEndPercent = 50, bottomEndPercent = 20, bottomStartPercent = 50)
        8 -> RoundedCornerShape(topStartPercent = 50, topEndPercent = 50, bottomEndPercent = 50, bottomStartPercent = 8)
        9 -> RoundedCornerShape(topStartPercent = 8, topEndPercent = 50, bottomEndPercent = 50, bottomStartPercent = 50)
        10 -> RoundedCornerShape(topStartPercent = 36, topEndPercent = 36, bottomEndPercent = 8, bottomStartPercent = 8)
        11 -> RoundedCornerShape(topStartPercent = 8, topEndPercent = 8, bottomEndPercent = 36, bottomStartPercent = 36)
        12 -> RoundedCornerShape(topStartPercent = 44, topEndPercent = 8, bottomEndPercent = 44, bottomStartPercent = 8)
        13 -> RoundedCornerShape(topStartPercent = 8, topEndPercent = 44, bottomEndPercent = 8, bottomStartPercent = 44)
        14 -> RoundedCornerShape(topStartPercent = 50, topEndPercent = 0, bottomEndPercent = 50, bottomStartPercent = 0)
        15 -> RoundedCornerShape(topStartPercent = 0, topEndPercent = 50, bottomEndPercent = 0, bottomStartPercent = 50)
        else -> RoundedCornerShape(topStartPercent = 48, topEndPercent = 24, bottomEndPercent = 48, bottomStartPercent = 24)
    }
    Surface(Modifier.size(size), shape = shape, color = background, contentColor = foreground) {
        Box(contentAlignment = Alignment.Center) {
            val iconSize = Modifier.size(size * .48f)
            when (appearance.icon) {
                0 -> Icon(painterResource(R.drawable.ic_chat_outline), null, iconSize)
                1 -> Icon(Icons.Default.Star, null, iconSize)
                2 -> Icon(Icons.Default.Edit, null, iconSize)
                3 -> Icon(Icons.Default.FavoriteBorder, null, iconSize)
                4 -> Icon(painterResource(R.drawable.ic_folder_outline), null, iconSize)
                5 -> Icon(Icons.Default.DateRange, null, iconSize)
                6 -> Icon(Icons.Default.Place, null, iconSize)
                7 -> Icon(Icons.Default.Build, null, iconSize)
                8 -> Icon(Icons.Default.Email, null, iconSize)
                9 -> Icon(Icons.Default.Home, null, iconSize)
                10 -> Icon(Icons.Default.Face, null, iconSize)
                11 -> Icon(Icons.Default.Lock, null, iconSize)
                12 -> Icon(Icons.Default.Notifications, null, iconSize)
                13 -> Icon(Icons.Default.Search, null, iconSize)
                14 -> Icon(Icons.Default.ShoppingCart, null, iconSize)
                15 -> Icon(Icons.Default.Add, null, iconSize)
                16 -> Icon(Icons.Default.Check, null, iconSize)
                17 -> Icon(Icons.Default.List, null, iconSize)
                18 -> Icon(Icons.Default.Phone, null, iconSize)
                19 -> Icon(Icons.Default.PlayArrow, null, iconSize)
                20 -> Icon(Icons.Default.Settings, null, iconSize)
                21 -> Icon(Icons.Default.Share, null, iconSize)
                22 -> Icon(Icons.Default.Info, null, iconSize)
                23 -> Icon(Icons.Default.MoreVert, null, iconSize)
                24 -> Icon(Icons.Default.Menu, null, iconSize)
                25 -> Icon(Icons.Default.Refresh, null, iconSize)
                26 -> Icon(Icons.Default.Delete, null, iconSize)
                27 -> Icon(Icons.Default.Person, null, iconSize)
                28 -> Icon(Icons.Default.Warning, null, iconSize)
                29 -> Icon(painterResource(R.drawable.ic_photo), null, iconSize)
                30 -> Icon(painterResource(R.drawable.ic_camera), null, iconSize)
                31 -> Icon(painterResource(R.drawable.ic_attachment), null, iconSize)
                32 -> Icon(painterResource(R.drawable.ic_screenshot), null, iconSize)
                33 -> Icon(painterResource(R.drawable.ic_open_in_new), null, iconSize)
                34 -> Icon(painterResource(R.drawable.ic_folder_outline), null, iconSize)
                35 -> Icon(painterResource(R.drawable.ic_private_chat), null, iconSize)
                36 -> Icon(painterResource(R.drawable.ic_microphone), null, iconSize)
                37 -> Icon(painterResource(R.drawable.ic_reasoning), null, iconSize)
                38 -> Icon(painterResource(R.drawable.ic_fullscreen), null, iconSize)
                39 -> Icon(painterResource(R.drawable.ic_send_up), null, iconSize)
                else -> Icon(Icons.Default.Star, null, iconSize)
            }
        }
    }
}
