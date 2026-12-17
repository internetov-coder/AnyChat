import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';

/// An indeterminate, tonal progress ring with the wavy Expressive treatment.
class ExpressiveLoader extends StatefulWidget {
  const ExpressiveLoader({super.key, this.size = 38, this.semanticsLabel});

  final double size;
  final String? semanticsLabel;

  @override
  State<ExpressiveLoader> createState() => _ExpressiveLoaderState();
}

class _ExpressiveLoaderState extends State<ExpressiveLoader>
    with SingleTickerProviderStateMixin {
  late final _cycle = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 1450),
  );

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (MediaQuery.disableAnimationsOf(context)) {
      _cycle.stop();
    } else if (!_cycle.isAnimating) {
      _cycle.repeat();
    }
  }

  @override
  void dispose() {
    _cycle.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final l10n = Localizations.of<AppLocalizations>(context, AppLocalizations);
    return Semantics(
      label: widget.semanticsLabel ?? l10n?.loading,
      child: SizedBox.square(
        dimension: widget.size,
        child: RepaintBoundary(
          child: CustomPaint(
            painter: _ProgressRing(
              _cycle,
              colors.primary,
              colors.secondaryContainer,
            ),
          ),
        ),
      ),
    );
  }
}

class _ProgressRing extends CustomPainter {
  _ProgressRing(this.cycle, this.color, this.track) : super(repaint: cycle);

  final Animation<double> cycle;
  final Color color;
  final Color track;

  @override
  void paint(Canvas canvas, Size size) {
    if (size.shortestSide < 6) return;
    final center = size.center(Offset.zero);
    final stroke = (size.shortestSide * .105).clamp(2.0, 4.0);
    final radius = size.shortestSide / 2 - stroke * .8;
    final phase = cycle.value * 2 * math.pi;
    final start = phase - math.pi / 2;
    final sweep = math.pi * (0.88 + .32 * math.cos(phase));
    final gap = stroke / radius * 1.55;
    final paint = Paint()
      ..style = PaintingStyle.stroke
      ..strokeWidth = stroke
      ..strokeCap = StrokeCap.round
      ..color = track;
    final rect = Rect.fromCircle(center: center, radius: radius);
    canvas.drawArc(
      rect,
      start + sweep + gap,
      2 * math.pi - sweep - gap * 2,
      false,
      paint,
    );

    final active = Path();
    const samples = 36;
    for (var i = 0; i <= samples; i++) {
      final t = i / samples;
      final angle = start + sweep * t;
      final wave = math.sin(t * math.pi) * math.sin(angle * 7 - phase * 5);
      final r = radius + stroke * .44 * wave;
      final point = center + Offset(math.cos(angle), math.sin(angle)) * r;
      if (i == 0) {
        active.moveTo(point.dx, point.dy);
      } else {
        active.lineTo(point.dx, point.dy);
      }
    }
    canvas.drawPath(active, paint..color = color);
  }

  @override
  bool shouldRepaint(covariant _ProgressRing oldDelegate) =>
      cycle != oldDelegate.cycle ||
      color != oldDelegate.color ||
      track != oldDelegate.track;
}
