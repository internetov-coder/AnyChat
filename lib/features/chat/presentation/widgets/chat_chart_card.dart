import 'dart:math' as math;

import 'package:flutter/foundation.dart' show listEquals;
import 'package:flutter/material.dart';
import 'package:intl/intl.dart' show NumberFormat;

import '../../../../l10n/app_localizations.dart';
import '../../domain/chat_chart.dart';
import 'visualization_palette.dart';

class ChatChartCard extends StatefulWidget {
  const ChatChartCard({super.key, required this.chart});

  final ChatChart chart;

  @override
  State<ChatChartCard> createState() => _ChatChartCardState();
}

class _ChatChartCardState extends State<ChatChartCard> {
  int _active = 0;

  @override
  void didUpdateWidget(covariant ChatChartCard oldWidget) {
    super.didUpdateWidget(oldWidget);
    _active = _active.clamp(0, widget.chart.labels.length - 1);
  }

  void _select(int index) {
    final next = index.clamp(0, widget.chart.labels.length - 1);
    if (_active != next) setState(() => _active = next);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final theme = Theme.of(context);
    final color = theme.colorScheme;
    final chart = widget.chart;
    final pie = chart.type == ChatChartType.pie;
    final icon = switch (chart.type) {
      ChatChartType.line => Icons.show_chart_rounded,
      ChatChartType.bar || ChatChartType.histogram => Icons.bar_chart_rounded,
      ChatChartType.scatter => Icons.scatter_plot_rounded,
      ChatChartType.heatmap => Icons.grid_on_rounded,
      ChatChartType.pie => Icons.donut_large_rounded,
    };
    final locale = Localizations.localeOf(context).toLanguageTag();
    final number = NumberFormat.decimalPatternDigits(
      locale: locale,
      decimalDigits: 6,
    )..minimumFractionDigits = 0;
    final compact = NumberFormat.compact(locale: locale);
    String pointLabel(int index) {
      final label = chart.labels[index];
      final positions = chart.x;
      if (positions == null) return label;
      final x = number.format(positions[index]);
      return label == x ? 'x = $x' : '$label · x = $x';
    }

    final palette = VisualizationPalette(theme.brightness);
    final dataColors = palette.resolve(
      pie
          ? [
              for (final (i, _) in chart.labels.indexed)
                chart.colors.elementAtOrNull(i) ??
                    (i == 0 ? chart.series.single.color : null),
            ]
          : [
              for (final (i, series) in chart.series.indexed)
                series.color ?? chart.colors.elementAtOrNull(i),
            ],
    );
    final heat = chart.type == ChatChartType.heatmap
        ? _HeatScale(chart, palette.heatColors(chart.colors))
        : null;
    String summary(int index) => [
      pointLabel(index),
      for (final series in chart.series)
        '${series.name} · ${number.format(series.values[index])}',
    ].join('\n');
    final values = chart.series.singleOrNull?.values;
    final total = pie
        ? values!.fold<double>(0, (sum, value) => sum + value)
        : 0.0;

    return Material(
      color: color.surfaceContainerLow,
      shape: RoundedRectangleBorder(
        side: BorderSide(color: color.outlineVariant),
        borderRadius: BorderRadius.circular(22),
      ),
      clipBehavior: Clip.antiAlias,
      child: Padding(
        padding: const EdgeInsets.fromLTRB(12, 12, 12, 8),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                DecoratedBox(
                  decoration: BoxDecoration(
                    color: color.secondaryContainer,
                    borderRadius: BorderRadius.circular(10),
                  ),
                  child: Padding(
                    padding: const EdgeInsets.all(7),
                    child: Icon(
                      icon,
                      color: color.onSecondaryContainer,
                      size: 18,
                    ),
                  ),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: Text(chart.title, style: theme.textTheme.titleMedium),
                ),
              ],
            ),
            if (chart.yLabel case final axis?)
              Padding(
                padding: const EdgeInsets.only(top: 9),
                child: Text(
                  axis,
                  style: theme.textTheme.labelSmall?.copyWith(
                    color: color.onSurfaceVariant,
                  ),
                ),
              ),
            const SizedBox(height: 6),
            LayoutBuilder(
              builder: (context, constraints) {
                final height = constraints.maxWidth < 300 ? 164.0 : 202.0;
                final size = Size(constraints.maxWidth, height);
                final painter = _ChartPainter(
                  chart,
                  dataColors,
                  heat,
                  color.surfaceContainerLow,
                  color.outlineVariant,
                  color.onSurfaceVariant,
                  theme.textTheme.labelSmall ?? const TextStyle(fontSize: 11),
                  compact,
                  _active,
                );
                return Semantics(
                  label: chart.title,
                  value: summary(_active),
                  increasedValue: _active + 1 < chart.labels.length
                      ? summary(_active + 1)
                      : null,
                  decreasedValue: _active > 0 ? summary(_active - 1) : null,
                  onIncrease: _active + 1 < chart.labels.length
                      ? () => _select(_active + 1)
                      : null,
                  onDecrease: _active > 0 ? () => _select(_active - 1) : null,
                  child: MouseRegion(
                    onHover: (event) =>
                        _select(painter.indexAt(event.localPosition, size)),
                    child: GestureDetector(
                      behavior: HitTestBehavior.opaque,
                      onTapUp: (tap) =>
                          _select(painter.indexAt(tap.localPosition, size)),
                      onLongPressMoveUpdate: (tap) =>
                          _select(painter.indexAt(tap.localPosition, size)),
                      child: CustomPaint(size: size, painter: painter),
                    ),
                  ),
                );
              },
            ),
            if (chart.xLabel case final axis?)
              Center(
                child: Text(
                  axis,
                  style: theme.textTheme.labelSmall?.copyWith(
                    color: color.onSurfaceVariant,
                  ),
                ),
              ),
            const SizedBox(height: 8),
            DecoratedBox(
              decoration: BoxDecoration(
                color: color.surfaceContainerHighest,
                borderRadius: BorderRadius.circular(14),
              ),
              child: Padding(
                padding: const EdgeInsets.symmetric(
                  horizontal: 11,
                  vertical: 8,
                ),
                child: Wrap(
                  spacing: 12,
                  runSpacing: 6,
                  children: [
                    Text(
                      pointLabel(_active),
                      style: theme.textTheme.labelLarge,
                    ),
                    for (final (index, series) in chart.series.indexed)
                      Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Icon(
                            Icons.circle,
                            size: 8,
                            color:
                                heat?.color(series, series.values[_active]) ??
                                dataColors[pie ? _active : index],
                          ),
                          const SizedBox(width: 5),
                          Flexible(
                            child: Text(
                              pie
                                  ? '${number.format(series.values[_active])} · ${NumberFormat.percentPattern(locale).format(series.values[_active] / total)}'
                                  : '${series.name} · ${number.format(series.values[_active])}',
                              style: theme.textTheme.labelMedium,
                            ),
                          ),
                        ],
                      ),
                  ],
                ),
              ),
            ),
            TextButton.icon(
              onPressed: () => _showData(context, number),
              icon: const Icon(Icons.table_rows_outlined, size: 18),
              label: Text(l10n.chartShowData),
            ),
          ],
        ),
      ),
    );
  }

  void _showData(BuildContext context, NumberFormat format) {
    final chart = widget.chart;
    final l10n = AppLocalizations.of(context);
    showModalBottomSheet<void>(
      context: context,
      showDragHandle: true,
      useSafeArea: true,
      isScrollControlled: true,
      builder: (sheet) => FractionallySizedBox(
        heightFactor: .8,
        child: Column(
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(16, 0, 16, 10),
              child: Text(
                chart.title,
                style: Theme.of(sheet).textTheme.titleLarge,
              ),
            ),
            Expanded(
              child: ListView.builder(
                padding: const EdgeInsets.fromLTRB(14, 0, 14, 16),
                itemCount: chart.labels.length,
                itemBuilder: (_, index) => Card(
                  child: ListTile(
                    selected: index == _active,
                    title: Text(chart.labels[index]),
                    subtitle: Text(
                      [
                        for (final series in chart.series)
                          '${series.name} · ${format.format(series.values[index])}',
                      ].join('\n'),
                    ),
                    onTap: () {
                      _select(index);
                      Navigator.pop(sheet);
                    },
                  ),
                ),
              ),
            ),
            SafeArea(
              top: false,
              minimum: const EdgeInsets.only(bottom: 6),
              child: TextButton(
                onPressed: () => Navigator.pop(sheet),
                child: Text(l10n.cancel),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _ChartPainter extends CustomPainter {
  const _ChartPainter(
    this.chart,
    this.colors,
    this.heat,
    this.background,
    this.grid,
    this.ink,
    this.style,
    this.format,
    this.active,
  );

  final ChatChart chart;
  final List<Color> colors;
  final _HeatScale? heat;
  final Color background;
  final Color grid;
  final Color ink;
  final TextStyle style;
  final NumberFormat format;
  final int active;

  Rect _bounds(Size size) =>
      Rect.fromLTRB(42, 9, size.width - 6, size.height - 21);

  @override
  void paint(Canvas canvas, Size size) {
    if (size.width < 64) return;
    if (chart.type == ChatChartType.pie) {
      _pie(canvas, size);
      return;
    }

    final bounds = _bounds(size);
    if (chart.type == ChatChartType.heatmap) {
      _heatmap(canvas, size, bounds);
      return;
    }
    final bar = chart.bars;
    final scatter = chart.type == ChatChartType.scatter;
    final (low, high) = _range();
    final (xMin, xMax) = _xRange();
    double x(int index) =>
        bounds.left + _relativeX(index, xMin, xMax) * bounds.width;
    double y(double value) =>
        bounds.bottom - (value - low) / (high - low) * bounds.height;
    final guide = Paint()
      ..color = grid
      ..strokeWidth = 1;
    final ticks = (chart.yAxis?.ticks ?? 5) - 1;
    for (var i = 0; i <= ticks; i++) {
      final value = low + (high - low) * i / ticks;
      final vertical = y(value);
      canvas.drawLine(
        Offset(bounds.left, vertical),
        Offset(bounds.right, vertical),
        guide,
      );
      _label(
        canvas,
        format.format(value),
        Offset(0, vertical - 7),
        maxWidth: 38,
      );
    }
    canvas.save();
    canvas.clipRect(bounds.inflate(5));
    canvas.drawLine(
      Offset(x(active), bounds.top),
      Offset(x(active), bounds.bottom),
      Paint()
        ..color = ink.withValues(alpha: .32)
        ..strokeWidth = 1,
    );
    for (final (index, series) in chart.series.indexed) {
      final paint = Paint()..color = colors[index];
      final border = visualizationOutline(colors[index], background);
      if (bar) {
        final slot = bounds.width / chart.labels.length;
        final width = (slot * .76 / chart.series.length).clamp(.5, 24.0);
        for (var i = 0; i < series.values.length; i++) {
          final px = x(i) + (index - chart.series.length / 2) * width;
          final a = y(0.0.clamp(low, high));
          final b = y(series.values[i]);
          final rect = Rect.fromLTRB(
            px,
            math.min(a, b),
            px + width * .88,
            math.max(a, b),
          );
          final bar = RRect.fromRectAndRadius(rect, const Radius.circular(3));
          if (border != null && !rect.isEmpty) {
            canvas.drawRRect(bar.inflate(1), Paint()..color = border);
          }
          canvas.drawRRect(bar, paint);
        }
      } else if (scatter) {
        for (final (i, value) in series.values.indexed) {
          final point = Offset(x(i), y(value));
          final radius = i == active ? 5.0 : 3.0;
          if (border != null) {
            canvas.drawCircle(point, radius + 1, Paint()..color = border);
          }
          canvas.drawCircle(point, radius, paint);
        }
      } else {
        final path = Path()..moveTo(x(0), y(series.values[0]));
        for (var i = 1; i < series.values.length; i++) {
          path.lineTo(x(i), y(series.values[i]));
        }
        paint
          ..style = PaintingStyle.stroke
          ..strokeCap = StrokeCap.round
          ..strokeJoin = StrokeJoin.round;
        final marker = Offset(x(active), y(series.values[active]));
        if (border != null) {
          canvas.drawPath(
            path,
            paint
              ..strokeWidth = 4.25
              ..color = border,
          );
          canvas.drawCircle(marker, 5, Paint()..color = border);
        }
        canvas.drawPath(
          path,
          paint
            ..strokeWidth = 2.25
            ..color = colors[index],
        );
        canvas.drawCircle(marker, 4, paint..style = PaintingStyle.fill);
      }
    }
    canvas.restore();
    if (chart.x != null && (chart.xAxis != null || scatter)) {
      final ticks = (chart.xAxis?.ticks ?? 4) - 1;
      for (var i = 0; i <= ticks; i++) {
        _label(
          canvas,
          format.format(xMin + (xMax - xMin) * i / ticks),
          Offset(bounds.left + bounds.width * i / ticks, bounds.bottom + 5),
          maxWidth: math.min(52.0, bounds.width / (ticks + 1)),
          centerWithin: size.width,
        );
      }
      return;
    }
    _categories(canvas, size, bounds, x);
  }

  void _categories(
    Canvas canvas,
    Size size,
    Rect bounds,
    double Function(int) x,
  ) {
    final last = chart.labels.length - 1;
    final middle = last ~/ 2;
    final middlePosition = (x(middle) - bounds.left) / bounds.width;
    final shown = {
      0,
      if (last >= 4 &&
          bounds.width >= 160 &&
          middlePosition >= .3 &&
          middlePosition <= .7)
        middle,
      last,
    };
    for (final i in shown) {
      _label(
        canvas,
        chart.labels[i],
        Offset(x(i), bounds.bottom + 5),
        maxWidth: math.min(52.0, bounds.width / shown.length),
        centerWithin: size.width,
      );
    }
  }

  void _pie(Canvas canvas, Size size) {
    final radius = math.min(size.width, size.height) * .36;
    final ring = Rect.fromCircle(
      center: size.center(Offset.zero),
      radius: radius,
    );
    final values = chart.series.single.values;
    final total = values.fold<double>(0, (sum, value) => sum + value);
    final paint = Paint()..style = PaintingStyle.stroke;
    var start = -math.pi / 2;
    for (final (i, value) in values.indexed) {
      final sweep = value / total * 2 * math.pi;
      if (sweep > 0) {
        final gap = math.min(.035, sweep * .25);
        final stroke = radius * (i == active ? .52 : .39);
        if (visualizationOutline(colors[i], background) case final outline?) {
          canvas.drawArc(
            ring,
            start + gap / 2,
            sweep - gap,
            false,
            paint
              ..color = outline
              ..strokeWidth = stroke + 2,
          );
        }
        canvas.drawArc(
          ring,
          start + gap / 2,
          sweep - gap,
          false,
          paint
            ..color = colors[i]
            ..strokeWidth = stroke,
        );
      }
      start += sweep;
    }
  }

  int indexAt(Offset point, Size size) {
    if (chart.type == ChatChartType.pie) {
      final p = point - size.center(Offset.zero);
      var angle = (math.atan2(p.dy, p.dx) + math.pi / 2) % (2 * math.pi);
      final values = chart.series.single.values;
      final total = values.fold<double>(0, (sum, value) => sum + value);
      for (final (index, value) in values.indexed) {
        angle -= value / total * 2 * math.pi;
        if (angle < 0) return index;
      }
      return active;
    }
    if (size.width < 64) return active;
    final bounds = _bounds(size);
    final ratio = (point.dx - bounds.left) / bounds.width;
    final (xMin, xMax) = _xRange();
    final (yMin, yMax) = _range();
    var nearest = 0;
    var best = double.infinity;
    for (var i = 0; i < chart.labels.length; i++) {
      final dx = (_relativeX(i, xMin, xMax) - ratio).abs() * bounds.width;
      final distance = chart.type == ChatChartType.scatter
          ? chart.series
                .map((series) {
                  final y =
                      bounds.bottom -
                      (series.values[i] - yMin) / (yMax - yMin) * bounds.height;
                  return Offset(dx, y - point.dy).distanceSquared;
                })
                .reduce(math.min)
          : dx;
      if (distance < best) {
        best = distance;
        nearest = i;
      }
    }
    return nearest;
  }

  (double, double) _range() {
    var low = chart.bars ? 0.0 : double.infinity;
    var high = chart.bars ? 0.0 : double.negativeInfinity;
    for (final group in chart.series) {
      for (final n in group.values) {
        low = math.min(low, n);
        high = math.max(high, n);
      }
    }
    return _withAxis(low, high, chart.yAxis);
  }

  (double, double) _xRange() {
    final values = chart.x;
    if (values == null) return (0.0, 1.0);
    var min = values.first, max = min;
    for (final n in values) {
      min = math.min(min, n);
      max = math.max(max, n);
    }
    return _withAxis(min, max, chart.xAxis);
  }

  static (double, double) _withAxis(double low, double high, ChartAxis? axis) {
    final width = math.max(1.0, (high - low) * .08);
    final min = axis?.min ?? low;
    final max = axis?.max ?? high;
    if (min < max) return (min, max);
    if (axis?.min != null) return (min, min + width);
    if (axis?.max != null) return (max - width, max);
    return (min - width, max + width);
  }

  double _relativeX(int index, double xMin, double xMax) {
    final positions = chart.x;
    final count = chart.labels.length;
    if (chart.bars || chart.type == ChatChartType.heatmap) {
      return (index + .5) / count;
    }
    if (positions != null) return (positions[index] - xMin) / (xMax - xMin);
    return count == 1 ? .5 : index / (count - 1);
  }

  void _heatmap(Canvas canvas, Size size, Rect bounds) {
    final width = bounds.width / chart.labels.length;
    final height = bounds.height / chart.series.length;
    for (final (row, group) in chart.series.indexed) {
      _label(
        canvas,
        group.name,
        Offset(0, bounds.top + height * (row + .5) - 6),
        maxWidth: 38,
      );
      for (final (col, value) in group.values.indexed) {
        final rect = Rect.fromLTWH(
          bounds.left + col * width,
          bounds.top + row * height,
          width,
          height,
        );
        final cell = RRect.fromRectAndRadius(
          rect.deflate(math.min(.9, width / 4)),
          const Radius.circular(3),
        );
        canvas.drawRRect(cell, Paint()..color = heat!.color(group, value));
        if (col == active) {
          canvas.drawRRect(
            cell,
            Paint()
              ..color = ink
              ..strokeWidth = 1.3
              ..style = PaintingStyle.stroke,
          );
        }
      }
    }
    _categories(canvas, size, bounds, (i) => bounds.left + (i + .5) * width);
  }

  void _label(
    Canvas canvas,
    String text,
    Offset offset, {
    required double maxWidth,
    double? centerWithin,
  }) {
    final painter = TextPainter(
      text: TextSpan(
        text: text,
        style: style.copyWith(color: ink),
      ),
      textDirection: TextDirection.ltr,
      maxLines: 1,
      ellipsis: '…',
    )..layout(maxWidth: maxWidth);
    final left = centerWithin == null
        ? offset.dx
        : (offset.dx - painter.width / 2).clamp(
            0.0,
            centerWithin - painter.width,
          );
    painter.paint(canvas, Offset(left, offset.dy));
    painter.dispose();
  }

  @override
  bool shouldRepaint(covariant _ChartPainter oldDelegate) =>
      oldDelegate.chart != chart ||
      !listEquals(oldDelegate.colors, colors) ||
      !listEquals(oldDelegate.heat?.colors, heat?.colors) ||
      oldDelegate.active != active ||
      oldDelegate.background != background ||
      oldDelegate.grid != grid ||
      oldDelegate.ink != ink ||
      oldDelegate.style != style ||
      oldDelegate.format.locale != format.locale;
}

class _HeatScale {
  _HeatScale(ChatChart chart, this.colors) {
    final values = chart.series.expand((row) => row.values);
    final lower = values.reduce(math.min);
    final upper = values.reduce(math.max);
    min = chart.yAxis?.min ?? lower;
    max = chart.yAxis?.max ?? upper;
    if (min >= max) {
      if (chart.yAxis?.max != null) {
        min = max - 1;
      } else {
        max = min + 1;
      }
    }
  }

  final List<Color> colors;
  late double min, max;

  Color color(ChartSeries group, double value) {
    final progress = ((value - min) / (max - min)).clamp(0.0, 1.0);
    if (group.color case final override?) {
      final end = Color(override);
      return Color.lerp(colors.first, end, progress)!;
    }
    return heatValue(colors, progress);
  }
}
