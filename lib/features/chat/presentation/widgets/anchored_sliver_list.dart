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
  Map<int, ({double offset, double extent})> _visible = const {};
  double _frameworkCorrection = 0;

  @override
  void performLayout() {
    super.performLayout();
    if (geometry?.scrollOffsetCorrection case final correction?) {
      _frameworkCorrection += correction;
      return;
    }

    final visible = <int, ({double offset, double extent})>{};
    double? anchorDelta;
    double? replyDelta;
    final start = constraints.scrollOffset;
    final end = start + constraints.remainingPaintExtent;
    for (var child = firstChild; child != null; child = childAfter(child)) {
      final index = indexOf(child);
      if (index >= messageIds.length) continue;
      final offset = childScrollOffset(child);
      if (offset == null) continue;
      final id = messageIds[index];
      final previous = _visible[id];
      final extent = paintExtentOf(child);
      if (keepViewport && previous != null) {
        final movement = offset - previous.offset - _frameworkCorrection;
        if (index == 0) {
          // The reply's top is its far edge in the reversed list.
          replyDelta = movement + extent - previous.extent;
        } else {
          anchorDelta ??= movement;
        }
      }
      if (offset < end && offset + extent > start) {
        visible[id] = (offset: offset, extent: extent);
      }
    }
    _frameworkCorrection = 0;
    _visible = visible;
    anchorDelta ??= replyDelta;
    if (anchorDelta != null &&
        anchorDelta.abs() > 0.5 &&
        start + anchorDelta >= 0) {
      geometry = SliverGeometry(scrollOffsetCorrection: anchorDelta);
    }
  }
}
