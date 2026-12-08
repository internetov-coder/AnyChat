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
    this.branchId,
    this.animateInitialMessages = false,
  });

  final List<Message> messages;
  final Widget Function(Message message, int index) itemBuilder;
  final int? branchId;
  final bool animateInitialMessages;

  @override
  State<ChatTimeline> createState() => _ChatTimelineState();
}

class _ChatTimelineState extends State<ChatTimeline> {
  final _scroll = ScrollController();
  final _appearing = <int>{};
  bool _followBottom = true;
  bool _scrollScheduled = false;

  @override
  void initState() {
    super.initState();
    if (widget.animateInitialMessages) {
      _appearing.addAll(widget.messages.map((message) => message.id));
    }
    if (widget.messages.isNotEmpty) {
      _scrollToBottom(immediate: true);
    }
  }

  @override
  void didUpdateWidget(covariant ChatTimeline oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.branchId != oldWidget.branchId) {
      _appearing.clear();
      _followBottom = true;
      _scrollToBottom(immediate: true);
      return;
    }
    final oldLast = oldWidget.messages.lastOrNull?.id;
    final newLast = widget.messages.lastOrNull?.id;
    if (oldLast == newLast) {
      if (_followBottom) _scrollToBottom(immediate: true);
      return;
    }

    final added = widget.messages.reversed
        .takeWhile((message) => oldLast == null || message.id > oldLast)
        .toList();
    _appearing.retainWhere(
      (id) => widget.messages.any((message) => message.id == id),
    );
    _appearing.addAll(added.map((message) => message.id));
    if (added.any((message) => message.role == 'user')) {
      _followBottom = true;
    }
    if (_followBottom) {
      _scrollToBottom(immediate: !added.any((message) => message.role == 'user'));
    }
  }

  void _scrollToBottom({required bool immediate}) {
    if (_scrollScheduled) return;
    _scrollScheduled = true;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      _scrollScheduled = false;
      if (!mounted || !_scroll.hasClients) return;
      final target = _scroll.position.maxScrollExtent;
      if ((_scroll.offset - target).abs() < 1) return;
      final duration = immediate ? Duration.zero : chatMotionDuration(context);
      if (duration == Duration.zero) {
        _scroll.jumpTo(target);
      } else {
        _scroll.animateTo(target, duration: duration, curve: Curves.easeOutCubic);
      }
    });
  }

  bool _nearBottom() {
    if (!_scroll.hasClients) return true;
    final position = _scroll.position;
    return position.maxScrollExtent - position.pixels <= 24;
  }

  bool _onScroll(ScrollNotification notification) {
    if (notification.depth != 0) return false;
    if (notification is ScrollStartNotification &&
        notification.dragDetails != null) {
      _followBottom = false;
    } else if (notification is ScrollUpdateNotification ||
        notification is ScrollEndNotification) {
      _followBottom = _nearBottom();
    }
    return false;
  }

  @override
  void dispose() {
    _scroll.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final duration = chatMotionDuration(context);
    final messages = widget.messages;
    final indices = {
      for (final (index, message) in messages.indexed) message.id: index,
    };
    return NotificationListener<ScrollNotification>(
      onNotification: _onScroll,
      child: ListView.builder(
        controller: _scroll,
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
              begin:
                  _appearing.contains(message.id) && duration != Duration.zero
                  ? 0
                  : 1,
              end: 1,
            ),
            onEnd: () {
              _appearing.remove(message.id);
              if (_followBottom) _scrollToBottom(immediate: true);
            },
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
}
