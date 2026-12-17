import 'dart:convert';
import 'dart:math' as math;

import 'visualization_color.dart';

const chatChartLanguage = 'anychat-chart';

const chatChartInstructions = r'''
Use complete fenced blocks with these exact languages. Use given data or label examples. Localize labels.
- anychat-chart: {"type":"line|bar|pie|scatter|histogram|heatmap","title":"...","labels":["A","B"],"series":[{"name":"...","values":[2,4]}]}. Optional xLabel, yLabel, xAxis/yAxis {"min":0,"max":5,"ticks":5}. Line and scatter can use numeric x; it must increase for lines and is required for scatter. For raw histograms omit labels and optionally set bins:10. Heatmap series are rows. Pie takes one nonnegative series with at most eight categories. Use optional series.color or chart colors (HEX): colors are slices for pie and ordered gradient stops (low, optional intermediate stops, high) for heatmaps.
- mermaid: flowchart, sequenceDiagram, classDiagram, erDiagram, mindmap, or stateDiagram-v2. Use standard source without frontmatter or directives. HEX in Mermaid style/classDef is supported. For a custom palette use JSON {"source":"flowchart LR\nA-->B","colors":["#1261BD","#B84608"]}.
- LaTeX: $inline$ or \(inline\); $$display$$ or \[display\].
- anychat-math: {"title":"...","bounds":[-10,10,-10,10],"functions":[{"label":"y = ax²","formula":"a*x^2"}],"coefficients":[{"name":"a","min":-3,"max":3,"value":1}],"points":[{"label":"O","x":0,"y":0}],"shapes":[{"type":"circle","center":[0,0],"radius":2}]}. Always specify appropriate fixed bounds [xMin,xMax,yMin,yMax] for the entire plot (the viewport does not pan or zoom). Functions, points and shapes accept optional HEX color. Add point labels only when relevant, and keep the title distinct from the formula legend. Shapes also include ellipse with rx/ry and segment/polyline/polygon with vertices [[x,y],...]. Formulas use explicit *, /, %, ^, sin, cos, sqrt, exp and ln.
- anychat-ui: {"version":1,"root":{...}}. All nodes have type plus these fields:
  text(text); card/column/list/form(title optional, children); tabs(tabs:[{label,child}]);
  slider(id,label,min,max,value,step optional); toggle(id,label,value); input(id,label,value,numeric optional);
  button(label,action:{type:"reset"} or {type:"set",target:"controlId",value:1} or {type:"copy",value:"text"});
  table(columns,rows); progress(label,value:0.5 or binding:"controlId");
  calculator/simulation(title,formula,inputs:[slider or numeric input nodes]); formulas reference numeric control IDs;
  quiz(question,options,answer:zero-based index,explanation);
  gallery(title,images:[{url,label}]) with HTTPS URLs; map(title,markers:[{lat,lon,label,color optional HEX,description optional}]) on an offline world map.
- svg: self-contained SVG with standard paths, shapes and local gradients. No scripts, links, imports or foreign objects.
Supply valid JSON only inside JSON fences. Explain the result in normal Markdown.
''';

enum ChatChartType { line, bar, pie, scatter, histogram, heatmap }

typedef ChartAxis = ({double? min, double? max, int ticks});

class ChartSeries {
  const ChartSeries(this.name, this.values, {this.color});

  final String name;
  final List<double> values;
  final int? color;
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
    this.xAxis,
    this.yAxis,
    this.colors = const [],
  });

  final ChatChartType type;
  final String title;
  final List<String> labels;
  final List<ChartSeries> series;
  final List<double>? x;
  final String? xLabel;
  final String? yLabel;
  final ChartAxis? xAxis;
  final ChartAxis? yAxis;
  final List<int?> colors;

  bool get bars => type == ChatChartType.bar || type == ChatChartType.histogram;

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
    if (type == ChatChartType.histogram && labels == null && title != null) {
      return _histogram(title, groups, decoded);
    }
    if (type == null ||
        title == null ||
        labels is! List ||
        labels.isEmpty ||
        labels.length > 64 ||
        groups is! List ||
        groups.isEmpty ||
        groups.length > (type == ChatChartType.heatmap ? 12 : 4)) {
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
      series.add(
        ChartSeries(name, values, color: visualizationColor(group['color'])),
      );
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
      if (x == null ||
          (type != ChatChartType.line && type != ChatChartType.scatter)) {
        return null;
      }
      if (type == ChatChartType.line) {
        for (var i = 1; i < x.length; i++) {
          if (x[i - 1] >= x[i]) return null;
        }
      }
    }
    if (type == ChatChartType.scatter && x == null) return null;
    final xAxis = _axis(decoded['xAxis']);
    final yAxis = _axis(decoded['yAxis']);
    if ((decoded['xAxis'] != null && xAxis == null) ||
        (decoded['yAxis'] != null && yAxis == null)) {
      return null;
    }
    return ChatChart(
      type: type,
      title: title,
      labels: names,
      series: series,
      x: x,
      xLabel: _label(decoded['xLabel'], 72),
      yLabel: _label(decoded['yLabel'], 72),
      xAxis: xAxis,
      yAxis: yAxis,
      colors: visualizationColors(decoded['colors']),
    );
  }

  static ChartAxis? _axis(Object? raw) {
    if (raw is! Map<String, dynamic>) return null;
    final lo = raw['min'], hi = raw['max'], ticks = raw['ticks'] ?? 5;
    bool valid(Object? n) => n is num && n.isFinite && n.abs() <= 1e12;
    if ((lo != null && !valid(lo)) ||
        (hi != null && !valid(hi)) ||
        (lo is num && hi is num && lo >= hi) ||
        ticks is! int ||
        ticks < 2 ||
        ticks > 9) {
      return null;
    }
    return (
      min: (lo as num?)?.toDouble(),
      max: (hi as num?)?.toDouble(),
      ticks: ticks,
    );
  }

  static ChatChart? _histogram(
    String title,
    Object? groups,
    Map<String, dynamic> json,
  ) {
    final bins = json['bins'] ?? 10;
    if (bins is! int ||
        bins < 2 ||
        bins > 32 ||
        groups is! List ||
        groups.isEmpty ||
        groups.length > 4) {
      return null;
    }
    var min = double.infinity, max = double.negativeInfinity;
    final samples = <ChartSeries>[];
    for (final group in groups) {
      if (group is! Map<String, dynamic>) return null;
      final name = _label(group['name'], 72);
      final raw = group['values'];
      if (name == null || raw is! List || raw.isEmpty || raw.length > 1200) {
        return null;
      }
      final values = _numbers(raw, raw.length);
      if (values == null) return null;
      for (final n in values) {
        min = math.min(min, n);
        max = math.max(max, n);
      }
      samples.add(
        ChartSeries(name, values, color: visualizationColor(group['color'])),
      );
    }
    if (min == max) {
      min -= .5;
      max += .5;
    }
    final xAxis = _axis(json['xAxis']);
    final yAxis = _axis(json['yAxis']);
    if ((json['xAxis'] != null && xAxis == null) ||
        (json['yAxis'] != null && yAxis == null)) {
      return null;
    }
    min = xAxis?.min ?? min;
    max = xAxis?.max ?? max;
    if (min >= max) return null;
    final width = (max - min) / bins;
    if (width <= 0 || !width.isFinite) return null;
    String boundary(int i) =>
        double.parse((min + i * width).toStringAsPrecision(8)).toString();
    return ChatChart(
      type: ChatChartType.histogram,
      title: title,
      labels: [
        for (var i = 0; i < bins; i++) '${boundary(i)}–${boundary(i + 1)}',
      ],
      series: [
        for (final group in samples)
          ChartSeries(
            group.name,
            _bin(group.values, min, max, width, bins),
            color: group.color,
          ),
      ],
      xLabel: _label(json['xLabel'], 72),
      yLabel: _label(json['yLabel'], 72),
      xAxis: xAxis,
      yAxis: yAxis,
      colors: visualizationColors(json['colors']),
    );
  }

  static List<double> _bin(
    List<double> samples,
    double min,
    double max,
    double width,
    int bins,
  ) {
    final counts = List.filled(bins, 0.0);
    for (final value in samples) {
      if (value < min || value > max) continue;
      counts[((value - min) / width).floor().clamp(0, bins - 1)]++;
    }
    return counts;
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
