import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_markdown/flutter_markdown.dart';
import 'package:markdown/markdown.dart' as md;

import '../../../../l10n/app_localizations.dart';

/// Custom `pre` builder: monospace card with soft-wrapped long lines.
///
/// Fenced blocks produced by models sometimes keep their fence markers
/// (indented or nested fences the parser treats as plain code) - those
/// stray fences are stripped here.
class CodeBlockBuilder extends MarkdownElementBuilder {
  CodeBlockBuilder();

  @override
  bool isBlockElement() => true;

  @override
  Widget? visitElementAfterWithContext(
    BuildContext context,
    md.Element element,
    TextStyle? preferredStyle,
    TextStyle? parentStyle,
  ) {
    final theme = Theme.of(context);
    final l10n = AppLocalizations.of(context);
    final scheme = theme.colorScheme;
    final code = _stripStrayFences(_textOf(element));
    if (code.trim().isEmpty) return null;
    final codeElement = element.children?.whereType<md.Element>().firstOrNull;
    final className = codeElement?.attributes['class'];
    final language = className != null && className.startsWith('language-')
        ? className.substring('language-'.length)
        : '';
    final baseStyle = (preferredStyle ?? theme.textTheme.bodySmall)?.copyWith(
      color: scheme.onSurface,
      backgroundColor: Colors.transparent,
      fontFamily: 'monospace',
      height: 1.45,
    );
    return Container(
      width: double.infinity,
      clipBehavior: Clip.antiAlias,
      decoration: BoxDecoration(
        color: scheme.surfaceContainerLow,
        border: Border.all(color: scheme.outlineVariant),
        borderRadius: BorderRadius.circular(18),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          ColoredBox(
            color: scheme.surfaceContainerHigh,
            child: Row(
              children: [
                const SizedBox(width: 12),
                Icon(
                  Icons.code_rounded,
                  size: 18,
                  color: scheme.onSurfaceVariant,
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    language,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: theme.textTheme.labelMedium?.copyWith(
                      color: scheme.onSurfaceVariant,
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
            padding: const EdgeInsets.all(12),
            child: Text(code, style: baseStyle, softWrap: true),
          ),
        ],
      ),
    );
  }

  static String _textOf(md.Node node) {
    if (node is md.Text) return node.text;
    if (node is md.Element) {
      final buffer = StringBuffer();
      for (final child in node.children ?? const <md.Node>[]) {
        buffer.write(_textOf(child));
      }
      return buffer.toString();
    }
    return '';
  }

  static String _stripStrayFences(String raw) {
    var text = raw.replaceAll('\r\n', '\n');
    if (text.endsWith('\n')) {
      text = text.substring(0, text.length - 1);
    }
    final lines = text.split('\n');
    final fence = RegExp(r'^\s*(`{3,}|~{3,})');
    while (lines.isNotEmpty && fence.hasMatch(lines.first)) {
      lines.removeAt(0);
    }
    while (lines.isNotEmpty && fence.hasMatch(lines.last)) {
      lines.removeLast();
    }
    return lines.join('\n');
  }
}
