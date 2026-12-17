import 'dart:convert';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';

import '../../core/widgets/expressive_loader.dart';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../app_providers.dart';
import '../../core/theme/anychat_mark.dart';
import '../../core/storage/db.dart' show ChatProjectRow;
import '../../core/theme/segmented_surface.dart';
import '../../core/widgets/screen_notice.dart';
import '../../core/widgets/text_entry_dialog.dart';
import '../../l10n/app_localizations.dart';
import '../settings/presentation/settings_screen.dart';
import '../chat/domain/models.dart';
import '../chat/state/chat_providers.dart';
import '../chat/state/chat_session.dart';
import '../chat/state/current_chat.dart';
import '../chat/state/project_state.dart';
import '../chat/presentation/project_screen.dart';
import 'chat_backup_screen.dart';
import 'chat_history_search.dart';

class ChatDrawer extends ConsumerStatefulWidget {
  const ChatDrawer({super.key});

  @override
  ConsumerState<ChatDrawer> createState() => _ChatDrawerState();
}

class _ChatDrawerState extends ConsumerState<ChatDrawer> {
  bool _exporting = false;
  bool _selecting = false;
  final Set<int> _selectedChats = {};

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final theme = Theme.of(context);
    final chatsAsync = ref.watch(chatListProvider);
    final selectedProject = ref.watch(historyProjectProvider);
    final projectsAsync = ref.watch(chatProjectsProvider);
    final projects = projectsAsync.value ?? const <ChatProjectRow>[];
    final project = projects
        .where((item) => item.id == selectedProject)
        .firstOrNull;
    final effectiveProjectId = projectsAsync.hasValue
        ? project?.id
        : selectedProject;
    List<Chat> visible(List<Chat> chats) => effectiveProjectId == null
        ? chats
        : chats.where((chat) => chat.projectId == effectiveProjectId).toList();
    final chats = visible(chatsAsync.value ?? const <Chat>[]);
    final currentId = ref
        .watch(currentChatProvider)
        .when(
          data: (int? value) => value,
          loading: () => null,
          error: (Object error, StackTrace stack) => null,
        );

    return Drawer(
      width: 288,
      backgroundColor: theme.colorScheme.surfaceContainerLow,
      child: SafeArea(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            Padding(
              padding: const EdgeInsets.fromLTRB(14, 4, 8, 6),
              child: Row(
                children: [
                  if (_selecting)
                    IconButton(
                      onPressed: _exitSelection,
                      icon: const Icon(Icons.close_rounded, size: 20),
                      tooltip: l10n.cancel,
                    )
                  else
                    const AnyChatMark(size: 26),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(
                      _selecting
                          ? l10n.chatsSelected(_selectedChats.length)
                          : l10n.recentChats,
                      style: theme.textTheme.titleMedium,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ),
                  if (_selecting) ...[
                    IconButton(
                      onPressed: chats.isEmpty ? null : () => _selectAll(chats),
                      icon: const Icon(Icons.select_all_rounded, size: 20),
                      tooltip: l10n.selectAll,
                    ),
                    IconButton(
                      onPressed: _selectedChats.isEmpty
                          ? null
                          : () => _deleteSelected(context, l10n, currentId),
                      icon: const Icon(Icons.delete_outline_rounded, size: 20),
                      tooltip: l10n.deleteChats,
                    ),
                  ] else ...[
                    IconButton(
                      tooltip: l10n.chatSearchTitle,
                      onPressed: () {
                        final nav = Navigator.of(context);
                        Scaffold.of(context).closeDrawer();
                        nav.push(
                          MaterialPageRoute<void>(
                            builder: (_) => ChatHistorySearch(
                              projectId: effectiveProjectId,
                            ),
                          ),
                        );
                      },
                      icon: const Icon(Icons.search_rounded, size: 20),
                    ),
                    IconButton.filled(
                      onPressed: () =>
                          _startNewChat(context, ref, l10n, effectiveProjectId),
                      icon: const Icon(Icons.add_rounded, size: 20),
                      tooltip: l10n.newChat,
                    ),
                  ],
                ],
              ),
            ),
            if (!_selecting)
              Padding(
                padding: const EdgeInsets.fromLTRB(8, 0, 8, 6),
                child: Row(
                  children: [
                    Expanded(
                      child: TextButton.icon(
                        onPressed: projectsAsync.isLoading
                            ? null
                            : () =>
                                  _chooseProject(projects, effectiveProjectId),
                        icon: Icon(
                          project == null
                              ? Icons.folder_outlined
                              : Icons.folder_rounded,
                        ),
                        label: Text(
                          project?.name ??
                              (effectiveProjectId == null
                                  ? l10n.projectAllChats
                                  : l10n.projectsTitle),
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                        ),
                        style: TextButton.styleFrom(
                          alignment: AlignmentDirectional.centerStart,
                          foregroundColor:
                              theme.colorScheme.onSecondaryContainer,
                          backgroundColor: theme.colorScheme.secondaryContainer,
                        ),
                      ),
                    ),
                    IconButton(
                      onPressed: projectsAsync.isLoading
                          ? null
                          : () => _projectSettings(project),
                      tooltip: project == null
                          ? l10n.projectNew
                          : l10n.projectSettings,
                      icon: Icon(
                        project == null
                            ? Icons.create_new_folder_outlined
                            : Icons.tune_rounded,
                        size: 20,
                      ),
                    ),
                  ],
                ),
              ),
            Expanded(
              child: chatsAsync.when(
                loading: () => const Center(child: ExpressiveLoader()),
                error: (error, _) => Center(
                  child: SingleChildScrollView(
                    padding: const EdgeInsets.all(8),
                    child: ScreenNotice(
                      icon: Icons.history_rounded,
                      message: l10n.errUnknown('$error'),
                      isError: true,
                      action: OutlinedButton(
                        onPressed: () => ref.invalidate(chatListProvider),
                        child: Text(l10n.retry),
                      ),
                    ),
                  ),
                ),
                data: (List<Chat> allChats) {
                  final chats = visible(allChats);
                  if (chats.isEmpty) {
                    return Center(
                      child: SingleChildScrollView(
                        padding: const EdgeInsets.all(8),
                        child: ScreenNotice(
                          icon: Icons.forum_outlined,
                          message: l10n.chatsEmpty,
                        ),
                      ),
                    );
                  }
                  final groups = <Object>[];
                  String? group;
                  for (final chat in chats) {
                    final label = _dateGroup(l10n, chat.activityAt);
                    if (group != label) {
                      groups.add(label);
                      group = label;
                    }
                    groups.add(chat);
                  }
                  return ListView.builder(
                    padding: const EdgeInsets.symmetric(horizontal: 8),
                    itemCount: groups.length,
                    itemBuilder: (BuildContext ctx, int index) {
                      final entry = groups[index];
                      if (entry is String) {
                        return Padding(
                          padding: const EdgeInsets.fromLTRB(12, 10, 12, 4),
                          child: Text(
                            entry,
                            style: theme.textTheme.labelMedium?.copyWith(
                              color: theme.colorScheme.onSurfaceVariant,
                            ),
                          ),
                        );
                      }
                      final chat = entry as Chat;
                      final selected = _selectedChats.contains(chat.id);
                      return SegmentedSurface(
                        first: index == 0 || groups[index - 1] is String,
                        last:
                            index == groups.length - 1 ||
                            groups[index + 1] is String,
                        selected: _selecting ? selected : chat.id == currentId,
                        child: ListTile(
                          shape: const RoundedRectangleBorder(),
                          selectedTileColor: Colors.transparent,
                          selectedColor: theme.colorScheme.onSecondaryContainer,
                          tileColor: theme.colorScheme.surfaceContainer,
                          contentPadding: const EdgeInsetsDirectional.only(
                            start: 12,
                            end: 2,
                          ),
                          minTileHeight: 46,
                          titleTextStyle: theme.textTheme.bodyMedium?.copyWith(
                            fontWeight:
                                (_selecting ? selected : chat.id == currentId)
                                ? FontWeight.w700
                                : FontWeight.w500,
                          ),
                          selected: _selecting
                              ? selected
                              : chat.id == currentId,
                          title: Text(
                            chat.title,
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                          ),
                          onTap: _selecting
                              ? () => _toggleSelection(chat)
                              : () => _openChat(context, ref, chat.id),
                          onLongPress: _selecting
                              ? null
                              : () => _toggleSelection(chat),
                          trailing: _selecting
                              ? Checkbox(
                                  value: selected,
                                  onChanged: (_) => _toggleSelection(chat),
                                )
                              : PopupMenuButton<String>(
                                  icon: const Icon(
                                    Icons.more_horiz_rounded,
                                    size: 18,
                                  ),
                                  onSelected: (String value) {
                                    switch (value) {
                                      case 'rename':
                                        _renameChat(context, ref, l10n, chat);
                                      case 'summarize':
                                        _summarizeChat(
                                          context,
                                          ref,
                                          l10n,
                                          chat,
                                        );
                                      case 'prompt':
                                        _chatSystemPrompt(context, ref, chat);
                                      case 'export':
                                        _exportChat(chat.id);
                                      case 'project':
                                        _moveChat(chat, projects);
                                      case 'delete':
                                        _deleteChat(
                                          context,
                                          ref,
                                          l10n,
                                          chat,
                                          currentId,
                                        );
                                    }
                                  },
                                  itemBuilder: (BuildContext menuContext) =>
                                      <PopupMenuEntry<String>>[
                                        PopupMenuItem<String>(
                                          value: 'rename',
                                          child: Text(l10n.renameChat),
                                        ),
                                        PopupMenuItem<String>(
                                          value: 'summarize',
                                          child: Text(l10n.handoff),
                                        ),
                                        PopupMenuItem<String>(
                                          value: 'prompt',
                                          child: Text(l10n.systemPromptLabel),
                                        ),
                                        PopupMenuItem<String>(
                                          value: 'export',
                                          enabled: !_exporting,
                                          child: Text(l10n.exportChat),
                                        ),
                                        if (projects.isNotEmpty ||
                                            chat.projectId != null)
                                          PopupMenuItem<String>(
                                            value: 'project',
                                            child: Text(l10n.projectMoveChat),
                                          ),
                                        PopupMenuItem<String>(
                                          value: 'delete',
                                          child: Text(l10n.deleteChat),
                                        ),
                                      ],
                                ),
                        ),
                      );
                    },
                  );
                },
              ),
            ),
            Padding(
              padding: const EdgeInsets.fromLTRB(8, 6, 8, 6),
              child: ListTile(
                tileColor: theme.colorScheme.surfaceContainerHigh,
                shape: RoundedRectangleBorder(
                  borderRadius: BorderRadius.circular(18),
                ),
                minTileHeight: 46,
                leading: const Icon(Icons.settings_outlined, size: 19),
                title: Text(l10n.settingsTitle),
                trailing: IconButton(
                  tooltip: l10n.backupTitle,
                  onPressed: () {
                    final nav = Navigator.of(context);
                    Scaffold.of(context).closeDrawer();
                    nav.push(
                      MaterialPageRoute<void>(
                        builder: (_) => const ChatBackupScreen(),
                      ),
                    );
                  },
                  icon: const Icon(Icons.backup_outlined, size: 21),
                ),
                onTap: () {
                  final navigator = Navigator.of(context);
                  Scaffold.of(context).closeDrawer();
                  navigator.push(
                    MaterialPageRoute<void>(
                      builder: (_) => const SettingsScreen(),
                    ),
                  );
                },
              ),
            ),
          ],
        ),
      ),
    );
  }

  String _dateGroup(AppLocalizations l10n, DateTime date) {
    final now = DateTime.now();
    final local = date.toLocal();
    final day = DateTime.utc(
      now.year,
      now.month,
      now.day,
    ).difference(DateTime.utc(local.year, local.month, local.day)).inDays;
    if (day <= 0) return l10n.chatDateToday;
    if (day == 1) return l10n.chatDateYesterday;
    if (day < 7) return l10n.chatDateWeek;
    return l10n.chatDateEarlier;
  }

  Future<void> _chooseProject(
    List<ChatProjectRow> projects,
    int? selected,
  ) async {
    final id = await _projectPicker(
      projects,
      title: AppLocalizations.of(context).projectsTitle,
      emptyLabel: AppLocalizations.of(context).projectAllChats,
      selected: selected,
    );
    if (mounted && id != null) {
      ref.read(historyProjectProvider.notifier).select(id == 0 ? null : id);
    }
  }

  Future<void> _moveChat(Chat chat, List<ChatProjectRow> projects) async {
    final l10n = AppLocalizations.of(context);
    final id = await _projectPicker(
      projects,
      title: l10n.projectMoveChat,
      emptyLabel: l10n.projectUnassigned,
      selected: chat.projectId,
    );
    if (id == null || !mounted) return;
    await ref
        .read(chatRepositoryProvider)
        .moveToProject(chat.id, id == 0 ? null : id);
  }

  Future<int?> _projectPicker(
    List<ChatProjectRow> projects, {
    required String title,
    required String emptyLabel,
    int? selected,
  }) => showModalBottomSheet<int>(
    context: context,
    showDragHandle: true,
    useSafeArea: true,
    isScrollControlled: true,
    builder: (sheet) => ListView(
      shrinkWrap: true,
      padding: const EdgeInsets.fromLTRB(12, 0, 12, 20),
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(12, 0, 12, 8),
          child: Text(title, style: Theme.of(sheet).textTheme.titleLarge),
        ),
        ListTile(
          leading: const Icon(Icons.forum_outlined),
          title: Text(emptyLabel),
          selected: selected == null,
          onTap: () => Navigator.pop(sheet, 0),
        ),
        for (final project in projects)
          ListTile(
            leading: const Icon(Icons.folder_outlined),
            title: Text(project.name),
            selected: selected == project.id,
            onTap: () => Navigator.pop(sheet, project.id),
          ),
      ],
    ),
  );

  void _projectSettings(ChatProjectRow? project) {
    final nav = Navigator.of(context);
    Scaffold.of(context).closeDrawer();
    nav.push(
      MaterialPageRoute<void>(builder: (_) => ProjectScreen(project: project)),
    );
  }

  void _openChat(BuildContext context, WidgetRef ref, int chatId) {
    Scaffold.of(context).closeDrawer();
    ref.read(currentChatProvider.notifier).open(chatId);
  }

  Future<void> _startNewChat(
    BuildContext context,
    WidgetRef ref,
    AppLocalizations l10n,
    int? projectId,
  ) async {
    final draft = ref.read(draftProjectProvider.notifier);
    draft.select(projectId);
    final result = await ref.read(currentChatProvider.notifier).startNewChat();
    if (!context.mounted) return;
    if (result == NewChatResult.alreadyNew) {
      ScaffoldMessenger.of(context)
          .showSnackBar(SnackBar(content: Text(l10n.alreadyNewChat)));
    }
    Scaffold.of(context).closeDrawer();
  }

  void _exitSelection() {
    setState(() {
      _selecting = false;
      _selectedChats.clear();
    });
  }

  void _toggleSelection(Chat chat) {
    setState(() {
      _selecting = true;
      if (!_selectedChats.add(chat.id)) _selectedChats.remove(chat.id);
      if (_selectedChats.isEmpty) _selecting = false;
    });
  }

  void _selectAll(List<Chat> chats) {
    setState(() {
      _selecting = true;
      _selectedChats
        ..clear()
        ..addAll(chats.map((chat) => chat.id));
    });
  }

  Future<void> _deleteSelected(
    BuildContext context,
    AppLocalizations l10n,
    int? currentId,
  ) async {
    final ids = _selectedChats.toSet();
    if (ids.isEmpty) return;
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialogContext) {
        final dialogL10n = AppLocalizations.of(dialogContext);
        return AlertDialog(
          scrollable: true,
          title: Text(dialogL10n.deleteChats),
          content: Text(dialogL10n.chatsSelected(ids.length)),
          actions: [
            TextButton(
              onPressed: () => Navigator.of(dialogContext).pop(false),
              child: Text(dialogL10n.cancel),
            ),
            FilledButton(
              onPressed: () => Navigator.of(dialogContext).pop(true),
              child: Text(dialogL10n.delete),
            ),
          ],
        );
      },
    );
    if (confirmed != true || !context.mounted) return;
    await ref.read(chatRepositoryProvider).deleteChats(ids);
    if (!context.mounted) return;
    if (currentId != null && ids.contains(currentId)) {
      ref.read(currentChatProvider.notifier).closeChat();
    }
    setState(() {
      _selectedChats.clear();
      _selecting = false;
    });
  }

  Future<void> _renameChat(
    BuildContext context,
    WidgetRef ref,
    AppLocalizations l10n,
    Chat chat,
  ) async {
    final result = await showTextEntryDialog(context, chat.title, (
      dialogContext,
      controller,
    ) {
      final dialogL10n = AppLocalizations.of(dialogContext);
      return AlertDialog(
        scrollable: true,
        title: Text(dialogL10n.renameChat),
        content: TextField(
          controller: controller,
          autofocus: true,
          decoration: InputDecoration(labelText: dialogL10n.chatNameLabel),
        ),
        actions: <Widget>[
          TextButton(
            onPressed: () => Navigator.of(dialogContext).pop(),
            child: Text(dialogL10n.cancel),
          ),
          FilledButton(
            onPressed: () => Navigator.of(dialogContext).pop(controller.text),
            child: Text(dialogL10n.save),
          ),
        ],
      );
    });
    final title = result?.trim();
    if (title == null || title.isEmpty || !context.mounted) return;
    await ref.read(chatRepositoryProvider).renameChat(chat.id, title);
  }

  Future<void> _summarizeChat(
    BuildContext context,
    WidgetRef ref,
    AppLocalizations l10n,
    Chat chat,
  ) async {
    final newChatId = await ref
        .read(chatSessionProvider.notifier)
        .summarize(chat.id, prompt: l10n.handoffPrompt);
    if (!context.mounted || newChatId == null) return;
    ScaffoldMessenger.of(context)
        .showSnackBar(SnackBar(content: Text(l10n.handoffDone)));
    ref.read(currentChatProvider.notifier).open(newChatId);
    if (context.mounted) Scaffold.of(context).closeDrawer();
  }

  Future<void> _chatSystemPrompt(
    BuildContext context,
    WidgetRef ref,
    Chat chat,
  ) async {
    final result = await showTextEntryDialog(context, chat.systemPrompt ?? '', (
      dialogContext,
      controller,
    ) {
      final l10n = AppLocalizations.of(dialogContext);
      return AlertDialog(
        scrollable: true,
        title: Text(l10n.chatSystemPromptLabel),
        content: TextField(
          controller: controller,
          autofocus: true,
          minLines: 3,
          maxLines: 8,
          decoration: InputDecoration(helperText: l10n.systemPromptHint),
        ),
        actions: <Widget>[
          TextButton(
            onPressed: () => Navigator.of(dialogContext).pop(),
            child: Text(l10n.cancel),
          ),
          FilledButton(
            onPressed: () => Navigator.of(dialogContext).pop(controller.text),
            child: Text(l10n.save),
          ),
        ],
      );
    });
    if (result == null || !context.mounted) return;
    await ref.read(chatRepositoryProvider).setSystemPrompt(chat.id, result);
  }

  Future<void> _exportChat(int chatId) async {
    if (_exporting) return;
    final l10n = AppLocalizations.of(context);
    final messenger = ScaffoldMessenger.of(context);
    setState(() => _exporting = true);
    try {
      final export = await ref.read(chatRepositoryProvider).exportChat(chatId);
      if (!mounted) return;
      if (export == null) {
        messenger.showSnackBar(SnackBar(content: Text(l10n.errNoChat)));
        return;
      }
      final title = export.title
          .replaceAll(RegExp(r'[\x00-\x1f\x7f<>:"/\\|?*]'), '-')
          .trim();
      final suffix = title.isEmpty
          ? ''
          : '-${String.fromCharCodes(title.runes.take(48)).trimRight()}';
      final json = const JsonEncoder.withIndent('  ').convert(export.json);
      final saved = await FilePicker.saveFile(
        dialogTitle: l10n.exportChat,
        fileName: 'AnyChat-$chatId$suffix.json',
        mimeType: 'application/json',
        bytes: utf8.encode('$json\n'),
      );
      if (saved != null && messenger.mounted) {
        messenger.showSnackBar(SnackBar(content: Text(l10n.chatExported)));
      }
    } catch (_) {
      if (messenger.mounted) {
        messenger.showSnackBar(SnackBar(content: Text(l10n.chatExportFailed)));
      }
    } finally {
      if (mounted) setState(() => _exporting = false);
    }
  }

  Future<void> _deleteChat(
    BuildContext context,
    WidgetRef ref,
    AppLocalizations l10n,
    Chat chat,
    int? currentId,
  ) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (BuildContext dialogContext) {
        final dialogL10n = AppLocalizations.of(dialogContext);
        return AlertDialog(
          scrollable: true,
          title: Text(dialogL10n.deleteChat),
          content: Text(chat.title),
          actions: <Widget>[
            TextButton(
              onPressed: () => Navigator.of(dialogContext).pop(false),
              child: Text(dialogL10n.cancel),
            ),
            FilledButton(
              onPressed: () => Navigator.of(dialogContext).pop(true),
              child: Text(dialogL10n.delete),
            ),
          ],
        );
      },
    );
    if (confirmed != true || !context.mounted) return;
    await ref.read(chatRepositoryProvider).deleteChat(chat.id);
    if (!context.mounted) return;
    if (chat.id == currentId) {
      ref.read(currentChatProvider.notifier).closeChat();
    }
  }
}
