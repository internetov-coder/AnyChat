import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_markdown/flutter_markdown.dart';
import 'package:markdown/markdown.dart' as md;

import '../../../../l10n/app_localizations.dart';
import 'chat_generative_blocks.dart';
import 'chat_visual_block.dart';

class CodeBlockBuilder extends MarkdownElementBuilder {
  CodeBlockBuilder({
    this.streaming = false,
    this.renderCharts = false,
    this.generative,
  });

  final bool streaming;
  final bool renderCharts;
  final GenerativeBlockCache? generative;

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
    final declared = className != null && className.startsWith('language-')
        ? className.substring('language-'.length).toLowerCase()
        : '';
    final language = renderCharts
        ? generativeLanguage(declared, code)
        : declared;
    final fallback = ChatCodeCard(code: code, language: language);
    if (renderCharts && generativeLanguages.contains(language)) {
      if (element.attributes['anychat-closed'] != '1') {
        if (streaming) return const GenerativePending();
        if (language != 'anychat-chart' && language != 'mermaid') {
          return fallback;
        }
      }
      return (generative ?? GenerativeBlockCache()).get(
        language,
        code,
        fallback,
        sourceView: ChatCodeCard(
          code: code,
          language: language == 'anychat-math' ? 'json' : language,
          embedded: true,
        ),
      );
    }
    return code.isEmpty ? null : fallback;
  }
}

class ChatCodeCard extends StatefulWidget {
  const ChatCodeCard({
    super.key,
    required this.code,
    required this.language,
    this.embedded = false,
  });
  final String code, language;
  final bool embedded;
  @override
  State<ChatCodeCard> createState() => _ChatCodeCardState();
}

class _ChatCodeCardState extends State<ChatCodeCard> {
  bool _expanded = false;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final code = widget.code;
    final language = widget.language;
    final lines = const LineSplitter().convert(code);
    final collapsible = lines.length > 20 || code.length > 1800;
    final preview = collapsible && !_expanded;
    final text = preview ? lines.take(16).join('\n') : code;

    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final baseStyle = theme.textTheme.bodySmall?.copyWith(
      color: colors.onSurface,
      fontFamily: 'monospace',
      height: 1.55,
    );
    final title = language.isEmpty ? l10n.codeBlockLabel : language;
    final body = Column(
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
                  widget.embedded ? language : title,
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
              IconButton(
                tooltip: l10n.genExport,
                onPressed: () => exportChatBlock(
                  context,
                  'anychat-code.${_extension(language)}',
                  utf8.encode(code),
                  mime: 'text/plain',
                ),
                icon: const Icon(Icons.download_rounded, size: 18),
              ),
            ],
          ),
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(13, 11, 13, 13),
          child: Text.rich(
            TextSpan(
              children: _spans(
                preview && text.length > 1500
                    ? String.fromCharCodes(text.runes.take(1500))
                    : text,
                colors,
                language,
              ),
            ),
            style: baseStyle,
            textDirection: TextDirection.ltr,
            softWrap: true,
          ),
        ),
        if (collapsible)
          TextButton.icon(
            onPressed: () => setState(() => _expanded = !_expanded),
            label: Text(_expanded ? l10n.genCollapse : l10n.genExpandCode),
            icon: Icon(
              _expanded ? Icons.expand_less_rounded : Icons.expand_more_rounded,
            ),
          ),
      ],
    );
    if (widget.embedded) {
      return ClipRRect(
        borderRadius: BorderRadius.circular(14),
        child: ColoredBox(color: colors.surfaceContainer, child: body),
      );
    }
    return Material(
      color: colors.surfaceContainerLow,
      shape: RoundedRectangleBorder(
        side: BorderSide(color: colors.outlineVariant),
        borderRadius: BorderRadius.circular(20),
      ),
      clipBehavior: Clip.antiAlias,
      child: body,
    );
  }

  static String _extension(String language) => switch (language) {
    'python' => 'py',
    'javascript' => 'js',
    'typescript' => 'ts',
    'bash' || 'shell' => 'sh',
    'kotlin' => 'kt',
    'rust' => 'rs',
    'markdown' => 'md',
    'mermaid' => 'mmd',
    _ => RegExp(r'^[a-z0-9]{1,12}$').hasMatch(language) ? language : 'txt',
  };

  static final _token = RegExp(
    r"""(?<comment><!--[\s\S]*?-->|//[^\n]*|/\*[\s\S]*?\*/)|(?<string>"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*')|(?<symbol></?[A-Za-z][\w:-]*|\b0[xX][a-fA-F0-9]+\b|\b[A-Za-z_]\w*(?=\s*\())|(?<number>\b\d+(?:\.\d+)?(?:[eE][-+]?\d+)?\b)|(?<keyword>\b(?:as|async|await|break|case|class|const|continue|def|do|else|enum|except|export|false|final|fn|for|from|function|if|import|in|interface|let|new|null|None|pass|return|self|struct|switch|throw|true|True|try|type|var|void|while|with|yield)\b)""",
  );

  static final _hashToken = RegExp(
    _token.pattern.replaceFirst('(?<comment>', r'(?<comment>#[^\n]*|'),
  );
  static final _sqlToken = RegExp(
    _token.pattern
        .replaceFirst('(?<comment>', r'(?<comment>--[^\n]*|')
        .replaceFirst(
          '(?:as|async',
          '(?:select|from|where|join|group|order|having|insert|update|create|table|limit|and|or|as|async',
        ),
    caseSensitive: false,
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
    final hash = const {
      'python',
      'py',
      'bash',
      'sh',
      'shell',
      'zsh',
      'yaml',
      'yml',
      'ruby',
      'rb',
    }.contains(language);
    final sql = language == 'sql';
    final tokens = hash
        ? _hashToken
        : sql
        ? _sqlToken
        : _token;
    final spans = <TextSpan>[];
    var start = 0;
    for (final match in tokens.allMatches(code)) {
      if (start < match.start) {
        spans.add(TextSpan(text: code.substring(start, match.start)));
      }
      final color = match.namedGroup('comment') != null
          ? colors.onSurfaceVariant
          : match.namedGroup('string') != null
          ? colors.tertiary
          : match.namedGroup('keyword') != null
          ? colors.primary
          : match.namedGroup('symbol') != null
          ? colors.onTertiaryContainer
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
