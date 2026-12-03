import 'package:flutter/material.dart';

class SegmentedSurface extends StatelessWidget {
  const SegmentedSurface({
    super.key,
    required this.child,
    required this.first,
    required this.last,
    this.selected = false,
  });

  final Widget child;
  final bool first;
  final bool last;
  final bool selected;

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    return Padding(
      padding: EdgeInsets.only(bottom: last ? 0 : 4),
      child: Material(
        clipBehavior: Clip.antiAlias,
        color: selected
            ? colors.secondaryContainer
            : colors.surfaceContainerLow,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.vertical(
            top: Radius.circular(first ? 24 : 8),
            bottom: Radius.circular(last ? 24 : 8),
          ),
        ),
        child: child,
      ),
    );
  }
}
