import 'package:flutter/material.dart';
import 'package:markdown/markdown.dart' as md;

import '../../domain/chat_chart.dart';
import '../../domain/chat_math.dart';
import '../../domain/chat_mermaid.dart';
import '../../domain/chat_svg.dart';
import '../../domain/chat_ui.dart';
import 'chat_chart_card.dart';
import 'chat_math_plane.dart';
import 'chat_native_ui.dart';
import 'chat_visual_block.dart';

const generativeLanguages = {
  chatChartLanguage,
  'anychat-math',
  'anychat-ui',
  'mermaid',
  'mermaidjs',
  'mmd',
  'svg',
};

final generativeOpening = RegExp(
  '^ {0,3}(?:`{3,}|~{3,})(?:${generativeLanguages.join('|')})\\b',
  multiLine: true,
  caseSensitive: false,
);

String generativeLanguage(String language, String source) => switch (language) {
  'mmd' || 'mermaidjs' => 'mermaid',
  '' ||
  'text' ||
  'plain' ||
  'plaintext' when ChatMermaid.recognizesSource(source) => 'mermaid',
  _ => language,
};

/// Markdown normally treats the end of the stream as the end of a code block.
class GenerativeFenceSyntax extends md.FencedCodeBlockSyntax {
  const GenerativeFenceSyntax();

  @override
  md.Node parse(md.BlockParser parser) {
    final opening = parser.current;
    final marker = pattern.firstMatch(opening.content);
    final node = super.parse(parser);
    if (node is! md.Element || marker == null) return node;
    final code = node.children?.whereType<md.Element>().firstOrNull;
    final raw =
        code?.attributes['class']?.toLowerCase().replaceFirst(
          'language-',
          '',
        ) ??
        '';
    if (!generativeLanguages.contains(
      generativeLanguage(raw, code?.textContent ?? ''),
    )) {
      return node;
    }

    final next = parser.isDone ? null : parser.current;
    final end = next == null
        ? parser.lines.length
        : parser.lines.indexWhere((line) => identical(line, next));
    if (end <= 0 || identical(opening, parser.lines[end - 1])) return node;
    final close = parser.lines[end - 1].content;
    final token = marker.namedGroup('backtick') ?? marker.namedGroup('tilde');
    if (token != null &&
        RegExp('^ {0,3}${token[0]}{${token.length},}[ \\t]*\$')
            .hasMatch(close)) {
      node.attributes['anychat-closed'] = '1';
    }
    return node;
  }
}

class GenerativeBlockCache {
  final _widgets = <(String, String), Widget>{};

  Widget get(
    String language,
    String source,
    Widget fallback, {
    required Widget sourceView,
  }) {
    final key = (language, source);
    if (_widgets.length > 32 && !_widgets.containsKey(key)) {
      _widgets.remove(_widgets.keys.first);
    }
    return _widgets.putIfAbsent(key, () {
      switch (language) {
        case chatChartLanguage:
          if (ChatChart.tryParse(source) case final value?) {
            return ChatChartCard(key: ValueKey(key), chart: value);
          }
        case 'anychat-math':
          if (ChatMathPlane.parse(source) case final plane?) {
            return ChatMathPlaneCard(
              key: ValueKey(key),
              plane: plane,
              sourceView: sourceView,
            );
          }
        case 'anychat-ui':
          if (ChatUiDocument.parse(source) case final document?) {
            return ChatNativeUi(key: ValueKey(key), document: document);
          }
        case 'svg':
          if (validatedChatSvg(source) case final svg?) {
            return ChatSvg(source: svg);
          }
        case 'mermaid':
          if (ChatMermaid.parse(source) case final diagram?) {
            return ChatDiagram(
              key: ValueKey(key),
              diagram: diagram,
              sourceView: sourceView,
            );
          }
      }
      return fallback;
    });
  }
}
