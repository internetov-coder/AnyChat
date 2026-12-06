import 'package:flutter/material.dart';

import '../../domain/models.dart';

const _chatMotion = Duration(milliseconds: 220);

Duration chatMotionDuration(BuildContext context) =>
    MediaQuery.disableAnimationsOf(context) ? Duration.zero : _chatMotion;

class ChatTimeline extends StatefulWidget {
  const ChatTimeline({
    super.key,
    required this.messages,
    required this.itemBuilder,
    this.animateInitialMessages = false,
  });

  final List<Message> messages;
  final Widget Function(Message message, int reverseIndex) itemBuilder;
  final bool animateInitialMessages;

  @override
  State<ChatTimeline> createState() => _ChatTimelineState();
}

class _ChatTimelineState extends State<ChatTimeline> {
  final _scroll = ScrollController();
  final _appearing = <int>{};
  bool _preservingViewport = false;
  bool _followBottom = true;

  @override
  void initState() {
    super.initState();
    if (widget.animateInitialMessages) {
      _appearing.addAll(widget.messages.map((message) => message.id));
    }
  }

  @override
  void didUpdateWidget(covariant ChatTimeline oldWidget) {
    super.didUpdateWidget(oldWidget);
    final oldLastMessage = oldWidget.messages.lastOrNull;
    final newLastMessage = widget.messages.lastOrNull;
    if (oldLastMessage?.id == newLastMessage?.id) {
      _preserveViewportDuringGrowth();
      return;
    }
    final oldLast = oldLastMessage?.id;

    final added = widget.messages.reversed
        .takeWhile((message) => oldLast == null || message.id > oldLast)
        .toList();
    // Keep any entry animation already on-screen while a second row arrives.
    _appearing.retainWhere(
      (id) => widget.messages.any((message) => message.id == id),
    );
    _appearing.addAll(added.map((message) => message.id));
    if (added.any((message) => message.role == 'user') &&
        _scroll.hasClients &&
        _scroll.offset > 0) {
      _followBottom = true;
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (!mounted || !_scroll.hasClients) return;
        final duration = chatMotionDuration(context);
        if (duration == Duration.zero) {
          _scroll.jumpTo(0);
        } else {
          _scroll.animateTo(0, duration: duration, curve: Curves.easeOutCubic);
        }
      });
    } else if (!_followBottom) {
      _preserveViewportDuringGrowth();
    }
  }

  /// Reverse lists are anchored at the bottom, so growing the newest item
  /// shifts older visible content. Compensate unless the user is at the bottom.
  void _preserveViewportDuringGrowth() {
    if (_preservingViewport ||
        !_scroll.hasClients ||
        _followBottom ||
        _scroll.offset <= 0) {
      return;
    }
    final before = _scroll.position.maxScrollExtent;
    _preservingViewport = true;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      _preservingViewport = false;
      if (!mounted || !_scroll.hasClients) return;
      final after = _scroll.position.maxScrollExtent;
      final delta = after - before;
      if (delta == 0) return;
      _scroll.jumpTo((_scroll.offset + delta).clamp(0.0, after));
    });
  }

  @override
  void dispose() {
    _scroll.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final duration = chatMotionDuration(context);
    final messages = widget.messages.reversed.toList();
    final indices = {
      for (final (index, message) in messages.indexed) message.id: index,
    };
    return NotificationListener<ScrollNotification>(
      onNotification: _onScroll,
      child: ListView.builder(
        controller: _scroll,
        reverse: true,
        padding: const EdgeInsets.symmetric(vertical: 8),
        itemCount: messages.length,
        findChildIndexCallback: (key) => indices[(key as ValueKey<int>).value],
        itemBuilder: (context, index) {
        final message = messages[index];
        return TweenAnimationBuilder<double>(
          key: ValueKey(message.id),
          duration: duration,
          curve: Curves.easeOutCubic,
          tween: Tween(
            begin: _appearing.contains(message.id) && duration != Duration.zero
                ? 0
                : 1,
            end: 1,
          ),
          onEnd: () => _appearing.remove(message.id),
          child: widget.itemBuilder(message, index),
          builder: (context, progress, child) => ClipRect(
            child: Align(
              alignment: Alignment.bottomCenter,
              heightFactor: progress,
              child: Opacity(opacity: progress, child: child),
            ),
          ),
        );
        },
      ),
    );
  }

  bool _onScroll(ScrollNotification notification) {
    if (notification.depth != 0 || !_scroll.hasClients) return false;
    if (notification is ScrollStartNotification &&
        notification.dragDetails != null) {
      if (_scroll.offset > 4) _followBottom = false;
    } else if (notification is ScrollUpdateNotification &&
        notification.dragDetails != null) {
      if (_scroll.offset > 4) _followBottom = false;
    } else if (notification is ScrollEndNotification) {
      _followBottom = _scroll.offset <= 24;
    }
    return false;
  }
}
