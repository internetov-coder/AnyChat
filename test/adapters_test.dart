import 'dart:convert';
import 'dart:typed_data';

import 'package:anychat/features/providers/domain/provider_tool.dart';
import 'package:anychat/core/errors/api_error.dart';
import 'package:anychat/core/network/api_format.dart';
import 'package:anychat/features/chat/domain/models.dart';
import 'package:anychat/features/providers/data/anthropic_adapter.dart';
import 'package:anychat/features/providers/data/gemini_adapter.dart';
import 'package:anychat/features/providers/data/openai_adapter.dart';
import 'package:anychat/features/providers/data/provider_adapter.dart';
import 'package:anychat/features/providers/domain/model_info.dart';
import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';

/// A dio transport stub: captures the outgoing request and replays a canned
/// response without touching the network.
class _FakeHttpAdapter implements HttpClientAdapter {
  _FakeHttpAdapter({required this.statusCode, required this.body});

  final int statusCode;
  final String body;
  RequestOptions? lastRequest;
  String? lastRequestBody;

  @override
  Future<ResponseBody> fetch(
    RequestOptions options,
    Stream<Uint8List>? requestStream,
    Future<void>? cancelFuture,
  ) async {
    lastRequest = options;
    if (requestStream != null) {
      lastRequestBody = await utf8.decoder.bind(requestStream).join();
    }
    return ResponseBody.fromString(
      body,
      statusCode,
      headers: <String, List<String>>{
        'content-type': <String>['application/json'],
      },
    );
  }

  @override
  void close({bool force = false}) {}
}

Dio _dioWith(HttpClientAdapter adapter) => Dio()..httpClientAdapter = adapter;

ChatParams _params({
  String? userAgent,
  String baseUrl = 'https://api.openai.com/v1',
  String model = 'gpt-4o-mini',
  int? maxTokens = 100,
  List<ChatTurn>? turns,
}) {
  return ChatParams(
    apiKey: 'sk-test-key',
    userAgent: userAgent,
    baseUrl: baseUrl,
    model: model,
    maxTokens: maxTokens,
    turns:
        turns ??
        const <ChatTurn>[
          ChatTurn(role: 'system', content: 'Be brief.'),
          ChatTurn(role: 'user', content: 'Hi'),
          ChatTurn(role: 'assistant', content: 'Hello'),
          ChatTurn(role: 'user', content: 'How are you?'),
        ],
  );
}

void main() {
  test('unfinished or truncated native tool calls are rejected', () {
    final adapter = OpenAIAdapter();
    const chunk =
        '{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1",'
        '"function":{"name":"list_files","arguments":"{}"}}]}}]}';
    final disconnected = ProviderToolStream();
    adapter.parseStreamData(chunk, toolCalls: disconnected);
    expect(disconnected.finish(), isNull);

    final truncated = ProviderToolStream();
    adapter.parseStreamData(chunk, toolCalls: truncated);
    adapter.parseStreamData(
      '{"choices":[{"delta":{},"finish_reason":"length"}]}',
      toolCalls: truncated,
    );
    adapter.parseStreamData('[DONE]', toolCalls: truncated);
    expect(truncated.finish(), isNull);
  });

  test(
    'OpenAI gateway may return a complete JSON reply despite stream=true',
    () async {
      final adapter = OpenAIAdapter();
      final thinking = StringBuffer();
      final received = await adapter
          .streamChat(
            _params(),
            dio: _dioWith(
              _FakeHttpAdapter(
                statusCode: 200,
                body: '{"choices":[{"message":{"content":"Hello","reasoning_content":"Thought"},"finish_reason":"stop"}],"usage":{"prompt_tokens":7,"completion_tokens":3}}',
              ),
            ),
            onReasoning: thinking.write,
          )
          .join();
      expect(received, 'Hello');
      expect(thinking.toString(), 'Thought');
      expect(adapter.lastUsage?.inputTokens, 7);
      expect(adapter.lastUsage?.outputTokens, 3);
    },
  );

  test(
    'OpenAI terminal full message does not duplicate streamed text',
    () async {
      final adapter = OpenAIAdapter();
      final received = await adapter
          .streamChat(
            _params(),
            dio: _dioWith(
              _FakeHttpAdapter(
                statusCode: 200,
                body:
                    'data: {"choices":[{"delta":{"content":"Hello"}}]}\n\n'
                    'data: {"choices":[{"message":{"content":"Hello"},"finish_reason":"stop"}],"usage":{"completion_tokens":2}}\n\n',
              ),
            ),
          )
          .join();
      expect(received, 'Hello');
      expect(adapter.lastUsage?.outputTokens, 2);
    },
  );

  test('OpenAI streamed rate limit uses the provider error code', () async {
    final adapter = OpenAIAdapter();
    expect(
      () => adapter.parseStreamData(
        '{"error":{"code":"rate_limit_exceeded","message":"Try again"}}',
      ),
      throwsA(
        isA<ApiError>().having((e) => e.type, 'type', ApiErrorType.rateLimit),
      ),
    );
  });

  test('Responses receives a complete JSON reply and usage', () async {
    final adapter = OpenAIAdapter(usesResponsesApi: true);
    final received = await adapter
        .streamChat(
          _params(),
          dio: _dioWith(
            _FakeHttpAdapter(
              statusCode: 200,
              body: '{"object":"response","status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Hi"}]}],"usage":{"input_tokens":12,"output_tokens":4}}',
            ),
          ),
        )
        .join();
    expect(received, 'Hi');
    expect(adapter.lastUsage?.inputTokens, 12);
  });

  test(
    'Responses incomplete event preserves available fallback text',
    () async {
      final adapter = OpenAIAdapter(usesResponsesApi: true);
      final received = await adapter
          .streamChat(
            _params(),
            dio: _dioWith(
              _FakeHttpAdapter(
                statusCode: 200,
                body: 'data: {"type":"response.incomplete","response":{"status":"incomplete","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Partial"}]}],"usage":{"input_tokens":8,"output_tokens":4}}}\n\n',
              ),
            ),
          )
          .join();
      expect(received, 'Partial');
      expect(adapter.lastUsage?.outputTokens, 4);
    },
  );

  test('Anthropic accepts a full messages endpoint and initial block text', () {
    final adapter = AnthropicAdapter();
    expect(
      adapter
          .buildChatRequest(_params(baseUrl: 'https://example.com/v1/messages'))
          .url,
      'https://example.com/v1/messages',
    );
    expect(
      adapter.parseStreamData(
        '{"type":"content_block_start","content_block":{"type":"text","text":"Hello"}}',
      ),
      'Hello',
    );
    adapter.parseStreamData(
      '{"type":"message_start","message":{"usage":{"input_tokens":5,"cache_read_input_tokens":"unknown"}}}',
    );
    expect(adapter.lastUsage?.inputTokens, 5);
  });

  test('model catalogs reject invalid limits and parse numeric strings', () {
    final models = OpenAIAdapter().parseModels(
      '{"data":[{"id":"a","context_length":0},{"id":"b","context_length":-1},{"id":"c","context_length":"65536"},{"id":"d","context_length":0,"context_window":2048}]}',
    );
    expect(models.map((model) => model.contextWindow), [
      null,
      null,
      65536,
      2048,
    ]);
    expect(models.first.approximateContext, isTrue);
    expect(
      GeminiAdapter()
          .parseModels(
            '{"models":[{"name":"models/test","inputTokenLimit":"32768"}]}',
          )
          .single
          .contextWindow,
      32768,
    );
  });

  test('OpenAI catalogs preserve explicit native tool capability flags', () {
    final models = OpenAIAdapter().parseModels(
      '{"data":[{"id":"nous","tool_call":false,"capabilities":{"tool_use":false},"supported_parameters":["reasoning","stream"]},{"id":"other","capabilities":{"tool_use":true}},{"id":"conflict","tool_call":false,"supported_parameters":["tools"]},{"id":"unknown"},{"id":"legacy","supported_parameters":["tools"]}]}',
    );
    expect(models.map((m) => m.toolCallsSupported), [
      false,
      true,
      false,
      null,
      true,
    ]);
    final noTools = adapterFor(
      ApiFormat.openai,
      modelToolCallsSupported: false,
    );
    expect(noTools.supportsToolCalls, isFalse);
    expect(noTools.supportsStreamUsageOption, isTrue);
    expect(adapterFor(ApiFormat.openai).supportsToolCalls, isTrue);
    expect(
      adapterFor(
        ApiFormat.openai,
        usesResponsesApi: true,
        modelToolCallsSupported: true,
      ).supportsToolCalls,
      isFalse,
    );

    final request = noTools.buildChatRequest(
      const ChatParams(
        apiKey: 'fixture',
        baseUrl: 'https://example.test/v1',
        model: 'nous',
        turns: [ChatTurn(role: 'user', content: 'Hi')],
        requestUsage: true,
        tools: [ProviderTool('demo', 'Example', {})],
      ),
    );
    expect(request.body.containsKey('tools'), isFalse);
    expect(request.body.containsKey('tool_choice'), isFalse);
    expect(request.body['stream_options'], {'include_usage': true});
  });

  test('OpenAI reads Nous top-level cached tokens and respects standard precedence', () {
    final adapter = OpenAIAdapter();
    adapter.parseStreamData(
      '{"choices":[],"usage":{"prompt_tokens":44,"completion_tokens":18,"cached_tokens":12}}',
    );
    expect(adapter.lastUsage?.cachedInputTokens, 12);
    adapter.parseStreamData(
      '{"choices":[],"usage":{"cached_tokens":7,"prompt_cache_hit_tokens":3,"prompt_tokens_details":{"cached_tokens":0}}}',
    );
    expect(adapter.lastUsage?.cachedInputTokens, 0);
  });

  group('adapterFor', () {
    test('maps every wire format to its adapter', () {
      expect(adapterFor(ApiFormat.openai), isA<OpenAIAdapter>());
      expect(adapterFor(ApiFormat.anthropic), isA<AnthropicAdapter>());
      expect(adapterFor(ApiFormat.gemini), isA<GeminiAdapter>());
    });
  });

  group('OpenAIAdapter request building', () {
    final adapter = OpenAIAdapter();

    test('chat request url, headers and body', () {
      final request = adapter.buildChatRequest(_params());
      expect(request.url, 'https://api.openai.com/v1/chat/completions');
      expect(request.headers['Authorization'], 'Bearer sk-test-key');
      expect(request.body['model'], 'gpt-4o-mini');
      expect(request.body['stream'], isTrue);
      expect(request.body['max_tokens'], 100);
      final messages = request.body['messages'] as List<dynamic>;
      expect(messages, hasLength(4));
      expect((messages.first as Map<String, dynamic>)['role'], 'system');
    });

    test('trailing slash in base url is trimmed', () {
      final request = adapter.buildChatRequest(
        _params(baseUrl: 'https://api.openai.com/v1/'),
      );
      expect(request.url, 'https://api.openai.com/v1/chat/completions');
    });

    test('models request uses GET with bearer auth', () {
      final request = adapter.buildModelsRequest(
        apiKey: 'sk-test-key',
        baseUrl: 'https://api.openai.com/v1',
      );
      expect(request.url, 'https://api.openai.com/v1/models');
      expect(request.headers['Authorization'], 'Bearer sk-test-key');
    });

    test('builds openai multimodal content parts for attachments', () {
      final request = adapter.buildChatRequest(
        ChatParams(
          apiKey: 'k',
          baseUrl: 'https://api.openai.com/v1',
          model: 'gpt-4o',
          turns: const <ChatTurn>[
            ChatTurn(
              role: 'user',
              content: 'look at this',
              attachments: <ChatAttachment>[
                ChatAttachment(
                  mimeType: 'image/png',
                  name: 'a.png',
                  data: 'QUJD',
                ),
              ],
            ),
          ],
        ),
      );
      final messages = request.body['messages'] as List<dynamic>;
      final user = messages.first as Map<String, dynamic>;
      final content = user['content'] as List<dynamic>;
      expect(content, hasLength(2));
      expect(content[0], <String, dynamic>{
        'type': 'text',
        'text': 'look at this',
      });
      final image = content[1] as Map<String, dynamic>;
      expect(image['type'], 'image_url');
      expect(
        (image['image_url'] as Map<String, dynamic>)['url'],
        'data:image/png;base64,QUJD',
      );
    });

    test('infers DeepSeek vision from model ids and capability flags', () {
      final models = adapter.parseModels(
        '{"data":['
        '{"id":"deepseek-flash"},'
        '{"id":"deepseek-v4-pro"},'
        '{"id":"gateway/vision-model","capabilities":["vision"]},'
        '{"id":"gateway/flag-model","supports_vision":true}]}',
      );
      expect(models, hasLength(4));
      expect(models[0].modalities, contains(ModelModality.image));
      expect(models[1].modalities, isNot(contains(ModelModality.image)));
      expect(models[2].modalities, contains(ModelModality.image));
      expect(models[3].modalities, contains(ModelModality.image));
    });

    test('parses input modalities from gateway catalogs', () {
      final models = adapter.parseModels(
        '{"data":['
        '{"id":"openai/gpt-4o","modalities":{"input":["text","image"],"output":["text"]}},'
        '{"id":"meta-llama/llama-3.3-70b-instruct","architecture":{"input_modalities":["text"]}},'
        '{"id":"google/gemini-2.5-flash","modalities":{"input":["text","image"]}}]}',
      );
      expect(models, hasLength(3));
      expect(models[0].modalities, contains(ModelModality.image));
      expect(models[0].supportsAttachments, isTrue);
      expect(models[1].modalities, isEmpty);
      expect(models[1].supportsAttachments, isFalse);
      expect(
        models[2].modalities,
        containsAll(<ModelModality>[
          ModelModality.image,
          ModelModality.video,
          ModelModality.audio,
        ]),
      );
    });

    test('serializes reasoning_effort when set', () {
      final request = adapter.buildChatRequest(
        ChatParams(
          apiKey: 'k',
          baseUrl: 'https://api.openai.com/v1',
          model: 'o3-mini',
          turns: const <ChatTurn>[ChatTurn(role: 'user', content: 'think')],
          reasoningEffort: 'high',
        ),
      );
      expect(request.body['reasoning_effort'], 'high');
      final plain = adapter.buildChatRequest(
        ChatParams(
          apiKey: 'k',
          baseUrl: 'https://api.openai.com/v1',
          model: 'gpt-4o-mini',
          turns: const <ChatTurn>[ChatTurn(role: 'user', content: 'hi')],
        ),
      );
      expect(plain.body.containsKey('reasoning_effort'), isFalse);
    });

    test('captures usage and reasoning tokens from stream chunks', () {
      final adapter = OpenAIAdapter();
      adapter.parseStreamData(
        '{"choices":[],"usage":{"prompt_tokens":120,"completion_tokens":45,'
        '"completion_tokens_details":{"reasoning_tokens":12}}}',
      );
      expect(adapter.lastUsage?.inputTokens, 120);
      expect(adapter.lastUsage?.outputTokens, 45);
      expect(adapter.lastUsage?.thinkingTokens, 12);
    });

    test('parses thinking levels from gateway catalogs', () {
      final models = adapter.parseModels(
        '{"data":['
        '{"id":"a/qwen-3-32b","reasoning_options":[{"type":"toggle"},'
        '{"type":"effort","values":["none","low","medium","high"]}]},'
        '{"id":"m/kimi-k3","reasoning":{"supported_efforts":["max","high","low","none"]}},'
        '{"id":"plain/text","reasoning_options":[{"type":"budget_tokens","min":1,"max":81920}]}]}',
      );
      expect(models, hasLength(3));
      expect(models[0].reasoningEfforts, <String>[
        'none',
        'low',
        'medium',
        'high',
      ]);
      expect(
        models[1].reasoningEfforts,
        containsAll(<String>['max', 'high', 'low', 'none']),
      );
      expect(models[2].reasoningEfforts, isEmpty);
    });

    test('parses boolean reasoning and capability flags', () {
      final models = adapter.parseModels(
        '{"data":['
        '{"id":"qwen4-35b-a3b-vercel","reasoning":true,"capabilities":{"reasoning":true}},'
        '{"id":"deepseek-v4.1-flash-1214-free-nous","capabilities":{"reasoning":true}},'
        '{"id":"gpt-5-compatible","reasoning":false},'
        '{"id":"mimo-v2","capabilities":{"reasoning":{"supported":true,"supported_efforts":["low","max"]}}},'
        '{"id":"unknown"}]}',
      );
      expect(models, hasLength(5));
      expect(models[0].reasoningEfforts, standardReasoningEfforts);
      expect(models[1].reasoningEfforts, standardReasoningEfforts);
      expect(models[2].reasoningEfforts, isEmpty);
      expect(models.map((model) => model.reasoningSupported), [
        true,
        true,
        false,
        true,
        null,
      ]);
      expect(models.map((model) => model.supportsReasoning), [
        true,
        true,
        false,
        true,
        false,
      ]);
      expect(models[3].reasoningEfforts, ['low', 'max']);
      expect(
        reasoningEffortsFor(
          ApiFormat.openai,
          models[2].id,
          const [],
          supported: models[2].reasoningSupported,
          baseUrl: 'https://example.test/v1',
        ),
        isEmpty,
      );
    });

    test('parses Vercel AI Gateway style pricing and context window', () {
      final models = adapter.parseModels(
        '{"data":[{"id":"google/gemini-2.5-flash","name":"Gemini 2.5 Flash",'
        '"context_window":1000000,'
        '"pricing":{"input":"0.0000003","output":"0.0000025"}}]}',
      );
      expect(models, hasLength(1));
      expect(models.single.contextWindow, 1000000);
      expect(models.single.approximateContext, isFalse);
      expect(models.single.inputPricePerM, closeTo(0.3, 1e-9));
      expect(models.single.outputPricePerM, closeTo(2.5, 1e-9));
    });

    test('parses the models payload including pricing', () {
      final models = adapter.parseModels(
        '{"data":[{"id":"gpt-4o"},'
        '{"id":"gpt-4o-mini","context_length":128000,'
        '"pricing":{"prompt":"0.00000015","completion":"0.0000006"}},'
        '{"id":"archived-model","archived":true}]}',
      );
      expect(models, hasLength(2));
      expect(models.first.id, 'gpt-4o');
      expect(models.first.approximateContext, isTrue);
      expect(models[1].contextWindow, 128000);
      expect(models[1].approximateContext, isFalse);
      expect(models[1].inputPricePerM, closeTo(0.15, 1e-9));
      expect(models[1].outputPricePerM, closeTo(0.6, 1e-9));
    });
  });

  group('AnthropicAdapter request building', () {
    final adapter = AnthropicAdapter();

    test('chat request url, headers and body', () {
      final request = adapter.buildChatRequest(
        _params(
          baseUrl: 'https://api.anthropic.com/v1',
          model: 'claude-3-7-sonnet',
        ),
      );
      expect(request.url, 'https://api.anthropic.com/v1/messages');
      expect(request.headers['x-api-key'], 'sk-test-key');
      expect(request.headers['anthropic-version'], '2023-06-01');
      expect(request.body['model'], 'claude-3-7-sonnet');
      expect(request.body['stream'], isTrue);
      expect(request.body['max_tokens'], 100);
      expect(request.body['system'], 'Be brief.');
      final messages = request.body['messages'] as List<dynamic>;
      expect(messages, hasLength(3));
      expect((messages.first as Map<String, dynamic>)['role'], 'user');
    });

    test('max_tokens defaults to 4096 when unset', () {
      final request = adapter.buildChatRequest(
        _params(
          baseUrl: 'https://api.anthropic.com/v1',
          model: 'claude-3-7-sonnet',
          maxTokens: null,
        ),
      );
      expect(request.body['max_tokens'], 4096);
    });

    test('models request carries anthropic headers', () {
      final request = adapter.buildModelsRequest(
        apiKey: 'sk-test-key',
        baseUrl: 'https://api.anthropic.com/v1',
      );
      expect(request.url, 'https://api.anthropic.com/v1/models');
      expect(request.headers['x-api-key'], 'sk-test-key');
      expect(request.headers['anthropic-version'], '2023-06-01');
    });

    test('parses the models payload', () {
      final models = adapter.parseModels(
        '{"data":[{"id":"claude-3-7-sonnet-latest","display_name":"Claude 3.7 Sonnet"}]}',
      );
      expect(models.single.id, 'claude-3-7-sonnet-latest');
      expect(models.single.name, 'Claude 3.7 Sonnet');
      expect(models.single.modalities, contains(ModelModality.image));
    });

    test('captures usage from anthropic stream events', () {
      final adapter = AnthropicAdapter();
      adapter.parseStreamData(
        '{"type":"message_start","message":{"usage":{"input_tokens":200}}}',
      );
      adapter.parseStreamData(
        '{"type":"message_delta","usage":{"output_tokens":64}}',
      );
      expect(adapter.lastUsage?.inputTokens, 200);
      expect(adapter.lastUsage?.outputTokens, 64);
    });

    test('builds anthropic base64 image parts', () {
      final request = adapter.buildChatRequest(
        ChatParams(
          apiKey: 'k',
          baseUrl: 'https://api.anthropic.com/v1',
          model: 'claude-3-7-sonnet',
          turns: const <ChatTurn>[
            ChatTurn(
              role: 'user',
              content: 'see this',
              attachments: <ChatAttachment>[
                ChatAttachment(
                  mimeType: 'image/jpeg',
                  name: 'b.jpg',
                  data: 'QUJD',
                ),
              ],
            ),
          ],
        ),
      );
      final messages = request.body['messages'] as List<dynamic>;
      final user = messages.first as Map<String, dynamic>;
      final content = user['content'] as List<dynamic>;
      expect(content, hasLength(2));
      final image = content[1] as Map<String, dynamic>;
      expect(image['type'], 'image');
      final source = image['source'] as Map<String, dynamic>;
      expect(source['type'], 'base64');
      expect(source['media_type'], 'image/jpeg');
      expect(source['data'], 'QUJD');
    });
  });

  group('GeminiAdapter request building', () {
    final adapter = GeminiAdapter();
    const baseUrl = 'https://generativelanguage.googleapis.com/v1beta';

    test('chat request url contains streaming and key', () {
      final request = adapter.buildChatRequest(
        _params(baseUrl: baseUrl, model: 'gemini-2.0-flash'),
      );
      expect(
        request.url,
        startsWith(
          'https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:streamGenerateContent',
        ),
      );
      expect(request.url, contains('alt=sse'));
      expect(request.url, contains('key=sk-test-key'));
    });

    test('maps roles and system prompt into the gemini body', () {
      final request = adapter.buildChatRequest(
        _params(baseUrl: baseUrl, model: 'gemini-2.0-flash'),
      );
      expect(
        (request.body['systemInstruction'] as Map<String, dynamic>)['parts'],
        isNotEmpty,
      );
      final contents = request.body['contents'] as List<dynamic>;
      expect(contents, hasLength(3));
      expect((contents[0] as Map<String, dynamic>)['role'], 'user');
      expect((contents[1] as Map<String, dynamic>)['role'], 'model');
      final config = request.body['generationConfig'] as Map<String, dynamic>;
      expect(config['maxOutputTokens'], 100);
    });

    test('models request puts the key in the query', () {
      final request = adapter.buildModelsRequest(
        apiKey: 'AIza-Test_Key',
        baseUrl: baseUrl,
      );
      expect(request.url, '$baseUrl/models?key=AIza-Test_Key');
    });

    test('captures usage and thoughts from gemini usageMetadata', () {
      final adapter = GeminiAdapter();
      adapter.parseStreamData(
        '{"candidates":[],"usageMetadata":{"promptTokenCount":300,'
        '"candidatesTokenCount":50,"thoughtsTokenCount":90}}',
      );
      expect(adapter.lastUsage?.inputTokens, 300);
      expect(adapter.lastUsage?.outputTokens, 50);
      expect(adapter.lastUsage?.thinkingTokens, 90);
    });

    test('builds gemini inlineData parts for attachments', () {
      final request = adapter.buildChatRequest(
        ChatParams(
          apiKey: 'AIza-Test_Key',
          baseUrl: 'https://generativelanguage.googleapis.com/v1beta',
          model: 'gemini-2.5-flash',
          turns: const <ChatTurn>[
            ChatTurn(
              role: 'user',
              content: 'watch this',
              attachments: <ChatAttachment>[
                ChatAttachment(
                  mimeType: 'video/mp4',
                  name: 'v.mp4',
                  data: 'AAAA',
                ),
              ],
            ),
          ],
        ),
      );
      final contents = request.body['contents'] as List<dynamic>;
      final parts =
          (contents.first as Map<String, dynamic>)['parts'] as List<dynamic>;
      expect(parts, hasLength(2));
      expect(parts[1], <String, dynamic>{
        'inlineData': <String, dynamic>{
          'mimeType': 'video/mp4',
          'data': 'AAAA',
        },
      });
    });

    test('parses models and drops non-generative ones', () {
      final models = adapter.parseModels(
        '{"models":['
        '{"name":"models/gemini-2.0-flash","displayName":"Gemini 2.0 Flash",'
        '"supportedGenerationMethods":["generateContent","countTokens"],'
        '"inputTokenLimit":1048576},'
        '{"name":"models/text-embedding-004","displayName":"Embedding",'
        '"supportedGenerationMethods":["embedContent"]}]}',
      );
      expect(models, hasLength(1));
      expect(models.single.id, 'gemini-2.0-flash');
      expect(models.single.name, 'Gemini 2.0 Flash');
      expect(models.single.contextWindow, 1048576);
      expect(models.single.approximateContext, isFalse);
    });
  });

  group('parseStreamData', () {
    test('openai deltas and [DONE]', () {
      final adapter = OpenAIAdapter();
      expect(
        adapter.parseStreamData('{"choices":[{"delta":{"content":"Hi"}}]}'),
        'Hi',
      );
      expect(adapter.parseStreamData('[DONE]'), isNull);
      expect(adapter.parseStreamData(''), '');
    });

    test('openai in-stream error becomes ApiError', () {
      final adapter = OpenAIAdapter();
      expect(
        () =>
            adapter.parseStreamData('{"error":{"code":429,"message":"slow"}}'),
        throwsA(
          isA<ApiError>().having((e) => e.type, 'type', ApiErrorType.rateLimit),
        ),
      );
    });

    test('anthropic deltas and stop event', () {
      final adapter = AnthropicAdapter();
      expect(
        adapter.parseStreamData(
          '{"type":"content_block_delta","delta":{"type":"text_delta","text":"ok"}}',
        ),
        'ok',
      );
      expect(adapter.parseStreamData('{"type":"message_stop"}'), isNull);
      expect(adapter.parseStreamData('{"type":"ping"}'), '');
    });

    test('anthropic error event maps kinds to statuses', () {
      final adapter = AnthropicAdapter();
      expect(
        () => adapter.parseStreamData(
          '{"type":"error","error":{"type":"rate_limit_error","message":"nope"}}',
        ),
        throwsA(
          isA<ApiError>().having((e) => e.type, 'type', ApiErrorType.rateLimit),
        ),
      );
      expect(
        () => adapter.parseStreamData(
          '{"type":"error","error":{"type":"overloaded_error","message":"busy"}}',
        ),
        throwsA(
          isA<ApiError>().having(
            (e) => e.type,
            'type',
            ApiErrorType.serverError,
          ),
        ),
      );
    });

    test('gemini concatenates text parts', () {
      final adapter = GeminiAdapter();
      expect(
        adapter.parseStreamData(
          '{"candidates":[{"content":{"parts":[{"text":"He"},{"text":"llo"}]}}]}',
        ),
        'Hello',
      );
      expect(
        () => adapter.parseStreamData(
          '{"promptFeedback":{"blockReason":"SAFETY"}}',
        ),
        throwsA(isA<ApiError>()),
      );
    });
  });

  group('streamChat through dio', () {
    test('yields deltas from an SSE response', () async {
      final adapter = OpenAIAdapter();
      final fake = _FakeHttpAdapter(
        statusCode: 200,
        body:
            'data: {"choices":[{"delta":{"content":"Hel"}}]}\n\n'
            'data: {"choices":[{"delta":{"content":"lo"}}]}\n\n'
            'data: [DONE]\n\n',
      );
      final dio = _dioWith(fake);

      final deltas = await adapter.streamChat(_params(), dio: dio).toList();

      expect(deltas, <String>['Hel', 'lo']);
      expect(
        fake.lastRequest!.uri.toString(),
        'https://api.openai.com/v1/chat/completions',
      );
      expect(fake.lastRequest!.headers['Authorization'], 'Bearer sk-test-key');
      final sent = jsonDecode(fake.lastRequestBody!) as Map<String, dynamic>;
      expect(sent['model'], 'gpt-4o-mini');
      expect(sent['stream'], isTrue);
      expect(fake.lastRequest!.connectTimeout, _params().timeout);
      expect(fake.lastRequest!.sendTimeout, _params().timeout);
      expect(fake.lastRequest!.receiveTimeout, _params().timeout);
      expect((sent['messages'] as List).length, 4);
    });

    test(
      'keeps the last delta when a gateway closes without a blank line',
      () async {
        final fake = _FakeHttpAdapter(
          statusCode: 200,
          body: 'data: {"choices":[{"delta":{"content":"last"}}]}',
        );
        final deltas = await OpenAIAdapter()
            .streamChat(_params(), dio: _dioWith(fake))
            .toList();
        expect(deltas, ['last']);
      },
    );

    test('non-2xx response throws a normalized ApiError', () async {
      final adapter = OpenAIAdapter();
      final fake = _FakeHttpAdapter(
        statusCode: 401,
        body: '{"error":{"message":"bad key","code":"invalid_api_key"}}',
      );
      expect(
        () => adapter.streamChat(_params(), dio: _dioWith(fake)).toList(),
        throwsA(
          isA<ApiError>().having((e) => e.type, 'type', ApiErrorType.authError),
        ),
      );
    });
  });

  test('reports cache reads across provider usage formats', () {
    final openai = OpenAIAdapter();
    openai.parseStreamData(
      '{"usage":{"prompt_tokens":120,"prompt_tokens_details":{"cached_tokens":80}}}',
    );
    expect(openai.lastUsage?.cachedInputTokens, 80);
    expect(openai.lastUsage?.inputTokens, 120);

    final anthropic = AnthropicAdapter();
    anthropic.parseStreamData(
      '{"type":"message_start","message":{"usage":{"input_tokens":10,"cache_read_input_tokens":50,"cache_creation_input_tokens":20}}}',
    );
    expect(anthropic.lastUsage?.inputTokens, 80);
    expect(anthropic.lastUsage?.cachedInputTokens, 50);

    final gemini = GeminiAdapter();
    gemini.parseStreamData(
      '{"usageMetadata":{"promptTokenCount":60,"cachedContentTokenCount":40}}',
    );
    expect(gemini.lastUsage?.inputTokens, 60);
    expect(gemini.lastUsage?.cachedInputTokens, 40);
  });

  test(
    'Responses API streams text, reports usage and preserves the model URL',
    () async {
      final adapter = OpenAIAdapter(
        usesResponsesApi: true,
        usesApiKeyHeader: true,
      );
      final fake = _FakeHttpAdapter(
        statusCode: 200,
        body:
            'data: {"type":"response.output_text.delta","delta":"hello"}\n\n'
            'data: {"type":"response.completed","response":{"usage":{"input_tokens":200,'
            '"output_tokens":23,"input_tokens_details":{"cached_tokens":100},'
            '"output_tokens_details":{"reasoning_tokens":10}}}}\n\n',
      );
      final deltas = await adapter
          .streamChat(
            _params(baseUrl: 'https://provider.test/v1/responses'),
            dio: _dioWith(fake),
          )
          .toList();
      expect(deltas, ['hello']);
      expect(fake.lastRequest!.uri.path, '/v1/responses');
      expect(fake.lastRequest!.headers['api-key'], 'sk-test-key');
      final body = jsonDecode(fake.lastRequestBody!) as Map;
      expect(body['input'], hasLength(4));
      expect(body['max_output_tokens'], 100);
      expect(body['store'], isFalse);
      expect(adapter.lastUsage?.cachedInputTokens, 100);
      expect(adapter.lastUsage?.thinkingTokens, 10);
      expect(
        adapter
            .buildModelsRequest(
              apiKey: 'fixture',
              baseUrl: 'https://provider.test/v1/responses',
            )
            .url,
        'https://provider.test/v1/models',
      );
      expect(
        () => adapter.parseStreamData(
          '{"type":"response.failed","response":{"error":{"code":"server_error","message":"Failed"}}}',
        ),
        throwsA(isA<ApiError>()),
      );
    },
  );

  test('Responses recovers terminal output without duplicating streamed text', () async {
    const end =
        'data: {"type":"response.completed","response":{"output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Answer"}]}],"usage":{"input_tokens":9,"output_tokens":2}}}\n\n';
    const delta =
        'data: {"type":"response.output_text.delta","delta":"Answer"}\n\n';
    final adapter = OpenAIAdapter(usesResponsesApi: true);
    for (final body in [end, '$delta$end']) {
      final fake = _FakeHttpAdapter(statusCode: 200, body: body);
      expect(
        await adapter.streamChat(_params(), dio: _dioWith(fake)).toList(),
        ['Answer'],
      );
      expect(adapter.lastUsage?.inputTokens, 9);
    }
  });

  test('successful HTTP without reply text is a generation error', () async {
    final fake = _FakeHttpAdapter(statusCode: 200, body: 'data: [DONE]\n\n');
    await expectLater(
      OpenAIAdapter().streamChat(_params(), dio: _dioWith(fake)).toList(),
      throwsA(isA<ApiError>()),
    );
  });

  test(
    'catalog rejects HTML but accepts a genuinely empty collection',
    () async {
      Future<List<ModelInfo>> load(String body) => OpenAIAdapter().fetchModels(
        apiKey: 'fixture',
        baseUrl: 'https://provider.test/v1',
        dio: _dioWith(_FakeHttpAdapter(statusCode: 200, body: body)),
      );
      await expectLater(load('<html>Sign in</html>'), throwsA(isA<ApiError>()));
      expect(await load('{"data":[]}'), isEmpty);
    },
  );

  test(
    'custom User-Agent is sent with chat and alternative model catalogs',
    () async {
      final adapter = OpenAIAdapter();
      final catalog = _FakeHttpAdapter(
        statusCode: 200,
        body: '{"models":[{"id":"demo"}]}',
      );
      final models = await adapter.fetchModels(
        apiKey: 'fixture',
        baseUrl: 'https://provider.test/v1',
        userAgent: 'AnyChat fixture',
        dio: _dioWith(catalog),
      );
      expect(models.single.id, 'demo');
      expect(catalog.lastRequest!.headers['user-agent'], 'AnyChat fixture');

      final stream = _FakeHttpAdapter(
        statusCode: 200,
        body: 'data: {"choices":[{"delta":{"content":"hello"}}]}\n\n',
      );
      await adapter
          .streamChat(
            _params(userAgent: 'AnyChat fixture'),
            dio: _dioWith(stream),
          )
          .toList();
      expect(stream.lastRequest!.headers['user-agent'], 'AnyChat fixture');
    },
  );

  test('UTF-8 source files are sent as text in both OpenAI modes', () {
    final attachment = ChatAttachment.fromBytes(
      mimeType: 'text/plain',
      name: 'example.py',
      bytes: utf8.encode('print("Привіт")'),
    );
    final params = _params(
      turns: [
        ChatTurn(role: 'user', content: '', attachments: [attachment]),
      ],
    );
    for (final responses in [false, true]) {
      final request = OpenAIAdapter(usesResponsesApi: responses)
          .buildChatRequest(params);
      final messages = request.body[responses ? 'input' : 'messages'] as List;
      expect(messages.single['content'], contains('[File: example.py]'));
      expect(messages.single['content'], contains('print("Привіт")'));
    }
  });

  test('catalog failures redact the request credential', () async {
    const key = 'sample-private-token';
    final fake = _FakeHttpAdapter(
      statusCode: 400,
      body: '{"error":{"message":"Invalid header: $key"}}',
    );
    await expectLater(
      OpenAIAdapter().fetchModels(
        apiKey: key,
        baseUrl: 'https://provider.test/v1',
        dio: _dioWith(fake),
      ),
      throwsA(
        isA<ApiError>()
            .having((error) => error.raw, 'raw', isNot(contains(key)))
            .having(
              (error) => error.details,
              'details',
              contains('[redacted]'),
            ),
      ),
    );
  });

  test('Responses API retains the status and details of nested errors', () {
    expect(
      () => OpenAIAdapter(usesResponsesApi: true).parseStreamData(
        '{"type":"response.failed","response":{"error":{"code":"rate_limit_exceeded","message":"Retry later"}}}',
      ),
      throwsA(
        isA<ApiError>().having((e) => e.type, 'type', ApiErrorType.rateLimit),
      ),
    );
  });

  group('provider reasoning output', () {
    test('streams gateway fields and a split thinking block separately', () async {
      final transport = _FakeHttpAdapter(
        statusCode: 200,
        body:
            'data: {"choices":[{"delta":{"reasoning_content":"First. "}}]}\n\n'
            'data: {"choices":[{"delta":{"content":"<th"}}]}\n\n'
            'data: {"choices":[{"delta":{"content":"ink>Second.</th"}}]}\n\n'
            'data: {"choices":[{"delta":{"content":"ink>Answer"}}]}\n\n'
            'data: [DONE]\n\n',
      );
      final thoughts = StringBuffer();
      final answer = await OpenAIAdapter()
          .streamChat(
            _params(),
            dio: _dioWith(transport),
            onReasoning: thoughts.write,
          )
          .join();
      expect(thoughts.toString(), 'First. Second.');
      expect(answer, 'Answer');
    });

    test('passes literal tags written after the start of an answer', () async {
      final transport = _FakeHttpAdapter(
        statusCode: 200,
        body:
            'data: {"choices":[{"delta":{"content":"Example: "}}]}\n\n'
            'data: {"choices":[{"delta":{"content":"<think>demo</think>"}}]}\n\n'
            'data: [DONE]\n\n',
      );
      final thoughts = StringBuffer();
      final answer = await OpenAIAdapter()
          .streamChat(
            _params(),
            dio: _dioWith(transport),
            onReasoning: thoughts.write,
          )
          .join();
      expect(answer, 'Example: <think>demo</think>');
      expect(thoughts.isEmpty, isTrue);
    });

    test('reads structured gateway reasoning and skips encrypted entries', () {
      final thoughts = <String>[];
      final adapter = OpenAIAdapter();
      expect(
        adapter.parseStreamData(
          '{"choices":[{"delta":{"content":"Answer","reasoning_details":['
          '{"type":"reasoning.text","text":"Reasoning"},'
          '{"type":"reasoning.encrypted","data":"opaque"}]}}]}',
          onReasoning: thoughts.add,
        ),
        'Answer',
      );
      expect(thoughts, ['Reasoning']);
    });

    test(
      'streams Responses summaries once and keeps them out of the answer',
      () {
        final thoughts = <String>[];
        final adapter = OpenAIAdapter(usesResponsesApi: true);
        for (final event in [
          '{"type":"response.reasoning_summary_text.delta","delta":"Summary"}',
          '{"type":"response.reasoning_summary_text.done","text":"Summary"}',
        ]) {
          expect(adapter.parseStreamData(event, onReasoning: thoughts.add), '');
        }
        expect(thoughts, ['Summary']);
      },
    );

    test('keeps Claude thinking and signatures out of the reply', () {
      final thoughts = <String>[];
      final adapter = AnthropicAdapter();
      for (final event in [
        '{"type":"content_block_start","content_block":{"type":"thinking","thinking":"Start. "}}',
        '{"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"Continue."}}',
        '{"type":"content_block_delta","delta":{"type":"signature_delta","signature":"opaque"}}',
      ]) {
        expect(adapter.parseStreamData(event, onReasoning: thoughts.add), '');
      }
      expect(thoughts, ['Start. ', 'Continue.']);
    });

    test('Gemini thought parts stay separate from the visible reply', () {
      final thoughts = <String>[];
      final adapter = GeminiAdapter();
      expect(
        adapter.parseStreamData(
          '{"candidates":[{"content":{"parts":[{"text":"thinking","thought":true},{"text":"answer"}]}}]}',
          onReasoning: thoughts.add,
        ),
        'answer',
      );
      expect(thoughts, ['thinking']);
    });

    test(
      'requests Gemini summaries only on the native endpoint for known models',
      () {
        final adapter = GeminiAdapter();
        final native = adapter.buildChatRequest(
          _params(
            baseUrl: 'https://generativelanguage.googleapis.com/v1beta',
            model: 'gemini-2.5-flash',
          ),
        );
        final proxy = adapter.buildChatRequest(
          _params(
            baseUrl: 'https://example.test/v1beta',
            model: 'gemini-2.5-flash',
          ),
        );
        expect(native.body['generationConfig']['thinkingConfig'], {
          'includeThoughts': true,
        });
        expect(proxy.body['generationConfig']['thinkingConfig'], isNull);
      },
    );
  });

  group('fetchModels through dio', () {
    test('parses a successful response', () async {
      final adapter = OpenAIAdapter();
      final fake = _FakeHttpAdapter(
        statusCode: 200,
        body: '{"data":[{"id":"gpt-4o-mini","context_length":128000}]}',
      );
      final models = await adapter.fetchModels(
        apiKey: ' sk-test-key ',
        baseUrl: 'https://api.openai.com/v1',
        dio: _dioWith(fake),
      );
      expect(models.single.id, 'gpt-4o-mini');
      expect(
        fake.lastRequest!.uri.toString(),
        'https://api.openai.com/v1/models',
      );
      expect(fake.lastRequest!.headers['Authorization'], 'Bearer sk-test-key');
    });

    test(
      'gateway receives api-key and a pasted models URL is reused',
      () async {
        final fake = _FakeHttpAdapter(
          statusCode: 200,
          body: '{"data":[{"id":"demo"}]}',
        );
        final adapter = OpenAIAdapter(usesApiKeyHeader: true);
        await adapter.fetchModels(
          apiKey: 'fixture-token',
          baseUrl: 'https://provider.test/v1/models/?api-version=fixture',
          dio: _dioWith(fake),
        );
        expect(
          fake.lastRequest!.uri.toString(),
          'https://provider.test/v1/models?api-version=fixture',
        );
        expect(fake.lastRequest!.headers['api-key'], 'fixture-token');
        expect(fake.lastRequest!.headers['Authorization'], isNull);
        expect(
          adapter.buildChatRequest(_params()).headers['api-key'],
          'sk-test-key',
        );
      },
    );

    test('missing credentials never reach the models endpoint', () async {
      final fake = _FakeHttpAdapter(statusCode: 200, body: '{"data":[]}');
      await expectLater(
        OpenAIAdapter().fetchModels(
          apiKey: ' ',
          baseUrl: 'https://provider.test/v1',
          dio: _dioWith(fake),
        ),
        throwsA(
          isA<ApiError>().having((e) => e.type, 'type', ApiErrorType.authError),
        ),
      );
      expect(fake.lastRequest, isNull);
    });

    test('a stalled catalog hits the request deadline', () async {
      final dio = Dio();
      dio.interceptors.add(InterceptorsWrapper(onRequest: (_, _) {}));
      await expectLater(
        OpenAIAdapter().fetchModels(
          apiKey: 'fixture-token',
          baseUrl: 'https://provider.test/v1',
          dio: dio,
          timeout: const Duration(milliseconds: 30),
        ),
        throwsA(
          isA<ApiError>().having((e) => e.type, 'type', ApiErrorType.timeout),
        ),
      );
    });

    test('error status throws mapped ApiError', () async {
      final adapter = OpenAIAdapter();
      final fake = _FakeHttpAdapter(
        statusCode: 401,
        body: '{"error":{"message":"bad key"}}',
      );
      expect(
        () => adapter.fetchModels(
          apiKey: 'sk-test-key',
          baseUrl: 'https://api.openai.com/v1',
          dio: _dioWith(fake),
        ),
        throwsA(
          isA<ApiError>().having((e) => e.type, 'type', ApiErrorType.authError),
        ),
      );
    });
  });

  group('ProviderAdapter helpers', () {
    test('mergeTurns joins adjacent same-role turns and drops empties', () {
      final merged = ProviderAdapter.mergeTurns(const <ChatTurn>[
        ChatTurn(role: 'system', content: 'a'),
        ChatTurn(role: 'system', content: 'b'),
        ChatTurn(role: 'user', content: ''),
        ChatTurn(role: 'user', content: 'hi'),
        ChatTurn(role: 'assistant', content: 'yo'),
      ]);
      expect(merged, hasLength(3));
      expect(merged[0].content, 'a\n\nb');
      expect(merged[1].content, 'hi');
      expect(merged[2].role, 'assistant');
    });

    test('mergeTurns keeps attachments of media-only turns', () {
      final merged = ProviderAdapter.mergeTurns(const <ChatTurn>[
        ChatTurn(
          role: 'user',
          content: '',
          attachments: <ChatAttachment>[
            ChatAttachment(mimeType: 'image/png', name: 'a.png', data: 'QQ=='),
          ],
        ),
        ChatTurn(role: 'user', content: 'hi'),
      ]);
      expect(merged, hasLength(1));
      expect(merged.single.content, 'hi');
      expect(merged.single.attachments, hasLength(1));
      expect(merged.single.attachments.single.name, 'a.png');
    });

    test('systemPromptOf concatenates system turns', () {
      final system = ProviderAdapter.systemPromptOf(const <ChatTurn>[
        ChatTurn(role: 'system', content: 'one'),
        ChatTurn(role: 'user', content: 'x'),
        ChatTurn(role: 'system', content: 'two'),
      ]);
      expect(system, 'one\n\ntwo');
      expect(
        ProviderAdapter.systemPromptOf(const <ChatTurn>[
          ChatTurn(role: 'user', content: 'x'),
        ]),
        isNull,
      );
    });
  });
}
