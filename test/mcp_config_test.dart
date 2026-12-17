import 'dart:convert';
import 'dart:typed_data';

import 'package:anychat/features/agent/mcp/mcp_client.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:dio/dio.dart';

class _CatalogTransport implements HttpClientAdapter {
  _CatalogTransport(this.listResult);
  final Object listResult;

  @override
  Future<ResponseBody> fetch(
    RequestOptions options,
    Stream<Uint8List>? requestStream,
    Future<void>? cancelFuture,
  ) async {
    final request =
        jsonDecode(await utf8.decoder.bind(requestStream!).join()) as Map;
    if (request['method'] == 'notifications/initialized') {
      return ResponseBody.fromString('', 202);
    }
    final result = request['method'] == 'initialize'
        ? {'protocolVersion': '2025-11-25'}
        : listResult;
    return ResponseBody.fromString(
      jsonEncode({'jsonrpc': '2.0', 'id': request['id'], 'result': result}),
      200,
      headers: {
        'content-type': ['application/json'],
      },
    );
  }

  @override
  void close({bool force = false}) {}
}

void main() {
  test('MCP lists unique tool names and rejects an invalid catalog', () async {
    final server = McpServer.parse(
      '{"name":"docs","url":"https://example.com/mcp"}',
    );
    const entry = {
      'name': 'docs',
      'inputSchema': {'type': 'object'},
    };
    final dio = Dio()
      ..httpClientAdapter = _CatalogTransport({
        'tools': [entry, entry],
      });
    addTearDown(dio.close);
    final tools = await McpClient(dio: dio).list(server);
    expect(tools.map((tool) => tool.name), ['docs']);

    final invalid = Dio()
      ..httpClientAdapter = _CatalogTransport({'tools': 'oops'});
    addTearDown(invalid.close);
    await expectLater(
      McpClient(dio: invalid).list(server),
      throwsFormatException,
    );
  });

  test('parses wrapped HTTP MCP configs and query tokens', () {
    final server = McpServer.parse('''
{
  "mcpServers": {
    "docs": {
      "url": "https://mcp.example.com/docs?token=abc",
      "type": "streamable-http"
    }
  }
}
''');
    expect(server.name, 'docs');
    expect(server.url.query, 'token=abc');
    expect(server.transport, McpTransport.http);
    expect(server.enabled, isFalse);
  });

  test('accepts CRLF fenced configurations and rejects malformed fields', () {
    const config = '{"name":"docs","url":"https://example.com/mcp"}';
    expect(McpServer.parse('```json\r\n$config\r\n```').name, 'docs');
    expect(
      () => McpServer.parse(
        '{"name":"docs","url":"https://example.com/mcp","mcpServers":[]}',
      ),
      throwsFormatException,
    );
    expect(
      () => McpServer.parse(
        '{"name":"docs","url":"https://example.com/mcp","enabled":"true"}',
      ),
      throwsFormatException,
    );
  });

  test('parses SSE configs and rejects invalid URLs', () {
    final server = McpServer.parse(
      '{"name":"events","url":"https://example.com/sse","type":"sse"}',
    );
    expect(server.transport, McpTransport.sse);
    expect(
      () => McpServer.parse('{"name":"bad","url":"http://example.com/mcp"}'),
      throwsFormatException,
    );
  });
}
