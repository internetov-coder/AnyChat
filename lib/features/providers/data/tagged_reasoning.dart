/// Separates an initial `<think>` block from text sent by compatible gateways.
class TaggedReasoning {
  static const _start = '<think>';
  static const _end = '</think>';

  String _pending = '';
  bool _atStart = true;
  bool _inReasoning = false;

  String add(String delta, void Function(String)? onReasoning) {
    if (!_atStart && !_inReasoning) return delta;
    final text = _pending + delta;
    _pending = '';
    if (_atStart) {
      final start = text.trimLeft();
      if (_start.startsWith(start) && start != _start) {
        _pending = text;
        return '';
      }
      _atStart = false;
      if (!start.startsWith(_start)) return text;
      _inReasoning = true;
      return _addReasoning(start.substring(_start.length), onReasoning);
    }
    return _addReasoning(text, onReasoning);
  }

  String _addReasoning(String text, void Function(String)? onReasoning) {
    final end = text.indexOf(_end);
    if (end >= 0) {
      _inReasoning = false;
      if (end > 0) onReasoning?.call(text.substring(0, end));
      return text.substring(end + _end.length);
    }
    var length = text.length;
    for (var i = 1; i < _end.length && i <= text.length; i++) {
      if (text.endsWith(_end.substring(0, i))) length = text.length - i;
    }
    _pending = text.substring(length);
    if (length > 0) onReasoning?.call(text.substring(0, length));
    return '';
  }

  String finish() => _atStart ? _pending : '';
}
