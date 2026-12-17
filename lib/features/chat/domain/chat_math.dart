import 'dart:convert';
import 'dart:math' as math;

import 'visualization_color.dart';

typedef MathPoint = ({double x, double y});
typedef MathVariable = ({String name, double min, double max, double value});

/// Compiles a bounded arithmetic expression into numeric operations only.
class MathFormula {
  const MathFormula._(this.source, this._evaluate);
  final String source;
  final double Function(Map<String, double>) _evaluate;
  double evaluate(Map<String, double> variables) => _evaluate(variables);

  static MathFormula? parse(String source, {Set<String> variables = const {}}) {
    if (source.isEmpty || source.length > 360) return null;
    try {
      final parser = _Expression(source, variables);
      final evaluate = parser.expression();
      if (parser.current.isNotEmpty) return null;
      return MathFormula._(source, evaluate);
    } on FormatException {
      return null;
    }
  }
}

typedef _Numeric = double Function(Map<String, double>);

class _Expression {
  _Expression(String source, this.variables)
    : tokens = _token
          .allMatches(source)
          .map((m) => m[0]!)
          .where((s) => s.trim().isNotEmpty)
          .toList() {
    if (tokens.length > 96) throw const FormatException('Too many tokens');
  }
  static final _token = RegExp(
    r'(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?|[A-Za-z][A-Za-z0-9_]*|[\s\S]',
  );
  static const _functions = <String, double Function(double)>{
    'sin': math.sin,
    'cos': math.cos,
    'tan': math.tan,
    'asin': math.asin,
    'acos': math.acos,
    'atan': math.atan,
    'sqrt': math.sqrt,
    'ln': math.log,
    'exp': math.exp,
    'abs': _abs,
    'log': _log,
    'floor': _floor,
    'ceil': _ceil,
  };
  static double _abs(double x) => x.abs();
  static double _log(double x) => math.log(x) / math.ln10;
  static double _floor(double x) => x.isFinite ? x.floorToDouble() : x;
  static double _ceil(double x) => x.isFinite ? x.ceilToDouble() : x;
  final List<String> tokens;
  final Set<String> variables;
  var _index = 0;
  String get current => _index < tokens.length ? tokens[_index] : '';
  String take() {
    if (current.isEmpty) throw const FormatException('Missing value');
    return tokens[_index++];
  }

  bool accept(String value) {
    if (current != value) return false;
    _index++;
    return true;
  }

  _Numeric expression([int depth = 0, int minimum = 0]) {
    if (depth > 24) throw const FormatException('Expression too deep');
    final symbol = take();
    final _Numeric first;
    if (symbol == '-' || symbol == '+') {
      final value = expression(depth + 1, 3);
      first = symbol == '-' ? (v) => -value(v) : value;
    } else if (symbol == '(' || _functions.containsKey(symbol)) {
      if (symbol != '(' && !accept('(')) {
        throw const FormatException('Missing (');
      }
      final value = expression(depth + 1);
      if (!accept(')')) throw const FormatException('Missing )');
      final fn = _functions[symbol];
      first = fn == null ? value : (v) => fn(value(v));
    } else if (double.tryParse(symbol) case final number?
        when number.isFinite) {
      first = (_) => number;
    } else if (symbol == 'pi' || symbol == 'e') {
      first = (_) => symbol == 'pi' ? math.pi : math.e;
    } else if (variables.contains(symbol)) {
      first = (v) => v[symbol] ?? double.nan;
    } else {
      throw const FormatException('Invalid token');
    }
    var left = first;
    while (true) {
      final op = current;
      final rank = switch (op) {
        '+' || '-' => 1,
        '*' || '/' || '%' => 2,
        '^' => 3,
        _ => 0,
      };
      if (rank == 0 || rank < minimum) return left;
      take();
      final before = left;
      final right = expression(depth + 1, op == '^' ? rank : rank + 1);
      left = (v) {
        final a = before(v);
        final b = right(v);
        return switch (op) {
          '+' => a + b,
          '-' => a - b,
          '*' => a * b,
          '/' => a / b,
          '%' => b == 0 ? double.nan : a % b,
          _ => math.pow(a, b).toDouble(),
        };
      };
    }
  }
}

typedef MathCurve = ({String label, MathFormula formula, int? color});
typedef MathMarker = ({String? label, MathPoint position, int? color});
typedef MathShape = ({List<MathPoint> vertices, bool closed, int? color});

class ChatMathPlane {
  const ChatMathPlane(
    this.title,
    this.bounds,
    this.curves,
    this.variables,
    this.points,
    this.shapes,
  );
  final String title;
  final (double, double, double, double) bounds;
  final List<MathCurve> curves;
  final List<MathVariable> variables;
  final List<MathMarker> points;
  final List<MathShape> shapes;

  static ChatMathPlane? parse(String source) {
    if (source.length > 16000) return null;
    try {
      final json = jsonDecode(source) as Map<String, dynamic>;
      final title = _label(json['title']);
      final range = (json['bounds'] ?? [-10, 10, -10, 10]) as List;
      if (range.length != 4) return null;
      final [left, right, bottom, top] = range.map(_number).toList();
      if (right - left < 1e-5 || top - bottom < 1e-5) return null;
      final params = _list(json['coefficients'], 8);
      final formulas = _list(json['functions'], 8);
      final markers = _list(json['points'], 40);
      final geometry = _list(json['shapes'], 12);
      final variables = <MathVariable>[];
      final curves = <MathCurve>[];
      final points = <MathMarker>[];
      final shapes = <MathShape>[];
      final names = {'x'};
      for (final raw in params) {
        final p = raw as Map<String, dynamic>;
        final id = p['name'] as String;
        if (!RegExp(r'^[a-z][a-z0-9_]{0,11}$').hasMatch(id) ||
            id == 'e' ||
            id == 'pi' ||
            !names.add(id)) {
          return null;
        }
        final min = _number(p['min']),
            max = _number(p['max']),
            value = _number(p['value']);
        if (min >= max || value < min || value > max) return null;
        variables.add((name: id, min: min, max: max, value: value));
      }
      for (final raw in formulas) {
        final f = raw as Map<String, dynamic>;
        final formula = MathFormula.parse(
          f['formula'] as String,
          variables: names,
        );
        if (formula == null) return null;
        curves.add((
          label: _label(f['label'] ?? formula.source),
          formula: formula,
          color: visualizationColor(f['color']),
        ));
      }
      for (final raw in markers) {
        final p = raw as Map<String, dynamic>;
        points.add((
          label: p['label'] == null ? null : _label(p['label']),
          position: _point([p['x'], p['y']]),
          color: visualizationColor(p['color']),
        ));
      }
      for (final raw in geometry) {
        final p = raw as Map<String, dynamic>;
        final type = p['type'];
        if (type == 'circle' || type == 'ellipse') {
          final center = _point(p['center']);
          final rx = _number(p['radius'] ?? p['rx']);
          final ry = _number(p['radius'] ?? p['ry']);
          if (rx <= 0 || ry <= 0) return null;
          shapes.add((
            closed: true,
            color: visualizationColor(p['color']),
            vertices: [
              for (var i = 0; i < 72; i++)
                (
                  x: center.x + rx * math.cos(i * math.pi / 36),
                  y: center.y + ry * math.sin(i * math.pi / 36),
                ),
            ],
          ));
        } else if (const {'segment', 'polyline', 'polygon'}.contains(type)) {
          final vertices = _list(p['vertices'], 40).map(_point).toList();
          if (vertices.length < (type == 'polygon' ? 3 : 2) ||
              (type == 'segment' && vertices.length != 2)) {
            return null;
          }
          shapes.add((
            vertices: vertices,
            closed: type == 'polygon',
            color: visualizationColor(p['color']),
          ));
        } else {
          return null;
        }
      }
      if (curves.isEmpty && points.isEmpty && shapes.isEmpty) return null;
      return ChatMathPlane(
        title,
        (left, right, bottom, top),
        curves,
        variables,
        points,
        shapes,
      );
    } on FormatException {
      return null;
    } on TypeError {
      return null;
    }
  }

  static String _label(Object? value) {
    if (value is! String || value.trim().isEmpty || value.length > 120) {
      throw const FormatException('Invalid label');
    }
    return value.trim();
  }

  static List<Object?> _list(Object? value, int max) {
    if (value == null) return const [];
    if (value is! List || value.length > max) {
      throw const FormatException('Invalid list');
    }
    return List<Object?>.of(value);
  }

  static double _number(Object? value) {
    if (value is! num || !value.isFinite || value.abs() > 1e8) {
      throw const FormatException('Invalid number');
    }
    return value.toDouble();
  }

  static MathPoint _point(Object? raw) {
    if (raw is! List || raw.length != 2) {
      throw const FormatException('Invalid point');
    }
    return (x: _number(raw[0]), y: _number(raw[1]));
  }
}
