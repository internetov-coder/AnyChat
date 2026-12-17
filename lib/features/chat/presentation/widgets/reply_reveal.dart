import 'dart:async';

import 'package:flutter/foundation.dart' show ValueListenable;
import 'package:flutter/material.dart';

typedef ReplyFrame = ({String text, String reasoning});

class ReplyReveal extends StatefulWidget {
  const ReplyReveal({
    super.key,
    required this.frames,
    required this.streaming,
    required this.builder,
    this.showImmediately = false,
  });

  final ValueListenable<ReplyFrame> frames;
  final bool streaming;
  final bool showImmediately;
  final Widget Function(String text, String reasoning, bool streaming) builder;

  @override
  State<ReplyReveal> createState() => _ReplyRevealState();
}

class _ReplyRevealState extends State<ReplyReveal> {
  static const _interval = Duration(milliseconds: 30);
  late String _text;
  late String _reasoning;
  Timer? _timer;
  bool _reducedMotion = false;

  ReplyFrame get _target => widget.frames.value;
  bool get _caughtUp => (text: _text, reasoning: _reasoning) == _target;

  @override
  void initState() {
    super.initState();
    _text = _target.text;
    _reasoning = _target.reasoning;
    widget.frames.addListener(_onFrame);
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _reducedMotion = MediaQuery.disableAnimationsOf(context);
    if (_reducedMotion) _showAll();
  }

  @override
  void didUpdateWidget(covariant ReplyReveal oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.frames != widget.frames) {
      oldWidget.frames.removeListener(_onFrame);
      widget.frames.addListener(_onFrame);
    }
    if (_reducedMotion || widget.showImmediately) {
      _showAll();
      return;
    }
    _schedule();
  }

  void _onFrame() {
    if (_reducedMotion || widget.showImmediately) {
      setState(_showAll);
      return;
    }
    _schedule();
  }

  void _schedule() {
    if (_caughtUp) return;
    _timer ??= Timer.periodic(_interval, (_) => _tick());
  }

  void _showAll() {
    _timer?.cancel();
    _timer = null;
    _text = _target.text;
    _reasoning = _target.reasoning;
  }

  static String _advance(String shown, String target, bool streaming) {
    if (!target.startsWith(shown)) {
      if (!streaming && shown.startsWith(target)) return target;
      shown = '';
    }
    final remaining = target.length - shown.length;
    if (remaining == 0) return target;
    // Pace ordinary deltas, then catch up gently if the provider bunches them.
    final step = streaming
        ? (remaining / 12).ceil().clamp(2, 48)
        : (remaining / 4).ceil().clamp(8, 192);
    return shown +
        target.substring(shown.length).characters.take(step).toString();
  }

  void _tick() {
    final target = _target;
    setState(() {
      _text = _advance(_text, target.text, widget.streaming);
      _reasoning = _advance(_reasoning, target.reasoning, widget.streaming);
    });
    if (_caughtUp) {
      _timer?.cancel();
      _timer = null;
    }
  }

  @override
  void dispose() {
    widget.frames.removeListener(_onFrame);
    _timer?.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) =>
      widget.builder(_text, _reasoning, widget.streaming || !_caughtUp);
}
