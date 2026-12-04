import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:anychat/app_providers.dart';
import 'package:anychat/core/network/api_format.dart';
import 'package:anychat/core/storage/db.dart';
import 'package:anychat/core/storage/secure_storage.dart';
import 'package:anychat/features/agent/data/agent_platform.dart';
import 'package:anychat/features/agent/data/agent_tools.dart';
import 'package:anychat/features/agent/data/web_search.dart';
import 'package:anychat/features/agent/domain/agent_models.dart';
import 'package:anychat/features/agent/domain/agent_result.dart';
import 'package:anychat/features/chat/state/chat_session.dart';
import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

class _AndroidFixture extends AgentPlatform {
  String? file;
  String? package;

  @override
  Future<Uint8List?> read(Workspace workspace, List<String> path) async => null;

  @override
  Future<void> write(
    Workspace workspace,
    List<String> path,
    String content,
    Uint8List? expected,
  ) async {
    expect(workspace.name, 'Project');
    expect(path, ['docs.md']);
    file = content;
  }

  @override
  Future<EnvironmentResult> environment(
    String action, {
    AgentDistro? distro,
    String? package,
  }) async {
    if (action == 'package') {
      expect(distro, AgentDistro.alpine);
      this.package = package;
    }
    return (ok: true, output: '');
  }
}

class _SearchFixture extends WebSearch {
  @override
  Future<List<SearchHit>> search(
    String query,
    String apiKey, {
    CancelToken? cancelToken,
  }) async => [
    SearchHit(
      title: 'Flutter docs',
      url: Uri.parse('https://docs.flutter.dev'),
    ),
  ];
}

class _Keys extends Fake implements SecureKeyStore {
  @override
  Future<String?> readKey(String providerId) async => 'fixture-key';
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  HttpOverrides.global = null;

  test('agent request searches, saves a file and installs a package before answering', () async {
    final model = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
    addTearDown(() => model.close(force: true));
    final replies = [
      '{"tool":"web_search","query":"Flutter documentation"}',
      '{"tool":"write_file","path":"docs.md","content":"https://docs.flutter.dev"}',
      '{"tool":"install_package","package":"jq"}',
      'Documentation saved and jq installed.',
      'Ordinary reply.',
      '429 fixture',
      'Retried successfully.',
    ];
    final requests = <String>[];
    model.listen((request) async {
      final payload = await utf8.decoder.bind(request).join();
      final answer = replies[requests.length];
      requests.add(payload);
      if (answer == '429 fixture') {
        request.response
          ..statusCode = 429
          ..headers.set('retry-after', '17')
          ..write('{"error":{"message":"rate limit"}}');
        await request.response.close();
        return;
      }
      final delta = jsonEncode({
        'choices': [
          {
            'delta': {'content': answer},
          },
        ],
      });
      request.response
        ..headers.contentType = ContentType('text', 'event-stream')
        ..write('data: $delta\n\ndata: [DONE]\n\n');
      await request.response.close();
    });

    final database = AppDatabase.memory();
    addTearDown(database.close);
    final keys = _Keys();
    final container = ProviderContainer(
      overrides: [
        databaseProvider.overrideWithValue(database),
        keyStoreProvider.overrideWithValue(keys),
      ],
    );
    addTearDown(container.dispose);
    final gateway = await container
        .read(providerConfigRepositoryProvider)
        .create(
          name: 'Test',
          baseUrl: 'http://127.0.0.1:${model.port}/v1',
          format: ApiFormat.openai,
        );
    SharedPreferences.setMockInitialValues({
      'selected_provider': gateway.id,
      'selected_model': 'test-model',
    });
    final chats = container.read(chatRepositoryProvider);
    final chat = await chats.createChat(title: 'Agent');
    final platform = _AndroidFixture();
    final approvals = <AgentTool>[];
    final tools = AgentTools(
      platform: platform,
      search: _SearchFixture(),
      keys: keys,
      workspace: (id: 'fixture', name: 'Project'),
      distro: AgentDistro.alpine,
      approve: (request) async {
        approvals.add(request.call.tool);
        return true;
      },
    );

    final session = container.read(chatSessionProvider.notifier);
    expect(
      await session.sendWithAgent(
        chat.chatId,
        'Find docs, save them and install jq.',
        [],
        tools: tools,
      ),
      isTrue,
    );
    expect(platform.file, 'https://docs.flutter.dev');
    expect(platform.package, 'jq');
    expect(approvals, [AgentTool.writeFile, AgentTool.installPackage]);
    final messages = container.read(messageRepositoryProvider);
    final result = await messages.messagesInBranch(chat.branchId);
    expect(result.map((item) => item.role), [
      'user',
      'tool',
      'tool',
      'tool',
      'assistant',
    ]);
    expect(
      AgentResult.decode(result[1].content)?.hits.single.url.host,
      'docs.flutter.dev',
    );
    expect(result.last.content, 'Documentation saved and jq installed.');
    expect(requests[1], contains('docs.flutter.dev'));

    expect(await session.send(chat.chatId, 'Say hello normally.'), isTrue);
    expect(requests.last, isNot(contains('AnyChat agent tools')));
    expect(
      (await messages.messagesInBranch(chat.branchId)).last.content,
      'Ordinary reply.',
      '429 fixture',
      'Retried successfully.',
    );

    expect(await session.send(chat.chatId, 'Try this once.'), isTrue);
    final failed = (await messages.messagesInBranch(chat.branchId)).last;
    expect(failed.errorType, 'rateLimit');
    expect(failed.errorDetails, '17');
    await session.regenerate(chat.chatId, targetMessageId: failed.id);
    final retried = await messages.messagesInBranch(chat.branchId);
    expect(retried.last.id, failed.id);
    expect(retried.last.errorType, isNull);
    expect(retried.last.content, 'Retried successfully.');
    expect(
      retried.where(
        (item) => item.role == 'user' && item.content == 'Try this once.',
      ),
      hasLength(1),
    );
  });
}
