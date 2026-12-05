import 'dart:convert';

import 'package:anychat/features/agent/data/web_search.dart';
import 'package:anychat/features/agent/domain/agent_models.dart';
import 'package:anychat/features/agent/domain/agent_protocol.dart';
import 'package:anychat/features/agent/mcp/mcp_client.dart';
import 'package:anychat/features/agent/skills/agent_skills.dart';
import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('explicit skills load YAML metadata and keep their Markdown text', () {
    final skill = AgentSkill.parse(AgentSkill.template);
    expect(skill.name, 'example');
    expect(skill.triggers, ['example']);
    expect(skill.markdown, contains('Write the Markdown instructions'));
    expect(
      parseAgentCall('{"tool":"load_skill","name":"example"}')?.tool,
      AgentTool.loadSkill,
    );
    expect(
      () => AgentSkill.parse(
        AgentSkill.template.replaceFirst('name: example', 'name: ../example'),
      ),
      throwsFormatException,
    );
    expect(
      parseAgentCall('{"tool":"run_shell","command":"uptime"}')?.tool,
      AgentTool.runShell,
    );
    expect(
      parseAgentCall('{"tool":"run_shell","command":"uptime; arbitrary"}')
          ?.tool,
      AgentTool.runShell,
    );
    expect(
      parseAgentCall('{"tool":"run_root_shell","command":"id"}')?.tool,
      AgentTool.runRootShell,
    );
  });

  test('Exa maps its results to safe clickable search hits', () async {
    final dio = Dio()
      ..interceptors.add(
        InterceptorsWrapper(
          onRequest: (request, handler) {
            expect(request.uri, Uri.parse('https://api.exa.ai/search'));
            expect(request.headers['x-api-key'], 'fixture-key');
            expect(request.data, {'query': 'Alpine docs', 'numResults': 5});
            handler.resolve(
              Response(
                requestOptions: request,
                data: {
                  'results': [
                    {
                      'title': 'Alpine docs',
                      'url': 'https://alpinelinux.org/docs/',
                    },
                    {'title': 'Invalid source', 'url': 'file:///tmp/docs'},
                  ],
                },
              ),
            );
          },
        ),
      );
    final hits = await WebSearch(dio).exa('Alpine docs', 'fixture-key');
    expect(hits.single.url.host, 'alpinelinux.org');
  });

  test(
    'remote MCP keeps its session headers and reads HTTP SSE tool lists',
    () async {
      final methods = <String>[];
      final dio = Dio()
        ..interceptors.add(
          InterceptorsWrapper(
            onRequest: (request, handler) {
              final data = request.data as Map<String, dynamic>;
              final method = data['method'] as String;
              methods.add(method);
              if (method != 'initialize') {
                expect(request.headers['Mcp-Session-Id'], 'fixture-session');
                expect(request.headers['MCP-Protocol-Version'], '2025-03-26');
              }

              final result = switch (method) {
                'initialize' => {'protocolVersion': '2025-03-26'},
                'tools/list' => {
                  'tools': [
                    {
                      'name': 'docs',
                      'description': 'Read documentation',
                      'inputSchema': {'type': 'object'},
                    },
                  ],
                },
                _ => <String, Object?>{},
              };
              final payload = jsonEncode({
                'jsonrpc': '2.0',
                'id': data['id'],
                'result': result,
              });
              final stream = method == 'tools/list';
              final headers = <String, List<String>>{
                'content-type': [
                  stream ? 'text/event-stream' : 'application/json',
                ],
                if (method == 'initialize')
                  'mcp-session-id': ['fixture-session'],
              };
              final body = method == 'notifications/initialized'
                  ? ''
                  : stream
                  ? 'data: $payload\n\n'
                  : payload;
              handler.resolve(
                Response(
                  requestOptions: request,
                  headers: Headers.fromMap(headers),
                  data: ResponseBody.fromString(body, 200, headers: headers),
                ),
              );
            },
          ),
        );
      final server = McpServer.parse('```json\n${McpServer.template}\n```');
      expect(server.enabled, isFalse);
      expect((await McpClient(dio: dio).list(server)).single.name, 'docs');
      expect(methods, [
        'initialize',
        'notifications/initialized',
        'tools/list',
      ]);
    },
  );
}
