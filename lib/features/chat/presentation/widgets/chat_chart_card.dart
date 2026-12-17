import 'dart:math' as math;

import 'package:flutter/foundation.dart' show listEquals;
import 'package:flutter/material.dart';
import 'package:intl/intl.dart' show NumberFormat;

import '../../../../l10n/app_localizations.dart';
import '../../domain/chat_chart.dart';
import 'visualization_card.dart';
import 'visualization_palette.dart';

class ChatChartCard extends StatefulWidget {
  const ChatChartCard({super.key, required this.chart});

  final ChatChart chart;

  @override
  State<ChatChartCard> createState() => _ChatChartCardState();
}

class _ChatChartCardState extends State<ChatChartCard>
    with
        AutomaticKeepAliveClientMixin<ChatChartCard>,
        KeepInteractedVisualization<ChatChartCard> {
  int _active = 0;
  int? _activeHeatRow;
  final _heatScroll = ScrollController();

  @override
  void dispose() {
    _heatScroll.dispose();
    super.dispose();
  }

  @override
  void didUpdateWidget(covariant ChatChartCard oldWidget) {
    super.didUpdateWidget(oldWidget);
    _active = _active.clamp(0, widget.chart.labels.length - 1);
  }

  void _select(int index) {
    final next = index.clamp(0, widget.chart.labels.length - 1);
    if (_active != next) {
      keepVisualization();
      setState(() => _active = next);
    }
  }

  @override
  Widget build(BuildContext context) {
    super.build(context);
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

    return VisualizationCard(
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          VisualizationHeader(title: chart.title, icon: icon),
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
          if (heat != null)
            _HeatGrid(
              chart: chart,
              scale: heat,
              format: number,
              compact: compact,
              controller: _heatScroll,
              activeColumn: _active,
              activeRow: _activeHeatRow,
              onScroll: keepVisualization,
              onSelect: (row, column) {
                keepVisualization();
                setState(() {
                  _activeHeatRow = row;
                  _active = column;
                });
              },
            )
          else
            LayoutBuilder(
              builder: (context, constraints) {
                final height = constraints.maxWidth < 300 ? 164.0 : 202.0;
                final size = Size(constraints.maxWidth, height);
                final painter = _ChartPainter(
                  chart,
                  dataColors,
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
          if (heat == null) ...[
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
                            color: dataColors[pie ? _active : index],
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
          ],
          TextButton.icon(
            onPressed: () => _showData(context, number),
            icon: const Icon(Icons.table_rows_outlined, size: 18),
            label: Text(l10n.chartShowData),
          ),
        ],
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
    this.background,
    this.grid,
    this.ink,
    this.style,
    this.format,
    this.active,
  );

  final ChatChart chart;
  final List<Color> colors;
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
    if (chart.bars) {
      return (index + .5) / count;
    }
    if (positions != null) return (positions[index] - xMin) / (xMax - xMin);
    return count == 1 ? .5 : index / (count - 1);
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
    final requestedMin = chart.yAxis?.min, requestedMax = chart.yAxis?.max;
    final pad = math.max(1.0, (upper - lower) * .05);
    min =
        requestedMin ??
        (requestedMax != null && lower >= requestedMax
            ? requestedMax - pad
            : lower);
    max =
        requestedMax ??
        (requestedMin != null && upper <= requestedMin
            ? requestedMin + pad
            : upper);
  }

  final List<Color> colors;
  late final double min, max;

  List<Color> stops(ChartSeries? row) => switch (row?.color) {
    final int end => [colors.first, Color(end)],
    null => colors,
  };

  Color color(List<Color> gradient, double value) =>
      heatValue(gradient, min == max ? .5 : (value - min) / (max - min));
}

class _HeatGrid extends StatelessWidget {
  const _HeatGrid({
    required this.chart,
    required this.scale,
    required this.format,
    required this.compact,
    required this.controller,
    required this.activeColumn,
    required this.activeRow,
    required this.onScroll,
    required this.onSelect,
  });

  final ChatChart chart;
  final _HeatScale scale;
  final NumberFormat format, compact;
  final ScrollController controller;
  final int activeColumn;
  final int? activeRow;
  final VoidCallback onScroll;
  final void Function(int row, int column) onSelect;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final label = theme.textTheme.labelSmall!;
    final labelSize = MediaQuery.textScalerOf(context)
        .scale(label.fontSize ?? 11);
    final rowHeight = (labelSize * 2.2 + 8).clamp(33.0, 75.0);
    final headerHeight = labelSize * 2.5 + 6;
    final legend = scale.stops(
      activeRow == null ? null : chart.series[activeRow!],
    );
    final gradients = chart.series.map(scale.stops).toList(growable: false);
    return Column(
      spacing: 7,
      children: [
        LayoutBuilder(
          builder: (context, constraints) {
            final left = math.min(
              constraints.maxWidth * .34,
              math.max(47.0, labelSize * 6.3),
            );
            final available = math.max(1.0, constraints.maxWidth - left);
            final slot = (available / chart.labels.length).clamp(
              math.max(38.0, labelSize * 3.7),
              math.max(88.0, labelSize * 5),
            );
            final scrollable = slot * chart.labels.length > available + .1;
            Widget caption(String text, {required bool row}) => Tooltip(
              message: text,
              child: Text(
                text,
                style: label.copyWith(color: colors.onSurfaceVariant),
                textAlign: row ? TextAlign.start : TextAlign.center,
                overflow: TextOverflow.ellipsis,
                maxLines: 2,
              ),
            );
            return Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                SizedBox(
                  width: left,
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      SizedBox(height: headerHeight),
                      for (final group in chart.series)
                        SizedBox(
                          height: rowHeight,
                          child: Padding(
                            padding: const EdgeInsetsDirectional.only(end: 5),
                            child: Align(
                              alignment: AlignmentDirectional.centerStart,
                              child: caption(group.name, row: true),
                            ),
                          ),
                        ),
                    ],
                  ),
                ),
                Expanded(
                  child: SizedBox(
                    height:
                        headerHeight +
                        chart.series.length * rowHeight +
                        (scrollable ? 6 : 0),
                    child: NotificationListener<ScrollStartNotification>(
                      onNotification: (_) {
                        onScroll();
                        return false;
                      },
                      child: Scrollbar(
                        controller: controller,
                        thumbVisibility: scrollable,
                        child: ListView.builder(
                          controller: controller,
                          primary: false,
                          scrollDirection: Axis.horizontal,
                          physics: scrollable
                              ? null
                              : const NeverScrollableScrollPhysics(),
                          itemExtent: slot.toDouble(),
                          itemCount: chart.labels.length,
                          itemBuilder: (context, column) => Column(
                            children: [
                              SizedBox(
                                height: headerHeight,
                                child: Center(
                                  child: caption(
                                    chart.labels[column],
                                    row: false,
                                  ),
                                ),
                              ),
                              for (final (row, series) in chart.series.indexed)
                                _cell(
                                  series.values[column],
                                  scale.color(
                                    gradients[row],
                                    series.values[column],
                                  ),
                                  rowHeight,
                                  selected:
                                      column == activeColumn &&
                                      row == activeRow,
                                  onTap: () => onSelect(row, column),
                                  label: label,
                                ),
                            ],
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
              ],
            );
          },
        ),
        Row(
          children: [
            Flexible(
              child: Text(
                format.format(scale.min),
                style: label,
                overflow: TextOverflow.ellipsis,
              ),
            ),
            const SizedBox(width: 8),
            Expanded(
              flex: 3,
              child: Container(
                height: 8,
                decoration: BoxDecoration(
                  borderRadius: BorderRadius.circular(10),
                  gradient: LinearGradient(colors: legend),
                ),
              ),
            ),
            const SizedBox(width: 8),
            Flexible(
              child: Text(
                format.format(scale.max),
                style: label,
                overflow: TextOverflow.ellipsis,
              ),
            ),
          ],
        ),
      ],
    );
  }

  Widget _cell(
    double value,
    Color fill,
    double height, {
    required bool selected,
    required VoidCallback onTap,
    required TextStyle label,
  }) {
    final full = format.format(value);
    final readable = full.length > 7 ? compact.format(value) : full;
    final ink = fill.computeLuminance() > .179 ? Colors.black : Colors.white;
    final radius = BorderRadius.circular(5);
    return SizedBox(
      height: height,
      width: double.infinity,
      child: Padding(
        padding: const EdgeInsets.all(1),
        child: Material(
          color: fill,
          shape: RoundedRectangleBorder(
            borderRadius: radius,
            side: selected
                ? BorderSide(color: ink, width: 1.5)
                : BorderSide.none,
          ),
          clipBehavior: Clip.antiAlias,
          child: Semantics(
            selected: selected,
            child: Tooltip(
              message: full,
              child: InkWell(
                onTap: onTap,
                child: Center(
                  child: Padding(
                    padding: const EdgeInsets.symmetric(horizontal: 3),
                    child: Text(
                      readable,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: label.copyWith(
                        color: ink,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}
