import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_markdown/flutter_markdown.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../../../core/errors/api_error.dart';
import '../../../../core/errors/error_localizer.dart';
import '../../domain/models.dart';
import '../../../../l10n/app_localizations.dart';
import 'attachment_view.dart';
import 'code_block.dart';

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
    required this.streamingText,
    required this.isStreaming,
    required this.isLast,
    required this.showRegenerate,
    this.onEdit,
    this.onBranch,
    this.onRegenerate,
    this.branchPager,
  });

  final Message message;
  final String streamingText;
  final bool isStreaming;
  final bool isLast;
  final bool showRegenerate;
  final VoidCallback? onEdit;
  final VoidCallback? onBranch;
  final VoidCallback? onRegenerate;
  final BranchPager? branchPager;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final isUser = message.role == 'user';
    final text = isStreaming ? streamingText : message.content;
    final storedError = message.errorType;
    final error = storedError == null
        ? null
        : ApiError.fromStored(storedError, details: message.errorDetails);

    final showCopy = !isStreaming && message.content.trim().isNotEmpty;
    final showBranch = onBranch != null && (isLast || branchPager != null);
    final hasActions = showCopy ||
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
      if (isStreaming)
        text.isEmpty
            ? Text(l10n.generating, style: generatingStyle)
            : _MessageBody(content: text, isUser: isUser, streaming: true)
      else if (message.content.isNotEmpty)
        _MessageBody(content: message.content, isUser: isUser)
      else if (error == null && !isUser)
        Text(l10n.generating, style: generatingStyle),
      if (error != null) ...<Widget>[
        const SizedBox(height: 6),
        Row(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            Padding(
              padding: const EdgeInsets.only(top: 1),
              child: Icon(
                Icons.error_outline,
                size: 15,
                color: scheme.error,
              ),
            ),
            const SizedBox(width: 6),
            Flexible(
              child: Text(
                localizeApiError(l10n, error),
                style:
                    theme.textTheme.bodySmall?.copyWith(color: scheme.error),
              ),
            ),
          ],
        ),
        if (showRegenerate)
          TextButton.icon(
            onPressed: onRegenerate,
            icon: const Icon(Icons.refresh, size: 16),
            label: Text(l10n.retry),
          ),
      ],
    ];

    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
      child: LayoutBuilder(
        builder: (context, constraints) => Align(
          alignment: isUser ? Alignment.centerRight : Alignment.centerLeft,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment:
                isUser ? CrossAxisAlignment.end : CrossAxisAlignment.start,
            children: <Widget>[
              if (!isUser)
                Padding(
                  padding: const EdgeInsets.only(bottom: 8),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: <Widget>[
                      Icon(
                        Icons.auto_awesome_rounded,
                        size: 16,
                        color: scheme.primary,
                      ),
                      const SizedBox(width: 8),
                      Text(l10n.appTitle, style: theme.textTheme.titleSmall),
                    ],
                  ),
                ),
              Container(
                constraints: BoxConstraints(
                  maxWidth: constraints.maxWidth * (isUser ? 0.86 : 1),
                ),
                padding: isUser
                    ? const EdgeInsets.symmetric(horizontal: 16, vertical: 12)
                    : EdgeInsets.zero,
                decoration: isUser
                    ? BoxDecoration(
                        color: scheme.primaryContainer,
                        borderRadius: const BorderRadius.only(
                          topLeft: Radius.circular(20),
                          topRight: Radius.circular(20),
                          bottomLeft: Radius.circular(20),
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
                  padding: EdgeInsets.only(
                    top: 2,
                    bottom: 2,
                    left: isUser ? 0 : 4,
                    right: isUser ? 4 : 0,
                  ),
                  child: Wrap(
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: <Widget>[
                      if (branchPager != null)
                        _BranchPager(pager: branchPager!),
                      if (showCopy)
                        IconButton(
                          onPressed: () =>
                              _copyContent(context, message.content),
                          tooltip: l10n.copy,
                          iconSize: 18,
                          visualDensity: VisualDensity.compact,
                          color: scheme.onSurfaceVariant,
                          icon: const Icon(Icons.content_copy),
                        ),
                      if (onEdit != null)
                        IconButton(
                          onPressed: onEdit,
                          tooltip: l10n.editMessage,
                          iconSize: 18,
                          visualDensity: VisualDensity.compact,
                          color: scheme.onSurfaceVariant,
                          icon: const Icon(Icons.edit_outlined),
                        ),
                      if (showBranch)
                        IconButton(
                          onPressed: onBranch,
                          tooltip: l10n.branchFromHere,
                          iconSize: 18,
                          visualDensity: VisualDensity.compact,
                          color: scheme.onSurfaceVariant,
                          icon: const Icon(Icons.account_tree_outlined),
                        ),
                      if (onRegenerate != null && error == null)
                        IconButton(
                          onPressed: onRegenerate,
                          tooltip: l10n.regenerate,
                          iconSize: 18,
                          visualDensity: VisualDensity.compact,
                          color: scheme.onSurfaceVariant,
                          icon: const Icon(Icons.refresh),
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

class _BranchPager extends StatelessWidget {
  const _BranchPager({required this.pager});

  final BranchPager pager;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Container(
      height: 30,
      margin: const EdgeInsets.only(right: 4),
      decoration: BoxDecoration(
        border: Border.all(color: scheme.outlineVariant),
        borderRadius: BorderRadius.circular(15),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: <Widget>[
          _arrow(context, Icons.chevron_left, pager.onPrev),
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 1),
            child: Text(
              '${pager.current}/${pager.total}',
              style: Theme.of(context).textTheme.labelMedium?.copyWith(
                    color: scheme.onSurfaceVariant,
                    fontWeight: FontWeight.w600,
                  ),
            ),
          ),
          _arrow(context, Icons.chevron_right, pager.onNext),
        ],
      ),
    );
  }

  Widget _arrow(BuildContext context, IconData icon, VoidCallback? onTap) {
    final scheme = Theme.of(context).colorScheme;
    return InkWell(
      onTap: onTap,
      customBorder: const CircleBorder(),
      child: SizedBox(
        width: 30,
        height: 30,
        child: Icon(
          icon,
          size: 18,
          color: onTap == null ? scheme.outline : scheme.onSurfaceVariant,
        ),
      ),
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
    final bodyStyle = theme.textTheme.bodyLarge?.copyWith(height: 1.5);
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
        builders: <String, MarkdownElementBuilder>{
          'pre': CodeBlockBuilder(),
        },
        styleSheet: MarkdownStyleSheet.fromTheme(theme).copyWith(
          p: bodyStyle,
          code: theme.textTheme.bodySmall?.copyWith(
            fontFamily: 'monospace',
            backgroundColor: theme.colorScheme.surfaceContainerHighest,
          ),
          codeblockDecoration: BoxDecoration(
            color: theme.colorScheme.surfaceContainerHighest,
            borderRadius: BorderRadius.circular(12),
          ),
          blockquoteDecoration: BoxDecoration(
            color: theme.colorScheme.surfaceContainerHigh,
            border: Border(
              left: BorderSide(
                color: theme.colorScheme.outline,
                width: 3,
              ),
            ),
          ),
        ),
      ),
    );
  }

  static Future<void> _openLink(BuildContext context, String? href) async {
    if (href == null || href.isEmpty) return;
    final uri = Uri.tryParse(href);
    if (uri == null || !uri.hasScheme) return;
    final opened = await launchUrl(uri, mode: LaunchMode.externalApplication);
    if (!opened && context.mounted) {
      final l10n = AppLocalizations.of(context);
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(l10n.errUnknown(href))),
      );
    }
  }
}
