import 'dart:async';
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
import 'package:anychat/features/agent/skills/agent_skills.dart';
import 'package:anychat/features/chat/domain/agent_timeline.dart';
import 'package:anychat/features/chat/domain/agent_tool_turn.dart';
import 'package:anychat/features/chat/state/chat_session.dart';
import 'package:anychat/features/settings/state/settings_controller.dart';
import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

class _AndroidFixture extends AgentPlatform {
  String? file;
  String? package;
  final listStarted = Completer<void>();

  @override
  Future<List<Object?>> list(Workspace workspace, List<String> path) async {
    if (!listStarted.isCompleted) listStarted.complete();
    return ['existing.md'];
  }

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
    LinuxBackend? backend,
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
  _SearchFixture(this.listStarted);

  final Future<void> listStarted;
  bool ranInParallel = false;

  @override
  Future<List<SearchHit>> search(
    String query,
    String apiKey, {
    CancelToken? cancelToken,
  }) async {
    await listStarted.timeout(const Duration(seconds: 3));
    ranInParallel = true;
    return [
      SearchHit(
        title: 'Flutter docs',
        url: Uri.parse('https://docs.flutter.dev'),
      ),
    ];
  }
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
      'parallel tool fixture',
      'tool-only fixture',
      '{"tool":"install_package","package":"jq"}',
      'Documentation saved and jq installed.',
      'Ordinary reply.',
      '429 fixture',
      'Retried successfully.',
      'Agent regenerated.',
      'Agent edited.',
      'Text-only model replied.',
    ];
    final requests = <String>[];
    final finalDelta = Completer<void>();
    addTearDown(() {
      if (!finalDelta.isCompleted) finalDelta.complete();
    });
    String event(Map<String, Object> delta) =>
        'data: ${jsonEncode({
          'choices': [
            {'delta': delta},
          ],
        })}\n\n';
    String callChunk(
      int index, {
      String? id,
      String? name,
      required String arguments,
    }) => event({
      'tool_calls': [
        {
          'index': index,
          'id': ?id,
          'type': 'function',
          'function': {'name': ?name, 'arguments': arguments},
        },
      ],
    });
    model.listen((request) async {
      if (request.method == 'GET' && request.uri.path == '/v1/models') {
        request.response.headers.contentType = ContentType.json;
        request.response.write(
          jsonEncode({
            'data': [
              {'id': 'deepseek-test-model', 'tool_call': true},
              {
                'id': 'nous-test-model',
                'tool_call': false,
                'capabilities': {'tool_use': false},
              },
            ],
          }),
        );
        await request.response.close();
        return;
      }
      final payload = await utf8.decoder.bind(request).join();
      if (payload.contains('Create a very short chat title')) {
        request.response
          ..bufferOutput = false
          ..headers.contentType = ContentType('text', 'event-stream');
        request.response.write(event({'content': 'Short title'}));
        await request.response.close();
        return;
      }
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
      request.response
        ..bufferOutput = false
        ..headers.contentType = ContentType('text', 'event-stream');
      if (requests.length <= 4) {
        request.response.write(
          event({'reasoning_content': 'Phase ${requests.length}'}),
        );
      }
      if (requests.length == 1) {
        request.response.write(
          event({'content': 'I will check the docs and files.'}),
        );
        request.response.write(
          callChunk(1, id: 'call_list', name: 'list_files', arguments: '{"pa'),
        );
        request.response.write(
          callChunk(
            0,
            id: 'call_search',
            name: 'web_search',
            arguments: '{"query":"Flutter',
          ),
        );
        await request.response.flush();
        request.response.write(callChunk(0, arguments: ' documentation"}'));
        request.response.write(callChunk(1, arguments: 'th":""}'));
      } else if (requests.length == 2) {
        request.response.write(
          callChunk(
            0,
            id: 'call_write',
            name: 'write_file',
            arguments:
                '{"path":"docs.md","content":"https://docs.flutter.dev"}',
          ),
        );
      } else if (requests.length == 4) {
        request.response.write(event({'content': 'Documentation saved'}));
        await request.response.flush();
        await finalDelta.future;
        request.response.write(event({'content': ' and jq installed.'}));
      } else {
        request.response.write(event({'content': answer}));
      }
      if (requests.length <= 4) {
        final step = requests.length;
        request.response.write(
          'data: ${jsonEncode({
            'choices': [],
            'usage': {
              'prompt_tokens': step * 100,
              'completion_tokens': step * 10,
              'prompt_tokens_details': {'cached_tokens': step * 5},
              'completion_tokens_details': {'reasoning_tokens': step * 2},
            },
          })}\n\n',
        );
      }
      if (answer == 'Text-only model replied.') {
        request.response.write(
          'data: {"choices":[],"usage":{"prompt_tokens":30,"completion_tokens":5,"cached_tokens":9}}\n\n',
        );
      }
      request.response.write('data: [DONE]\n\n');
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
      'selected_model': 'deepseek-test-model',
    });
    final settingsSubscription = container.listen(
      settingsControllerProvider,
      (_, _) {},
    );
    addTearDown(settingsSubscription.close);
    await container.read(settingsControllerProvider.future);
    final chats = container.read(chatRepositoryProvider);
    final chat = await chats.createChat(title: 'Agent');
    final platform = _AndroidFixture();
    final approvals = <AgentTool>[];
    final search = _SearchFixture(platform.listStarted.future);
    final tools = AgentTools(
      platform: platform,
      search: search,
      keys: keys,
      workspace: (id: 'fixture', name: 'Project'),
      distro: AgentDistro.alpine,
      skills: [
        AgentSkill.parse(
          AgentSkill.template
              .replaceFirst('triggers: [example]', 'triggers: [Find docs]')
              .replaceFirst(
                'Write the Markdown instructions here.',
                'INJECTED_SKILL_CONTENT',
              ),
        ),
      ],
      approve: (request) async {
        approvals.add(request.call.tool);
        return true;
      },
    );

    final session = container.read(chatSessionProvider.notifier);
    final states = <ChatSessionState>[];
    final partial = Completer<ChatSessionState>();
    final subscription = container.listen(chatSessionProvider, (_, next) {
      states.add(next);
      if (next.streamText == 'Documentation saved' && !partial.isCompleted) {
        partial.complete(next);
      }
    });
    addTearDown(subscription.close);
    final generation = session.sendWithAgent(
      chat.chatId,
      'Find docs, save them and install jq.',
      [],
      tools: tools,
    );
    final live = await partial.future.timeout(const Duration(seconds: 5));
    expect(live.isStreaming, isTrue);
    expect(live.streamReasoning, 'Phase 4');
    expect(states.any((state) => state.streamText.startsWith('{')), isFalse);
    finalDelta.complete();
    expect(await generation, isTrue);
    expect(platform.file, 'https://docs.flutter.dev');
    expect(platform.package, 'jq');
    expect(search.ranInParallel, isTrue);
    expect(states.any((state) => state.pendingAgentCalls.length == 2), isTrue);
    expect(approvals, [AgentTool.writeFile, AgentTool.installPackage]);
    final messages = container.read(messageRepositoryProvider);
    final result = await messages.messagesInBranch(chat.branchId);
    expect(result.map((item) => item.role), [
      'user',
      'assistant',
      'tool',
      'tool',
      'tool',
      'tool',
      'tool',
    ]);
    final reply = result[1];
    final steps = agentStepsByReply(result)[reply.id]!;
    expect(steps, result.skip(2));
    expect(steps.map((message) => message.parentId), everyElement(reply.id));
    expect(steps.map((message) => message.reasoningText), [
      null,
      'Phase 1',
      null,
      'Phase 2',
      'Phase 3',
    ]);
    expect(
      AgentResult.decode(steps.first.content)?.call.tool,
      AgentTool.loadSkill,
    );
    expect(
      AgentToolTurn.decode(steps[1])?.result?.hits.single.url.host,
      'docs.flutter.dev',
    );
    final replay = replayAgentToolTurns(steps).toList();
    expect(replay.map((turn) => turn.role), [
      'assistant',
      'tool',
      'tool',
      'assistant',
      'tool',
    ]);
    expect(replay.first.content, 'I will check the docs and files.');
    expect(replay.first.toolCalls.map((call) => call.id), [
      'call_search',
      'call_list',
    ]);
    expect(replay.map((turn) => turn.toolCallId).nonNulls, [
      'call_search',
      'call_list',
      'call_write',
    ]);
    expect(requests[2], contains('call_write'));
    final nextRequest = jsonDecode(requests[1]) as Map;
    final wireTurns = nextRequest['messages'] as List;
    final assistant =
        wireTurns.firstWhere((turn) => turn['tool_calls'] != null) as Map;
    final outputs = wireTurns.where((turn) => turn['role'] == 'tool').toList();
    expect(assistant['reasoning_content'], 'Phase 1');
    expect(outputs.map((turn) => turn['tool_call_id']), [
      'call_search',
      'call_list',
    ]);
    expect(steps.map((step) => step.reasoningTokens), [null, 2, null, 4, 6]);
    expect(reply.reasoningTokens, 8);
    final usage = await chats.getChat(chat.chatId);
    expect(usage?.usageInput, 1000);
    expect(usage?.usageOutput, 100);
    expect(usage?.usageThinking, 20);
    expect(usage?.usageCacheRead, 50);
    expect(
      states
          .where((state) => state.pendingAgentCalls.isNotEmpty)
          .map((state) => state.reasoningTokens)
          .toSet(),
      {2, 4, 6},
    );
    expect(
      states.any(
        (state) =>
            state.requestUsage?.input == 400 && state.reasoningTokens == 8,
      ),
      isTrue,
    );
    expect((jsonDecode(requests.first) as Map)['stream_options'], {
      'include_usage': true,
    });
    expect(reply.reasoningText, 'Phase 4');
    expect(reply.content, 'Documentation saved and jq installed.');
    expect(requests.first, contains('INJECTED_SKILL_CONTENT'));
    expect(requests[1], contains('docs.flutter.dev'));

    expect(await session.send(chat.chatId, 'Say hello normally.'), isTrue);
    expect((jsonDecode(requests.last) as Map).containsKey('tools'), isFalse);
    expect(
      (await messages.messagesInBranch(chat.branchId)).last.content,
      'Ordinary reply.',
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

    var loads = 0;
    Future<AgentTools> currentTools() async {
      loads++;
      return tools;
    }

    await session.regenerate(
      chat.chatId,
      targetMessageId: retried.last.id,
      loadAgentTools: currentTools,
    );
    final regeneratedRequest = jsonDecode(requests.last) as Map;
    expect(regeneratedRequest['tools'], isNotEmpty);
    expect(requests.last, contains('Do not announce'));
    expect(requests.last, contains('call_search'));
    final active = (await chats.getChat(chat.chatId))!.activeBranchId!;
    expect(active, isNot(chat.branchId));
    expect(
      (await messages.messagesInBranch(chat.branchId)).last.content,
      'Retried successfully.',
    );
    final prompt = (await messages.messagesInBranch(active))
        .lastWhere((message) => message.role == 'user');
    await session.editMessage(
      chat.chatId,
      prompt.id,
      'Changed prompt',
      loadAgentTools: currentTools,
    );
    expect(loads, 2);
    expect(requests.last, contains('Changed prompt'));
    expect((jsonDecode(requests.last) as Map)['tools'], isNotEmpty);
    expect((await chats.getChat(chat.chatId))!.activeBranchId, isNot(active));
    expect(
      (await messages.messagesInBranch(active))
          .any((message) => message.id == prompt.id),
      isTrue,
    );

    final settings = container.read(settingsControllerProvider.notifier);
    await settings.selectModel(
      providerId: gateway.id,
      modelId: 'nous-test-model',
    );
    expect(
      await session.sendWithAgent(
        chat.chatId,
        'Reply with text.',
        [],
        tools: tools,
      ),
      isTrue,
    );
    final nousRequest = jsonDecode(requests.last) as Map;
    expect(nousRequest['model'], 'nous-test-model');
    expect(nousRequest.containsKey('tools'), isFalse);
    expect(nousRequest.containsKey('tool_choice'), isFalse);
    expect(nousRequest['stream_options'], {'include_usage': true});
    expect(
      (nousRequest['messages'] as List).where(
        (message) =>
            message['role'] == 'tool' || message.containsKey('tool_calls'),
      ),
      isEmpty,
    );
    expect(
      container.read(settingsControllerProvider).value?.modelToolCallsSupported,
      isFalse,
    );
    expect((await chats.getChat(chat.chatId))!.usageCacheRead, 59);
  });
}
