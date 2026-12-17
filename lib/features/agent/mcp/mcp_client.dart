import 'dart:async';
import 'dart:convert';

import 'package:dio/dio.dart';

import '../../../core/network/sse_parser.dart';

enum McpTransport { http, sse }

class McpServer {
  const McpServer({
    required this.name,
    required this.url,
    required this.description,
    required this.transport,
    this.enabled = false,
  });

  static const template = '''
{
  "name": "example",
  "description": "",
  "url": "https://example.com/mcp",
  "transport": "http",
  "enabled": false
}
''';

  final String name;
  final String description;
  final Uri url;
  final McpTransport transport;
  final bool enabled;

  factory McpServer.parse(String config) {
    var raw = config.replaceAll('\r\n', '\n').trim();
    if (raw.length > 4096) throw const FormatException('MCP config too large');
    if (raw.startsWith('```json\n') && raw.endsWith('```')) {
      raw = raw.substring(8, raw.length - 3).trim();
    }
    final decoded = jsonDecode(raw);
    if (decoded is! Map) throw const FormatException('Invalid MCP server');
    var data = <String, dynamic>{...decoded.cast<String, dynamic>()};
    String? wrapperName;
    if (data.containsKey('mcpServers') &&
        data['mcpServers'] is! Map<String, dynamic>) {
      throw const FormatException('Invalid MCP servers');
    }
    if (data['mcpServers'] case final Map<String, dynamic> servers) {
      if (servers.length != 1) {
        throw const FormatException('Add MCP servers one at a time');
      }
      final entry = servers.entries.first;
      wrapperName = entry.key;
      if (entry.value is! Map) {
        throw const FormatException('Invalid MCP server');
      }
      data = {...data, ...(entry.value as Map).cast<String, dynamic>()};
    }
    final name = data['name'] is String ? data['name'] as String : wrapperName;
    final address = switch (data['url'] ?? data['endpoint']) {
      final String value => value,
      _ => null,
    };
    if (name == null ||
        address == null ||
        !RegExp(r'^[a-zA-Z0-9_.-]{1,40}$').hasMatch(name)) {
      throw const FormatException('Invalid MCP server');
    }
    final uri = Uri.tryParse(address);
    if (uri == null ||
        uri.scheme != 'https' ||
        uri.host.isEmpty ||
        uri.userInfo.isNotEmpty ||
        uri.hasFragment) {
      throw const FormatException('Invalid MCP server URL');
    }
    final transport = switch (data['transport'] ?? data['type']) {
      null ||
      'http' ||
      'streamable-http' ||
      'streamable_http' => McpTransport.http,
      'sse' => McpTransport.sse,
      _ => throw const FormatException('Unknown MCP transport'),
    };
    final description = switch (data['description']) {
      final String value => value,
      null => '',
      _ => throw const FormatException('Invalid MCP description'),
    };
    if (data['enabled'] != null && data['enabled'] is! bool) {
      throw const FormatException('Invalid MCP enabled flag');
    }
    if (description.length > 256) {
      throw const FormatException('MCP description too long');
    }
    return McpServer(
      name: name,
      description: description,
      url: uri,
      transport: transport,
      enabled: data['enabled'] == true,
    );
  }

  Map<String, Object?> toJson() => {
    'name': name,
    'description': description,
    'url': url.toString(),
    'transport': transport.name,
    'enabled': enabled,
  };
}

class McpTool {
  const McpTool(this.name, this.description, this.schema);

  final String name;
  final String description;
  final Map<String, dynamic> schema;

  static McpTool? parse(Object? raw) {
    if (raw
        case {
          'name': final String name,
          'inputSchema': final Map<String, dynamic> schema,
        }
        when RegExp(r'^[a-zA-Z0-9_.-]{1,120}$').hasMatch(name) &&
            jsonEncode(schema).length <= 4096) {
      final description = switch (raw) {
        {'description': final String value} =>
          value.length > 300 ? value.substring(0, 300) : value,
        _ => '',
      };
      return McpTool(name, description, schema);
    }
    return null;
  }
}

class McpClient {
  McpClient({Dio? dio})
    : _dio =
          dio ?? Dio(BaseOptions(connectTimeout: const Duration(seconds: 8)));

  final Dio _dio;

  Future<List<McpTool>> list(McpServer server, {CancelToken? cancelToken}) =>
      _session(server, cancelToken, (session) async {
        final tools = <McpTool>[];
        final cursors = <String>{};
        final names = <String>{};
        String? cursor;
        do {
          final result = await session.call('tools/list', {'cursor': ?cursor});
          if (result case {'tools': final List entries}) {
            tools.addAll(
              entries
                  .map(McpTool.parse)
                  .nonNulls
                  .where((tool) => names.add(tool.name))
                  .take(32 - tools.length),
            );
          } else {
            throw const FormatException('Invalid MCP tool list');
          }
          cursor = switch (result) {
            {'nextCursor': final String value} => value,
            _ => null,
          };
        } while (cursor != null &&
            cursors.add(cursor) &&
            cursors.length < 3 &&
            tools.length < 32);
        return tools;
      });

  Future<Map<String, dynamic>> invoke(
    McpServer server,
    String tool,
    Map<String, dynamic> args,
    CancelToken cancelToken,
  ) => _session(
    server,
    cancelToken,
    (session) => session.call('tools/call', {'name': tool, 'arguments': args}),
  );

  Future<T> _session<T>(
    McpServer server,
    CancelToken? parent,
    Future<T> Function(_McpSession) action,
  ) async {
    final cancel = CancelToken();
    final session = _McpSession(_dio, server, cancel);
    final deadline = Timer(const Duration(seconds: 20), () => cancel.cancel());
    if (parent != null) {
      unawaited(
        parent.whenCancel.then((_) {
          if (!cancel.isCancelled) cancel.cancel();
        }),
      );
    }
    try {
      await session.initialize();
      return await action(session);
    } finally {
      deadline.cancel();
      if (!cancel.isCancelled) cancel.cancel();
      await session.close();
    }
  }
}

class _McpSession {
  _McpSession(this.dio, this.server, this.cancel);

  static const _supported = {
    '2025-11-25',
    '2025-06-18',
    '2025-03-26',
    '2024-11-05',
  };
  final Dio dio;
  final McpServer server;
  final CancelToken cancel;
  int _id = 0;
  String? _sessionId;
  String? _version;
  Uri? _legacyPost;
  StreamIterator<SseEvent>? _legacyEvents;

  Options get _options => Options(
    responseType: ResponseType.stream,
    followRedirects: false,
    receiveTimeout: const Duration(seconds: 15),
    headers: {
      'Accept': 'application/json, text/event-stream',
      'Content-Type': 'application/json',
      if (_sessionId != null) 'Mcp-Session-Id': _sessionId,
      if (_version != null) 'MCP-Protocol-Version': _version,
    },
  );

  Future<void> initialize() async {
    if (server.transport == McpTransport.sse) {
      final response = await dio.getUri<ResponseBody>(
        server.url,
        options: _options,
        cancelToken: cancel,
      );
      final events = StreamIterator(
        SseParser.parseBytes(_limited(response.data!.stream)),
      );
      _legacyEvents = events;
      while (await events.moveNext()) {
        if (events.current.event != 'endpoint') continue;
        final endpoint = server.url.resolve(events.current.data.trim());
        if (endpoint.origin != server.url.origin ||
            endpoint.userInfo.isNotEmpty ||
            endpoint.hasFragment) {
          throw const FormatException('MCP SSE endpoint changed origin');
        }
        _legacyPost = endpoint;
        break;
      }
      if (_legacyPost == null) {
        throw const FormatException('No MCP SSE endpoint');
      }
    }

    final result = await call('initialize', {
      'protocolVersion': server.transport == McpTransport.sse
          ? '2024-11-05'
          : '2025-11-25',
      'capabilities': <String, Object?>{},
      'clientInfo': {'name': 'AnyChat', 'version': '1.0'},
    });
    if (result['protocolVersion'] case final String version
        when _supported.contains(version)) {
      _version = version;
    } else {
      throw const FormatException('Unsupported MCP protocol version');
    }
    final response = await _post({
      'jsonrpc': '2.0',
      'method': 'notifications/initialized',
    });
    await _limited(response.data!.stream).drain<void>();
  }

  Future<Response<ResponseBody>> _post(Map<String, Object?> payload) =>
      dio.postUri<ResponseBody>(
        _legacyPost ?? server.url,
        data: payload,
        options: _options,
        cancelToken: cancel,
      );

  Future<Map<String, dynamic>> call(
    String method,
    Map<String, Object?> params,
  ) async {
    final id = ++_id;
    final response = await _post({
      'jsonrpc': '2.0',
      'id': id,
      'method': method,
      'params': params,
    });
    _sessionId ??= response.headers.value('Mcp-Session-Id');
    final body = response.data!;
    if (_legacyEvents case final events?) {
      await _limited(body.stream).drain<void>();
      while (await events.moveNext()) {
        if (events.current.event != 'message') continue;
        final value = _result(jsonDecode(events.current.data), id);
        if (value != null) return value;
      }
    } else if (response.headers
            .value('content-type')
            ?.toLowerCase()
            .startsWith('text/event-stream') ==
        true) {
      await for (final event in SseParser.parseBytes(_limited(body.stream))) {
        final value = _result(jsonDecode(event.data), id);
        if (value != null) return value;
      }
    } else {
      final raw = await utf8.decoder.bind(_limited(body.stream)).join();
      final value = _result(jsonDecode(raw), id);
      if (value != null) return value;
    }
    throw const FormatException('Missing MCP response');
  }

  Map<String, dynamic>? _result(Object? json, int id) {
    if (json is! Map || json['id'] != id) return null;
    if (json['jsonrpc'] != '2.0') {
      throw const FormatException('Invalid MCP JSON-RPC response');
    }
    if (json case {'result': final Map<String, dynamic> result}) return result;
    throw const FormatException('MCP request failed');
  }

  Stream<List<int>> _limited(Stream<List<int>> input) async* {
    var total = 0;
    await for (final chunk in input) {
      total += chunk.length;
      if (total > 256 * 1024) {
        throw const FormatException('MCP response too large');
      }
      yield chunk;
    }
  }

  Future<void> close() async {
    await _legacyEvents?.cancel();
  }
}
