import 'package:flutter/material.dart';
import 'package:flutter_markdown/flutter_markdown.dart';
import 'package:flutter_math_fork/flutter_math.dart';
import 'package:markdown/markdown.dart' as md;

import 'chat_visual_block.dart';

const chatInlineMath = 'anychat-inline-math';
const chatDisplayMath = 'anychat-display-math';

class InlineLatexSyntax extends md.InlineSyntax {
  InlineLatexSyntax()
    : super(
        r'\\\(([^\n]{1,2500}?)\\\)|\$(?![\s$])((?:\\.|[^\\$\n]){1,650}?)(?<!\s)\$(?![0-9$])',
      );

  @override
  bool onMatch(md.InlineParser parser, Match match) {
    final formula = match[1] ?? match[2]!;
    parser.addNode(
      md.Element.empty(chatInlineMath)..attributes['formula'] = formula,
    );
    return true;
  }
}

class DisplayLatexSyntax extends md.BlockSyntax {
  const DisplayLatexSyntax();
  @override
  RegExp get pattern => RegExp(r'^ {0,3}(\$\$|\\\[)(.*)$');

  @override
  md.Node parse(md.BlockParser parser) {
    final first = pattern.firstMatch(parser.current.content)!;
    final close = first[1] == r'$$' ? r'$$' : r'\]';
    final text = StringBuffer();
    var line = first[2]!;
    var closed = false;
    while (!parser.isDone) {
      parser.advance();
      final index = line.trimRight().endsWith(close)
          ? line.lastIndexOf(close)
          : -1;
      if (index >= 0) {
        text.write(line.substring(0, index));
        closed = true;
        break;
      }
      text.writeln(line);
      if (parser.isDone) break;
      line = parser.current.content;
    }
    return md.Element.empty(chatDisplayMath)
      ..attributes['formula'] = text.toString().trim()
      ..attributes['closed'] = closed ? '1' : '0';
  }
}

class LatexBuilder extends MarkdownElementBuilder {
  LatexBuilder({
    required this.display,
    required this.streaming,
    required this.cache,
  });

  final bool display, streaming;
  final Map<(bool, String, TextStyle?), Widget> cache;

  @override
  bool isBlockElement() => display;

  @override
  Widget visitElementAfterWithContext(
    BuildContext context,
    md.Element element,
    TextStyle? preferredStyle,
    TextStyle? parentStyle,
  ) {
    final source = element.attributes['formula'] ?? '';
    final style = parentStyle ?? Theme.of(context).textTheme.bodyLarge;
    if (display && element.attributes['closed'] != '1') {
      return streaming ? const GenerativePending() : Text(source, style: style);
    }
    if (source.isEmpty || source.length > 4000) {
      return Text(source, style: style);
    }
    if (cache.length > 80) cache.remove(cache.keys.first);
    return cache.putIfAbsent((display, source, style), () {
      final formula = Math.tex(
        source,
        mathStyle: display ? MathStyle.display : MathStyle.text,
        settings: const TexParserSettings(maxExpand: 160),
        textStyle: style,
        onErrorFallback: (_) => Text(source, style: style),
      );
      final body = Semantics(
        label: source,
        child: SingleChildScrollView(
          scrollDirection: Axis.horizontal,
          padding: display
              ? const EdgeInsets.symmetric(vertical: 8)
              : EdgeInsets.zero,
          child: formula,
        ),
      );
      // A span keeps punctuation and surrounding prose in one text paragraph.
      return display
          ? body
          : Text.rich(
              WidgetSpan(alignment: PlaceholderAlignment.middle, child: body),
            );
    });
  }
}
