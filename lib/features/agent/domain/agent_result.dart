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
  const AgentResult(
    this.call,
    this.outcome, {
    this.hits = const [],
    this.data,
    this.continuesBatch = false,
  });

  final AgentCall call;
  final AgentOutcome outcome;
  final List<SearchHit> hits;
  final Object? data;
  final bool continuesBatch;

  Map<String, Object?> _encode({bool includeData = false}) => {
    'tool': call.tool.name,
    'argument': call.argument,
    if (call.backend case final backend?) 'backend': backend.name,
    if (call.distro case final distro?) 'distro': distro.name,
    'outcome': outcome.name,
    if (call.tool == AgentTool.webSearch)
      'sources': hits.map((hit) => hit.toJson()).toList(),
    if (includeData ||
        call.tool == AgentTool.runShell ||
        call.tool == AgentTool.runRootShell)
      'data': ?data,
  };

  String get stored => store();

  String store({bool continueBatch = false}) =>
      jsonEncode({..._encode(), if (continueBatch) 'continuesBatch': true});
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
        final backend = switch (data) {
          {'backend': final String name} => LinuxBackend.values.asNameMap()[name],
          _ => null,
        };
        final distro = switch (data) {
          {'distro': final String name} => AgentDistro.values.asNameMap()[name],
          _ => null,
        };
        return AgentResult(
          AgentCall(tool, argument, backend: backend, distro: distro),
          outcome,
          data: tool == AgentTool.runShell || tool == AgentTool.runRootShell
              ? data['data']
              : null,
          continuesBatch: data['continuesBatch'] == true,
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
