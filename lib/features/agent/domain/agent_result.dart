import 'dart:convert';

import 'agent_models.dart';

enum AgentOutcome {
  success,
  declined,
  failed,
  needsWorkspace,
  needsSearchKey,
  needsEnvironment,
}

class AgentResult {
  const AgentResult(this.call, this.outcome, {this.hits = const [], this.data});

  final AgentCall call;
  final AgentOutcome outcome;
  final List<SearchHit> hits;
  final Object? data;

  Map<String, Object?> _encode({bool includeData = false}) => {
    'tool': call.tool.name,
    'argument': call.argument,
    'outcome': outcome.name,
    if (call.tool == AgentTool.webSearch)
      'sources': hits.map((hit) => hit.toJson()).toList(),
    if (includeData || call.tool == AgentTool.runShell) 'data': ?data,
  };

  String get stored => jsonEncode(_encode());
  String get forModel => jsonEncode(_encode(includeData: true));

  static AgentResult? decode(String raw) {
    try {
      final data = jsonDecode(raw);
      if (data case {
        'tool': final String toolName,
        'argument': final String argument,
        'outcome': final String outcomeName,
      }) {
        final tool = AgentTool.values.asNameMap()[toolName];
        final outcome = AgentOutcome.values.asNameMap()[outcomeName];
        if (tool == null || outcome == null) return null;
        return AgentResult(
          AgentCall(tool, argument),
          outcome,
          data: tool == AgentTool.runShell ? data['data'] : null,
          hits: [
            if (data case {'sources': final List sources})
              for (final source in sources) ?SearchHit.parse(source),
          ],
        );
      }
    } on FormatException {
      return null;
    }
    return null;
  }
}
