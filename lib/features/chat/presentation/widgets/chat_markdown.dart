import 'package:flutter/material.dart';
import 'package:flutter_markdown/flutter_markdown.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../../../l10n/app_localizations.dart';
import 'code_block.dart';

class ChatMarkdown extends StatelessWidget {
  const ChatMarkdown({
    super.key,
    required this.content,
    this.streaming = false,
    this.renderCharts = true,
    this.onPdfCitation,
  });

  final String content;
  final bool streaming;
  final bool renderCharts;
  final void Function(String hash, int page)? onPdfCitation;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final text = theme.textTheme;
    final paragraph = text.bodyLarge?.copyWith(
      color: colors.onSurface,
      height: 1.55,
    );
    TextStyle? heading(TextStyle? role) => role?.copyWith(
      fontWeight: FontWeight.w700,
      height: 1.25,
      color: colors.onSurface,
    );
    final table = BorderSide(color: colors.outlineVariant);
    return SelectionArea(
      child: MarkdownBody(
        data: content,
        fitContent: false,
        listItemCrossAxisAlignment: MarkdownListItemCrossAxisAlignment.start,
        onTapLink: (_, href, _) => _tapLink(context, href),
        builders: {
          'pre': CodeBlockBuilder(
            streaming: streaming,
            renderCharts: renderCharts,
          ),
        },
        styleSheet: MarkdownStyleSheet.fromTheme(theme).copyWith(
          p: paragraph,
          blockSpacing: 13,
          h1: heading(text.headlineSmall),
          h2: heading(text.titleLarge),
          h3: heading(text.titleMedium),
          h4: heading(text.titleSmall),
          h5: heading(text.bodyLarge),
          h6: heading(text.bodyMedium),
          h1Padding: const EdgeInsets.only(top: 9, bottom: 2),
          h2Padding: const EdgeInsets.only(top: 8, bottom: 2),
          h3Padding: const EdgeInsets.only(top: 6, bottom: 2),
          listIndent: 19,
          listBullet: text.bodyMedium?.copyWith(color: colors.primary),
          listBulletPadding: const EdgeInsetsDirectional.only(end: 7)
              .resolve(Directionality.of(context)),
          a: TextStyle(
            color: colors.primary,
            fontWeight: FontWeight.w600,
            decoration: TextDecoration.underline,
            decorationColor: colors.primary,
          ),
          code: text.bodyMedium?.copyWith(
            fontFamily: 'monospace',
            color: colors.onSecondaryContainer,
            backgroundColor: colors.secondaryContainer.withValues(alpha: .75),
          ),
          blockquote: paragraph?.copyWith(color: colors.onSurfaceVariant),
          blockquotePadding: const EdgeInsets.symmetric(
            horizontal: 14,
            vertical: 11,
          ),
          blockquoteDecoration: BoxDecoration(
            color: colors.surfaceContainerHigh,
            borderRadius: BorderRadius.circular(16),
          ),
          horizontalRuleDecoration: BoxDecoration(border: Border(top: table)),
          tableColumnWidth: const IntrinsicColumnWidth(),
          tablePadding: const EdgeInsets.only(bottom: 6),
          tableHead: text.labelLarge?.copyWith(
            color: colors.primary,
            fontWeight: FontWeight.w700,
          ),
          tableBody: text.bodyMedium?.copyWith(
            color: colors.onSurface,
            height: 1.4,
          ),
          tableCellsPadding: const EdgeInsets.symmetric(
            horizontal: 12,
            vertical: 9,
          ),
          tableCellsDecoration: BoxDecoration(
            color: colors.surfaceContainerLow,
          ),
          tableBorder: TableBorder(
            top: table,
            bottom: table,
            left: table,
            right: table,
            horizontalInside: table,
            verticalInside: table,
            borderRadius: BorderRadius.circular(14),
          ),
        ),
      ),
    );
  }

  Future<void> _tapLink(BuildContext context, String? href) async {
    if (href == null || href.isEmpty) return;
    final uri = Uri.tryParse(href);
    if (uri == null) return;
    if (uri.scheme == 'anychat-pdf') {
      final page = int.tryParse(uri.fragment);
      if (RegExp(r'^[a-f0-9]{64}$').hasMatch(uri.path) &&
          page != null &&
          page >= 1 &&
          page <= 120) {
        onPdfCitation?.call(uri.path, page);
      }
      return;
    }
    if (!{'http', 'https'}.contains(uri.scheme) || uri.host.isEmpty) return;
    var opened = false;
    try {
      opened = await launchUrl(uri, mode: LaunchMode.externalApplication);
    } catch (_) {
      // Some Android builds throw when no app can open this URL.
    }
    if (!opened && context.mounted) {
      final l10n = AppLocalizations.of(context);
      ScaffoldMessenger.of(context)
          .showSnackBar(SnackBar(content: Text(l10n.errUnknown(href))));
    }
  }
}
