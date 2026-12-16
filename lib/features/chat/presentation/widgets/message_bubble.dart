import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_markdown/flutter_markdown.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../../../core/errors/api_error.dart';
import '../../../../core/errors/error_localizer.dart';
import '../../../../core/theme/anychat_mark.dart';
import '../../../../l10n/app_localizations.dart';
import '../../../agent/domain/agent_models.dart';
import '../../../agent/domain/agent_result.dart';
import '../../../agent/presentation/agent_result_card.dart';
import '../../domain/agent_tool_turn.dart';
import '../../domain/models.dart';
import '../../data/chat_media.dart';
import 'attachment_view.dart';
import 'chat_error.dart';
import 'chat_timeline.dart';
import 'code_block.dart';
import 'reasoning_panel.dart';

/// Compact `‹ 2/2 ›` switcher between regenerations of the same message.
typedef BranchPager = ({
  int current,
  int total,
  VoidCallback? onPrev,
  VoidCallback? onNext,
});

class MessageBubble extends StatelessWidget {
  const MessageBubble({
    super.key,
    required this.message,
    this.requestError,
    required this.streamingText,
    this.streamingReasoning,
    this.liveReasoning,
    this.reasoningTokens,
    required this.isStreaming,
    required this.isLast,
    required this.showRegenerate,
    this.onEdit,
    this.onBranch,
    this.onRegenerate,
    this.branchPager,
    this.agentSteps = const [],
    this.pendingAgentCalls = const [],
    this.isAgentReply = false,
    this.actionsEnabled = true,
    this.awaitingReply = false,
    this.onPdfCitation,
  });

  final Message message;
  final ApiError? requestError;
  final String streamingText;
  final String? streamingReasoning;
  final ValueListenable<String>? liveReasoning;
  final int? reasoningTokens;
  final bool isStreaming;
  final bool isLast;
  final bool showRegenerate;
  final VoidCallback? onEdit;
  final VoidCallback? onBranch;
  final VoidCallback? onRegenerate;
  final BranchPager? branchPager;
  final List<Message> agentSteps;
  final List<AgentCall> pendingAgentCalls;
  final bool isAgentReply;
  final bool actionsEnabled;
  final bool awaitingReply;
  final void Function(String hash, int page)? onPdfCitation;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final isUser = message.role == 'user';
    final storedError = message.errorType;
    final error = isStreaming
        ? null
        : requestError ??
              (storedError == null
                  ? null
                  : ApiError.fromStored(
                      storedError,
                      details: message.errorDetails,
                    ));
    final generating = isStreaming && error == null;
    final text = generating || requestError != null
        ? streamingText
        : message.content;
    final reasoning = (streamingReasoning ?? message.reasoningText ?? '')
        .trim();
    final tokens = isStreaming
        ? reasoningTokens
        : reasoningTokens ?? message.reasoningTokens;
    final showReasoning =
        !isUser && (reasoning.isNotEmpty || (tokens ?? 0) > 0);
    final pending = generating || (awaitingReply && error == null);
    final agentThinking =
        isAgentReply &&
        pending &&
        text.trim().isEmpty &&
        pendingAgentCalls.isEmpty;
    final showCopy = !generating && text.trim().isNotEmpty;
    final showBranch = onBranch != null && (isLast || branchPager != null);
    final hasActions =
        showCopy ||
        onEdit != null ||
        showBranch ||
        branchPager != null ||
        (onRegenerate != null && error == null);

    final generatingStyle = theme.textTheme.bodyMedium?.copyWith(
      fontStyle: FontStyle.italic,
      color: scheme.onSurfaceVariant,
    );

    final content = <Widget>[
      if (message.attachments.isNotEmpty)
        Padding(
          padding: const EdgeInsets.only(bottom: 6),
          child: Wrap(
            spacing: 6,
            runSpacing: 6,
            children: <Widget>[
              for (final attachment in message.attachments)
                AttachmentPreview(attachment: attachment),
            ],
          ),
        ),
      for (final step in agentSteps) ..._buildAgentStep(context, step),
      ?_reasoningSection(
        text: reasoning,
        isThinking:
            generating && text.trim().isEmpty && pendingAgentCalls.isEmpty,
        agentThinking: agentThinking,
        tokens: tokens,
      ),
      if (pendingAgentCalls.isNotEmpty) ...[
        if (text.isNotEmpty)
          Padding(
            padding: const EdgeInsets.only(bottom: 6),
            child: _MessageBody(
              content: text,
              isUser: false,
              onPdfCitation: onPdfCitation,
            ),
          ),
        for (final call in pendingAgentCalls)
          AgentResultCard(call: call, inline: true),
      ],
      if (pending &&
          text.isEmpty &&
          !showReasoning &&
          !agentThinking &&
          pendingAgentCalls.isEmpty)
        Text(l10n.generating, style: generatingStyle)
      else if (text.isNotEmpty && pendingAgentCalls.isEmpty)
        _MessageBody(
          content: text,
          isUser: isUser,
          streaming: generating,
          onPdfCitation: onPdfCitation,
        )
      else if (!pending &&
          error == null &&
          !isUser &&
          !showReasoning &&
          agentSteps.isEmpty)
        Text(l10n.emptyReply, style: generatingStyle),
      if (!isUser)
        AnimatedSize(
          duration: chatMotionDuration(context),
          curve: Curves.easeOutCubic,
          alignment: Alignment.topLeft,
          child: AnimatedSwitcher(
            duration: chatMotionDuration(context),
            child: error == null
                ? const SizedBox.shrink()
                : ChatErrorCard(
                    message: localizeApiError(l10n, error),
                    showRetry: showRegenerate,
                    onRetry: onRegenerate,
                  ),
          ),
        ),
    ];

    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 5),
      child: LayoutBuilder(
        builder: (context, constraints) => Align(
          alignment: isUser ? Alignment.centerRight : Alignment.centerLeft,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: isUser
                ? CrossAxisAlignment.end
                : CrossAxisAlignment.start,
            children: <Widget>[
              if (!isUser)
                Padding(
                  padding: const EdgeInsets.only(bottom: 8),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: <Widget>[
                      const AnyChatMark(size: 20),
                      const SizedBox(width: 6),
                      Text(l10n.appTitle, style: theme.textTheme.titleSmall),
                    ],
                  ),
                ),
              Container(
                constraints: BoxConstraints(
                  maxWidth: constraints.maxWidth * (isUser ? 0.86 : 1),
                ),
                padding: isUser
                    ? const EdgeInsets.symmetric(horizontal: 12, vertical: 8)
                    : const EdgeInsetsDirectional.only(start: 2, end: 2),
                decoration: isUser
                    ? BoxDecoration(
                        color: scheme.primaryContainer,
                        borderRadius: const BorderRadius.only(
                          topLeft: Radius.circular(22),
                          topRight: Radius.circular(22),
                          bottomLeft: Radius.circular(22),
                          bottomRight: Radius.circular(6),
                        ),
                      )
                    : null,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  mainAxisSize: MainAxisSize.min,
                  children: content,
                ),
              ),
              if (hasActions)
                Padding(
                  padding: const EdgeInsets.only(top: 2),
                  child: Wrap(
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: <Widget>[
                      if (branchPager != null)
                        _BranchPager(pager: branchPager!),
                      if (showCopy)
                        _MessageAction(
                          onPressed: () => _copyContent(context, text),
                          tooltip: l10n.copy,
                          icon: Icons.content_copy_rounded,
                        ),
                      if (showCopy &&
                          !isUser &&
                          defaultTargetPlatform == TargetPlatform.android)
                        PopupMenuButton<bool>(
                          tooltip: l10n.chatReadAloud,
                          icon: const Icon(Icons.volume_up_outlined, size: 18),
                          onSelected: (read) async {
                            try {
                              if (read) {
                                await ChatMedia.speak(
                                  text,
                                  Localizations.localeOf(context)
                                      .toLanguageTag(),
                                );
                              } else {
                                await ChatMedia.stopSpeaking();
                              }
                            } catch (_) {
                              if (context.mounted) {
                                ScaffoldMessenger.of(context).showSnackBar(
                                  SnackBar(
                                    content: Text(l10n.chatSpeechUnavailable),
                                  ),
                                );
                              }
                            }
                          },
                          itemBuilder: (_) => [
                            PopupMenuItem(
                              value: true,
                              child: Text(l10n.chatReadAloud),
                            ),
                            PopupMenuItem(
                              value: false,
                              child: Text(l10n.chatStopReading),
                            ),
                          ],
                        ),
                      if (onEdit != null)
                        _MessageAction(
                          onPressed: actionsEnabled ? onEdit : null,
                          tooltip: l10n.editMessage,
                          icon: Icons.edit_outlined,
                        ),
                      if (showBranch)
                        _MessageAction(
                          onPressed: actionsEnabled ? onBranch : null,
                          tooltip: l10n.branchFromHere,
                          icon: Icons.account_tree_outlined,
                        ),
                      if (onRegenerate != null && error == null)
                        _MessageAction(
                          onPressed: actionsEnabled ? onRegenerate : null,
                          tooltip: l10n.regenerate,
                          icon: Icons.refresh_rounded,
                        ),
                    ],
                  ),
                ),
            ],
          ),
        ),
      ),
    );
  }

  Widget? _reasoningSection({
    required String text,
    required bool isThinking,
    required bool agentThinking,
    required int? tokens,
  }) {
    Widget? build(String current) {
      if (current.isNotEmpty || (tokens ?? 0) > 0) {
        return MessageReasoning(
          key: PageStorageKey(('reasoning', message.id)),
          isThinking: isThinking,
          tokens: tokens,
          text: current,
        );
      }
      if (pendingAgentCalls.isNotEmpty) {
        return MessageReasoning(
          key: PageStorageKey(('reasoning', message.id)),
          tokens: tokens,
          text: '',
        );
      }
      if (agentThinking) return AgentThinkingStatus(tokens: tokens);
      return null;
    }

    final live = liveReasoning;
    if (live == null) return build(text);
    return ValueListenableBuilder<String>(
      valueListenable: live,
      builder: (context, value, _) {
        final current = value.trim().isNotEmpty ? value.trim() : text;
        return build(current) ?? const SizedBox.shrink();
      },
    );
  }

  List<Widget> _buildAgentStep(BuildContext context, Message step) {
    final native = AgentToolTurn.decode(step);
    final result = native?.result ?? AgentResult.decode(step.content);
    if (native == null && result == null) return const [];
    final text = native?.assistant?.content.trim() ?? '';
    return [
      if (native == null
          ? result?.continuesBatch != true
          : native.assistant != null)
        MessageReasoning(
          key: PageStorageKey(('step', step.id)),
          text: step.reasoningText?.trim() ?? '',
          tokens: step.reasoningTokens,
        ),
      if (text.isNotEmpty)
        Padding(
          padding: const EdgeInsets.only(bottom: 6),
          child: _MessageBody(
            content: text,
            isUser: false,
            onPdfCitation: onPdfCitation,
          ),
        ),
      if (result != null)
        AgentResultCard(
          key: PageStorageKey(('tool', step.id)),
          call: result.call,
          result: result,
          inline: true,
        )
      else
        ListTile(
          leading: const Icon(Icons.error_outline_rounded),
          title: Text(native!.call.name),
          subtitle: Text(AppLocalizations.of(context).agentOperationFailed),
        ),
    ];
  }

  Future<void> _copyContent(BuildContext context, String content) async {
    await Clipboard.setData(ClipboardData(text: content));
    if (!context.mounted) return;
    final l10n = AppLocalizations.of(context);
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(l10n.copied),
        duration: const Duration(seconds: 1),
      ),
    );
  }
}

class AgentThinkingStatus extends StatelessWidget {
  const AgentThinkingStatus({super.key, this.tokens});

  final int? tokens;

  @override
  Widget build(BuildContext context) => Semantics(
    liveRegion: true,
    child: ReasoningPanel(isThinking: true, tokens: tokens),
  );
}

class MessageReasoning extends StatelessWidget {
  const MessageReasoning({
    super.key,
    this.isThinking = false,
    required this.text,
    this.tokens,
  });

  final bool isThinking;
  final String text;
  final int? tokens;

  @override
  Widget build(BuildContext context) => ReasoningPanel(
    isThinking: isThinking,
    tokens: tokens,
    body: text.isEmpty ? null : _MessageBody(content: text, isUser: false),
  );
}

class _BranchPager extends StatelessWidget {
  const _BranchPager({required this.pager});

  final BranchPager pager;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final l10n = AppLocalizations.of(context);
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        _MessageAction(
          tooltip: l10n.previousVariant,
          icon: Icons.chevron_left_rounded,
          onPressed: pager.onPrev,
        ),
        Text(
          '${pager.current}/${pager.total}',
          style: theme.textTheme.labelSmall?.copyWith(
            color: theme.colorScheme.onSurfaceVariant,
            fontFeatures: const [FontFeature.tabularFigures()],
          ),
        ),
        _MessageAction(
          tooltip: l10n.nextVariant,
          icon: Icons.chevron_right_rounded,
          onPressed: pager.onNext,
        ),
      ],
    );
  }
}

class _MessageAction extends StatelessWidget {
  const _MessageAction({
    required this.tooltip,
    required this.icon,
    required this.onPressed,
  });

  final String tooltip;
  final IconData icon;
  final VoidCallback? onPressed;

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    return IconButton(
      tooltip: tooltip,
      onPressed: onPressed,
      style: IconButton.styleFrom(
        minimumSize: const Size.square(44),
        padding: EdgeInsets.zero,
        iconSize: 16,
        foregroundColor: colors.onSurfaceVariant,
        disabledForegroundColor: colors.onSurface.withValues(alpha: .32),
        tapTargetSize: MaterialTapTargetSize.shrinkWrap,
        visualDensity: VisualDensity.standard,
      ),
      icon: Icon(icon),
    );
  }
}

class _MessageBody extends StatelessWidget {
  const _MessageBody({
    required this.content,
    required this.isUser,
    this.streaming = false,
    this.onPdfCitation,
  });

  final String content;
  final bool isUser;
  final bool streaming;
  final void Function(String hash, int page)? onPdfCitation;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final bodyStyle = theme.textTheme.bodyMedium?.copyWith(height: 1.55);
    if (isUser) {
      return SelectableText(
        content,
        style: bodyStyle?.copyWith(color: theme.colorScheme.onPrimaryContainer),
      );
    }
    final data = streaming ? '$content▌' : content;
    return SelectionArea(
      child: MarkdownBody(
        data: data,
        onTapLink: (String text, String? href, String title) {
          final uri = Uri.tryParse(href ?? '');
          if (uri?.scheme == 'anychat-pdf') {
            final hash = uri!.path;
            final page = int.tryParse(uri.fragment);
            if (RegExp(r'^[a-f0-9]{64}$').hasMatch(hash) &&
                page != null &&
                page >= 1 &&
                page <= 120) {
              onPdfCitation?.call(hash, page);
            }
          } else {
            _openLink(context, href);
          }
        },
        builders: <String, MarkdownElementBuilder>{'pre': CodeBlockBuilder()},
        styleSheet: MarkdownStyleSheet.fromTheme(theme).copyWith(
          p: bodyStyle,
          blockSpacing: 12,
          a: TextStyle(
            color: scheme.primary,
            decoration: TextDecoration.underline,
          ),
          code: theme.textTheme.bodySmall?.copyWith(
            fontFamily: 'monospace',
            backgroundColor: scheme.surfaceContainerHighest,
          ),
          codeblockDecoration: BoxDecoration(
            color: scheme.surfaceContainerHigh,
            borderRadius: BorderRadius.circular(16),
          ),
          blockquotePadding: const EdgeInsets.symmetric(
            horizontal: 14,
            vertical: 10,
          ),
          blockquoteDecoration: BoxDecoration(
            color: scheme.secondaryContainer.withValues(alpha: 0.45),
            borderRadius: BorderRadius.circular(12),
          ),
        ),
      ),
    );
  }

  static Future<void> _openLink(BuildContext context, String? href) async {
    if (href == null || href.isEmpty) return;
    final uri = Uri.tryParse(href);
    if (uri == null ||
        !{'http', 'https'}.contains(uri.scheme) ||
        uri.host.isEmpty) {
      return;
    }
    var opened = false;
    try {
      opened = await launchUrl(uri, mode: LaunchMode.externalApplication);
    } catch (_) {
      // Some Android builds throw when there is no app for the URL.
    }
    if (!opened && context.mounted) {
      final l10n = AppLocalizations.of(context);
      ScaffoldMessenger.of(context)
          .showSnackBar(SnackBar(content: Text(l10n.errUnknown(href))));
    }
  }
}
