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
import '../../home/chat_drawer.dart';
import '../../providers/data/provider_adapter.dart';
import '../../settings/app_settings.dart';
import '../../settings/state/settings_controller.dart';
import '../domain/answer_variants.dart';
import '../domain/agent_timeline.dart';
import '../domain/models.dart';
import '../state/chat_providers.dart';
import '../state/chat_session.dart';
import '../state/current_chat.dart';
import 'widgets/chat_composer.dart';
import 'widgets/chat_error.dart';
import 'widgets/chat_timeline.dart';
import 'widgets/context_circle.dart';
import 'widgets/chat_header.dart';
import 'widgets/message_bubble.dart';

typedef _SessionView = ({
  bool isStreaming,
  int? streamingChatId,
  int? streamingMessageId,
  bool hasReasoning,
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
  int? _displayBranchId;
  bool _menuOperation = false;

  bool get _agentEnabled =>
      ref.read(settingsControllerProvider).value?.agentModeEnabled ?? false;

  @override
  void didUpdateWidget(covariant ChatScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.chatId == widget.chatId) return;
    _displayBranchId = null;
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
    if (!mounted ||
        widget.chatId != chatId ||
        _composerKey != composerKey) {
      return false;
    }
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
      if (!mounted ||
          widget.chatId != chatId ||
          _composerKey != composerKey) {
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
    final result = await ref.read(currentChatProvider.notifier).startNewChat();
    if (!mounted || result != NewChatResult.alreadyNew) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(content: Text(l10n.alreadyNewChat)),
    );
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
          hasReasoning: s.streamReasoning.isNotEmpty,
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
    final branchMessagesAsync = chatId != null && branchId != null
        ? ref.watch(chatBranchMessagesProvider(chatId, branchId))
        : null;
    final indexAsync = chatId == null
        ? null
        : ref.watch(chatMessageIndexProvider(chatId));
    final indexMessages = indexAsync?.value ?? const <Message>[];
    var viewBranchId = branchId;
    var viewMessages = branchMessagesAsync?.value ?? const <Message>[];
    if (session.isStreaming || session.busy) {
      if (viewMessages.isEmpty && indexMessages.isNotEmpty) {
        final fallback = _displayBranchId ?? indexMessages.last.branchId;
        if (fallback != branchId) {
          final fallbackMessages =
              ref
                  .watch(chatBranchMessagesProvider(chatId!, fallback))
                  .value ??
              const <Message>[];
          if (fallbackMessages.isNotEmpty) {
            viewBranchId = fallback;
            viewMessages = fallbackMessages;
          }
        }
      }
    }
    if (viewMessages.isNotEmpty) _displayBranchId = viewBranchId;
    final settings =
        ref.watch(settingsControllerProvider).value ?? const AppSettings();
    final chatPrompt = chat?.systemPrompt;
    final systemPrompt = (chatPrompt != null && chatPrompt.trim().isNotEmpty)
        ? chatPrompt
        : settings.systemPrompt;
    final currentStreaming =
        chatId != null && session.streamingChatId == chatId;
    final usage = computeContextUsage(
      settings,
      viewMessages,
      systemPrompt,
      includeAgentTools: _agentEnabled,
      requestUsage: currentStreaming ? session.requestUsage : null,
      requestInputEstimate: currentStreaming
          ? session.requestInputEstimate
          : null,
      liveReply: currentStreaming
          ? ref.read(chatSessionProvider).streamText
          : '',
    );
    final busy = session.isStreaming || session.busy;
    final canStop =
        session.isStreaming && session.streamingChatId == chatId ||
        (session.cancellable &&
            (session.streamingChatId == null ||
                session.streamingChatId == chatId));

    final Widget conversation;
    if (chatAsync?.error != null || branchMessagesAsync?.error != null) {
      final error = chatAsync?.error ?? branchMessagesAsync?.error;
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
                if (branchMessagesAsync?.error != null && branchId != null) {
                  ref.invalidate(
                    chatBranchMessagesProvider(chatId, branchId),
                  );
                }
              },
              child: Text(l10n.retry),
            ),
          ),
        ),
      );
    } else if (chatId != null &&
        _firstSendChatId != chatId &&
        (chat == null || branchMessagesAsync?.hasValue != true)) {
      conversation = const Center(
        key: ValueKey('chat-loading'),
        child: CircularProgressIndicator(),
      );
    } else if (chat == null || viewMessages.isEmpty) {
      conversation = ChatWelcome(
        key: const ValueKey('chat-welcome'),
        onPrompt: chatId == null && !keyboardVisible ? _insertPrompt : null,
      );
    } else {
      conversation = _buildTimeline(
        chat,
        viewMessages,
        indexMessages,
        branches,
        session,
        viewBranchId,
      );
    }

    return Scaffold(
      appBar: ChatHeader(
        title: chat?.title,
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
      drawer: const ChatDrawer(),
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
                  onStop: () => ref.read(chatSessionProvider.notifier).stop(),
                  onSend: _send,
                  contextUsed: chat == null ? null : usage.used,
                  contextLimit: usage.limit,
                  onContextTap: chat == null
                      ? null
                      : () => _showContextStats(
                          l10n,
                          chat,
                          usage.used,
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
    List<Message> indexMessages,
    List<Branch> branches,
    _SessionView session,
    int? branchId,
  ) {
    final agentSteps = agentStepsByReply(messages);
    final nestedTools = {
      for (final steps in agentSteps.values)
        for (final item in steps) item.id,
    };
    final lastMessageId = messages.reversed
        .where((message) => message.role != 'tool')
        .firstOrNull
        ?.id;
    final replyVariants = answerVariants(
      branches: branches,
      messages: indexMessages,
      activeBranchId: branchId,
    );

    Message? anchor;
    if (replyVariants.isEmpty && branches.length > 1) {
      search:
      for (final sibling in branches) {
        if (sibling.id == branchId) continue;
        final other = indexMessages
            .where((Message m) => m.branchId == sibling.id)
            .toList();
        final n = messages.length < other.length
            ? messages.length
            : other.length;
        for (var i = 0; i < n; i++) {
          if (messages[i].role != other[i].role) {
            anchor = messages[i];
            break search;
          }
        }
      }
      if (anchor == null) {
        for (var i = messages.length - 1; i >= 0; i--) {
          if (messages[i].role == 'assistant') {
            anchor = messages[i];
            break;
          }
        }
      } else if (anchor.role != 'assistant') {
        final start = messages.indexOf(anchor);
        for (var i = start; i < messages.length; i++) {
          if (messages[i].role == 'assistant') {
            anchor = messages[i];
            break;
          }
        }
      }
    }
    final anchorId = anchor?.id;
    final animateInitialMessages = _firstSendChatId == chat.id;
    _firstSendChatId = null;
    return ChatTimeline(
      key: ValueKey(('chat-timeline', chat.id)),
      branchId: branchId,
      messages: [
        for (final message in messages)
          if (!nestedTools.contains(message.id)) message,
      ],
      animateInitialMessages: animateInitialMessages,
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
        final completing =
            !session.isStreaming &&
            message.id == session.streamingMessageId &&
            message.content.isEmpty &&
            liveState.streamText.isNotEmpty;
        final isStreaming =
            (session.isStreaming && session.streamingMessageId == message.id) ||
            completing;
        final variants =
            replyVariants[message.id] ??
            (message.id == anchorId
                ? branches.map((branch) => branch.id).toList()
                : null);
        final actionsEnabled = !session.isStreaming && !session.busy;
        final awaitingReply =
            session.busy && !session.isStreaming && isAssistant && isLast;
        final canRegenerate = isAssistant;
        BranchPager? branchPager;
        if (variants != null) {
          final selected = variants.indexOf(branchId ?? -1);
          if (selected >= 0) {
            final canSwitch = actionsEnabled;
            branchPager = (
              current: selected + 1,
              total: variants.length,
              onPrev: canSwitch && selected > 0
                  ? () => _switchTo(chat.id, variants[selected - 1])
                  : null,
              onNext: canSwitch && selected + 1 < variants.length
                  ? () => _switchTo(chat.id, variants[selected + 1])
                  : null,
            );
          }
        }
        final hasLiveReasoning =
            isStreaming || session.failedMessageId == message.id;
        Widget buildBubble(String streamingText) => MessageBubble(
          message: message,
          requestError: session.failedMessageId == message.id
              ? session.lastError
              : null,
          streamingText: streamingText,
          streamingReasoning: hasLiveReasoning
              ? liveState.streamReasoning
              : null,
          liveReasoning: hasLiveReasoning
              ? ref.read(chatSessionProvider.notifier).liveReasoning
              : null,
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
          branchPager: branchPager,
          isAgentReply: session.agentReply,
          agentSteps: agentSteps[message.id] ?? const [],
          pendingAgentCalls: isStreaming ? session.pendingAgentCalls : const [],
        );
        if (hasLiveReasoning) {
          return _LiveReplyText(
            key: ValueKey(('live-reply', message.id)),
            builder: buildBubble,
          );
        }
        return buildBubble('');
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
    ref.read(chatSessionProvider.notifier).switchBranch(chatId, branchId);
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

/// Rebuilds only the actively streaming reply as text arrives, so a long
/// conversation is not rebuilt on every token. Updates are coalesced to keep
/// the text redraw smooth and cheap.
class _LiveReplyText extends ConsumerStatefulWidget {
  const _LiveReplyText({super.key, required this.builder});

  final Widget Function(String text) builder;

  @override
  ConsumerState<_LiveReplyText> createState() => _LiveReplyTextState();
}

class _LiveReplyTextState extends ConsumerState<_LiveReplyText> {
  static const _minInterval = Duration(milliseconds: 40);
  late final ValueNotifier<String> _text;
  Timer? _timer;
  DateTime _last = DateTime.fromMillisecondsSinceEpoch(0);

  @override
  void initState() {
    super.initState();
    _text = ValueNotifier<String>(ref.read(chatSessionProvider).streamText);
  }

  @override
  void dispose() {
    _timer?.cancel();
    _text.dispose();
    super.dispose();
  }

  void _push(String value) {
    final now = DateTime.now();
    if (now.difference(_last) >= _minInterval) {
      _last = now;
      _text.value = value;
      return;
    }
    _timer?.cancel();
    _timer = Timer(_minInterval, () {
      _last = DateTime.now();
      _text.value = value;
    });
  }

  @override
  Widget build(BuildContext context) {
    ref.listen(
      chatSessionProvider.select((state) => state.streamText),
      (_, next) => _push(next),
    );
    return ValueListenableBuilder<String>(
      valueListenable: _text,
      builder: (context, value, _) => widget.builder(value),
    );
  }
}
