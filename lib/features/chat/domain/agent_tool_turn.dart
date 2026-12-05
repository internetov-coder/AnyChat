import 'dart:convert';

import '../../agent/domain/agent_result.dart';
import '../../providers/data/provider_adapter.dart';
import '../../providers/domain/provider_tool.dart';
import 'models.dart';

/// Tool rows also carry the provider transcript for the step. Only the first
/// row in a batch carries the assistant turn, so it is replayed once.
class AgentToolTurn {
  const AgentToolTurn({
    required this.call,
    required this.output,
    this.result,
    this.assistant,
  });

  final ProviderToolCall call;
  final String output;
  final AgentResult? result;
  final ChatTurn? assistant;

  String get stored => jsonEncode({
    'call': call.toJson(),
    'output': output,
    if (result case final value?) 'result': value.stored,
    if (assistant case final turn?)
      'assistant': {
        'content': turn.content,
        'calls': [for (final call in turn.toolCalls) call.toJson()],
      },
  });

  static AgentToolTurn? decode(Message message) {
    try {
      final raw = jsonDecode(message.content);
      if (raw is! Map || raw['output'] is! String) return null;
      final call = ProviderToolCall.fromJson(raw['call']);
      if (call == null) return null;
      final result = raw['result'];
      final step = raw['assistant'];
      return AgentToolTurn(
        call: call,
        output: raw['output'] as String,
        result: result is String ? AgentResult.decode(result) : null,
        assistant: switch (step) {
          {'content': final String text, 'calls': final List calls} => ChatTurn(
            role: 'assistant',
            content: text,
            reasoning: message.reasoningText,
            toolCalls: [
              for (final call in calls) ?ProviderToolCall.fromJson(call),
            ],
          ),
          _ => null,
        },
      );
    } on FormatException {
      return null;
    }
  }

  ChatTurn get response =>
      ChatTurn(role: 'tool', content: output, toolCallId: call.id);
}

/// Replays only full batches, in order, without leaving unmatched tool IDs.
Iterable<ChatTurn> replayAgentToolTurns(Iterable<Message> messages) sync* {
  var batch = <AgentToolTurn>[];
  for (final message in messages) {
    final row = AgentToolTurn.decode(message);
    if (row == null) continue;
    if (row.assistant != null) batch = [];
    batch.add(row);
    final assistant = batch.first.assistant;
    if (assistant == null || batch.length != assistant.toolCalls.length) {
      continue;
    }
    final ids = batch.map((row) => row.call.id).toSet();
    if (ids.length == batch.length &&
        assistant.toolCalls.every((call) => ids.contains(call.id))) {
      yield assistant;
      for (final reply in batch) {
        yield reply.response;
      }
    }
    batch = [];
  }
}
