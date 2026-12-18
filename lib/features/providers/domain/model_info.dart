import '../../../core/network/api_format.dart';

enum ModelModality { image, video, audio }

Set<ModelModality> inferMediaModalities(String modelId) {
  final id = modelId.toLowerCase();
  bool has(String needle) => id.contains(needle);
  final out = <ModelModality>{};

  const imageMarkers = <String>[
    'gpt-4o',
    'gpt-4.1',
    'gpt-5',
    'o1-',
    'o3-',
    'o4-',
    'claude',
    'gemini',
    'vision',
    'llava',
    'pixtral',
    'internvl',
    'molmo',
    '/vl',
    '-vl',
    'qwen2-vl',
    'qwen3-vl',
    'multimodal',
    // DeepSeek: the Flash tiers accept image input; the Pro tier does not.
    'deepseek-flash',
    'deepseek-v4-flash',
    'deepseek-vl',
  ];
  if (imageMarkers.any(has)) {
    out.add(ModelModality.image);
  }
  if (has('gemini') || has('video')) {
    out.add(ModelModality.video);
  }
  if (has('gemini') ||
      has('audio') ||
      has('whisper') ||
      has('transcribe') ||
      has('-asr')) {
    out.add(ModelModality.audio);
  }
  return out;
}

Set<ModelModality> mediaModalitiesFor(
  String modelId, {
  Set<ModelModality> declared = const <ModelModality>{},
}) {
  final out = <ModelModality>{...declared};
  out.addAll(inferMediaModalities(modelId));
  return out;
}

Set<ModelModality> chatMediaModalities(
  String modelId, {
  required ApiFormat format,
  required bool usesResponsesApi,
  Set<ModelModality> declared = const {},
}) {
  final modalities = mediaModalitiesFor(modelId, declared: declared);
  if (format == ApiFormat.anthropic || usesResponsesApi) {
    return modalities.intersection(const {ModelModality.image});
  }
  return modalities;
}

bool isReasoningModel(String modelId) {
  final id = modelId.toLowerCase();
  final shortId = id.split('/').last;
  if (RegExp(r'^(o1|o3|o4)(?:$|-)').hasMatch(shortId)) return true;
  const markers = <String>[
    'o1-',
    'o3-',
    'o4-',
    '/o1',
    '/o3',
    '/o4',
    'gpt-5',
    'reasoner',
    'thinking',
    '-r1',
    'qwq',
    'glm-4.5',
    'glm-4.6',
    'glm-4.7',
    'qwen3',
    'qwen-3',
    'gemini-2.5',
    'gemini-3',
  ];
  return markers.any(id.contains);
}

const standardReasoningEfforts = ['low', 'medium', 'high'];

List<String> openAiReasoningEfforts(String modelId, List<String> declared) {
  if (declared.isNotEmpty) return declared;
  final id = modelId.toLowerCase().split('/').last;
  if (RegExp(r'^(o1|o3|o4|gpt-5)(?:$|[.-])').hasMatch(id) &&
      !id.contains('o1-mini') &&
      !id.contains('o1-preview') &&
      !id.contains('chat-latest')) {
    return standardReasoningEfforts;
  }
  return const [];
}

List<String> reasoningEffortsFor(
  ApiFormat format,
  String modelId,
  List<String> declared, {
  String? baseUrl,
  bool? supported,
}) {
  if (supported == false || modelId.trim().isEmpty) return const [];
  if (format == ApiFormat.openai) {
    final levels = openAiReasoningEfforts(modelId, declared);
    if (levels.isNotEmpty) return levels;
    if (supported == true) return standardReasoningEfforts;
    final host = Uri.tryParse(baseUrl ?? '')?.host ?? '';
    return host.isNotEmpty && host != 'api.openai.com'
        ? standardReasoningEfforts
        : const [];
  }
  final id = modelId.toLowerCase().split('/').last;
  if (format == ApiFormat.gemini &&
      id.startsWith('gemini-3') &&
      !RegExp(r'image|audio|tts|live').hasMatch(id)) {
    if (id.startsWith('gemini-3-pro')) return const ['low', 'high'];
    return standardReasoningEfforts;
  }
  if (format == ApiFormat.gemini &&
      RegExp(r'^gemini-2[.]5-(pro|flash)(?:$|-(lite|preview|001))')
          .hasMatch(id) &&
      !RegExp(r'image|audio|tts').hasMatch(id)) {
    return standardReasoningEfforts;
  }
  return const [];
}

int? parseContextWindow(Object? value) {
  final count = switch (value) {
    int n => n,
    num n when n.isFinite && n % 1 == 0 => n.toInt(),
    String text => int.tryParse(text.trim()),
    _ => null,
  };
  return count != null && count > 0 ? count : null;
}

class ModelInfo {
  const ModelInfo({
    required this.id,
    required this.name,
    this.contextWindow,
    this.approximateContext = false,
    this.inputPricePerM,
    this.outputPricePerM,
    this.modalities = const <ModelModality>{},
    this.reasoningEfforts = const <String>[],
    this.reasoningSupported,
    this.toolCallsSupported,
  });

  final String id;

  final String name;

  final int? contextWindow;

  final bool approximateContext;

  final double? inputPricePerM;

  final double? outputPricePerM;

  final Set<ModelModality> modalities;

  final List<String> reasoningEfforts;
  final bool? reasoningSupported;
  final bool? toolCallsSupported;

  bool get supportsReasoning =>
      reasoningSupported ??
      (reasoningEfforts.isNotEmpty || isReasoningModel(id));

  bool get supportsAttachments => modalities.isNotEmpty;

  @override
  bool operator ==(Object other) => other is ModelInfo && other.id == id;

  @override
  int get hashCode => id.hashCode;
}
