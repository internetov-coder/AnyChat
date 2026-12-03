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
    final oldLast = oldWidget.messages.lastOrNull?.id;
    if (oldLast == widget.messages.lastOrNull?.id) return;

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
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (!mounted || !_scroll.hasClients) return;
        final duration = chatMotionDuration(context);
        if (duration == Duration.zero) {
          _scroll.jumpTo(0);
        } else {
          _scroll.animateTo(0, duration: duration, curve: Curves.easeOutCubic);
        }
      });
    }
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
    return ListView.builder(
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
    );
  }
}
