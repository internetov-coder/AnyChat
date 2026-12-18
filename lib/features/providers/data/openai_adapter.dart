import 'dart:convert';

import '../../chat/domain/models.dart' as chat;
import '../../../core/errors/api_error.dart';
import '../../../core/network/api_format.dart';
import '../domain/model_info.dart';
import 'provider_adapter.dart';
import '../domain/provider_tool.dart';

class OpenAIAdapter extends ProviderAdapter {
  OpenAIAdapter({
    this.usesApiKeyHeader = false,
    this.usesResponsesApi = false,
    this.modelToolCallsSupported,
  });

  final bool usesApiKeyHeader;
  final bool usesResponsesApi;
  final bool? modelToolCallsSupported;

  Map<String, String> _auth(String key) =>
      usesApiKeyHeader ? {'api-key': key} : {'Authorization': 'Bearer $key'};

  @override
  ApiFormat get format => ApiFormat.openai;

  @override
  bool get supportsTaggedReasoning => !usesResponsesApi;

  @override
  bool get supportsToolCalls =>
      !usesResponsesApi && modelToolCallsSupported != false;

  @override
  bool get supportsStreamUsageOption => !usesResponsesApi;

  @override
  bool supportsAttachment(chat.ChatAttachment attachment) =>
      !usesResponsesApi || attachment.isImage;

  @override
  ChatRequest buildChatRequest(ChatParams params) {
    final turns = ProviderAdapter.mergeTurns(params.turns);
    if (usesResponsesApi) return _responsesRequest(params, turns);
    return ChatRequest(
      url: joinUrl(params.baseUrl, '/chat/completions'),
      headers: _auth(params.apiKey),
      body: <String, dynamic>{
        'model': params.model,
        'messages': <Map<String, dynamic>>[
          for (final turn in turns)
            _messageFor(
              turn,
              includeReasoning:
                  supportsToolCalls &&
                  params.tools.isNotEmpty &&
                  params.model.toLowerCase().contains('deepseek'),
            ),
        ],
        'stream': true,
        if (supportsToolCalls && params.tools.isNotEmpty) ...{
          'tools': [
            for (final tool in params.tools)
              {'type': 'function', 'function': tool.function},
          ],
          if (!params.allowToolCalls) 'tool_choice': 'none',
        },
        if (params.requestUsage ??
            Uri.parse(params.baseUrl).host == 'api.openai.com')
          'stream_options': {'include_usage': true},
        if (params.reasoningEffort != null)
          'reasoning_effort': params.reasoningEffort,
        if (params.maxTokens != null) 'max_tokens': params.maxTokens,
      },
    );
  }

  ChatRequest _responsesRequest(ChatParams params, List<ChatTurn> turns) {
    return ChatRequest(
      url: joinUrl(params.baseUrl, '/responses'),
      headers: _auth(params.apiKey),
      body: {
        'model': params.model,
        'input': [
          for (final turn in turns)
            {
              'role': turn.role,
              'content': turn.attachments.isEmpty
                  ? turn.content
                  : [
                      if (turn.content.isNotEmpty)
                        {'type': 'input_text', 'text': turn.content},
                      for (final attachment in turn.attachments)
                        _responsesAttachment(attachment),
                    ],
            },
        ],
        'stream': true,
        'store': false,
        if (params.maxTokens != null) 'max_output_tokens': params.maxTokens,
        if (params.reasoningEffort != null)
          'reasoning': {'effort': params.reasoningEffort},
      },
    );
  }

  static Map<String, String> _responsesAttachment(
    chat.ChatAttachment attachment,
  ) {
    final mime = attachment.mimeType.toLowerCase();
    if (!mime.startsWith('image/')) {
      throw ApiError(
        type: ApiErrorType.invalidRequest,
        raw: 'Responses API accepts image attachments in AnyChat.',
      );
    }
    return {
      'type': 'input_image',
      'image_url': 'data:$mime;base64,${attachment.data}',
      'detail': 'auto',
    };
  }

  static Map<String, dynamic> _messageFor(
    ChatTurn turn, {
    required bool includeReasoning,
  }) => {
    'role': turn.role,
    'content': turn.attachments.isEmpty
        ? turn.content
        : [
            if (turn.content.isNotEmpty) {'type': 'text', 'text': turn.content},
            for (final attachment in turn.attachments) _mediaPart(attachment),
          ],
    'tool_call_id': ?turn.toolCallId,
    if (turn.toolCalls.isNotEmpty)
      'tool_calls': turn.toolCalls.map((call) => call.toJson()).toList(),
    if (includeReasoning && turn.role == 'assistant' && turn.reasoning != null)
      'reasoning_content': turn.reasoning,
  };

  static Map<String, dynamic> _mediaPart(chat.ChatAttachment attachment) {
    final mime = attachment.mimeType.toLowerCase();
    if (mime.startsWith('image/')) {
      return <String, dynamic>{
        'type': 'image_url',
        'image_url': <String, dynamic>{
          'url': 'data:$mime;base64,${attachment.data}',
        },
      };
    }
    if (mime.startsWith('audio/')) {
      final format = mime == 'audio/wav' || mime == 'audio/x-wav'
          ? 'wav'
          : 'mp3';
      return <String, dynamic>{
        'type': 'input_audio',
        'input_audio': <String, dynamic>{
          'data': attachment.data,
          'format': format,
        },
      };
    }
    if (mime.startsWith('video/')) {
      return <String, dynamic>{
        'type': 'video_url',
        'video_url': <String, dynamic>{
          'url': 'data:$mime;base64,${attachment.data}',
        },
      };
    }
    return <String, dynamic>{
      'type': 'text',
      'text': '[attachment: ${attachment.name}]',
    };
  }

  @override
  ChatRequest buildModelsRequest({
    required String apiKey,
    required String baseUrl,
  }) {
    return ChatRequest(
      url: joinUrl(baseUrl, '/models'),
      headers: _auth(apiKey),
      body: const <String, dynamic>{},
    );
  }

  @override
  List<ModelInfo> parseModels(String jsonBody) {
    final decoded = tryDecodeJson(jsonBody);
    final data = modelCatalogEntries(decoded, format);
    if (data == null) return const <ModelInfo>[];
    final result = <ModelInfo>[];
    for (final entry in data) {
      final item = switch (entry) {
        String id => {'id': id},
        Map item => item,
        _ => const {},
      };
      final id = item['id'] ?? item['model'] ?? item['name'];
      if (id is! String || id.isEmpty) continue;
      if (item['archived'] == true) continue;
      var name = id;
      final rawName = item['name'];
      if (rawName is String && rawName.trim().isNotEmpty) {
        name = rawName.trim();
      }
      final declared = _declaredModalities(item);
      final contextWindow =
          parseContextWindow(item['context_length']) ??
          parseContextWindow(item['context_window']);
      double? inputPrice;
      double? outputPrice;
      final pricing = item['pricing'];
      if (pricing is Map) {
        // OpenRouter uses prompt/completion, Vercel AI Gateway input/output.
        inputPrice = pricePerMillion(pricing['prompt'] ?? pricing['input']);
        outputPrice = pricePerMillion(
          pricing['completion'] ?? pricing['output'],
        );
      }
      final (reasoningSupported, reasoningEfforts) = _reasoningMetadata(item);
      result.add(
        ModelInfo(
          id: id,
          name: name,
          contextWindow: contextWindow,
          approximateContext: contextWindow == null,
          inputPricePerM: inputPrice,
          outputPricePerM: outputPrice,
          modalities: mediaModalitiesFor(id, declared: declared),
          reasoningEfforts: reasoningEfforts,
          reasoningSupported: reasoningSupported,
          toolCallsSupported: _toolCallsSupported(item),
        ),
      );
    }
    return result;
  }

  static Set<ModelModality> _declaredModalities(Map item) {
    final out = <ModelModality>{};
    void addAll(Object? values) {
      if (values is! Iterable) return;
      for (final value in values) {
        switch ('$value'.toLowerCase()) {
          case 'image':
          case 'vision':
          case 'image_input':
            out.add(ModelModality.image);
          case 'video':
            out.add(ModelModality.video);
          case 'audio':
            out.add(ModelModality.audio);
          default:
            break;
        }
      }
    }

    void addModalityString(Object? value) {
      if (value is! String) return;
      final text = value.toLowerCase();
      if (text.contains('image') || text.contains('vision')) {
        out.add(ModelModality.image);
      }
      if (text.contains('video')) out.add(ModelModality.video);
      if (text.contains('audio')) out.add(ModelModality.audio);
    }

    final modalities = item['modalities'];
    if (modalities is Map) {
      addAll(modalities['input']);
    } else if (modalities is Iterable) {
      addAll(modalities);
    }
    addAll(item['input_modalities']);

    final architecture = item['architecture'];
    if (architecture is Map) {
      addAll(architecture['input_modalities']);
      addAll(architecture['modalities']);
      addModalityString(architecture['modality']);
    }

    // Some gateways expose capabilities as flags or a list of strings.
    final capabilities = item['capabilities'];
    if (capabilities is Map) {
      if (capabilities['vision'] == true || capabilities['image'] == true) {
        out.add(ModelModality.image);
      }
      if (capabilities['video'] == true) out.add(ModelModality.video);
      if (capabilities['audio'] == true) out.add(ModelModality.audio);
      addAll(capabilities['input']);
    } else {
      addAll(capabilities);
    }
    for (final flag in const <String>[
      'supports_vision',
      'vision',
      'image_input',
      'supports_image_input',
    ]) {
      if (item[flag] == true) out.add(ModelModality.image);
    }
    return out;
  }

  static bool? _toolCallsSupported(Map item) {
    final caps = item['capabilities'];
    final declared = [
      item['tool_call'],
      item['supports_tool_calls'],
      if (caps is Map) caps['tool_use'],
      if (caps is Map) caps['tool_calls'],
    ].whereType<bool>();
    // Explicitly unsupported takes precedence over hints in the catalog.
    if (declared.contains(false)) return false;
    if (declared.contains(true)) return true;
    if (item['supported_parameters'] case final List parameters
        when parameters.contains('tools') ||
            parameters.contains('tool_choice')) {
      return true;
    }
    return null;
  }

  static (bool?, List<String>) _reasoningMetadata(Map item) {
    final levels = <String>{};
    void addLevels(Object? values) {
      if (values is! Iterable) return;
      for (final value in values.whereType<String>()) {
        final level = value.trim().toLowerCase();
        if (RegExp(r'^[a-z][a-z0-9_-]{0,23}$').hasMatch(level)) {
          levels.add(level);
        }
      }
    }

    final caps = item['capabilities'];
    final declarations = [
      item['reasoning'],
      item['supports_reasoning'],
      if (caps is Map) caps['reasoning'],
    ];
    final flags = <bool>{};
    for (final value in declarations) {
      if (value is bool) flags.add(value);
      if (value is Map) {
        if (value['supported'] case final bool flag) flags.add(flag);
        if (value['enabled'] == true) flags.add(true);
        addLevels(value['supported_efforts']);
      }
    }
    addLevels(item['reasoning_efforts']);
    var hasToggle = false;
    if (item['reasoning_options'] case final List options) {
      for (final option in options.whereType<Map>()) {
        if (option['type'] == 'effort') addLevels(option['values']);
        if (option['type'] == 'toggle') hasToggle = true;
      }
    }
    if (levels.isNotEmpty) return (true, List.unmodifiable(levels));
    if (flags.contains(true)) return (true, standardReasoningEfforts);
    if (flags.contains(false)) return (false, const []);

    if (item['supported_parameters'] case final List parameters
        when parameters.contains('reasoning') ||
            parameters.contains('reasoning_effort')) {
      return (true, standardReasoningEfforts);
    }
    if (hasToggle || (caps is List && caps.contains('reasoning'))) {
      return (true, const []);
    }
    return (null, const []);
  }

  @override
  String? parseStreamData(
    String data, {
    void Function(String delta)? onReasoning,
    ProviderToolStream? toolCalls,
  }) {
    final text = data.trim();
    if (text.isEmpty) return '';
    if (text == '[DONE]') {
      toolCalls?.markCompleted();
      return null;
    }
    final decoded = tryDecodeJson(text);
    if (decoded == null) return '';
    if (decoded is! Map) return '';
    if (usesResponsesApi) {
      return _parseResponsesEvent(decoded, onReasoning: onReasoning);
    }
    if (decoded['error'] != null) {
      final error = decoded['error'];
      final status = _errorStatus(
        error is Map ? error['code'] ?? error['type'] : null,
      );
      throw ApiError.fromResponse(
        statusCode: status,
        body: text,
        format: ApiFormat.openai,
      );
    }
    final usage = decoded['usage'];
    if (usage is Map) {
      final target = lastUsage ??= ChatUsage();
      if (usage['prompt_tokens'] is num) {
        target.inputTokens = (usage['prompt_tokens'] as num).toInt();
      }
      if (usage['completion_tokens'] is num) {
        target.outputTokens = (usage['completion_tokens'] as num).toInt();
      }
      final prompt = usage['prompt_tokens_details'];
      final cached =
          (prompt is Map ? prompt['cached_tokens'] : null) ??
          usage['prompt_cache_hit_tokens'] ??
          usage['cached_tokens'];
      if (cached is num) target.cachedInputTokens = cached.toInt();
      final details = usage['completion_tokens_details'];
      final thinking =
          (details is Map ? details['reasoning_tokens'] : null) ??
          usage['reasoning_tokens'];
      if (thinking is num) target.thinkingTokens = thinking.toInt();
    }
    final choices = decoded['choices'];
    if (choices is List && choices.isNotEmpty) {
      final first = choices[0];
      if (first is Map) {
        final delta = first['delta'];
        if (first['finish_reason'] == 'length' ||
            first['finish_reason'] == 'content_filter') {
          toolCalls?.markTruncated();
        } else if (first['finish_reason'] == 'tool_calls' ||
            first['finish_reason'] == 'stop') {
          toolCalls?.markCompleted();
        }
        if (delta is Map) {
          toolCalls?.add(delta['tool_calls']);
          if (onReasoning != null) _emitReasoning(delta, onReasoning);
          if (delta['content'] case final String content) return content;
        }
        if (first['message'] case final Map message) {
          if (onReasoning != null) _emitReasoning(message, onReasoning);
          return null;
        }
        final legacy = first['text'];
        if (legacy is String) return legacy;
      }
    }
    return '';
  }

  static void _emitReasoning(Map delta, void Function(String) emit) {
    for (final key in ['reasoning_content', 'reasoning']) {
      if (delta[key] case final String text when text.isNotEmpty) {
        emit(text);
        return;
      }
    }
    if (delta['reasoning_details'] case final List details) {
      for (final detail in details.whereType<Map>()) {
        final text = switch (detail['type']) {
          'reasoning.text' => detail['text'],
          'reasoning.summary' => detail['summary'],
          _ => null,
        };
        if (text is String && text.isNotEmpty) emit(text);
      }
    }
  }

  String? _parseResponsesEvent(
    Map<dynamic, dynamic> event, {
    void Function(String delta)? onReasoning,
  }) {
    final type = event['type'];
    final response =
        event['response'] ?? (event['object'] == 'response' ? event : null);
    if (type == 'error' ||
        type == 'response.failed' ||
        (response is Map && response['status'] == 'failed') ||
        event['error'] != null) {
      final body = response is Map ? response : event;
      final error = body['error'];
      final code = error is Map ? error['code'] : body['code'];
      throw ApiError.fromResponse(
        statusCode: _errorStatus(code),
        body: jsonEncode(body),
        format: ApiFormat.openai,
      );
    }
    if (type == 'response.reasoning_summary_text.delta' ||
        type == 'response.reasoning_text.delta') {
      if (event['delta'] case final String delta when delta.isNotEmpty) {
        onReasoning?.call(delta);
      }
      return '';
    }
    if (type == 'response.output_text.delta' ||
        type == 'response.refusal.delta') {
      return event['delta'] is String ? event['delta'] as String : '';
    }
    if (type == 'response.completed' ||
        type == 'response.incomplete' ||
        event['object'] == 'response') {
      final usage = response is Map ? response['usage'] : null;
      if (usage is Map) {
        final input = usage['input_tokens_details'];
        final output = usage['output_tokens_details'];
        lastUsage = ChatUsage()
          ..inputTokens = _tokenCount(usage['input_tokens'])
          ..outputTokens = _tokenCount(usage['output_tokens'])
          ..cachedInputTokens = input is Map
              ? _tokenCount(input['cached_tokens'])
              : null
          ..thinkingTokens = output is Map
              ? _tokenCount(output['reasoning_tokens'])
              : null;
      }
      return null;
    }
    return '';
  }

  @override
  String? completedResponseText(String data) {
    final event = tryDecodeJson(data);
    if (event is! Map) return null;
    if (!usesResponsesApi) {
      if (event['choices'] case final List choices when choices.isNotEmpty) {
        if (choices.first case {'message': {'content': final String text}}) {
          return text;
        }
      }
      return null;
    }
    if (event['type'] != 'response.completed' &&
        event['type'] != 'response.incomplete' &&
        event['object'] != 'response') {
      return null;
    }
    final response = event['response'] ?? event;
    if (response is! Map || response['output'] is! List) return null;
    return [
      for (final item in (response['output'] as List).whereType<Map>())
        if (item['type'] == 'message' &&
            item['role'] == 'assistant' &&
            item['content'] is List)
          for (final part in (item['content'] as List).whereType<Map>())
            if (part case {'type': 'output_text', 'text': final String text})
              text
            else if (part case {
              'type': 'refusal',
              'refusal': final String text,
            })
              text,
    ].join();
  }

  static int _errorStatus(Object? code) => switch (code) {
    int status => status,
    'invalid_api_key' || 'authentication_error' => 401,
    'rate_limit_exceeded' || 'rate_limit_error' || 'insufficient_quota' => 429,
    'server_error' || 'overloaded_error' => 500,
    _ => 400,
  };

  static int? _tokenCount(Object? value) => value is num ? value.toInt() : null;
}
