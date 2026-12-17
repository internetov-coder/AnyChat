import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';

import '../../../../l10n/app_localizations.dart';

class VisualizationCard extends StatelessWidget {
  const VisualizationCard({super.key, required this.child});

  final Widget child;

  @override
  Widget build(BuildContext context) => Material(
    color: Theme.of(context).colorScheme.surfaceContainerLow,
    borderRadius: BorderRadius.circular(22),
    clipBehavior: Clip.antiAlias,
    child: Padding(padding: const EdgeInsets.all(12), child: child),
  );
}

class VisualizationHeader extends StatelessWidget {
  const VisualizationHeader({
    super.key,
    required this.title,
    this.icon,
    this.actions = const [],
  });

  final String title;
  final IconData? icon;
  final List<Widget> actions;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Row(
      children: [
        if (icon case final icon?) ...[
          Icon(icon, color: theme.colorScheme.onSurfaceVariant, size: 19),
          const SizedBox(width: 8),
        ],
        Expanded(child: Text(title, style: theme.textTheme.titleMedium)),
        ...actions,
      ],
    );
  }
}

class VisualizationMode extends StatelessWidget {
  const VisualizationMode({
    super.key,
    required this.code,
    required this.onChanged,
  });

  final bool code;
  final ValueChanged<bool> onChanged;

  @override
  Widget build(BuildContext context) {
    final l = AppLocalizations.of(context);
    return Align(
      alignment: AlignmentDirectional.centerStart,
      child: SegmentedButton<bool>(
        showSelectedIcon: false,
        style: const ButtonStyle(visualDensity: VisualDensity.compact),
        segments: [
          ButtonSegment(value: false, label: Text(l.genVisualization)),
          ButtonSegment(value: true, label: Text(l.codeBlockLabel)),
        ],
        selected: {code},
        onSelectionChanged: (value) => onChanged(value.single),
      ),
    );
  }
}

/// Preserve a chart or a diagram's viewport while its source is visible.
class VisualizationBody extends StatelessWidget {
  const VisualizationBody({
    super.key,
    required this.code,
    required this.source,
    required this.visual,
  });

  final bool code;
  final Widget source, visual;

  @override
  Widget build(BuildContext context) => AnimatedSize(
    duration: MediaQuery.disableAnimationsOf(context)
        ? Duration.zero
        : const Duration(milliseconds: 160),
    alignment: Alignment.topCenter,
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Visibility(visible: !code, maintainState: true, child: visual),
        if (code) source,
      ],
    ),
  );
}

/// Viewport gestures embedded in selectable Markdown. Claim a two-finger
/// gesture before the surrounding selection recognizer takes one of the touches.
class VisualizationGestures extends StatelessWidget {
  const VisualizationGestures({
    super.key,
    this.onTap,
    required this.onStart,
    required this.onUpdate,
    this.panEnabled = true,
    required this.child,
  });

  final ValueChanged<TapUpDetails>? onTap;
  final GestureScaleStartCallback onStart;
  final GestureScaleUpdateCallback onUpdate;
  final bool panEnabled;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    final touchSlop =
        MediaQuery.gestureSettingsOf(context).touchSlop ?? kTouchSlop;
    return RawGestureDetector(
      behavior: HitTestBehavior.opaque,
      gestures: {
        if (onTap != null)
          TapGestureRecognizer:
              GestureRecognizerFactoryWithHandlers<TapGestureRecognizer>(
                TapGestureRecognizer.new,
                (tap) => tap.onTapUp = onTap,
              ),
        _VisualizationScaleRecognizer:
            GestureRecognizerFactoryWithHandlers<_VisualizationScaleRecognizer>(
              _VisualizationScaleRecognizer.new,
              (scale) => scale
                ..gestureSettings = DeviceGestureSettings(
                  touchSlop: panEnabled ? touchSlop / 2 : 10000,
                )
                ..onStart = onStart
                ..onUpdate = onUpdate,
            ),
      },
      child: child,
    );
  }
}

class _VisualizationScaleRecognizer extends ScaleGestureRecognizer {
  @override
  void handleEvent(PointerEvent event) {
    super.handleEvent(event);
    if (event is PointerDownEvent && pointerCount == 2) {
      resolve(GestureDisposition.accepted);
    }
  }
}

mixin KeepInteractedVisualization<T extends StatefulWidget>
    on State<T>, AutomaticKeepAliveClientMixin<T> {
  bool _interacted = false;

  @override
  bool get wantKeepAlive => _interacted;

  void keepVisualization() {
    if (_interacted) return;
    _interacted = true;
    updateKeepAlive();
  }
}
