import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:intl/intl.dart' show NumberFormat;

import '../../../../l10n/app_localizations.dart';
import '../../domain/chat_math.dart';

class ChatMathPlaneCard extends StatefulWidget {
  const ChatMathPlaneCard({super.key, required this.plane});
  final ChatMathPlane plane;

  @override
  State<ChatMathPlaneCard> createState() => _ChatMathPlaneCardState();
}

class _ChatMathPlaneCardState extends State<ChatMathPlaneCard> {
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
  Rect? _gestureStart;
  Offset? _gestureCenter;
  double? _selectedX;
  int? _point;

  void _zoom(double factor) => setState(() {
    _view = Rect.fromCenter(
      center: _view.center,
      width: (_view.width * factor).clamp(1e-5, 4e8),
      height: (_view.height * factor).clamp(1e-5, 4e8),
    );
  });

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final c = theme.colorScheme;
    final l = AppLocalizations.of(context);
    final plane = widget.plane;
    final palette = [
      c.primary,
      c.tertiary,
      c.secondary,
      c.error,
      c.onTertiaryContainer,
      c.onSecondaryContainer,
      c.inversePrimary,
      c.outline,
    ];
    final format = NumberFormat.compact(
      locale: Localizations.localeOf(context).toLanguageTag(),
    );
    return Card(
      margin: EdgeInsets.zero,
      clipBehavior: Clip.antiAlias,
      child: Padding(
        padding: const EdgeInsets.all(12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text(plane.title, style: theme.textTheme.titleMedium),
            const SizedBox(height: 8),
            LayoutBuilder(
              builder: (_, box) {
                final size = Size(box.maxWidth, 235);
                final margin = 22.0;
                final plot = Rect.fromLTWH(
                  margin,
                  8,
                  math.max(1, size.width - 2 * margin),
                  size.height - 26,
                );
                Offset coords(Offset p, Rect view) => Offset(
                  view.left + (p.dx - plot.left) / plot.width * view.width,
                  view.bottom - (p.dy - plot.top) / plot.height * view.height,
                );
                return Semantics(
                  label: plane.title,
                  child: GestureDetector(
                    behavior: HitTestBehavior.opaque,
                    onTapUp: (event) {
                      final p = coords(event.localPosition, _view);
                      var best = 17.0;
                      int? marker;
                      for (final (index, item) in plane.points.indexed) {
                        final dx =
                            (p.dx - item.position.x) * plot.width / _view.width;
                        final dy =
                            (p.dy - item.position.y) *
                            plot.height /
                            _view.height;
                        final distance = Offset(dx, dy).distance;
                        if (distance < best) {
                          best = distance;
                          marker = index;
                        }
                      }
                      setState(() {
                        _point = marker;
                        _selectedX = marker != null
                            ? plane.points[marker].position.x
                            : p.dx;
                      });
                    },
                    onScaleStart: (event) {
                      _gestureStart = _view;
                      _gestureCenter = event.localFocalPoint;
                    },
                    onScaleUpdate: (event) {
                      final start = _gestureStart!;
                      final center = coords(_gestureCenter!, start);
                      final scale = event.scale > 0 ? event.scale : 1.0;
                      final w = (start.width / scale).clamp(1e-5, 4e8);
                      final h = (start.height / scale).clamp(1e-5, 4e8);
                      final delta = event.localFocalPoint - plot.topLeft;
                      setState(
                        () => _view = Rect.fromLTWH(
                          center.dx - delta.dx * w / plot.width,
                          center.dy - h + delta.dy * h / plot.height,
                          w,
                          h,
                        ),
                      );
                    },
                    child: CustomPaint(
                      size: size,
                      painter: _PlanePainter(
                        plane,
                        _view,
                        plot,
                        Map.of(_values),
                        palette,
                        c,
                        format,
                        _selectedX,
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
                      Text(
                        curve.label,
                        style: theme.textTheme.labelMedium?.copyWith(
                          color: palette[i],
                        ),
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
                      onPressed: () => setState(() {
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
                '${plane.points[index].label} · (${format.format(plane.points[index].position.x)}, ${format.format(plane.points[index].position.y)})',
              ),
            if (_selectedX case final selected? when _point == null)
              Text(
                [
                  'x = ${format.format(selected)}',
                  for (final curve in plane.curves)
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
                          setState(() => _values[v.name] = value),
                    ),
                  ],
                ),
              ),
          ],
        ),
      ),
    );
  }
}

class _PlanePainter extends CustomPainter {
  const _PlanePainter(
    this.plane,
    this.view,
    this.plot,
    this.vars,
    this.palette,
    this.colors,
    this.format,
    this.selected,
  );
  final ChatMathPlane plane;
  final Rect view, plot;
  final Map<String, double> vars;
  final List<Color> palette;
  final ColorScheme colors;
  final NumberFormat format;
  final double? selected;

  Offset project(double x, double y) => Offset(
    plot.left + (x - view.left) * plot.width / view.width,
    plot.bottom - (y - view.top) * plot.height / view.height,
  );

  @override
  void paint(Canvas canvas, Size size) {
    final grid = Paint()..color = colors.outlineVariant;
    final axis = Paint()
      ..color = colors.outline
      ..strokeWidth = 1.25;
    void caption(String text, Offset offset) {
      final painter = TextPainter(
        text: TextSpan(
          text: text,
          style: TextStyle(fontSize: 10, color: colors.onSurfaceVariant),
        ),
        textDirection: TextDirection.ltr,
        maxLines: 1,
      )..layout(maxWidth: 48);
      painter.paint(
        canvas,
        Offset(
          offset.dx.clamp(0.0, math.max(0, size.width - painter.width)),
          offset.dy,
        ),
      );
      painter.dispose();
    }

    for (final vertical in [true, false]) {
      final min = vertical ? view.left : view.top;
      final max = vertical ? view.right : view.bottom;
      final exp = math
          .pow(10, (math.log((max - min) / 5) / math.ln10).floor())
          .toDouble();
      final step =
          exp *
          (((max - min) / 5 / exp).clamp(1, 10) > 5
              ? 10
              : ((max - min) / 5 / exp) > 2
              ? 5
              : 2);
      final start = (min / step).ceil();
      for (var i = start; i * step <= max && i < start + 12; i++) {
        final value = i * step;
        final tick = vertical
            ? project(value, view.top).dx
            : project(view.left, value).dy;
        if (vertical) {
          canvas.drawLine(
            Offset(tick, plot.top),
            Offset(tick, plot.bottom),
            i == 0 ? axis : grid,
          );
          caption(format.format(value), Offset(tick - 9, plot.bottom + 4));
        } else {
          canvas.drawLine(
            Offset(plot.left, tick),
            Offset(plot.right, tick),
            i == 0 ? axis : grid,
          );
          caption(format.format(value), Offset(0, tick - 6));
        }
      }
    }
    canvas.save();
    canvas.clipRect(plot);
    final values = Map<String, double>.of(vars);
    for (final (index, curve) in plane.curves.indexed) {
      final path = Path();
      Offset? previous;
      for (var i = 0; i <= 420; i++) {
        final x = view.left + i * view.width / 420;
        values['x'] = x;
        final y = curve.formula.evaluate(values);
        if (!y.isFinite || y.abs() > 1e12) {
          previous = null;
          continue;
        }
        final point = project(x, y);
        if (previous == null ||
            (previous.dy - point.dy).abs() > plot.height * .7) {
          path.moveTo(point.dx, point.dy);
        } else {
          path.lineTo(point.dx, point.dy);
        }
        previous = point;
      }
      canvas.drawPath(
        path,
        Paint()
          ..color = palette[index]
          ..style = PaintingStyle.stroke
          ..strokeWidth = 2,
      );
    }
    for (final shape in plane.shapes) {
      final path = Path()
        ..addPolygon(
          shape.vertices.map((p) => project(p.x, p.y)).toList(),
          shape.closed,
        );
      if (shape.closed) {
        canvas.drawPath(
          path,
          Paint()..color = colors.tertiary.withValues(alpha: .2),
        );
      }
      canvas.drawPath(
        path,
        Paint()
          ..color = colors.tertiary
          ..style = PaintingStyle.stroke
          ..strokeWidth = 1.8,
      );
    }
    for (final item in plane.points) {
      final point = project(item.position.x, item.position.y);
      canvas.drawCircle(point, 4, Paint()..color = colors.primary);
      caption(item.label, point + const Offset(6, -14));
    }
    if (selected case final x?) {
      final px = project(x, 0).dx;
      canvas.drawLine(Offset(px, plot.top), Offset(px, plot.bottom), axis);
    }
    canvas.restore();
  }

  @override
  bool shouldRepaint(_PlanePainter old) =>
      old.view != view ||
      old.vars.toString() != vars.toString() ||
      old.selected != selected ||
      old.colors != colors ||
      old.plane != plane ||
      old.format.locale != format.locale;
}
