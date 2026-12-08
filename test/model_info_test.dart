import 'package:anychat/core/network/api_format.dart';
import 'package:anychat/features/providers/domain/model_info.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('attachment support respects the selected API mode', () {
    const declared = {
      ModelModality.image,
      ModelModality.audio,
      ModelModality.video,
    };
    for (final format in [ApiFormat.anthropic, ApiFormat.openai]) {
      expect(
        chatMediaModalities(
          'custom',
          format: format,
          usesResponsesApi: format == ApiFormat.openai,
          declared: declared,
        ),
        {ModelModality.image},
      );
    }
    expect(
      chatMediaModalities(
        'custom',
        format: ApiFormat.gemini,
        usesResponsesApi: false,
        declared: declared,
      ),
      declared,
    );
  });

  test(
    'allows a manual gateway override and selects supported Gemini levels',
    () {
      expect(
        reasoningEffortsFor(
          ApiFormat.openai,
          'custom-model',
          [],
          baseUrl: 'https://gateway.test/v1',
        ),
        contains('high'),
      );
      expect(
        reasoningEffortsFor(
          ApiFormat.openai,
          'gpt-4o',
          [],
          baseUrl: 'https://api.openai.com/v1',
        ),
        isEmpty,
      );
      expect(
        reasoningEffortsFor(ApiFormat.gemini, 'gemini-3-pro-preview', []),
        ['low', 'high'],
      );
    },
  );

  test('reasoning controls respect declared levels and known endpoints', () {
    expect(openAiReasoningEfforts('gateway/custom', ['low']), ['low']);
    expect(openAiReasoningEfforts('openai/o3', []), contains('high'));
    expect(openAiReasoningEfforts('gpt-5-chat-latest', []), isEmpty);
    expect(openAiReasoningEfforts('llama-3', []), isEmpty);
  });

  group('media modality inference', () {
    test('text-only models get no media modalities', () {
      expect(inferMediaModalities('deepseek-chat'), isEmpty);
      expect(
        inferMediaModalities('meta-llama/llama-3.3-70b-instruct'),
        isEmpty,
      );
    });

    test('deepseek flash tiers are vision-capable, pro is not', () {
      expect(
        inferMediaModalities('deepseek-flash'),
        contains(ModelModality.image),
      );
      expect(
        inferMediaModalities('deepseek-v4-flash'),
        contains(ModelModality.image),
      );
      expect(
        inferMediaModalities('deepseek-v4-flash-vision-exp'),
        contains(ModelModality.image),
      );
      expect(
        inferMediaModalities('deepseek-v4-pro'),
        isNot(contains(ModelModality.image)),
      );
    });

    test('vision and gemini models get media modalities', () {
      expect(
        inferMediaModalities('gpt-4o-mini'),
        contains(ModelModality.image),
      );
      expect(
        inferMediaModalities('gpt-4o-mini'),
        isNot(contains(ModelModality.video)),
      );
      expect(
        inferMediaModalities('google/gemini-2.5-flash'),
        containsAll(<ModelModality>[
          ModelModality.image,
          ModelModality.video,
          ModelModality.audio,
        ]),
      );
      expect(
        inferMediaModalities('claude-sonnet-4-20250514'),
        contains(ModelModality.image),
      );
    });

    test('declared catalog capabilities are unioned with inference', () {
      final merged = mediaModalitiesFor(
        'some-plain-model',
        declared: <ModelModality>{ModelModality.image},
      );
      expect(merged, contains(ModelModality.image));
      expect(inferMediaModalities('some-plain-model'), isEmpty);
    });
  });

  group('reasoning model heuristics', () {
    test('detects reasoning models by id', () {
      expect(isReasoningModel('o3-mini'), isTrue);
      expect(isReasoningModel('openai/o1-preview'), isTrue);
      expect(isReasoningModel('deepseek-r1'), isTrue);
      expect(isReasoningModel('some-thinking-model'), isTrue);
    });

    test('keeps plain models out', () {
      expect(isReasoningModel('gpt-4o-mini'), isFalse);
      expect(isReasoningModel('llama-3.3-70b-instruct'), isFalse);
      expect(isReasoningModel('gemini-2.0-flash'), isFalse);
    });
  });
}
