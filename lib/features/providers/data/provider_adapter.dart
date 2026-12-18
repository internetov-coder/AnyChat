import 'dart:convert';
import 'dart:io';

import 'package:dio/dio.dart';

import '../../../core/errors/api_error.dart';
import '../../../core/network/api_format.dart';
import '../../../core/network/dio_client.dart';
import '../../../core/network/sse_parser.dart';
import '../../chat/domain/models.dart' as chat;
import '../domain/model_info.dart';
import '../domain/provider_tool.dart';
import 'anthropic_adapter.dart';
import 'gemini_adapter.dart';
import 'openai_adapter.dart';
import 'tagged_reasoning.dart';

/// One conversation turn as understood by every wire format.
class ChatTurn {
  const ChatTurn({
    required this.role,
    required this.content,
    this.attachments = const <chat.ChatAttachment>[],
    this.reasoning,
    this.toolCalls = const [],
    this.toolCallId,
  });

  /// `system`, `user` or `assistant`.
  final String role;
  final String content;

  /// Media attached to this turn (multimodal input).
  final List<chat.ChatAttachment> attachments;
  final String? reasoning;
  final List<ProviderToolCall> toolCalls;
  final String? toolCallId;
}

/// A fully materialized HTTP request (URL + headers + JSON body).
class ChatRequest {
  const ChatRequest({
    required this.url,
    required this.headers,
    required this.body,
  });

  final String url;
  final Map<String, String> headers;
  final Map<String, dynamic> body;
}

/// Everything a request needs, independent of the wire format.
class ChatParams {
  const ChatParams({
    required this.apiKey,
    required this.baseUrl,
    required this.model,
    required this.turns,
    this.reasoningEffort,
    this.userAgent,
    this.maxTokens,
    this.tools = const [],
    this.allowToolCalls = true,
    this.requestUsage,
    this.timeout = const Duration(seconds: 90),
  });

  final String apiKey;
  final String baseUrl;
  final String model;
  final List<ChatTurn> turns;

  /// `low` / `medium` / `high` for reasoning models (OpenAI-compatible);
  /// `null` = not sent.
  final String? reasoningEffort;
  final String? userAgent;
  final int? maxTokens;
  final List<ProviderTool> tools;
  final bool allowToolCalls;
  final bool? requestUsage;
  final Duration timeout;
}

/// Factory: wire format -> adapter.
ProviderAdapter adapterFor(
  ApiFormat format, {
  bool usesApiKeyHeader = false,
  bool usesResponsesApi = false,
  bool? modelToolCallsSupported,
}) {
  switch (format) {
    case ApiFormat.openai:
      return OpenAIAdapter(
        usesApiKeyHeader: usesApiKeyHeader,
        usesResponsesApi: usesResponsesApi,
        modelToolCallsSupported: modelToolCallsSupported,
      );
    case ApiFormat.anthropic:
      return AnthropicAdapter();
    case ApiFormat.gemini:
      return GeminiAdapter();
  }
}

String joinUrl(String baseUrl, String path) {
  final uri = Uri.parse(baseUrl.trim());
  final base = uri.path.replaceFirst(RegExp(r'/+$'), '');
  final root = base.replaceFirst(
    RegExp(r'/(models|chat/completions|responses|messages)$'),
    '',
  );
  final suffix = path.startsWith('/') ? path : '/$path';
  return uri.replace(path: '$root$suffix').toString();
}

/// Lenient JSON decode shared by adapters: `null` when the payload is not
/// valid JSON (never throws).
Object? tryDecodeJson(String source) {
  final trimmed = source.trim();
  if (trimmed.isEmpty) return null;
  try {
    return jsonDecode(trimmed);
  } on FormatException {
    return null;
  }
}

List<dynamic>? modelCatalogEntries(Object? decoded, ApiFormat format) {
  if (format == ApiFormat.openai && decoded is List) return decoded;
  if (decoded is! Map || decoded['error'] != null) return null;
  final entries = switch (format) {
    ApiFormat.openai => decoded['data'] ?? decoded['models'],
    ApiFormat.anthropic => decoded['data'],
    ApiFormat.gemini => decoded['models'],
  };
  return entries is List ? entries : null;
}

Map<String, String> _requestHeaders(ChatRequest request, String? userAgent) {
  final value = userAgent?.trim();
  return {
    ...request.headers,
    if (value != null && value.isNotEmpty) HttpHeaders.userAgentHeader: value,
  };
}

/// Converts a per-token price (OpenRouter style) to USD per 1M tokens.
double? pricePerMillion(Object? value) {
  double? parsed;
  if (value is num) {
    parsed = value.toDouble();
  } else if (value is String) {
    parsed = double.tryParse(value);
  }
  if (parsed == null || !parsed.isFinite || parsed < 0) return null;
  if (parsed > 1) return parsed;
  return parsed * 1e6;
}

typedef UsageSnapshot = ({int? input, int? output, int? thinking, int? cached});

/// Usage reported by the provider for a single request.
class ChatUsage {
  int? inputTokens;
  int? outputTokens;
  int? thinkingTokens;
  int? cachedInputTokens;

  UsageSnapshot get snapshot => (
    input: inputTokens,
    output: outputTokens,
    thinking: thinkingTokens,
    cached: cachedInputTokens,
  );
}

/// Shared HTTP plumbing; subclasses only describe the wire format.
abstract class ProviderAdapter {
  ApiFormat get format;

  bool supportsAttachment(chat.ChatAttachment attachment) => true;

  bool get supportsTaggedReasoning => false;

  bool get supportsToolCalls => false;

  bool get supportsStreamUsageOption => false;

  bool isToolSetupUnsupported(ApiError error) {
    if (error.statusCode != 400 && error.statusCode != 422) return false;
    final detail = (error.details ?? error.raw).toLowerCase();
    final mentionsTools = RegExp(r'\btools?\b|function.calling')
        .hasMatch(detail);
    return mentionsTools &&
        (detail.contains('not support') ||
            detail.contains('unsupported') ||
            detail.contains('unknown parameter') ||
            detail.contains('unrecognized parameter'));
  }

  /// POST body/URL/headers for a streaming chat completion.
  ChatRequest buildChatRequest(ChatParams params);

  /// GET request listing the provider's models.
  ChatRequest buildModelsRequest({
    required String apiKey,
    required String baseUrl,
  });

  /// Parses the `/models` payload (or returns an empty list on garbage).
  List<ModelInfo> parseModels(String jsonBody);

  /// Returns the text delta for one SSE event, `null` when the stream is
  /// finished, or throws [ApiError] when the provider reported an error.
  String? parseStreamData(
    String data, {
    void Function(String delta)? onReasoning,
    ProviderToolStream? toolCalls,
  });

  /// Text returned in a terminal event by gateways that skipped text deltas.
  String? completedResponseText(String data) => null;

  /// Filled by [parseStreamData] when the provider reports usage
  /// (Gemini `usageMetadata`, Anthropic `usage`, OpenAI `usage`).
  ChatUsage? lastUsage;

  /// Sends a chat request and yields assistant text as it arrives.
  Stream<String> streamChat(
    ChatParams params, {
    Dio? dio,
    CancelToken? cancelToken,
    void Function(String delta)? onReasoning,
    void Function(List<ProviderToolCall> calls)? onToolCalls,
    void Function(UsageSnapshot usage)? onUsage,
  }) async* {
    lastUsage = null;
    final request = buildChatRequest(params);
    final client = dio ?? DioClient.instance;
    late Response<ResponseBody> response;
    var attempts = 0;
    while (true) {
      try {
        response = await client.post<ResponseBody>(
          request.url,
          options: Options(
            headers: _requestHeaders(request, params.userAgent),
            responseType: ResponseType.stream,
            validateStatus: (_) => true,
            connectTimeout: params.timeout,
            sendTimeout: params.timeout,
            receiveTimeout: params.timeout,
          ),
          data: request.body,
          cancelToken: cancelToken,
        );
        break;
      } on DioException catch (e) {
        if (e.type == DioExceptionType.cancel) rethrow;
        final retryable =
            e.type == DioExceptionType.connectionError ||
            e.type == DioExceptionType.connectionTimeout ||
            e.type == DioExceptionType.unknown;
        if (!retryable ||
            attempts >= 2 ||
            (cancelToken?.isCancelled ?? false)) {
          throw ApiError.fromDio(e, format).withoutCredential(params.apiKey);
        }
        attempts++;
        await Future<void>.delayed(
          Duration(milliseconds: attempts == 1 ? 300 : 800),
        );
      }
    }

    final status = response.statusCode ?? 0;
    final bodyStream = response.data?.stream;
    if (bodyStream == null) {
      throw ApiError(
        type: ApiErrorType.networkError,
        raw: 'empty response body (status $status)',
      );
    }

    try {
      if (status < 200 || status >= 300) {
        final raw = await const Utf8Decoder(allowMalformed: true)
            .bind(bodyStream)
            .join();
        throw ApiError.fromResponse(
          statusCode: status,
          body: raw,
          format: format,
          headers: response.headers.map,
        );
      }

      final tagged = supportsTaggedReasoning ? TaggedReasoning() : null;
      final tools = onToolCalls == null || !supportsToolCalls
          ? null
          : ProviderToolStream();
      var hasText = false;
      UsageSnapshot? reportedUsage;
      await for (final event in _responseEvents(bodyStream)) {
        final delta = parseStreamData(
          event.data,
          onReasoning: onReasoning,
          toolCalls: tools,
        );
        if ((onUsage == null ? null : lastUsage?.snapshot) case final usage?
            when usage != reportedUsage) {
          reportedUsage = usage;
          onUsage?.call(usage);
        }
        if (delta == null) {
          final terminal = hasText ? null : completedResponseText(event.data);
          if (terminal != null && terminal.trim().isNotEmpty) {
            final answer = tagged?.add(terminal, onReasoning) ?? terminal;
            if (answer.trim().isNotEmpty) hasText = true;
            if (answer.isNotEmpty) yield answer;
          }
          break;
        }
        if (delta.isEmpty) continue;
        final answer = tagged?.add(delta, onReasoning) ?? delta;
        if (answer.trim().isNotEmpty) hasText = true;
        if (answer.isNotEmpty) yield answer;
      }
      final remainder = tagged?.finish() ?? '';
      if (remainder.isNotEmpty) yield remainder;
      final calls = tools?.finish();
      if (tools != null && calls == null) {
        throw ApiError(
          type: ApiErrorType.invalidRequest,
          raw: 'Provider returned an incomplete tool call.',
        );
      }
      if (calls != null && calls.isNotEmpty) onToolCalls?.call(calls);
      if (!hasText && remainder.trim().isEmpty && (calls?.isEmpty ?? true)) {
        throw ApiError(
          type: ApiErrorType.invalidRequest,
          raw: 'Provider returned no reply text.',
        );
      }
    } on ApiError catch (error) {
      throw error.withoutCredential(params.apiKey);
    } on DioException catch (e) {
      if (e.type == DioExceptionType.cancel) rethrow;
      throw ApiError.fromDio(e, format).withoutCredential(params.apiKey);
    } on SocketException catch (e) {
      throw ApiError(
        type: ApiErrorType.networkError,
        raw: '$e',
      ).withoutCredential(params.apiKey);
    } catch (e) {
      throw ApiError(
        type: ApiErrorType.unknown,
        raw: '$e',
      ).withoutCredential(params.apiKey);
    }
  }

  static Stream<SseEvent> _responseEvents(Stream<List<int>> source) async* {
    final parser = SseParser();
    StringBuffer? json;
    var detected = false;
    await for (final chunk in utf8.decoder.bind(source)) {
      if (!detected && chunk.trimLeft().isNotEmpty) {
        detected = true;
        if (chunk.trimLeft().startsWith('{')) json = StringBuffer();
      }
      if (json != null) {
        json.write(chunk);
        if (json.length > 16 * 1024 * 1024) {
          throw const FormatException('Provider reply exceeds the size limit');
        }
      } else {
        for (final event in parser.addText(chunk)) {
          yield event;
        }
      }
    }
    if (json != null) {
      yield SseEvent(data: json.toString());
    } else {
      for (final event in parser.close()) {
        yield event;
      }
    }
  }

  Future<List<ModelInfo>> fetchModels({
    required String apiKey,
    required String baseUrl,
    Dio? dio,
    String? userAgent,
    Duration timeout = const Duration(seconds: 20),
  }) async {
    final key = apiKey.trim();
    if (key.isEmpty) throw ApiError(type: ApiErrorType.authError, raw: '');
    final request = buildModelsRequest(apiKey: key, baseUrl: baseUrl);
    final client = dio ?? DioClient.instance;
    final token = CancelToken();
    final Response<String> response;
    try {
      response = await client
          .get<String>(
            request.url,
            options: Options(
              headers: _requestHeaders(request, userAgent),
              responseType: ResponseType.plain,
              validateStatus: (_) => true,
              connectTimeout: timeout,
              receiveTimeout: timeout,
            ),
            cancelToken: token,
          )
          .timeout(
            timeout,
            onTimeout: () {
              token.cancel();
              throw ApiError(
                type: ApiErrorType.timeout,
                raw: 'Model catalog timed out',
              );
            },
          );
    } on DioException catch (e) {
      if (e.type == DioExceptionType.cancel) rethrow;
      throw ApiError.fromDio(e, format).withoutCredential(key);
    }

    final status = response.statusCode ?? 0;
    final body = response.data ?? '';
    if (status < 200 || status >= 300) {
      throw ApiError.fromResponse(
        statusCode: status,
        body: body,
        format: format,
        headers: response.headers.map,
      ).withoutCredential(key);
    }
    if (modelCatalogEntries(tryDecodeJson(body), format) == null) {
      throw ApiError.fromResponse(
        statusCode: 400,
        body: body,
        format: format,
        headers: response.headers.map,
      ).withoutCredential(key);
    }
    return parseModels(body);
  }

  /// Collapses adjacent same-role turns (e.g. two user messages after a
  /// failed reply) so strict providers keep accepting the request.
  static List<ChatTurn> mergeTurns(List<ChatTurn> turns) {
    final merged = <ChatTurn>[];
    for (final original in turns) {
      if (original.toolCallId != null || original.toolCalls.isNotEmpty) {
        merged.add(original);
        continue;
      }
      final text = StringBuffer(original.content);
      final media = <chat.ChatAttachment>[];
      for (final attachment in original.attachments) {
        if (!attachment.isText) {
          media.add(attachment);
          continue;
        }
        final content = attachment.textContent;
        if (content != null) {
          text.write('\n\n[File: ${attachment.name}]\n$content\n[End file]');
        }
      }
      final turn = ChatTurn(
        role: original.role,
        content: text.toString(),
        attachments: media,
        reasoning: original.reasoning,
      );
      if (turn.content.trim().isEmpty && turn.attachments.isEmpty) continue;
      if (merged.isNotEmpty &&
          merged.last.role == turn.role &&
          merged.last.toolCalls.isEmpty &&
          merged.last.toolCallId == null) {
        final previous = merged.removeLast();
        merged.add(
          ChatTurn(
            role: turn.role,
            content: _joinText(previous.content, turn.content),
            reasoning: switch ((previous.reasoning, turn.reasoning)) {
              (null, final next) => next,
              (final old, null) => old,
              (final old?, final next?) => _joinText(old, next),
            },
            attachments: <chat.ChatAttachment>[
              ...previous.attachments,
              ...turn.attachments,
            ],
          ),
        );
      } else {
        merged.add(turn);
      }
    }
    return merged;
  }

  static String _joinText(String first, String second) {
    if (first.trim().isEmpty) return second;
    if (second.trim().isEmpty) return first;
    return '$first\n\n$second';
  }

  /// Joins system turns into a single system prompt, or `null`.
  static String? systemPromptOf(List<ChatTurn> turns) {
    final parts = turns
        .where((t) => t.role == 'system' && t.content.trim().isNotEmpty)
        .map((t) => t.content.trim())
        .toList();
    if (parts.isEmpty) return null;
    return parts.join('\n\n');
  }
}
