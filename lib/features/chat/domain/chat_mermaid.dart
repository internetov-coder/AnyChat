import 'dart:convert';

import 'visualization_color.dart';

class ChatMermaid {
  const ChatMermaid(this.source, this.colors);

  final String source;
  final List<int?> colors;

  static ChatMermaid? parse(String input) {
    final source = input.trim();
    if (source.isEmpty || source.length > 14000) return null;
    if (!source.startsWith('{')) return ChatMermaid(source, const []);
    try {
      final json = jsonDecode(source);
      if (json is! Map<String, dynamic> ||
          json['source'] is! String ||
          (json['source'] as String).trim().isEmpty) {
        return null;
      }
      return ChatMermaid(
        (json['source'] as String).trim(),
        visualizationColors(json['colors'], limit: 12),
      );
    } on FormatException {
      return null;
    }
  }
}
