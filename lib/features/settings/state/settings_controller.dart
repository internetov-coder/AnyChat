import 'package:flutter/foundation.dart' show listEquals;
import 'package:riverpod_annotation/riverpod_annotation.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../../providers/domain/model_info.dart';
import '../app_settings.dart';

part 'settings_controller.g.dart';

@riverpod
class SettingsController extends _$SettingsController {
  @override
  Future<AppSettings> build() async {
    final prefs = await SharedPreferences.getInstance();
    return AppSettings.fromPrefs(prefs);
  }

  Future<void> _pendingWrite = Future<void>.value();

  AppSettings? get _value {
    final current = state;
    if (current is AsyncData<AppSettings>) return current.value;
    return null;
  }

  Future<void> _update(AppSettings Function(AppSettings change) change) async {
    final current = _value;
    if (current == null) return;
    final next = change(current);
    if (identical(next, current)) return;
    state = AsyncData(next);
    final write = _pendingWrite.then((_) async {
      final prefs = await SharedPreferences.getInstance();
      await next.persist(prefs);
    });
    _pendingWrite = write.then<void>(
      (_) {},
      onError: (Object _, StackTrace _) {},
    );
    await write;
  }

  Future<void> setThemeMode(String value) =>
      _update((s) => s.copyWith(themeMode: value));

  Future<void> setLocale(String? value) =>
      _update((s) => s.copyWith(localeCode: value));

  Future<void> setMaxTokens(int? value) =>
      _update((s) => s.copyWith(maxTokens: value));

  Future<void> setTimeoutSeconds(int value) =>
      _update((s) => s.copyWith(timeoutSeconds: value));

  Future<void> setSystemPrompt(String value) =>
      _update((s) => s.copyWith(systemPrompt: value));

  Future<void> setContextLimit(int? value) =>
      _update((s) => s.copyWith(contextLimit: value));

  Future<void> setHistoryDepth(int? value) =>
      _update((s) => s.copyWith(historyDepth: value));

  Future<void> setAccentColor(String value) =>
      _update((s) => s.copyWith(accentColor: value));

  Future<void> setReasoningEffort(String value) =>
      _update((s) => s.copyWith(reasoningEffort: value));

  Future<void> setLinuxBackend(String value) =>
      _update((s) => s.copyWith(linuxBackend: value));

  Future<void> setAllowShellCommands(bool value) =>
      _update((s) => s.copyWith(allowShellCommands: value));

  Future<void> setConfirmShellCommands(bool value) =>
      _update((s) => s.copyWith(confirmShellCommands: value));

  Future<void> setRunRootShell(bool value) =>
      _update((s) => s.copyWith(runRootShell: value));

  Future<void> setConfirmRootShellCommands(bool value) =>
      _update((s) => s.copyWith(confirmRootShellCommands: value));

  Future<void> setAgentModeEnabled(bool value) =>
      _update((s) => s.copyWith(agentModeEnabled: value));

  Future<void> selectProvider(String providerId) => _update(
    (s) => s.selectedProviderId == providerId
        ? s
        : s.copyWith(selectedProviderId: providerId).withoutModel(),
  );

  Future<void> selectModel({
    required String providerId,
    required String modelId,
    int? contextWindow,
    bool contextApproximate = true,
    double? inputPricePerM,
    double? outputPricePerM,
    Set<ModelModality> modalities = const <ModelModality>{},
    List<String> reasoningEfforts = const <String>[],
    bool? reasoningSupported,
    bool? toolCallsSupported,
  }) {
    return _update(
      (s) => s.copyWith(
        selectedProviderId: providerId,
        selectedModelId: modelId,
        modelContextWindow: contextWindow,
        modelContextApproximate: contextApproximate,
        modelInputPricePerM: inputPricePerM,
        modelOutputPricePerM: outputPricePerM,
        modelModalities: modalities,
        modelReasoningEfforts: reasoningEfforts,
        modelReasoningSupported: reasoningSupported,
        modelToolCallsSupported: toolCallsSupported,
        reasoningEffort:
            reasoningSupported != false &&
                s.selectedProviderId == providerId &&
                s.selectedModelId == modelId
            ? s.reasoningEffort
            : '',
      ),
    );
  }

  Future<void> selectCatalogModel(String providerId, ModelInfo model) =>
      selectModel(
        providerId: providerId,
        modelId: model.id,
        contextWindow: model.contextWindow,
        contextApproximate: model.approximateContext,
        inputPricePerM: model.inputPricePerM,
        outputPricePerM: model.outputPricePerM,
        modalities: model.modalities,
        reasoningEfforts: model.reasoningEfforts,
        reasoningSupported: model.reasoningSupported,
        toolCallsSupported: model.toolCallsSupported,
      );

  Future<void> refreshModelCapabilities(
    String providerId,
    ModelInfo model,
  ) => _update((settings) {
    if (settings.selectedProviderId != providerId ||
        settings.selectedModelId != model.id) {
      return settings;
    }
    final hasReasoningMetadata =
        model.reasoningSupported != null || model.reasoningEfforts.isNotEmpty;
    final support = hasReasoningMetadata
        ? model.reasoningSupported
        : settings.modelReasoningSupported;
    final levels = hasReasoningMetadata
        ? model.reasoningEfforts
        : settings.modelReasoningEfforts;
    final tools = model.toolCallsSupported ?? settings.modelToolCallsSupported;
    if (support == settings.modelReasoningSupported &&
        listEquals(levels, settings.modelReasoningEfforts) &&
        tools == settings.modelToolCallsSupported) {
      return settings;
    }
    final current = settings.reasoningEffort;
    return settings.copyWith(
      modelReasoningSupported: support,
      modelReasoningEfforts: levels,
      modelToolCallsSupported: tools,
      reasoningEffort:
          support == false || (levels.isNotEmpty && !levels.contains(current))
          ? ''
          : current,
    );
  });
}
