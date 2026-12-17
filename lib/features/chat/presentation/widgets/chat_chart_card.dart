import 'dart:math' as math;

import 'package:flutter/foundation.dart' show listEquals;
import 'package:flutter/material.dart';
import 'package:intl/intl.dart' show NumberFormat;

import '../../../../l10n/app_localizations.dart';
import '../../domain/chat_chart.dart';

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
      ChatChartType.bar => Icons.bar_chart_rounded,
      ChatChartType.pie => Icons.donut_large_rounded,
    };
    final locale = Localizations.localeOf(context).toLanguageTag();
    final number = NumberFormat.decimalPatternDigits(
      locale: locale,
      decimalDigits: 6,
    )..minimumFractionDigits = 0;
    final compact = NumberFormat.compact(locale: locale);
    final palette = [
      color.primary,
      color.tertiary,
      color.secondary,
      color.error,
      color.inversePrimary,
      color.onTertiaryContainer,
      color.onSecondaryContainer,
      color.outline,
    ];
    String summary(int index) => [
      chart.labels[index],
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
                  palette,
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
                  child: GestureDetector(
                    behavior: HitTestBehavior.opaque,
                    onTapUp: (tap) =>
                        _select(painter.indexAt(tap.localPosition, size)),
                    child: CustomPaint(size: size, painter: painter),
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
                      chart.labels[_active],
                      style: theme.textTheme.labelLarge,
                    ),
                    for (final (index, series) in chart.series.indexed)
                      Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Icon(
                            Icons.circle,
                            size: 8,
                            color: palette[pie ? _active : index],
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
    this.grid,
    this.ink,
    this.style,
    this.format,
    this.active,
  );

  final ChatChart chart;
  final List<Color> colors;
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
    final bar = chart.type == ChatChartType.bar;
    var low = bar ? 0.0 : chart.series.first.values.first;
    var high = low;
    for (final group in chart.series) {
      for (final value in group.values) {
        low = math.min(low, value);
        high = math.max(high, value);
      }
    }
    if (low == high) {
      final spread = math.max(low.abs() * .08, 1.0);
      low -= spread;
      high += spread;
    }
    double y(double value) =>
        bounds.bottom - (value - low) / (high - low) * bounds.height;
    double x(int index) => bounds.left + _relativeX(index) * bounds.width;
    final guide = Paint()
      ..color = grid
      ..strokeWidth = 1;
    for (var i = 0; i <= 4; i++) {
      final value = low + (high - low) * i / 4;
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
    canvas.drawLine(
      Offset(x(active), bounds.top),
      Offset(x(active), bounds.bottom),
      Paint()
        ..color = ink.withValues(alpha: .32)
        ..strokeWidth = 1,
    );
    for (final (index, series) in chart.series.indexed) {
      final paint = Paint()..color = colors[index];
      if (bar) {
        final slot = bounds.width / chart.labels.length;
        final width = (slot * .76 / chart.series.length).clamp(.5, 24.0);
        for (var i = 0; i < series.values.length; i++) {
          final px = x(i) + (index - chart.series.length / 2) * width;
          final a = y(0);
          final b = y(series.values[i]);
          final rect = Rect.fromLTRB(
            px,
            math.min(a, b),
            px + width * .88,
            math.max(a, b),
          );
          canvas.drawRRect(
            RRect.fromRectAndRadius(rect, const Radius.circular(3)),
            paint,
          );
        }
      } else {
        final path = Path()..moveTo(x(0), y(series.values[0]));
        for (var i = 1; i < series.values.length; i++) {
          path.lineTo(x(i), y(series.values[i]));
        }
        canvas.drawPath(
          path,
          paint
            ..style = PaintingStyle.stroke
            ..strokeWidth = 2.25
            ..strokeCap = StrokeCap.round
            ..strokeJoin = StrokeJoin.round,
        );
        canvas.drawCircle(
          Offset(x(active), y(series.values[active])),
          4,
          paint..style = PaintingStyle.fill,
        );
      }
    }
    final last = chart.labels.length - 1;
    final middle = last ~/ 2;
    final middlePosition = _relativeX(middle);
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
        canvas.drawArc(
          ring,
          start + gap / 2,
          sweep - gap,
          false,
          paint
            ..color = colors[i]
            ..strokeWidth = radius * (i == active ? .52 : .39),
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
    var nearest = 0;
    for (var i = 1; i < chart.labels.length; i++) {
      if ((_relativeX(i) - ratio).abs() < (_relativeX(nearest) - ratio).abs()) {
        nearest = i;
      }
    }
    return nearest;
  }

  double _relativeX(int index) {
    final positions = chart.x;
    final count = chart.labels.length;
    if (count == 1) return .5;
    if (chart.type == ChatChartType.bar) return (index + .5) / count;
    return positions == null
        ? index / (count - 1)
        : (positions[index] - positions.first) /
              (positions.last - positions.first);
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
      oldDelegate.grid != grid ||
      oldDelegate.ink != ink ||
      oldDelegate.style != style ||
      oldDelegate.format.locale != format.locale;
}
