import 'package:flutter/material.dart';

import '../../../../l10n/app_localizations.dart';
import '../../domain/models.dart';
import '../../../../core/widgets/expressive_loader.dart';
import 'anchored_sliver_list.dart';

const _chatMotion = Duration(milliseconds: 220);

Duration chatMotionDuration(BuildContext context) =>
    MediaQuery.disableAnimationsOf(context) ? Duration.zero : _chatMotion;

class ChatTimeline extends StatefulWidget {
  const ChatTimeline({
    super.key,
    required this.messages,
    required this.itemBuilder,
    this.animateInitialMessages = false,
    this.onLoadOlder,
    this.loadingOlder = false,
    this.olderError = false,
    this.onReturnToLatest,
  });

  final List<Message> messages;
  final Widget Function(Message message, int index) itemBuilder;
  final bool animateInitialMessages;
  final VoidCallback? onLoadOlder;
  final bool loadingOlder;
  final bool olderError;
  final VoidCallback? onReturnToLatest;

  @override
  State<ChatTimeline> createState() => _ChatTimelineState();
}

class _ChatTimelineState extends State<ChatTimeline> {
  final _scroll = ScrollController();
  final _appearing = <int>{};
  late Map<int, int> _indices;
  bool _readingHistory = false;
  bool _jumping = false;

  @override
  void initState() {
    super.initState();
    _updateIndices();
    _scroll.addListener(_checkOffset);
    if (widget.animateInitialMessages) {
      _appearing.addAll(widget.messages.reversed.take(2).map((m) => m.id));
    }
  }

  @override
  void didUpdateWidget(covariant ChatTimeline oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (identical(widget.messages, oldWidget.messages)) return;
    _updateIndices();
    final oldLast = oldWidget.messages.lastOrNull?.id;
    final newLast = widget.messages.lastOrNull?.id;
    if (oldLast == newLast) return;

    final added = widget.messages.reversed
        .takeWhile((message) => oldLast == null || message.id > oldLast)
        .take(3);
    _appearing.retainWhere(_indices.containsKey);
    _appearing.addAll(added.map((m) => m.id));
  }

  void _updateIndices() {
    final length = widget.messages.length;
    _indices = {
      for (final (index, message) in widget.messages.indexed)
        message.id: length - 1 - index,
    };
  }

  void _checkOffset() {
    final reading = _scroll.offset > 24;
    if (reading != _readingHistory) {
      setState(() => _readingHistory = reading);
    }
  }

  Future<void> _toLatest() async {
    if (!_scroll.hasClients || _jumping) return;
    final duration = chatMotionDuration(context);
    setState(() => _jumping = true);
    try {
      if (duration == Duration.zero) {
        _scroll.jumpTo(0);
      } else {
        await _scroll.animateTo(
          0,
          duration: duration,
          curve: Curves.easeOutCubic,
        );
      }
    } finally {
      if (mounted) setState(() => _jumping = false);
    }
  }

  @override
  void dispose() {
    _scroll.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final messages = widget.messages;
    final duration = chatMotionDuration(context);
    final showOlder = widget.onLoadOlder != null;
    return Stack(
      children: [
        CustomScrollView(
          controller: _scroll,
          reverse: true,
          slivers: [
            SliverPadding(
              padding: const EdgeInsets.symmetric(vertical: 8),
              sliver: AnchoredSliverList(
                messageIds: [
                  for (final message in messages.reversed) message.id,
                ],
                keepViewport: _readingHistory && !_jumping,
                delegate: SliverChildBuilderDelegate(
                  (context, index) {
                    if (index == messages.length) {
                      return Padding(
                        padding: const EdgeInsets.fromLTRB(16, 4, 16, 12),
                        child: Center(
                          child: FilledButton.tonalIcon(
                            onPressed: widget.loadingOlder
                                ? null
                                : widget.onLoadOlder,
                            icon: widget.loadingOlder
                                ? const ExpressiveLoader(size: 16)
                                : Icon(
                                    widget.olderError
                                        ? Icons.refresh_rounded
                                        : Icons.history_rounded,
                                  ),
                            label: Text(
                              widget.loadingOlder
                                  ? l10n.loading
                                  : widget.olderError
                                  ? l10n.retry
                                  : l10n.chatLoadOlder,
                            ),
                          ),
                        ),
                      );
                    }
                    final ascending = messages.length - 1 - index;
                    final message = messages[ascending];
                    final child = widget.itemBuilder(message, ascending);
                    return KeyedSubtree(
                      key: ValueKey(message.id),
                      child:
                          _appearing.contains(message.id) &&
                              duration != Duration.zero
                          ? TweenAnimationBuilder<double>(
                              tween: Tween(begin: 0, end: 1),
                              duration: duration,
                              curve: Curves.easeOutCubic,
                              onEnd: () => _appearing.remove(message.id),
                              child: child,
                              builder: (_, progress, child) =>
                                  Opacity(opacity: progress, child: child),
                            )
                          : child,
                    );
                  },
                  childCount: messages.length + (showOlder ? 1 : 0),
                  findChildIndexCallback: (key) =>
                      key is ValueKey<int> ? _indices[key.value] : null,
                ),
              ),
            ),
          ],
        ),
        if ((_readingHistory && !_jumping) || widget.onReturnToLatest != null)
          PositionedDirectional(
            bottom: 10,
            end: 14,
            child: IconButton.filledTonal(
              onPressed: widget.onReturnToLatest ?? _toLatest,
              tooltip: l10n.chatJumpToLatest,
              icon: const Icon(Icons.arrow_downward_rounded, size: 20),
            ),
          ),
      ],
    );
  }
}

/// The transcript keeps its space while the first page is read.
class ChatHistoryLoading extends StatelessWidget {
  const ChatHistoryLoading({super.key});

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final ink = scheme.surfaceContainerHigh;
    final user = scheme.secondaryContainer;
    final reducedMotion = MediaQuery.disableAnimationsOf(context);
    Widget bubble(
      Color color,
      double fraction,
      double height,
      AlignmentGeometry alignment,
    ) => Align(
      alignment: alignment,
      child: FractionallySizedBox(
        widthFactor: fraction,
        child: Container(
          height: height,
          decoration: BoxDecoration(
            color: color,
            borderRadius: BorderRadius.circular(18),
          ),
        ),
      ),
    );

    return TweenAnimationBuilder<double>(
      tween: Tween(begin: 0, end: 1),
      duration: reducedMotion
          ? Duration.zero
          : const Duration(milliseconds: 330),
      curve: const Interval(0.45, 1, curve: Curves.easeOut),
      builder: (_, value, child) => Opacity(opacity: value, child: child),
      child: Stack(
        fit: StackFit.expand,
        children: [
          LayoutBuilder(
            builder: (context, constraints) => Padding(
              padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
              child: Column(
                mainAxisAlignment: MainAxisAlignment.end,
                children: [
                  if (constraints.maxHeight >= 170) ...[
                    bubble(user, 0.45, 38, AlignmentDirectional.centerEnd),
                    const SizedBox(height: 12),
                    bubble(ink, 0.80, 58, AlignmentDirectional.centerStart),
                    const SizedBox(height: 10),
                  ],
                  if (constraints.maxHeight >= 60)
                    bubble(ink, 0.58, 32, AlignmentDirectional.centerStart),
                ],
              ),
            ),
          ),
          const Center(child: ExpressiveLoader()),
        ],
      ),
    );
  }
}
