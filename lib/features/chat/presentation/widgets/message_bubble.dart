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
  });

  final Message message;
  final ApiError? requestError;
  final String streamingText;
  final String? streamingReasoning;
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
    final agentThinking =
        isAgentReply &&
        generating &&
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
      if (agentThinking)
        AgentThinkingStatus(tokens: tokens)
      else if (showReasoning || pendingAgentCalls.isNotEmpty)
        MessageReasoning(
          key: PageStorageKey(('reasoning', message.id)),
          isThinking:
              generating && text.trim().isEmpty && pendingAgentCalls.isEmpty,
          tokens: tokens,
          text: reasoning,
        ),
      if (pendingAgentCalls.isNotEmpty) ...[
        if (text.isNotEmpty)
          Padding(
            padding: const EdgeInsets.only(bottom: 6),
            child: _MessageBody(content: text, isUser: false),
          ),
        for (final call in pendingAgentCalls)
          AgentResultCard(call: call, inline: true),
      ],
      if (generating &&
          text.isEmpty &&
          !showReasoning &&
          !agentThinking &&
          pendingAgentCalls.isEmpty)
        Text(l10n.generating, style: generatingStyle)
      else if (text.isNotEmpty && pendingAgentCalls.isEmpty)
        _MessageBody(content: text, isUser: isUser, streaming: generating)
      else if (!generating &&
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
                      if (onEdit != null)
                        _MessageAction(
                          onPressed: onEdit,
                          tooltip: l10n.editMessage,
                          icon: Icons.edit_outlined,
                        ),
                      if (showBranch)
                        _MessageAction(
                          onPressed: onBranch,
                          tooltip: l10n.branchFromHere,
                          icon: Icons.account_tree_outlined,
                        ),
                      if (onRegenerate != null && error == null)
                        _MessageAction(
                          onPressed: onRegenerate,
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
          child: _MessageBody(content: text, isUser: false),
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
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final reduceMotion = MediaQuery.disableAnimationsOf(context);
    return Padding(
      padding: const EdgeInsets.only(bottom: 8),
      child: Semantics(
        liveRegion: true,
        child: Material(
          color: colors.tertiaryContainer,
          borderRadius: BorderRadius.circular(18),
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                Icon(
                  Icons.psychology_outlined,
                  size: 20,
                  color: colors.onTertiaryContainer,
                ),
                const SizedBox(width: 8),
                Flexible(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        AppLocalizations.of(context).reasoningInProgress,
                        style: theme.textTheme.labelLarge?.copyWith(
                          color: colors.onTertiaryContainer,
                        ),
                      ),
                      if (tokens case final count? when count > 0)
                        Text(
                          AppLocalizations.of(context)
                              .reasoningTokenCount(count),
                          style: theme.textTheme.labelSmall?.copyWith(
                            color: colors.onTertiaryContainer,
                          ),
                        ),
                    ],
                  ),
                ),
                if (!reduceMotion) ...[
                  const SizedBox(width: 12),
                  SizedBox.square(
                    dimension: 18,
                    child: CircularProgressIndicator(
                      strokeWidth: 2.5,
                      color: colors.onTertiaryContainer,
                    ),
                  ),
                ],
              ],
            ),
          ),
        ),
      ),
    );
  }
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
  });

  final String content;
  final bool isUser;
  final bool streaming;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final bodyStyle = theme.textTheme.bodyMedium?.copyWith(height: 1.45);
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
        onTapLink: (String text, String? href, String title) =>
            _openLink(context, href),
        builders: <String, MarkdownElementBuilder>{'pre': CodeBlockBuilder()},
        styleSheet: MarkdownStyleSheet.fromTheme(theme).copyWith(
          p: bodyStyle,
          blockSpacing: 10,
          a: TextStyle(
            color: theme.colorScheme.primary,
            decoration: TextDecoration.underline,
          ),
          code: theme.textTheme.bodySmall?.copyWith(
            fontFamily: 'monospace',
            backgroundColor: theme.colorScheme.surfaceContainerHighest,
          ),
          codeblockDecoration: BoxDecoration(
            color: theme.colorScheme.surfaceContainerHigh,
            borderRadius: BorderRadius.circular(16),
          ),
          blockquoteDecoration: BoxDecoration(
            color: theme.colorScheme.surfaceContainerHigh,
            border: Border(
              left: BorderSide(color: theme.colorScheme.outline, width: 3),
            ),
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
