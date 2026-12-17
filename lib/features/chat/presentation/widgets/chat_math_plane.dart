import 'dart:math' as math;

import 'package:flutter/foundation.dart' show listEquals, mapEquals, setEquals;
import 'package:flutter/material.dart';
import 'package:intl/intl.dart' show NumberFormat;

import '../../../../l10n/app_localizations.dart';
import '../../domain/chat_math.dart';
import 'visualization_card.dart';
import 'visualization_palette.dart';

class ChatMathPlaneCard extends StatefulWidget {
  const ChatMathPlaneCard({super.key, required this.plane, this.sourceView});
  final ChatMathPlane plane;
  final Widget? sourceView;

  @override
  State<ChatMathPlaneCard> createState() => _ChatMathPlaneCardState();
}

class _ChatMathPlaneCardState extends State<ChatMathPlaneCard>
    with
        AutomaticKeepAliveClientMixin<ChatMathPlaneCard>,
        KeepInteractedVisualization<ChatMathPlaneCard> {
  late final _initial = Rect.fromLTRB(
    widget.plane.bounds.$1,
    widget.plane.bounds.$3,
    widget.plane.bounds.$2,
    widget.plane.bounds.$4,
  );
  late Rect _view = _initial;
  late final _values = {
    for (final v in widget.plane.variables) v.name: v.value,
  };
  late (Rect, Offset) _gestureStart;
  double? _selectedX;
  int? _point;
  final _hidden = <int>{};
  bool _showCode = false;

  void _interact(VoidCallback change) {
    keepVisualization();
    setState(change);
  }

  void _zoom(double factor) => _interact(() {
    _view = Rect.fromCenter(
      center: _view.center,
      width: (_view.width * factor).clamp(1e-5, 4e8),
      height: (_view.height * factor).clamp(1e-5, 4e8),
    );
  });

  Offset _coordinates(Offset p, Rect plot, Rect view) => Offset(
    view.left + (p.dx - plot.left) / plot.width * view.width,
    view.bottom - (p.dy - plot.top) / plot.height * view.height,
  );

  void _selectPoint(Offset position, Rect plot) {
    if (!plot.contains(position)) return;
    final p = _coordinates(position, plot, _view);
    final points = widget.plane.points;
    var nearest = 17.0;
    int? marker;
    for (final (index, item) in points.indexed) {
      final dx = (p.dx - item.position.x) * plot.width / _view.width;
      final dy = (p.dy - item.position.y) * plot.height / _view.height;
      final distance = Offset(dx, dy).distance;
      if (distance < nearest) {
        nearest = distance;
        marker = index;
      }
    }
    _interact(() {
      _point = marker;
      _selectedX = marker == null ? p.dx : points[marker].position.x;
    });
  }

  void _moveViewport(ScaleUpdateDetails event, Rect plot) {
    final (start, focalPoint) = _gestureStart;
    final anchor = _coordinates(focalPoint, plot, start);
    final scale = event.scale > 0 ? event.scale : 1.0;
    final width = (start.width / scale).clamp(1e-5, 4e8);
    final height = (start.height / scale).clamp(1e-5, 4e8);
    final delta = event.localFocalPoint - plot.topLeft;
    _interact(
      () => _view = Rect.fromCenter(
        center: Offset(
          (anchor.dx - delta.dx * width / plot.width + width / 2).clamp(
            -1e8,
            1e8,
          ),
          (anchor.dy + delta.dy * height / plot.height - height / 2).clamp(
            -1e8,
            1e8,
          ),
        ),
        width: width,
        height: height,
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    super.build(context);
    final theme = Theme.of(context);
    final c = theme.colorScheme;
    final l = AppLocalizations.of(context);
    final plane = widget.plane;
    final palette = VisualizationPalette(theme.brightness);
    final dataColors = palette.resolve([
      for (final curve in plane.curves) curve.color,
      for (final point in plane.points) point.color,
      for (final shape in plane.shapes) shape.color,
    ]);
    final pointStart = plane.curves.length;
    final shapeStart = pointStart + plane.points.length;
    final curves = dataColors.sublist(0, pointStart);
    final points = dataColors.sublist(pointStart, shapeStart);
    final shapes = dataColors.sublist(shapeStart);
    final locale = Localizations.localeOf(context).toLanguageTag();
    final format = NumberFormat.decimalPatternDigits(
      locale: locale,
      decimalDigits: 7,
    )..minimumFractionDigits = 0;
    final labels = (theme.textTheme.labelSmall ?? const TextStyle(fontSize: 11))
        .copyWith(color: c.onSurfaceVariant);
    final labelScale = MediaQuery.textScalerOf(context);
    final heading = _equationLabel(plane.title);
    final duplicateTitle = plane.curves.any(
      (curve) => heading == _equationLabel(curve.label),
    );
    final visual = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        LayoutBuilder(
          builder: (_, box) {
            final fontSize = labelScale.scale(labels.fontSize ?? 11);
            final size = Size(box.maxWidth, math.max(225, box.maxWidth * .58));
            final left = math.min(size.width * .25, 22.0 + fontSize * 2.6);
            final right = math.min(size.width * .16, fontSize + 9);
            final plot = Rect.fromLTRB(
              left,
              fontSize + 13,
              math.max(left + 1, size.width - right),
              size.height - fontSize * 1.5 - 10,
            );
            return Semantics(
              label: plane.title,
              child: VisualizationGestures(
                onTap: (event) => _selectPoint(event.localPosition, plot),
                onStart: (event) {
                  _gestureStart = (_view, event.localFocalPoint);
                },
                onUpdate: (event) => _moveViewport(event, plot),
                child: CustomPaint(
                  size: size,
                  painter: _PlanePainter(
                    plane,
                    _view,
                    plot,
                    Map.of(_values),
                    curves,
                    points,
                    shapes,
                    c,
                    labels,
                    labelScale,
                    format,
                    _selectedX,
                    Set.of(_hidden),
                  ),
                ),
              ),
            );
          },
        ),
        Wrap(
          alignment: WrapAlignment.spaceBetween,
          crossAxisAlignment: WrapCrossAlignment.center,
          children: [
            Wrap(
              spacing: 10,
              runSpacing: 6,
              children: [
                for (final (i, curve) in plane.curves.indexed)
                  FilterChip(
                    showCheckmark: false,
                    selected: !_hidden.contains(i),
                    avatar: Icon(
                      Icons.circle,
                      size: 10,
                      color: curves[i].withValues(
                        alpha: _hidden.contains(i) ? .55 : 1,
                      ),
                    ),
                    label: Text(curve.label, overflow: TextOverflow.ellipsis),
                    onSelected: (visible) => _interact(() {
                      if (visible) {
                        _hidden.remove(i);
                      } else {
                        _hidden.add(i);
                      }
                    }),
                    visualDensity: VisualDensity.compact,
                  ),
              ],
            ),
            Wrap(
              children: [
                IconButton(
                  tooltip: l.genZoomOut,
                  onPressed: () => _zoom(1.45),
                  icon: const Icon(Icons.remove_rounded),
                ),
                IconButton(
                  tooltip: l.genZoomIn,
                  onPressed: () => _zoom(1 / 1.45),
                  icon: const Icon(Icons.add_rounded),
                ),
                IconButton(
                  tooltip: l.genReset,
                  onPressed: () => _interact(() {
                    _view = _initial;
                    _selectedX = null;
                    _point = null;
                  }),
                  icon: const Icon(Icons.center_focus_strong_rounded),
                ),
              ],
            ),
          ],
        ),
        if (_point case final index?)
          Text(
            [
              ?plane.points[index].label,
              '(${format.format(plane.points[index].position.x)}, ${format.format(plane.points[index].position.y)})',
            ].join(' · '),
          ),
        if (_selectedX case final selected? when _point == null)
          Text(
            [
              'x = ${format.format(selected)}',
              for (final (i, curve) in plane.curves.indexed)
                if (!_hidden.contains(i))
                  if (curve.formula.evaluate({..._values, 'x': selected})
                      case final y when y.isFinite)
                    '${curve.label} = ${format.format(y)}',
            ].join('   ·   '),
          ),
        for (final v in plane.variables)
          Padding(
            padding: const EdgeInsets.only(top: 6),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  '${v.name} = ${_values[v.name]!.toStringAsPrecision(4)}',
                  style: theme.textTheme.labelLarge,
                ),
                Slider(
                  value: _values[v.name]!,
                  min: v.min,
                  max: v.max,
                  onChanged: (value) =>
                      _interact(() => _values[v.name] = value),
                ),
              ],
            ),
          ),
      ],
    );
    return VisualizationCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        spacing: 6,
        children: [
          if (!duplicateTitle) VisualizationHeader(title: plane.title),
          if (widget.sourceView case final source?) ...[
            VisualizationMode(
              code: _showCode,
              onChanged: (value) => _interact(() => _showCode = value),
            ),
            VisualizationBody(code: _showCode, source: source, visual: visual),
          ] else
            visual,
        ],
      ),
    );
  }
}

String _equationLabel(String value) => value
    .toLowerCase()
    .replaceAll(RegExp(r'\s+'), '')
    .replaceFirst(RegExp(r'^(y|f\(x\))='), '')
    .replaceAll('·', '*')
    .replaceAll('×', '*')
    .replaceAll('−', '-')
    .replaceAll('²', '^2')
    .replaceAll('³', '^3');

class _PlanePainter extends CustomPainter {
  const _PlanePainter(
    this.plane,
    this.view,
    this.plot,
    this.vars,
    this.curves,
    this.points,
    this.shapes,
    this.scheme,
    this.labelStyle,
    this.scaler,
    this.format,
    this.selected,
    this.hidden,
  );

  final ChatMathPlane plane;
  final Rect view, plot;
  final Map<String, double> vars;
  final List<Color> curves, points, shapes;
  final ColorScheme scheme;
  final TextStyle labelStyle;
  final TextScaler scaler;
  final NumberFormat format;
  final double? selected;
  final Set<int> hidden;

  double px(double x) => plot.left + (x - view.left) * plot.width / view.width;
  double py(double y) =>
      plot.bottom - (y - view.top) * plot.height / view.height;

  TextPainter _text(String text, double maxWidth) => TextPainter(
    text: TextSpan(text: text, style: labelStyle),
    textDirection: TextDirection.ltr,
    textScaler: scaler,
    maxLines: 1,
    ellipsis: '…',
  )..layout(maxWidth: math.max(1, maxWidth));

  void _trace(Canvas canvas, Path path, Color color, double stroke) {
    final paint = Paint()
      ..style = PaintingStyle.stroke
      ..strokeCap = StrokeCap.round
      ..strokeJoin = StrokeJoin.round;
    if (visualizationOutline(color, scheme.surfaceContainerLow)
        case final outline?) {
      canvas.drawPath(
        path,
        paint
          ..strokeWidth = stroke + 2
          ..color = outline,
      );
    }
    canvas.drawPath(
      path,
      paint
        ..strokeWidth = stroke
        ..color = color,
    );
  }

  @override
  void paint(Canvas canvas, Size size) {
    if (plot.width < 20 || plot.height < 20) return;
    _grid(canvas, size);
    final occupied = <Rect>[];
    final labelled = plane.points.any((point) => point.label != null);
    void collision(Offset a, Offset b) {
      if (!labelled) return;
      final bounds = Rect.fromPoints(a, b).inflate(3);
      if (bounds.overlaps(plot)) occupied.add(bounds);
    }

    canvas.save();
    canvas.clipRect(plot);
    if (selected case final x? when x >= view.left && x <= view.right) {
      collision(Offset(px(x), plot.top), Offset(px(x), plot.bottom));
      canvas.drawLine(
        Offset(px(x), plot.top),
        Offset(px(x), plot.bottom),
        Paint()..color = scheme.onSurfaceVariant.withValues(alpha: .6),
      );
    }
    for (final (index, shape) in plane.shapes.indexed) {
      final vertices = shape.vertices
          .map((p) => Offset(px(p.x), py(p.y)))
          .toList();
      final path = Path()..addPolygon(vertices, shape.closed);
      final color = shapes[index];
      if (shape.closed) {
        canvas.drawPath(path, Paint()..color = color.withValues(alpha: .16));
      }
      _trace(canvas, path, color, 1.7);
      for (var i = 1; i < vertices.length; i++) {
        collision(vertices[i - 1], vertices[i]);
      }
      if (shape.closed) collision(vertices.last, vertices.first);
    }

    final samples = (plot.width * 1.25).round().clamp(100, 520);
    final values = Map<String, double>.of(vars);
    for (final (index, curve) in plane.curves.indexed) {
      if (hidden.contains(index)) continue;
      final path = Path();
      Offset? previous;
      for (var i = 0; i <= samples; i++) {
        final x = view.left + i * view.width / samples;
        values['x'] = x;
        final y = curve.formula.evaluate(values);
        if (!y.isFinite || y.abs() > 1e12) {
          previous = null;
          continue;
        }
        final point = Offset(px(x), py(y));
        if (previous == null ||
            (previous.dy - point.dy).abs() > plot.height * .75) {
          path.moveTo(point.dx, point.dy);
        } else {
          path.lineTo(point.dx, point.dy);
          collision(previous, point);
        }
        previous = point;
      }
      _trace(canvas, path, curves[index], 2.2);
    }

    final visible = <(Offset, String?)>[];
    for (final (index, item) in plane.points.indexed) {
      final point = Offset(px(item.position.x), py(item.position.y));
      if (point.dx < plot.left ||
          point.dx > plot.right ||
          point.dy < plot.top ||
          point.dy > plot.bottom) {
        continue;
      }
      final background = scheme.surfaceContainerLow;
      final outline = visualizationOutline(points[index], background);
      canvas.drawCircle(point, 5.3, Paint()..color = outline ?? background);
      canvas.drawCircle(point, 4, Paint()..color = points[index]);
      occupied.add(Rect.fromCircle(center: point, radius: 6));
      visible.add((point, item.label));
    }
    for (final (point, label) in visible) {
      if (label == null) continue;
      final text = _text(label, math.min(100, plot.width / 2));
      final candidates = [
        Offset(point.dx + 8, point.dy - text.height - 5),
        Offset(point.dx - text.width - 8, point.dy - text.height - 5),
        Offset(point.dx + 8, point.dy + 5),
        Offset(point.dx - text.width - 8, point.dy + 5),
        Offset(point.dx - text.width / 2, point.dy - text.height - 10),
        Offset(point.dx - text.width / 2, point.dy + 10),
        Offset(point.dx + 10, point.dy - text.height / 2),
        Offset(point.dx - text.width - 10, point.dy - text.height / 2),
      ];
      for (final offset in candidates) {
        final box = offset & text.size;
        if (plot.contains(box.topLeft) &&
            plot.contains(box.bottomRight) &&
            !occupied.any(box.inflate(1).overlaps)) {
          text.paint(canvas, offset);
          occupied.add(box.inflate(2));
          break;
        }
      }
      text.dispose();
    }
    canvas.restore();
  }

  void _grid(Canvas canvas, Size size) {
    final primary = Paint()..color = scheme.outlineVariant;
    final secondary = Paint()
      ..color = scheme.outlineVariant.withValues(alpha: .47)
      ..strokeWidth = .7;
    final axis = Paint()
      ..color = scheme.onSurfaceVariant
      ..strokeWidth = 1.35;
    final xAxis = py(0).clamp(plot.top, plot.bottom);
    final yAxis = px(0).clamp(plot.left, plot.right);
    final occupied = <Rect>[];

    void caption(
      String value,
      Offset location, {
      double align = 0,
      bool centerY = false,
      double? width,
    }) {
      final text = _text(value, width ?? math.max(1, plot.left - 7));
      final offset = Offset(
        (location.dx - text.width * align).clamp(
          0.0,
          math.max(0, size.width - text.width),
        ),
        (location.dy - (centerY ? text.height / 2 : 0)).clamp(
          0.0,
          math.max(0, size.height - text.height),
        ),
      );
      final box = (offset & text.size).inflate(2);
      if (!occupied.any(box.inflate(1).overlaps)) {
        text.paint(canvas, offset);
        occupied.add(box);
      }
      text.dispose();
    }

    caption('Y', Offset(yAxis, 1), align: .5);
    caption('X', Offset(plot.right + 8, xAxis), centerY: true);

    final unit = scaler.scale(labelStyle.fontSize ?? 11);
    for (final vertical in [true, false]) {
      final min = vertical ? view.left : view.top;
      final max = vertical ? view.right : view.bottom;
      final pixels = vertical ? plot.width : plot.height;
      final step = _step(
        (max - min) * math.max(38, unit * (vertical ? 4.7 : 2.8)) / pixels,
      );
      final subdivisions = step / (step * pixels / (max - min) > 60 ? 5 : 2);
      final count = (step / subdivisions).round();
      final first = (min / subdivisions - 1e-7).ceil();
      final last = (max / subdivisions + 1e-7).floor();
      for (var i = first; i <= last; i++) {
        final major = i % count == 0;
        final value = i * subdivisions;
        final at = vertical
            ? px(value).clamp(plot.left, plot.right)
            : py(value).clamp(plot.top, plot.bottom);
        final start = vertical ? Offset(at, plot.top) : Offset(plot.left, at);
        final end = vertical ? Offset(at, plot.bottom) : Offset(plot.right, at);
        canvas.drawLine(start, end, major ? primary : secondary);
        if (!major) continue;
        final label = format.format(value);
        if (vertical) {
          caption(
            label,
            Offset(at, plot.bottom + 6),
            align: .5,
            width: math.max(38, plot.width / 4),
          );
        } else {
          caption(label, Offset(plot.left - 6, at), align: 1, centerY: true);
        }
      }
    }

    canvas.drawLine(
      Offset(plot.left, xAxis),
      Offset(plot.right + 4, xAxis),
      axis,
    );
    canvas.drawLine(
      Offset(yAxis, plot.bottom),
      Offset(yAxis, plot.top - 4),
      axis,
    );
    canvas.drawPath(
      Path()
        ..moveTo(plot.right - 2, xAxis - 3.5)
        ..lineTo(plot.right + 4, xAxis)
        ..lineTo(plot.right - 2, xAxis + 3.5)
        ..moveTo(yAxis - 3.5, plot.top + 2)
        ..lineTo(yAxis, plot.top - 4)
        ..lineTo(yAxis + 3.5, plot.top + 2),
      axis..style = PaintingStyle.stroke,
    );
  }

  static double _step(double target) {
    final magnitude = math
        .pow(10, (math.log(target) / math.ln10).floor())
        .toDouble();
    final scaled = target / magnitude;
    return magnitude *
        [
          1,
          2,
          2.5,
          5,
          10,
        ].firstWhere((factor) => factor >= scaled, orElse: () => 10);
  }

  @override
  bool shouldRepaint(_PlanePainter old) =>
      old.view != view ||
      !setEquals(old.hidden, hidden) ||
      old.plot != plot ||
      !mapEquals(old.vars, vars) ||
      !listEquals(old.curves, curves) ||
      !listEquals(old.points, points) ||
      !listEquals(old.shapes, shapes) ||
      old.selected != selected ||
      old.scheme != scheme ||
      old.labelStyle != labelStyle ||
      old.scaler != scaler ||
      old.plane != plane ||
      old.format.locale != format.locale;
}
