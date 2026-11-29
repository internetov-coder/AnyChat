import 'package:flutter/material.dart';

/// The same mark is used in the welcome screen, history and assistant replies.
class AnyChatMark extends StatelessWidget {
  const AnyChatMark({super.key, required this.size});

  final double size;

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    return ExcludeSemantics(
      child: DecoratedBox(
        decoration: BoxDecoration(
          borderRadius: BorderRadius.circular(size * .30),
          gradient: LinearGradient(
            begin: Alignment.topLeft,
            end: Alignment.bottomRight,
            colors: [colors.primary, colors.tertiary],
          ),
        ),
        child: CustomPaint(
          size: Size.square(size),
          painter: _MarkPainter(colors.onPrimary),
        ),
      ),
    );
  }
}

class _MarkPainter extends CustomPainter {
  const _MarkPainter(this.color);

  final Color color;

  @override
  void paint(Canvas canvas, Size size) {
    canvas.save();
    canvas.scale(size.width / 32, size.height / 32);
    final stroke = Paint()
      ..color = color
      ..style = PaintingStyle.stroke
      ..strokeWidth = 1.8
      ..strokeCap = StrokeCap.round
      ..strokeJoin = StrokeJoin.round;
    canvas.drawPath(
      Path()
        ..moveTo(8, 21)
        ..lineTo(15, 10)
        ..lineTo(22, 21)
        ..lineTo(11, 21),
      stroke,
    );
    canvas.drawLine(const Offset(15, 25), const Offset(25, 25), stroke);
    canvas.drawCircle(const Offset(24, 10), 1.65, Paint()..color = color);
    canvas.restore();
  }

  @override
  bool shouldRepaint(_MarkPainter oldDelegate) => oldDelegate.color != color;
}
