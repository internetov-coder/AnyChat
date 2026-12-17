import 'package:flutter/material.dart';
import 'package:flutter_markdown/flutter_markdown.dart';
import 'package:markdown/markdown.dart' as md;
import 'package:url_launcher/url_launcher.dart';

import '../../../../l10n/app_localizations.dart';
import 'chat_generative_blocks.dart';
import 'chat_latex.dart';
import 'code_block.dart';

class ChatMarkdown extends StatefulWidget {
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
  State<ChatMarkdown> createState() => _ChatMarkdownState();
}

class _ChatMarkdownState extends State<ChatMarkdown> {
  static const _blockSpacing = 13.0;
  static final _boundary = RegExp(r'\n(?:[ \t]*\n)+|\n(?=[1-9]\d{0,8}\. )');
  static final _orderedStart = RegExp(r'^<ol start="(\d+)">\n');
  static final _orderedEnd = RegExp(
    r'<ol(?: start="(\d+)")?>\n(.*?)</ol>\n$',
    dotAll: true,
  );
  static final _listItem = RegExp(r'<li(?:\s|>)');
  static final _nestedList = RegExp(r'<[ou]l(?:\s|>)');

  final _stable = <String>[];
  final _generative = GenerativeBlockCache();
  final _formulas = <(bool, String, TextStyle?), Widget>{};
  static const _blockSyntaxes = [DisplayLatexSyntax(), GenerativeFenceSyntax()];
  int _offset = 0;
  int _retryAt = 1250;

  @override
  void initState() {
    super.initState();
    _appendStableBlock();
  }

  @override
  void didUpdateWidget(covariant ChatMarkdown oldWidget) {
    super.didUpdateWidget(oldWidget);
    if ((!widget.streaming && !generativeOpening.hasMatch(widget.content)) ||
        !widget.content.startsWith(oldWidget.content)) {
      _stable.clear();
      _offset = 0;
      _retryAt = 1250;
    }
    _appendStableBlock();
  }

  static String _html(String source) => md.markdownToHtml(
    source,
    extensionSet: md.ExtensionSet.gitHubFlavored,
    encodeHtml: false,
    blockSyntaxes: _blockSyntaxes,
    inlineSyntaxes: [InlineLatexSyntax()],
  );

  static bool _sameOrderedList(String whole, String head, String tail) {
    final left = _orderedEnd.firstMatch(head);
    final right = _orderedStart.firstMatch(tail);
    if (left == null || right == null) return false;
    final items = left.group(2)!;
    if (_nestedList.hasMatch(items)) return false;
    final next =
        (int.tryParse(left.group(1) ?? '') ?? 1) +
        _listItem.allMatches(items).length;
    return next.toString() == right.group(1) &&
        whole ==
            head.substring(0, head.length - '</ol>\n'.length) +
                tail.substring(right.end);
  }

  void _appendStableBlock() {
    if (!widget.streaming || widget.content.length < _retryAt) return;
    final tail = widget.content.substring(_offset);
    final cut = _boundary
        .allMatches(tail)
        .map((match) => match.end)
        .where((end) => end >= 500 && end <= tail.length - 380)
        .lastOrNull;
    _retryAt = widget.content.length + 550;
    if (cut == null) return;

    // Cache completed widgets only if the Markdown parser preserves the
    // structure and list numbering across the split.
    final head = tail.substring(0, cut);
    final rest = tail.substring(cut);
    // Promote a whole interactive widget with its existing parent rather than
    // moving an already visible block to a different Markdown fragment.
    if (generativeOpening.hasMatch(rest)) return;
    final headHtml = _html(head);
    final restHtml = _html(rest);
    if (headHtml.isEmpty || restHtml.isEmpty) return;
    final whole = _html(tail);
    if (whole != headHtml + restHtml &&
        !_sameOrderedList(whole, headHtml, restHtml)) {
      return;
    }
    _stable.add(head);
    _offset += cut;
  }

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
    final bulletStyle = text.bodyMedium?.copyWith(color: colors.primary);
    final bulletWidth =
        MediaQuery.textScalerOf(context).scale(bulletStyle?.fontSize ?? 14) *
        2.25;
    final sheet = MarkdownStyleSheet.fromTheme(theme).copyWith(
      p: paragraph,
      blockSpacing: _blockSpacing,
      h1: heading(text.headlineSmall),
      h2: heading(text.titleLarge),
      h3: heading(text.titleMedium),
      h4: heading(text.titleSmall),
      h5: heading(text.bodyLarge),
      h6: heading(text.bodyMedium),
      h1Padding: const EdgeInsets.only(top: 9, bottom: 2),
      h2Padding: const EdgeInsets.only(top: 8, bottom: 2),
      h3Padding: const EdgeInsets.only(top: 6, bottom: 2),
      listIndent: bulletWidth.clamp(23, 46),
      listBullet: bulletStyle,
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
      codeblockDecoration: const BoxDecoration(),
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
      tableCellsDecoration: BoxDecoration(color: colors.surfaceContainerLow),
      tableBorder: TableBorder(
        top: table,
        bottom: table,
        left: table,
        right: table,
        horizontalInside: table,
        verticalInside: table,
        borderRadius: BorderRadius.circular(14),
      ),
    );
    Widget block(String data, {required Key key, required bool streaming}) =>
        _ChatMarkdownBody(
          key: key,
          data: streaming ? data : '$data\n',
          blockSyntaxes: _blockSyntaxes,
          inlineSyntaxes: [InlineLatexSyntax()],
          listItemCrossAxisAlignment: MarkdownListItemCrossAxisAlignment.start,
          onTapLink: (_, href, _) => _tapLink(context, href),
          bulletBuilder: (bullet) {
            final ordered = bullet.style == BulletStyle.orderedList;
            return Align(
              alignment: ordered
                  ? AlignmentDirectional.centerEnd
                  : Alignment.center,
              child: FittedBox(
                fit: BoxFit.scaleDown,
                child: Text(
                  ordered ? '${bullet.index + 1}.' : '•',
                  style: bulletStyle,
                ),
              ),
            );
          },
          builders: {
            chatInlineMath: LatexBuilder(
              display: false,
              streaming: streaming,
              cache: _formulas,
            ),
            chatDisplayMath: LatexBuilder(
              display: true,
              streaming: streaming,
              cache: _formulas,
            ),
            'pre': CodeBlockBuilder(
              generative: _generative,
              streaming: streaming,
              renderCharts: widget.renderCharts,
            ),
          },
          styleSheet: sheet,
        );
    return SelectionArea(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        mainAxisSize: MainAxisSize.min,
        spacing: _blockSpacing,
        children: [
          for (final (index, data) in _stable.indexed)
            block(data, key: ValueKey(index), streaming: false),
          block(
            widget.content.substring(_offset),
            key: ValueKey(_stable.length),
            streaming: widget.streaming,
          ),
        ],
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
        widget.onPdfCitation?.call(uri.path, page);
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

class _ChatMarkdownBody extends MarkdownBody {
  const _ChatMarkdownBody({
    super.key,
    required super.data,
    super.blockSyntaxes,
    super.inlineSyntaxes,
    super.listItemCrossAxisAlignment,
    super.onTapLink,
    super.bulletBuilder,
    super.builders,
    super.styleSheet,
  }) : super(fitContent: false);

  @override
  Widget build(BuildContext context, List<Widget>? children) => Column(
    mainAxisSize: MainAxisSize.min,
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: children ?? const [],
  );
}
