import 'dart:convert';

class ProviderTool {
  const ProviderTool(this.name, this.description, this.properties);

  final String name;
  final String description;
  final Map<String, Map<String, Object>> properties;

  Map<String, Object> get function => {
    'name': name,
    'description': description,
    'parameters': {
      'type': 'object',
      'properties': properties,
      'required': properties.keys.toList(),
      'additionalProperties': false,
    },
  };
}

class ProviderToolCall {
  const ProviderToolCall(this.id, this.name, this.arguments);

  final String id;
  final String name;
  final String arguments;

  Map<String, Object> toJson() => {
    'id': id,
    'type': 'function',
    'function': {'name': name, 'arguments': arguments},
  };

  static ProviderToolCall? fromJson(Object? value) => switch (value) {
    {
      'id': final String id,
      'function': {'name': final String name, 'arguments': final String args},
    }
        when id.isNotEmpty && name.isNotEmpty =>
      ProviderToolCall(id, name, args),
    _ => null,
  };

  Map<String, dynamic>? get decodedArguments {
    try {
      final value = jsonDecode(arguments);
      return value is Map<String, dynamic> ? value : null;
    } on FormatException {
      return null;
    }
  }
}

/// Reassembles interleaved OpenAI-compatible SSE deltas by call index.
class ProviderToolStream {
  final _calls =
      <int, ({StringBuffer id, StringBuffer name, StringBuffer args})>{};
  bool _invalid = false;
  bool _truncated = false;
  bool _completed = false;

  void add(Object? chunks) {
    if (chunks is! List) return;
    for (final (position, value) in chunks.indexed) {
      if (value is! Map ||
          value['type'] != null && value['type'] != 'function') {
        _invalid = true;
        continue;
      }
      final index = value['index'] ?? position;
      if (index is! int || index < 0 || index >= 32) {
        _invalid = true;
        continue;
      }
      final target = _calls.putIfAbsent(
        index,
        () => (id: StringBuffer(), name: StringBuffer(), args: StringBuffer()),
      );
      final function = value['function'];
      _append(target.id, value['id'], 256, repeatable: true);
      if (function is Map) {
        _append(target.name, function['name'], 64, repeatable: true);
        _append(target.args, function['arguments'], 128 * 1024);
      }
    }
  }

  void _append(
    StringBuffer target,
    Object? value,
    int limit, {
    bool repeatable = false,
  }) {
    if (value is! String ||
        repeatable && target.isNotEmpty && value == target.toString()) {
      return;
    }
    if (target.length + value.length > limit) {
      _invalid = true;
      return;
    }
    target.write(value);
  }

  void markTruncated() => _truncated = true;

  void markCompleted() => _completed = true;

  List<ProviderToolCall>? finish() {
    if (_invalid || _calls.isNotEmpty && (_truncated || !_completed)) {
      return null;
    }
    final indices = _calls.keys.toList()..sort();
    final calls = [
      for (final index in indices)
        ProviderToolCall(
          _calls[index]!.id.toString(),
          _calls[index]!.name.toString(),
          _calls[index]!.args.toString(),
        ),
    ];
    final ids = <String>{};
    return calls.every(
          (call) =>
              call.id.isNotEmpty && call.name.isNotEmpty && ids.add(call.id),
        )
        ? calls
        : null;
  }
}
