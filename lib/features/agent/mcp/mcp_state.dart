import 'dart:convert';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'mcp_client.dart';

const _key = 'agent_mcp_servers';

final mcpClientProvider = Provider((ref) => McpClient());
final mcpServersProvider = FutureProvider<List<McpServer>>((ref) async {
  final prefs = await SharedPreferences.getInstance();
  return _servers(prefs);
});

enum McpCheckStatus { checking, reachable, failed }

final mcpCheckStatusProvider =
    NotifierProvider<McpCheckStatusController, Map<String, McpCheckStatus>>(
      McpCheckStatusController.new,
    );

class McpCheckStatusController extends Notifier<Map<String, McpCheckStatus>> {
  @override
  Map<String, McpCheckStatus> build() => const {};

  void set(String name, McpCheckStatus status) =>
      state = {...state, name: status};

  void clear(String name) {
    state = {...state}..remove(name);
  }
}

List<McpServer> _servers(SharedPreferences prefs) => [
  for (final value in prefs.getStringList(_key) ?? const [])
    McpServer.parse(value),
];

Future<void> saveMcpServer(McpServer server, {String? previousName}) async {
  final prefs = await SharedPreferences.getInstance();
  final existing = _servers(prefs);
  if (existing.any(
    (entry) => entry.name == server.name && entry.name != previousName,
  )) {
    throw const FormatException('MCP server name is already in use');
  }
  if (previousName == null && existing.length >= 12) {
    throw const FormatException('MCP server limit reached');
  }
  final updated = <String>[];
  var replaced = false;
  for (final entry in existing) {
    if (entry.name == previousName) {
      updated.add(jsonEncode(server.toJson()));
      replaced = true;
    } else {
      updated.add(jsonEncode(entry.toJson()));
    }
  }
  if (!replaced) updated.add(jsonEncode(server.toJson()));
  await prefs.setStringList(_key, updated);
}

Future<void> removeMcpServer(String name) async {
  final prefs = await SharedPreferences.getInstance();
  await prefs.setStringList(_key, [
    for (final entry in _servers(prefs))
      if (entry.name != name) jsonEncode(entry.toJson()),
  ]);
}
