import 'dart:convert';

const chatChartLanguage = 'anychat-chart';

const chatChartInstructions = '''
When the user asks for a chart or diagram of numeric data, put a fenced
```anychat-chart JSON block in the answer so the chat can render it.
Use this schema: {"type":"line|bar|pie","title":"Short title",
"xLabel":"optional axis name","yLabel":"optional axis name",
"labels":["A","B"],"series":[{"name":"Series","values":[2,4]}]}.
Use up to 64 categories and four series. Each series has one finite numeric
value per label. For a line chart you can add "x":[1,2] with strictly increasing
numeric positions and use labels for their display. A pie chart takes one
nonnegative series with a positive total and at most eight categories.
Write chart labels in the user's language. Use the given data or clearly label
illustrative data. Return plain JSON inside that fence without comments.
''';

enum ChatChartType { line, bar, pie }

class ChartSeries {
  const ChartSeries(this.name, this.values);

  final String name;
  final List<double> values;
}

class ChatChart {
  const ChatChart({
    required this.type,
    required this.title,
    required this.labels,
    required this.series,
    this.x,
    this.xLabel,
    this.yLabel,
  });

  final ChatChartType type;
  final String title;
  final List<String> labels;
  final List<ChartSeries> series;
  final List<double>? x;
  final String? xLabel;
  final String? yLabel;

  static ChatChart? tryParse(String source) {
    if (source.length > 24000) return null;
    final Object? decoded;
    try {
      decoded = jsonDecode(source);
    } on FormatException {
      return null;
    }
    if (decoded is! Map<String, dynamic>) return null;
    final kind = decoded['type'];
    final type = ChatChartType.values
        .where((type) => type.name == kind)
        .firstOrNull;
    final title = _label(decoded['title'], 140);
    final labels = decoded['labels'];
    final groups = decoded['series'];
    if (type == null ||
        title == null ||
        labels is! List ||
        labels.isEmpty ||
        labels.length > 64 ||
        groups is! List ||
        groups.isEmpty ||
        groups.length > 4) {
      return null;
    }
    final names = <String>[];
    for (final label in labels) {
      final text = _label(label, 72);
      if (text == null) return null;
      names.add(text);
    }
    final series = <ChartSeries>[];
    for (final group in groups) {
      if (group is! Map<String, dynamic>) return null;
      final name = _label(group['name'], 72);
      final values = _numbers(group['values'], labels.length);
      if (name == null || values == null) return null;
      series.add(ChartSeries(name, values));
    }
    if (type == ChatChartType.pie) {
      if (series.length != 1 || labels.length > 8) return null;
      final values = series.single.values;
      if (values.any((value) => value < 0) ||
          !values.any((value) => value > 0)) {
        return null;
      }
    }
    List<double>? x;
    if (decoded['x'] != null) {
      x = _numbers(decoded['x'], labels.length);
      if (type != ChatChartType.line || x == null) return null;
      for (var i = 1; i < x.length; i++) {
        if (x[i - 1] >= x[i]) return null;
      }
    }
    return ChatChart(
      type: type,
      title: title,
      labels: names,
      series: series,
      x: x,
      xLabel: _label(decoded['xLabel'], 72),
      yLabel: _label(decoded['yLabel'], 72),
    );
  }

  static String? _label(Object? value, int limit) {
    if (value is! String) return null;
    final text = value.trim();
    if (text.isEmpty || text.length > limit) return null;
    return text;
  }

  static List<double>? _numbers(Object? values, int count) {
    if (values is! List || values.length != count) return null;
    final result = <double>[];
    for (final value in values) {
      if (value is! num || !value.isFinite || value.abs() > 1e12) return null;
      result.add(value.toDouble());
    }
    return result;
  }
}
