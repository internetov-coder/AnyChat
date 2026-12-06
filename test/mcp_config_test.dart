import 'package:anychat/features/agent/mcp/mcp_client.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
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

  test('parses SSE configs and rejects invalid URLs', () {
    final server = McpServer.parse(
      '{"name":"events","url":"https://example.com/sse","type":"sse"}',
    );
    expect(server.transport, McpTransport.sse);
    expect(
      () => McpServer.parse(
        '{"name":"bad","url":"http://example.com/mcp"}',
      ),
      throwsFormatException,
    );
  });
}
