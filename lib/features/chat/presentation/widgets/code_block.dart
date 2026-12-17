import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_markdown/flutter_markdown.dart';
import 'package:markdown/markdown.dart' as md;

import '../../../../core/widgets/expressive_loader.dart';
import '../../../../l10n/app_localizations.dart';
import '../../domain/chat_chart.dart';
import 'chat_chart_card.dart';

class CodeBlockBuilder extends MarkdownElementBuilder {
  CodeBlockBuilder({this.streaming = false, this.renderCharts = false});

  final bool streaming;
  final bool renderCharts;

  @override
  bool isBlockElement() => true;

  // The Markdown builder needs an inline child to close its text frame.
  // The code card replaces that frame at the end of the block.
  @override
  Widget visitText(md.Text text, TextStyle? preferredStyle) =>
      const SizedBox.shrink();

  @override
  Widget? visitElementAfterWithContext(
    BuildContext context,
    md.Element element,
    TextStyle? preferredStyle,
    TextStyle? parentStyle,
  ) {
    final codeElement = element.children?.whereType<md.Element>().firstOrNull;
    final raw = (codeElement ?? element).textContent.replaceAll('\r\n', '\n');
    final code = raw.endsWith('\n') ? raw.substring(0, raw.length - 1) : raw;
    final className = codeElement?.attributes['class'];
    final language = className != null && className.startsWith('language-')
        ? className.substring('language-'.length)
        : '';
    final l10n = AppLocalizations.of(context);
    if (renderCharts && language == chatChartLanguage) {
      if (ChatChart.tryParse(code) case final chart?) {
        return ChatChartCard(chart: chart);
      }
      if (streaming) {
        return Card(
          child: ListTile(
            leading: const ExpressiveLoader(size: 20),
            title: Text(l10n.chartPreparing),
          ),
        );
      }
    }
    if (code.isEmpty) return null;

    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final baseStyle = theme.textTheme.bodySmall?.copyWith(
      color: colors.onSurface,
      fontFamily: 'monospace',
      height: 1.55,
    );
    final title = language.isEmpty ? l10n.codeBlockLabel : language;
    return Material(
      color: colors.surfaceContainerLow,
      shape: RoundedRectangleBorder(
        side: BorderSide(color: colors.outlineVariant),
        borderRadius: BorderRadius.circular(20),
      ),
      clipBehavior: Clip.antiAlias,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          ColoredBox(
            color: colors.surfaceContainerHigh,
            child: Row(
              children: [
                const SizedBox(width: 12),
                Icon(Icons.code_rounded, size: 18, color: colors.primary),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    title,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: theme.textTheme.labelLarge?.copyWith(
                      color: colors.onSurfaceVariant,
                    ),
                  ),
                ),
                IconButton(
                  tooltip: l10n.copy,
                  onPressed: () async {
                    await Clipboard.setData(ClipboardData(text: code));
                    if (!context.mounted) return;
                    ScaffoldMessenger.of(context)
                        .showSnackBar(SnackBar(content: Text(l10n.copied)));
                  },
                  icon: const Icon(Icons.content_copy_rounded, size: 16),
                ),
              ],
            ),
          ),
          Padding(
            padding: const EdgeInsets.fromLTRB(13, 11, 13, 13),
            child: Text.rich(
              TextSpan(children: _spans(code, colors, language)),
              style: baseStyle,
              textDirection: TextDirection.ltr,
              softWrap: true,
            ),
          ),
        ],
      ),
    );
  }

  static final _token = RegExp(
    r"""(?<comment>//[^\n]*|/\*[\s\S]*?\*/)|(?<string>"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*')|(?<number>\b\d+(?:\.\d+)?(?:[eE][-+]?\d+)?\b)|(?<keyword>\b(?:as|async|await|break|case|class|const|continue|def|do|else|enum|except|export|false|final|fn|for|from|function|if|import|in|interface|let|new|null|None|pass|return|self|struct|switch|throw|true|True|try|type|var|void|while|with|yield)\b)""",
  );

  static List<TextSpan> _spans(
    String code,
    ColorScheme colors,
    String language,
  ) {
    if (code.length > 16000 ||
        language.isEmpty ||
        const {
          'text',
          'txt',
          'plain',
          'log',
          'md',
          'markdown',
        }.contains(language.toLowerCase())) {
      return [TextSpan(text: code)];
    }
    final spans = <TextSpan>[];
    var start = 0;
    for (final match in _token.allMatches(code)) {
      if (start < match.start) {
        spans.add(TextSpan(text: code.substring(start, match.start)));
      }
      final color = match.namedGroup('comment') != null
          ? colors.onSurfaceVariant
          : match.namedGroup('string') != null
          ? colors.tertiary
          : match.namedGroup('keyword') != null
          ? colors.primary
          : colors.secondary;
      spans.add(
        TextSpan(
          text: match[0],
          style: TextStyle(color: color),
        ),
      );
      start = match.end;
    }
    if (start < code.length) spans.add(TextSpan(text: code.substring(start)));
    return spans;
  }
}
