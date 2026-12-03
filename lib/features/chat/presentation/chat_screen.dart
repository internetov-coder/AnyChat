import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../app_providers.dart';
import '../../../core/widgets/text_entry_dialog.dart';
import '../../../core/errors/error_localizer.dart';
import '../../../core/widgets/screen_notice.dart';
import '../../../core/storage/token_estimator.dart';
import '../../../l10n/app_localizations.dart';
import '../../home/chat_drawer.dart';
import '../../settings/app_settings.dart';
import '../../settings/state/settings_controller.dart';
import '../domain/answer_variants.dart';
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

  @override
  void didUpdateWidget(covariant ChatScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.chatId == widget.chatId) return;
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

  Future<bool> _send(
    String text,
    List<ChatAttachment> attachments,
    VoidCallback onAccepted,
  ) async {
    final session = ref.read(chatSessionProvider.notifier);
    final chatId = widget.chatId;
    if (chatId != null) {
      return session.send(
        chatId,
        text,
        attachments: attachments,
        onAccepted: onAccepted,
      );
    }
    final shell = ref.read(currentChatProvider.notifier);
    final repo = ref.read(chatRepositoryProvider);
    final composerKey = _composerKey;
    final l10n = AppLocalizations.of(context);
    final created = await repo.createChat(title: l10n.newChat);
    var saved = false;
    try {
      return await session.send(
        created.chatId,
        text,
        attachments: attachments,
        onAccepted: () {
          saved = true;
          if (!mounted ||
              _composerKey != composerKey ||
              ref.read(currentChatProvider).value != null) {
            return;
          }
          onAccepted();
          _firstSendChatId = created.chatId;
          shell.open(created.chatId);
        },
      );
    } finally {
      if (!saved) await repo.deleteChat(created.chatId);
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
        .editMessage(chatId, message.id, edited);
  }

  Future<void> _branchFrom(int chatId, Message message) async {
    await ref.read(chatSessionProvider.notifier).branchFrom(chatId, message.id);
  }

  Future<void> _startNewChat() async {
    final l10n = AppLocalizations.of(context);
    await ref.read(currentChatProvider.notifier).startNewChat(l10n.newChat);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final chatId = widget.chatId;
    final session = ref.watch(chatSessionProvider);
    ref.listen(chatSessionProvider, (previous, next) {
      if (!next.hasFailure || next.failedMessageId != null) return;
      if (identical(previous?.lastError, next.lastError) &&
          previous?.lastIssue == next.lastIssue) {
        return;
      }
      final issue = next.lastIssue;
      showChatError(
        context,
        issue != null
            ? _issueMessage(l10n, issue)
            : localizeApiError(l10n, next.lastError!),
      );
    });

    final keyboardVisible = MediaQuery.viewInsetsOf(context).bottom > 0;
    final chatAsync = chatId == null
        ? null
        : ref.watch(chatByIdProvider(chatId));
    final messagesAsync = chatId == null
        ? null
        : ref.watch(chatMessagesProvider(chatId));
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
    final messages = branchId == null
        ? const <Message>[]
        : (messagesAsync?.value ?? const <Message>[])
              .where((message) => message.branchId == branchId)
              .toList();
    final settings =
        ref.watch(settingsControllerProvider).value ?? const AppSettings();
    final chatPrompt = chat?.systemPrompt;
    final systemPrompt = (chatPrompt != null && chatPrompt.trim().isNotEmpty)
        ? chatPrompt
        : settings.systemPrompt;
    final usage = computeContextUsage(settings, messages, systemPrompt);
    final busy = session.isStreaming || session.busy;

    final Widget conversation;
    if (chatAsync?.error != null || messagesAsync?.error != null) {
      final error = chatAsync?.error ?? messagesAsync?.error;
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
                if (messagesAsync?.error != null) {
                  ref.invalidate(chatMessagesProvider(chatId));
                }
              },
              child: Text(l10n.retry),
            ),
          ),
        ),
      );
    } else if (chatId != null &&
        _firstSendChatId != chatId &&
        (chat == null || messagesAsync?.hasValue != true)) {
      conversation = const Center(
        key: ValueKey('chat-loading'),
        child: CircularProgressIndicator(),
      );
    } else if (chat == null || messages.isEmpty) {
      conversation = ChatWelcome(
        key: const ValueKey('chat-welcome'),
        onPrompt: chatId == null && !keyboardVisible ? _insertPrompt : null,
      );
    } else {
      conversation = _buildTimeline(
        chat,
        messages,
        messagesAsync!.value!,
        branches,
        session,
      );
    }

    return Scaffold(
      appBar: ChatHeader(
        title: chat?.title,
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
                ChatComposer(
                  key: _composerKey,
                  controller: _draft,
                  focusNode: _focus,
                  keyboardVisible: keyboardVisible,
                  isBusy: busy || chatId != null && chat == null,
                  canStop: session.isStreaming || session.cancellable,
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
    List<Message> allMessages,
    List<Branch> branches,
    ChatSessionState session,
  ) {
    final branchId = chat.activeBranchId;
    final replyVariants = answerVariants(
      branches: branches,
      messages: allMessages,
      activeBranchId: branchId,
    );

    Message? anchor;
    if (replyVariants.isEmpty && branches.length > 1) {
      search:
      for (final sibling in branches) {
        if (sibling.id == branchId) continue;
        final other = allMessages
            .where((Message m) => m.branchId == sibling.id)
            .toList();
        final n = messages.length < other.length
            ? messages.length
            : other.length;
        for (var i = 0; i < n; i++) {
          if (messages[i].role != other[i].role ||
              messages[i].content != other[i].content) {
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
      key: ValueKey((chat.id, branchId)),
      messages: messages,
      animateInitialMessages: animateInitialMessages,
      itemBuilder: (message, index) {
        final isLast = index == 0;
        final isAssistant = message.role == 'assistant';
        final isStreaming =
            session.isStreaming && session.streamingMessageId == message.id;
        final variants =
            replyVariants[message.id] ??
            (message.id == anchorId
                ? branches.map((branch) => branch.id).toList()
                : null);
        final actionsEnabled = !session.isStreaming && !session.busy;
        final canRegenerate = isAssistant && (isLast || variants != null);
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
        return MessageBubble(
          message: message,
          requestError: session.failedMessageId == message.id
              ? session.lastError
              : null,
          streamingText: session.streamText,
          streamingReasoning: hasLiveReasoning ? session.streamReasoning : null,
          reasoningTokens: hasLiveReasoning ? session.reasoningTokens : null,
          isStreaming: isStreaming,
          isLast: isLast,
          showRegenerate: canRegenerate,
          onEdit: actionsEnabled && message.role == 'user'
              ? () => _editMessage(chat.id, message)
              : null,
          onBranch: actionsEnabled ? () => _branchFrom(chat.id, message) : null,
          onRegenerate: actionsEnabled && canRegenerate
              ? () => ref
                    .read(chatSessionProvider.notifier)
                    .regenerate(chat.id, targetMessageId: message.id)
              : null,
          branchPager: branchPager,
        );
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
    };
  }
}
