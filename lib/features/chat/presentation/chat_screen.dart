import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../app_providers.dart';
import '../../../core/widgets/text_entry_dialog.dart';
import '../../../core/errors/api_error.dart';
import '../../../core/errors/error_localizer.dart';
import '../../../core/widgets/screen_notice.dart';
import '../../../core/storage/token_estimator.dart';
import '../../../l10n/app_localizations.dart';
import '../../agent/data/agent_tools.dart';
import '../../agent/domain/agent_models.dart';
import '../../agent/domain/agent_result.dart';
import '../../agent/presentation/agent_approval.dart';
import '../../agent/presentation/agent_result_card.dart';
import '../../agent/presentation/agent_screen.dart';
import '../../agent/state/agent_state.dart';
import '../../agent/skills/agent_skills.dart';
import '../../agent/mcp/mcp_client.dart';
import '../../agent/mcp/mcp_state.dart';
import '../../home/chat_scaffold.dart';
import '../../providers/data/provider_adapter.dart';
import '../../settings/app_settings.dart';
import '../../settings/state/settings_controller.dart';
import '../domain/agent_timeline.dart';
import '../domain/answer_variants.dart';
import '../domain/chat_chart.dart';
import '../domain/models.dart';
import '../data/chat_media.dart';
import '../state/chat_providers.dart';
import '../state/chat_session.dart';
import '../state/current_chat.dart';
import '../state/project_state.dart';
import 'project_screen.dart';
import 'widgets/chat_composer.dart';
import 'widgets/chat_error.dart';
import 'widgets/chat_timeline.dart';
import 'widgets/context_circle.dart';
import 'widgets/chat_header.dart';
import 'widgets/message_bubble.dart';
import 'widgets/pdf_preview.dart';

typedef _SessionView = ({
  bool isStreaming,
  int? streamingChatId,
  int? streamingMessageId,
  int? reasoningTokens,
  UsageSnapshot? requestUsage,
  int? requestInputEstimate,
  bool busy,
  bool cancellable,
  ApiError? lastError,
  int? failedMessageId,
  ChatIssue? lastIssue,
  List<AgentCall> pendingAgentCalls,
  bool agentReply,
});

class ChatScreen extends ConsumerStatefulWidget {
  const ChatScreen({super.key, required this.chatId});

  final int? chatId;

  @override
  ConsumerState<ChatScreen> createState() => _ChatScreenState();
}

class _ChatScreenState extends ConsumerState<ChatScreen> {
  final _draft = TextEditingController();
  final _focus = FocusNode();
  Key _composerKey = UniqueKey();
  int? _firstSendChatId;
  int? _olderBranchId;
  int? _transcriptStart;
  bool _findingOlder = false;
  ({int branchId, int? throughId, ChatTranscript transcript})?
  _displayedTranscript;
  bool _menuOperation = false;

  bool get _agentEnabled =>
      ref.read(settingsControllerProvider).value?.agentModeEnabled ?? false;

  @override
  void didUpdateWidget(covariant ChatScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.chatId == widget.chatId) return;
    _olderBranchId = null;
    _transcriptStart = null;
    _findingOlder = false;
    _displayedTranscript = null;
    if (widget.chatId != null && widget.chatId == _firstSendChatId) return;
    _firstSendChatId = null;
    _composerKey = UniqueKey();
    _draft.clear();
    _focus.unfocus();
  }

  @override
  void dispose() {
    _draft.dispose();
    _focus.dispose();
    super.dispose();
  }

  void _insertPrompt(String prompt) {
    final draft = _draft.text.trimRight();
    final text = draft.isEmpty ? prompt : '$draft\n$prompt';
    _draft.value = TextEditingValue(
      text: text,
      selection: TextSelection.collapsed(offset: text.length),
    );
    _focus.requestFocus();
  }

  Future<void> _loadOlder(int chatId, int branchId, int beforeId) async {
    if (_findingOlder) return;
    setState(() {
      _olderBranchId = branchId;
      _findingOlder = true;
    });
    int? start;
    try {
      start = await ref
          .read(messageRepositoryProvider)
          .previousTranscriptStart(branchId, beforeId);
    } catch (error) {
      if (mounted && widget.chatId == chatId && _olderBranchId == branchId) {
        showChatError(
          context,
          AppLocalizations.of(context).errUnknown('$error'),
        );
      }
    } finally {
      if (mounted && widget.chatId == chatId && _olderBranchId == branchId) {
        setState(() {
          _findingOlder = false;
          if (start != null) _transcriptStart = start;
        });
      }
    }
  }

  Future<AgentTools> _tools({required bool workspace}) async {
    final platform = ref.read(agentPlatformProvider);
    final keys = ref.read(keyStoreProvider);
    final search = ref.read(webSearchProvider);
    final distroFuture = ref.read(agentDistroProvider.future);
    final settingsFuture = ref.read(settingsControllerProvider.future);
    final searchProviderFuture = ref.read(agentSearchProvider.future);
    final skillsFuture = workspace
        ? ref
              .read(agentSkillsProvider.future)
              .then(
                (values) =>
                    values.where((skill) => skill.enabled).take(32).toList(),
                onError: (Object _, StackTrace _) => <AgentSkill>[],
              )
        : Future.value(const <AgentSkill>[]);
    final mcp = workspace ? ref.read(mcpClientProvider) : null;
    final mcpServersFuture = workspace
        ? ref
              .read(mcpServersProvider.future)
              .then(
                (values) => values.where((server) => server.enabled).toList(),
                onError: (Object _, StackTrace _) => <McpServer>[],
              )
        : Future.value(const <McpServer>[]);
    final composer = _composerKey;
    final distro = await distroFuture;
    final settings = await settingsFuture;
    final searchProvider = await searchProviderFuture;
    final folder = workspace ? await platform.workspace() : null;
    final skills = await skillsFuture;
    final mcpServers = await mcpServersFuture;
    return AgentTools(
      platform: platform,
      search: search,
      searchProvider: searchProvider,
      skills: skills,
      mcp: mcp,
      mcpServers: mcpServers,
      keys: keys,
      workspace: folder,
      distro: distro,
      backend:
          LinuxBackend.values.asNameMap()[settings.linuxBackend] ??
          LinuxBackend.proot,
      allowShellCommands: settings.allowShellCommands,
      confirmShellCommands: settings.confirmShellCommands,
      runRootShell: settings.runRootShell,
      confirmRootShellCommands: settings.confirmRootShellCommands,
      approve: (request) async {
        if (!mounted || _composerKey != composer) return false;
        final approved = await showAgentApproval(context, request);
        return approved && mounted && _composerKey == composer;
      },
    );
  }

  Future<AgentTools?> _currentAgentTools() async =>
      _agentEnabled ? _tools(workspace: true) : null;

  Future<bool> _withChat(
    Future<bool> Function(int, VoidCallback) run, {
    required String title,
    required VoidCallback onAccepted,
  }) async {
    final chatId = widget.chatId;
    if (chatId != null) return run(chatId, onAccepted);
    final shell = ref.read(currentChatProvider.notifier);
    final repo = ref.read(chatRepositoryProvider);
    final composerKey = _composerKey;
    final projectId = ref.read(draftProjectProvider);
    final created = await repo.createChat(title: title);
    var saved = false;
    void accepted() {
      saved = true;
      if (!mounted ||
          _composerKey != composerKey ||
          ref.read(currentChatProvider).value != null) {
        return;
      }
      onAccepted();
      _firstSendChatId = created.chatId;
      shell.open(created.chatId);
    }

    try {
      if (projectId != null) {
        await repo.moveToProject(created.chatId, projectId);
      }
      final completed = await run(created.chatId, accepted);
      if (completed && !saved) accepted();
      return completed;
    } finally {
      if (!saved) await repo.deleteChat(created.chatId);
    }
  }

  Future<bool> _send(
    String text,
    List<ChatAttachment> attachments,
    VoidCallback onAccepted,
  ) async {
    final session = ref.read(chatSessionProvider.notifier);
    final title = AppLocalizations.of(context).newChat;
    final chatId = widget.chatId;
    final composerKey = _composerKey;
    final tools = await _currentAgentTools();
    if (!mounted || widget.chatId != chatId || _composerKey != composerKey) {
      return false;
    }
    ref.read(chatJumpProvider.notifier).show(null);
    return _withChat(
      (id, accepted) => tools == null
          ? session.send(
              id,
              text,
              attachments: attachments,
              onAccepted: accepted,
            )
          : session.sendWithAgent(
              id,
              text,
              attachments,
              tools: tools,
              onAccepted: accepted,
            ),
      title: title,
      onAccepted: onAccepted,
    );
  }

  Future<void> _showChatTools() async {
    final l10n = AppLocalizations.of(context);
    final choice = await showModalBottomSheet<String>(
      context: context,
      showDragHandle: true,
      useSafeArea: true,
      isScrollControlled: true,
      builder: (sheet) => SafeArea(
        top: false,
        child: ListView(
          shrinkWrap: true,
          padding: const EdgeInsets.fromLTRB(12, 0, 12, 12),
          children: [
            SwitchListTile(
              secondary: const Icon(Icons.smart_toy_outlined),
              title: Text(l10n.agentMode),
              subtitle: Text(l10n.agentModeHint),
              value: _agentEnabled,
              onChanged: (_) => Navigator.pop(sheet, 'toggle'),
            ),
            ListTile(
              leading: const Icon(Icons.travel_explore_rounded),
              title: Text(l10n.agentWebSearch),
              onTap: () => Navigator.pop(sheet, 'search'),
            ),
            ListTile(
              leading: const Icon(Icons.mic_none_rounded),
              title: Text(l10n.chatDictate),
              onTap: () => Navigator.pop(sheet, 'dictate'),
            ),
            ListTile(
              leading: const Icon(Icons.tune_rounded),
              title: Text(l10n.agentSettings),
              onTap: () => Navigator.pop(sheet, 'settings'),
            ),
          ],
        ),
      ),
    );
    if (!mounted || choice == null) return;
    switch (choice) {
      case 'toggle':
        await ref
            .read(settingsControllerProvider.notifier)
            .setAgentModeEnabled(!_agentEnabled);
      case 'settings':
        await Navigator.push<void>(
          context,
          MaterialPageRoute(builder: (_) => const AgentScreen()),
        );
      case 'search':
        await _searchWeb();
      case 'dictate':
        final composer = _composerKey;
        try {
          final speech = await ChatMedia.dictate(
            Localizations.localeOf(context).toLanguageTag(),
          );
          if (mounted &&
              _composerKey == composer &&
              speech != null &&
              speech.trim().isNotEmpty) {
            _insertPrompt(speech.trim());
          }
        } catch (_) {
          if (mounted) showChatError(context, l10n.chatSpeechUnavailable);
        }
    }
  }

  Future<void> _searchWeb() async {
    final l10n = AppLocalizations.of(context);
    final query = await showTextEntryDialog(context, '', (dialog, controller) {
      void submit() => Navigator.pop(dialog, controller.text.trim());
      return AlertDialog(
        scrollable: true,
        title: Text(l10n.agentWebSearch),
        content: TextField(
          controller: controller,
          autofocus: true,
          maxLength: 400,
          textInputAction: TextInputAction.search,
          onSubmitted: (_) => submit(),
          decoration: InputDecoration(labelText: l10n.agentSearchQuery),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(dialog),
            child: Text(l10n.cancel),
          ),
          FilledButton(onPressed: submit, child: Text(l10n.agentSearchAction)),
        ],
      );
    });
    if (!mounted || query == null || query.isEmpty || _menuOperation) return;
    final chatId = widget.chatId;
    final composerKey = _composerKey;
    setState(() => _menuOperation = true);
    try {
      final session = ref.read(chatSessionProvider.notifier);
      final tools = await _tools(workspace: false);
      if (!mounted || widget.chatId != chatId || _composerKey != composerKey) {
        return;
      }
      await _withChat(
        (id, _) => session.searchWeb(id, query, tools),
        title: deriveChatTitle(query),
        onAccepted: () {},
      );
    } catch (_) {
      if (mounted) showChatError(context, l10n.agentOperationFailed);
    } finally {
      if (mounted) setState(() => _menuOperation = false);
    }
  }

  Future<void> _editMessage(int chatId, Message message) async {
    final result = await showTextEntryDialog(context, message.content, (
      dialogContext,
      controller,
    ) {
      final l10n = AppLocalizations.of(dialogContext);
      return AlertDialog(
        scrollable: true,
        title: Text(l10n.editMessageTitle),
        content: TextField(
          controller: controller,
          autofocus: true,
          minLines: 3,
          maxLines: 8,
          decoration: InputDecoration(helperText: l10n.editMessageHint),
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
    final edited = result?.trim();
    if (!mounted ||
        widget.chatId != chatId ||
        edited == null ||
        edited.isEmpty) {
      return;
    }
    if (edited == message.content) return;
    await ref
        .read(chatSessionProvider.notifier)
        .editMessage(
          chatId,
          message.id,
          edited,
          loadAgentTools: _currentAgentTools,
        );
  }

  Future<void> _branchFrom(int chatId, Message message) async {
    await ref.read(chatSessionProvider.notifier).branchFrom(chatId, message.id);
  }

  Future<void> _startNewChat() async {
    final l10n = AppLocalizations.of(context);
    final chatId = widget.chatId;
    if (chatId != null) {
      ref
          .read(draftProjectProvider.notifier)
          .select(ref.read(chatByIdProvider(chatId)).value?.projectId);
    }
    final result = await ref.read(currentChatProvider.notifier).startNewChat();
    if (!mounted || result != NewChatResult.alreadyNew) return;
    ScaffoldMessenger.of(context)
        .showSnackBar(SnackBar(content: Text(l10n.alreadyNewChat)));
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final chatId = widget.chatId;
    final session = ref.watch(
      chatSessionProvider.select(
        (s) => (
          isStreaming: s.isStreaming,
          streamingChatId: s.streamingChatId,
          streamingMessageId: s.streamingMessageId,
          reasoningTokens: s.reasoningTokens,
          requestUsage: s.requestUsage,
          requestInputEstimate: s.requestInputEstimate,
          busy: s.busy,
          cancellable: s.cancellable,
          lastError: s.lastError,
          failedMessageId: s.failedMessageId,
          lastIssue: s.lastIssue,
          pendingAgentCalls: s.pendingAgentCalls,
          agentReply: s.agentReply,
        ),
      ),
    );
    ref.listen(
      chatSessionProvider.select(
        (s) => (s.lastError, s.lastIssue, s.failedMessageId),
      ),
      (previous, next) {
        final (error, issue, failedMessageId) = next;
        if (error == null && issue == null) return;
        if (failedMessageId != null) return;
        if (previous != null &&
            identical(previous.$1, error) &&
            previous.$2 == issue) {
          return;
        }
        showChatError(
          context,
          issue != null
              ? _issueMessage(l10n, issue)
              : localizeApiError(l10n, error!),
        );
      },
    );

    final keyboardVisible = MediaQuery.viewInsetsOf(context).bottom > 0;
    final chatAsync = chatId == null
        ? null
        : ref.watch(chatByIdProvider(chatId));
    final branches = chatId == null
        ? const <Branch>[]
        : ref.watch(chatBranchesProvider(chatId)).value ?? const <Branch>[];
    final chat = chatAsync?.value;
    if (chatId != null && chatAsync?.asData != null && chat == null) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted && widget.chatId == chatId) {
          ref.read(currentChatProvider.notifier).closeChat();
        }
      });
    }
    final branchId = chat?.activeBranchId;
    final jump = ref.watch(chatJumpProvider);
    final throughId =
        jump != null && jump.chatId == chatId && jump.branchId == branchId
        ? jump.messageId
        : null;
    final indexMessages = chatId != null && branches.length > 1
        ? ref.watch(chatMessageIndexProvider(chatId)).value ?? const <Message>[]
        : const <Message>[];
    if (_displayedTranscript?.throughId != throughId) {
      _transcriptStart = null;
      _findingOlder = false;
    }
    if (_olderBranchId != branchId) {
      _olderBranchId = null;
      _transcriptStart = null;
      _findingOlder = false;
    }
    final transcriptProvider = branchId == null
        ? null
        : chatTranscriptProvider(
            branchId,
            fromId: _transcriptStart,
            throughId: throughId,
          );
    final transcriptAsync = transcriptProvider == null
        ? null
        : ref.watch(transcriptProvider);
    if (_displayedTranscript?.branchId != branchId ||
        _displayedTranscript?.throughId != throughId) {
      _displayedTranscript = null;
    }
    final loadedTranscript = transcriptAsync?.value;
    if (branchId != null && loadedTranscript != null) {
      _displayedTranscript = (
        branchId: branchId,
        throughId: throughId,
        transcript: loadedTranscript,
      );
    }
    final transcript = _displayedTranscript?.transcript;
    final viewMessages = transcript?.messages ?? const <Message>[];
    final projectId = chatId == null
        ? ref.watch(draftProjectProvider)
        : chat?.projectId;
    final project = projectId == null
        ? null
        : ref
              .watch(chatProjectsProvider)
              .value
              ?.where((item) => item.id == projectId)
              .firstOrNull;
    final settings = settingsForProject(
      ref.watch(settingsControllerProvider).value ?? const AppSettings(),
      project,
    );
    final chatPrompt = chat?.systemPrompt;
    final basePrompt = (chatPrompt != null && chatPrompt.trim().isNotEmpty)
        ? chatPrompt
        : settings.systemPrompt;
    final systemPrompt = [
      basePrompt,
      if (project != null) project.instructions,
      if (projectId != null)
        ref.watch(projectReferenceProvider(projectId)).value ?? '',
      chatChartInstructions.trim(),
    ].join('\n');
    final currentStreaming =
        chatId != null && session.streamingChatId == chatId;
    final historyEstimate =
        branchId != null && transcript != null && viewMessages.isNotEmpty
        ? ref
              .watch(
                chatHistoryEstimateProvider((
                  branchId: branchId,
                  depth: settings.historyDepth,
                  systemPrompt: systemPrompt,
                  includeAgentTools: _agentEnabled,
                )),
              )
              .value
        : null;
    final requestUsage = currentStreaming ? session.requestUsage : null;
    final requestInputEstimate = currentStreaming
        ? session.requestInputEstimate
        : null;
    final hasRequestUsage =
        requestUsage?.input != null || requestInputEstimate != null;
    final usage = computeContextUsage(
      settings,
      const [],
      systemPrompt,
      includeAgentTools: _agentEnabled,
      requestUsage: requestUsage,
      requestInputEstimate: requestInputEstimate,
      historyEstimate: historyEstimate,
      liveReply: hasRequestUsage
          ? ref.read(chatSessionProvider).streamText
          : '',
    );
    final used =
        hasRequestUsage || viewMessages.isEmpty || historyEstimate != null
        ? usage.used
        : null;
    final busy = session.isStreaming || session.busy;
    final canStop =
        session.isStreaming && session.streamingChatId == chatId ||
        (session.cancellable &&
            (session.streamingChatId == null ||
                session.streamingChatId == chatId));

    final Widget conversation;
    if (chatAsync?.error != null ||
        (transcriptAsync?.error != null && transcript == null)) {
      final error = chatAsync?.error ?? transcriptAsync?.error;
      conversation = Center(
        key: const ValueKey('chat-error'),
        child: SingleChildScrollView(
          padding: const EdgeInsets.all(16),
          child: ScreenNotice(
            icon: Icons.error_outline_rounded,
            message: l10n.errUnknown('$error'),
            isError: true,
            action: OutlinedButton(
              onPressed: () {
                if (chatId == null) return;
                if (chatAsync?.error != null) {
                  ref.invalidate(chatByIdProvider(chatId));
                }
                if (transcriptAsync?.error != null &&
                    transcriptProvider != null) {
                  ref.invalidate(transcriptProvider);
                }
              },
              child: Text(l10n.retry),
            ),
          ),
        ),
      );
    } else if (chatId != null &&
        _firstSendChatId != chatId &&
        (chat == null || branchId != null && transcript == null)) {
      conversation = const ChatHistoryLoading(key: ValueKey('chat-loading'));
    } else if (chat == null || viewMessages.isEmpty) {
      conversation = ChatWelcome(
        key: const ValueKey('chat-welcome'),
        onPrompt: chatId == null && !keyboardVisible ? _insertPrompt : null,
      );
    } else {
      conversation = _buildTimeline(
        chat,
        viewMessages,
        session,
        branchId,
        variants: answerVariantTargets(
          branches: branches,
          messages: indexMessages,
          activeBranchId: branchId,
        ),
        throughId: throughId,
        onLoadOlder: transcript?.hasOlder == true && branchId != null
            ? () {
                if (transcriptAsync?.error != null &&
                    transcriptProvider != null) {
                  ref.invalidate(transcriptProvider);
                } else {
                  _loadOlder(chat.id, branchId, viewMessages.first.id);
                }
              }
            : null,
        loadingOlder: _findingOlder || transcriptAsync?.isLoading == true,
        olderError: transcriptAsync?.error != null,
      );
    }

    return ChatScaffold(
      appBar: ChatHeader(
        title: chat?.title,
        projectName: project?.name,
        modelOverride: project?.modelId,
        onModelTap: project?.modelId == null
            ? null
            : () => Navigator.of(context).push(
                MaterialPageRoute<void>(
                  builder: (_) => ProjectScreen(project: project),
                ),
              ),
        toolMenu: IconButton.filledTonal(
          tooltip: l10n.agentTools,
          isSelected: _agentEnabled,
          onPressed: busy || _menuOperation ? null : _showChatTools,
          icon: const Icon(Icons.extension_outlined, size: 20),
          selectedIcon: const Icon(Icons.smart_toy_rounded, size: 20),
        ),
        onNewChat: chatId == null ? null : _startNewChat,
        branchMenu: chatId == null || branches.length < 2
            ? null
            : PopupMenuButton<int>(
                icon: const Icon(Icons.account_tree_outlined, size: 20),
                tooltip: l10n.branches,
                enabled: !busy,
                initialValue: branchId,
                onSelected: (id) => _switchTo(chatId, id),
                itemBuilder: (context) => [
                  for (final branch in branches)
                    CheckedPopupMenuItem<int>(
                      value: branch.id,
                      checked: branch.id == branchId,
                      child: Text(
                        branch.name == 'main' ? l10n.branchMain : branch.name,
                      ),
                    ),
                ],
              ),
      ),
      body: SafeArea(
        top: false,
        child: Center(
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 840),
            child: Column(
              children: [
                Expanded(
                  child: AnimatedSwitcher(
                    duration: chatMotionDuration(context),
                    switchInCurve: Curves.easeOut,
                    switchOutCurve: Curves.easeIn,
                    layoutBuilder: (current, previous) => Stack(
                      fit: StackFit.expand,
                      children: [
                        for (final child in previous)
                          ExcludeSemantics(child: IgnorePointer(child: child)),
                        ?current,
                      ],
                    ),
                    child: conversation,
                  ),
                ),
                if (session.busy && session.cancellable && !session.isStreaming)
                  const LinearProgressIndicator(minHeight: 2),
                ChatComposer(
                  key: _composerKey,
                  controller: _draft,
                  focusNode: _focus,
                  keyboardVisible: keyboardVisible,
                  isBusy:
                      busy || _menuOperation || chatId != null && chat == null,
                  canStop: canStop,
                  modelSettings: project?.modelId == null ? null : settings,
                  onStop: () => ref.read(chatSessionProvider.notifier).stop(),
                  onSend: _send,
                  contextUsed: chat == null ? null : used,
                  contextLimit: usage.limit,
                  onContextTap: chat == null || used == null
                      ? null
                      : () => _showContextStats(
                          l10n,
                          chat,
                          used,
                          usage.limit,
                          usage.approximate,
                        ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildTimeline(
    Chat chat,
    List<Message> messages,
    _SessionView session,
    int? branchId, {
    required Map<int, Map<int, int>> variants,
    required int? throughId,
    VoidCallback? onLoadOlder,
    required bool loadingOlder,
    required bool olderError,
  }) {
    final agentSteps = agentStepsByReply(messages);
    final nestedTools = {
      for (final steps in agentSteps.values)
        for (final item in steps) item.id,
    };
    final lastMessageId = messages.reversed
        .where((message) => message.role != 'tool')
        .firstOrNull
        ?.id;
    final animateInitialMessages = _firstSendChatId == chat.id;
    _firstSendChatId = null;
    return ChatTimeline(
      key: ValueKey(('chat-timeline', chat.id, branchId, throughId)),
      messages: [
        for (final message in messages)
          if (!nestedTools.contains(message.id)) message,
      ],
      animateInitialMessages: animateInitialMessages,
      onLoadOlder: onLoadOlder,
      loadingOlder: loadingOlder,
      olderError: olderError,
      onReturnToLatest: throughId == null
          ? null
          : () => ref.read(chatJumpProvider.notifier).show(null),
      itemBuilder: (message, _) {
        if (message.role == 'tool') {
          final result = AgentResult.decode(message.content);
          return result == null
              ? const SizedBox.shrink()
              : AgentResultCard(call: result.call, result: result);
        }
        if (message.role == 'system') {
          return Padding(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
            child: ScreenNotice(
              icon: Icons.summarize_outlined,
              message: message.content,
            ),
          );
        }
        final isLast = message.id == lastMessageId;
        final isAssistant = message.role == 'assistant';
        final liveState = ref.read(chatSessionProvider);
        final isStreaming =
            session.isStreaming && session.streamingMessageId == message.id;
        // The stored row can lag behind the stream by a frame or two. Show the
        // streamed text meanwhile so the old answer never flashes back.
        final stale =
            !session.isStreaming &&
            message.id == session.streamingMessageId &&
            liveState.streamText.isNotEmpty &&
            message.content != liveState.streamText;
        final displayMessage = stale
            ? message.withContent(
                liveState.streamText,
                newReasoning: liveState.streamReasoning.isNotEmpty
                    ? liveState.streamReasoning
                    : null,
              )
            : message;
        final actionsEnabled = !session.isStreaming && !session.busy;
        final alternatives = variants[message.id];
        final ordered = alternatives?.keys.toList();
        ordered?.sort();
        final selected = ordered?.indexOf(branchId ?? -1) ?? -1;
        final pager = ordered != null && alternatives != null && selected >= 0
            ? (
                current: selected + 1,
                total: ordered.length,
                onPrev: actionsEnabled && selected > 0
                    ? () => _openVariant(
                        chat.id,
                        ordered[selected - 1],
                        alternatives[ordered[selected - 1]]!,
                      )
                    : null,
                onNext: actionsEnabled && selected + 1 < ordered.length
                    ? () => _openVariant(
                        chat.id,
                        ordered[selected + 1],
                        alternatives[ordered[selected + 1]]!,
                      )
                    : null,
              )
            : null;
        final awaitingReply =
            session.busy && !session.isStreaming && isAssistant && isLast;
        final canRegenerate = isAssistant;
        final hasLiveReasoning =
            isStreaming || session.failedMessageId == message.id;
        Widget buildBubble(
          String streamingText,
          String? streamingReasoning,
        ) => MessageBubble(
          message: displayMessage,
          requestError: session.failedMessageId == message.id
              ? session.lastError
              : null,
          streamingText: streamingText,
          streamingReasoning: streamingReasoning,
          reasoningTokens: hasLiveReasoning ? session.reasoningTokens : null,
          isStreaming: isStreaming,
          isLast: isLast,
          showRegenerate: canRegenerate,
          onEdit: message.role == 'user'
              ? () => _editMessage(chat.id, message)
              : null,
          onBranch: () => _branchFrom(chat.id, message),
          onRegenerate: canRegenerate
              ? () => ref
                    .read(chatSessionProvider.notifier)
                    .regenerate(
                      chat.id,
                      targetMessageId: message.id,
                      loadAgentTools: _currentAgentTools,
                    )
              : null,
          actionsEnabled: actionsEnabled,
          awaitingReply: awaitingReply,
          branchPager: pager,
          onPdfCitation: branchId == null
              ? null
              : (hash, page) => _openPdfCitation(branchId, hash, page),
          isAgentReply: session.agentReply,
          agentSteps: agentSteps[message.id] ?? const [],
          pendingAgentCalls: isStreaming ? session.pendingAgentCalls : const [],
        );
        if (hasLiveReasoning) {
          return _LiveReplyText(
            key: ValueKey(('live-reply', message.id)),
            isStreaming: isStreaming,
            builder: buildBubble,
          );
        }
        return buildBubble('', null);
      },
    );
  }

  void _showContextStats(
    AppLocalizations l10n,
    Chat chat,
    int used,
    int limit,
    bool approximate,
  ) {
    final free = limit > used ? limit - used : 0;
    showDialog<void>(
      context: context,
      builder: (BuildContext dialogContext) {
        final dl = AppLocalizations.of(dialogContext);
        return AlertDialog(
          scrollable: true,
          title: Text(dl.contextDetails),
          content: Column(
            mainAxisSize: MainAxisSize.min,
            children: <Widget>[
              _statRow(dl.statUsed, formatTokenCount(used)),
              _statRow(dl.statFree, formatTokenCount(free)),
              if (approximate)
                Align(
                  alignment: Alignment.centerRight,
                  child: Text(
                    '≈ ${dl.approximateLabel}',
                    style: Theme.of(dialogContext).textTheme.bodySmall,
                  ),
                ),
              const Divider(height: 16),
              _statRow(dl.statInput, formatTokenCount(chat.usageInput)),
              if (chat.usageCacheRead case final cached?)
                _statRow(dl.statCacheRead, formatTokenCount(cached)),
              _statRow(dl.statOutput, formatTokenCount(chat.usageOutput)),
              _statRow(dl.statThinking, formatTokenCount(chat.usageThinking)),
            ],
          ),
          actions: <Widget>[
            FilledButton(
              onPressed: () => Navigator.of(dialogContext).pop(),
              child: Text(dl.cancel),
            ),
          ],
        );
      },
    );
  }

  Widget _statRow(String label, String value) {
    final theme = Theme.of(context);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 4),
      child: Row(
        children: <Widget>[
          Expanded(child: Text(label, style: theme.textTheme.bodyMedium)),
          const SizedBox(width: 8),
          Expanded(
            child: Text(
              value,
              textAlign: TextAlign.end,
              style: theme.textTheme.titleSmall,
            ),
          ),
        ],
      ),
    );
  }

  void _switchTo(int chatId, int branchId) {
    ref.read(chatJumpProvider.notifier).show(null);
    ref.read(chatSessionProvider.notifier).switchBranch(chatId, branchId);
  }

  Future<void> _openVariant(int chatId, int branchId, int messageId) async {
    final jump = ref.read(chatJumpProvider.notifier);
    jump.show((chatId: chatId, branchId: branchId, messageId: messageId));
    await ref.read(chatSessionProvider.notifier).switchBranch(chatId, branchId);
  }

  Future<void> _openPdfCitation(int branchId, String hash, int page) async {
    final chatId = widget.chatId;
    if (chatId == null) return;
    final repository = ref.read(messageRepositoryProvider);
    final chat = ref.read(chatByIdProvider(chatId)).value;
    final projects = ref.read(projectRepositoryProvider);
    final projectId = chat?.projectId;
    final file =
        await repository.pdfInBranch(branchId, hash) ??
        (projectId == null ? null : await projects.findPdf(projectId, hash));
    if (!mounted || widget.chatId != chatId) return;
    final current = ref.read(chatByIdProvider(chatId)).value;
    if (current?.activeBranchId != branchId ||
        current?.projectId != projectId) {
      return;
    }
    if (file == null) {
      showChatError(context, AppLocalizations.of(context).pdfReadFailed);
      return;
    }
    await showPdfPreview(
      context,
      name: file.name,
      load: () => repository.attachmentData(hash),
      initialPage: page,
    );
  }

  static String _issueMessage(AppLocalizations l10n, ChatIssue issue) {
    return switch (issue) {
      ChatIssue.noKey => l10n.keyMissing,
      ChatIssue.noModel => l10n.errNoModel,
      ChatIssue.noChat => l10n.errNoChat,
      ChatIssue.noProvider => l10n.errNoProvider,
      ChatIssue.unsupportedAttachment => l10n.unsupportedForModel,
      ChatIssue.agentToolLimit => l10n.agentToolLimit,
      ChatIssue.agentInvalidToolCall => l10n.agentInvalidToolCall,
    };
  }
}

typedef _ReplyFrame = ({String text, String reasoning});

/// Coalesces deltas without updating the rest of the transcript.
class _LiveReplyText extends ConsumerStatefulWidget {
  const _LiveReplyText({
    super.key,
    required this.isStreaming,
    required this.builder,
  });

  final bool isStreaming;
  final Widget Function(String text, String reasoning) builder;

  @override
  ConsumerState<_LiveReplyText> createState() => _LiveReplyTextState();
}

class _LiveReplyTextState extends ConsumerState<_LiveReplyText> {
  late _ReplyFrame _target;
  late final ValueNotifier<_ReplyFrame> _shown;
  Timer? _timer;
  bool _reducedMotion = false;

  static _ReplyFrame _frame(ChatSessionState state) =>
      (text: state.streamText, reasoning: state.streamReasoning);

  @override
  void initState() {
    super.initState();
    _target = _frame(ref.read(chatSessionProvider));
    _shown = ValueNotifier(_target);
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final reduced = MediaQuery.disableAnimationsOf(context);
    if (reduced && !_reducedMotion) {
      _timer?.cancel();
      _timer = null;
      _shown.value = _target;
    }
    _reducedMotion = reduced;
  }

  @override
  void didUpdateWidget(covariant _LiveReplyText oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.isStreaming == widget.isStreaming) return;
    _timer?.cancel();
    _timer = null;
    _target = _frame(ref.read(chatSessionProvider));
    _shown.value = _target;
  }

  @override
  void dispose() {
    _timer?.cancel();
    _shown.dispose();
    super.dispose();
  }

  void _queue(_ReplyFrame target) {
    _target = target;
    if (_reducedMotion) {
      _shown.value = target;
      return;
    }
    // Tool steps can replace an entire reply. Discard the previous step's
    // visible text before rendering the next one.
    final shown = _shown.value;
    final reset = (
      text: target.text.startsWith(shown.text) ? shown.text : '',
      reasoning: target.reasoning.startsWith(shown.reasoning)
          ? shown.reasoning
          : '',
    );
    _shown.value = reset;
    if (_timer == null && reset != target) _advance();
  }

  static String _reveal(String visible, String target) {
    final remaining = target.length - visible.length;
    if (remaining <= 6) return target;
    final step = (remaining / 4).ceil().clamp(6, remaining);
    final next = target
        .substring(visible.length)
        .characters
        .take(step)
        .toString();
    return visible + next;
  }

  void _advance() {
    final before = _shown.value;
    final next = (
      text: _reveal(before.text, _target.text),
      reasoning: _reveal(before.reasoning, _target.reasoning),
    );
    _shown.value = next;
    final size = next.text.length + next.reasoning.length;
    final interval = size > 12000
        ? 110
        : size > 5000
        ? 68
        : 38;
    _timer = Timer(Duration(milliseconds: interval), () {
      _timer = null;
      if (_shown.value != _target) _advance();
    });
  }

  @override
  Widget build(BuildContext context) {
    if (!widget.isStreaming) {
      final finalFrame = _frame(ref.read(chatSessionProvider));
      return widget.builder(finalFrame.text, finalFrame.reasoning);
    }
    ref.listen(chatSessionProvider.select(_frame), (_, next) => _queue(next));
    return ValueListenableBuilder<_ReplyFrame>(
      valueListenable: _shown,
      builder: (_, frame, _) => widget.builder(frame.text, frame.reasoning),
    );
  }
}
