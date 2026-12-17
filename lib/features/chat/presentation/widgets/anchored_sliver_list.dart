import 'package:flutter/rendering.dart';
import 'package:flutter/widgets.dart';

/// Keeps a visible message stationary when an answer changes size below it
/// in the reversed transcript. Scroll extents are estimates for lazy lists,
/// so the correction uses the offsets of the actual message children.
class AnchoredSliverList extends SliverList {
  const AnchoredSliverList({
    super.key,
    required super.delegate,
    required this.messageIds,
    required this.keepViewport,
  });

  final List<int> messageIds;
  final bool keepViewport;

  @override
  RenderSliverList createRenderObject(BuildContext context) => _AnchoredList(
    context as SliverMultiBoxAdaptorElement,
    messageIds,
    keepViewport,
  );

  @override
  void updateRenderObject(BuildContext context, RenderSliverList renderObject) {
    (renderObject as _AnchoredList)
      ..messageIds = messageIds
      ..keepViewport = keepViewport;
  }
}

class _AnchoredList extends RenderSliverList {
  _AnchoredList(
    RenderSliverBoxChildManager manager,
    this.messageIds,
    this.keepViewport,
  ) : super(childManager: manager);

  List<int> messageIds;
  bool keepViewport;
  Map<int, double> _visible = const {};
  double _frameworkCorrection = 0;

  @override
  void performLayout() {
    super.performLayout();
    if (geometry?.scrollOffsetCorrection case final correction?) {
      _frameworkCorrection += correction;
      return;
    }

    final visible = <int, double>{};
    double? anchorDelta;
    final start = constraints.scrollOffset;
    final end = start + constraints.remainingPaintExtent;
    for (var child = firstChild; child != null; child = childAfter(child)) {
      final index = indexOf(child);
      if (index >= messageIds.length) continue;
      final offset = childScrollOffset(child);
      if (offset == null) continue;
      final id = messageIds[index];
      final previous = _visible[id];
      // Index zero is the growing reply itself. Its position is intentionally
      // attached to the end of the conversation.
      if (keepViewport && index > 0 && previous != null) {
        anchorDelta ??= offset - previous - _frameworkCorrection;
      }
      if (offset < end && offset + paintExtentOf(child) > start) {
        visible[id] = offset;
      }
    }
    _frameworkCorrection = 0;
    _visible = visible;
    if (anchorDelta != null &&
        anchorDelta.abs() > 0.5 &&
        start + anchorDelta >= 0) {
      geometry = SliverGeometry(scrollOffsetCorrection: anchorDelta);
    }
  }
}
