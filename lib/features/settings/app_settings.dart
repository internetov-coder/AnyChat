import 'dart:convert';

import 'package:shared_preferences/shared_preferences.dart';

import '../providers/domain/model_info.dart';

class AppSettings {
  const AppSettings({
    this.themeMode = 'system',
    this.localeCode,
    this.maxTokens,
    this.timeoutSeconds = 90,
    this.systemPrompt = '',
    this.contextLimit,
    this.historyDepth,
    this.accentColor = 'system',
    this.reasoningEffort = '',
    this.linuxBackend = 'proot',
    this.allowShellCommands = false,
    this.confirmShellCommands = true,
    this.runRootShell = false,
    this.confirmRootShellCommands = true,
    this.agentModeEnabled = false,
    this.selectedProviderId = '',
    this.selectedModelId,
    this.modelContextWindow,
    this.modelContextApproximate = true,
    this.modelInputPricePerM,
    this.modelOutputPricePerM,
    this.modelModalities = const <ModelModality>{},
    this.modelReasoningEfforts = const <String>[],
    this.modelReasoningSupported,
    this.modelToolCallsSupported,
  });

  static const Object _unspecified = Object();

  final String themeMode;
  final String? localeCode;
  final int? maxTokens;
  final int timeoutSeconds;
  final String systemPrompt;

  final int? contextLimit;

  final int? historyDepth;

  final String accentColor;

  final String reasoningEffort;
  final String linuxBackend;
  final bool allowShellCommands;
  final bool confirmShellCommands;
  final bool runRootShell;
  final bool confirmRootShellCommands;
  final bool agentModeEnabled;
  final String selectedProviderId;
  final String? selectedModelId;
  final int? modelContextWindow;
  final bool modelContextApproximate;
  final double? modelInputPricePerM;
  final double? modelOutputPricePerM;

  final Set<ModelModality> modelModalities;

  final List<String> modelReasoningEfforts;
  final bool? modelReasoningSupported;
  final bool? modelToolCallsSupported;

  factory AppSettings.fromPrefs(SharedPreferences prefs) {
    Map<String, dynamic>? snapshot;
    final raw = prefs.getString('settings_snapshot');
    if (raw != null) {
      try {
        final decoded = jsonDecode(raw);
        if (decoded is Map<String, dynamic>) snapshot = decoded;
      } on FormatException {
        // Read legacy preferences if the snapshot could not be decoded.
      }
    }
    T? read<T>(String key) {
      final data = snapshot;
      final value = data != null ? data[key] : prefs.get(key);
      if (value is T) return value;
      if (T == double && value is num) return value.toDouble() as T;
      return null;
    }

    return AppSettings(
      themeMode: read<String>('theme_mode') ?? 'system',
      localeCode: read<String>('locale_code'),
      maxTokens: read<int>('max_tokens'),
      timeoutSeconds: read<int>('timeout_seconds') ?? 90,
      systemPrompt: read<String>('system_prompt') ?? '',
      contextLimit: read<int>('context_limit'),
      historyDepth: read<int>('history_depth'),
      accentColor: read<String>('accent_color') ?? 'system',
      reasoningEffort: read<String>('reasoning_effort') ?? '',
      linuxBackend: read<String>('linux_backend') ?? 'proot',
      allowShellCommands: read<bool>('allow_shell_commands') ?? false,
      confirmShellCommands: read<bool>('confirm_shell_commands') ?? true,
      runRootShell: read<bool>('run_root_shell') ?? false,
      confirmRootShellCommands:
          read<bool>('confirm_root_shell_commands') ?? true,
      agentModeEnabled: read<bool>('agent_mode_enabled') ?? false,
      selectedProviderId: read<String>('selected_provider') ?? '',
      selectedModelId: read<String>('selected_model'),
      modelContextWindow: read<int>('model_context_window'),
      modelContextApproximate: read<bool>('model_context_approx') ?? true,
      modelInputPricePerM: read<double>('model_input_price'),
      modelOutputPricePerM: read<double>('model_output_price'),
      modelModalities: _parseModalities(read<String>('model_modalities')),
      modelReasoningSupported: read<bool>('model_reasoning_supported'),
      modelToolCallsSupported: read<bool>('model_tool_calls_supported'),
      modelReasoningEfforts: _parseTokens(
        read<String>('model_reasoning_efforts'),
      ),
    );
  }

  static List<String> _parseTokens(String? raw) {
    if (raw == null || raw.trim().isEmpty) return const <String>[];
    return raw.split(' ').where((t) => t.isNotEmpty).toList();
  }

  static Set<ModelModality> _parseModalities(String? raw) {
    if (raw == null || raw.trim().isEmpty) return const <ModelModality>{};
    final out = <ModelModality>{};
    for (final token in raw.split(' ')) {
      for (final modality in ModelModality.values) {
        if (modality.name == token) out.add(modality);
      }
    }
    return out;
  }

  AppSettings copyWith({
    String? themeMode,
    Object? localeCode = _unspecified,
    Object? maxTokens = _unspecified,
    int? timeoutSeconds,
    String? systemPrompt,
    Object? contextLimit = _unspecified,
    Object? historyDepth = _unspecified,
    String? accentColor,
    String? reasoningEffort,
    String? linuxBackend,
    bool? allowShellCommands,
    bool? confirmShellCommands,
    bool? runRootShell,
    bool? confirmRootShellCommands,
    bool? agentModeEnabled,
    String? selectedProviderId,
    Object? selectedModelId = _unspecified,
    Object? modelContextWindow = _unspecified,
    Object? modelContextApproximate = _unspecified,
    Object? modelInputPricePerM = _unspecified,
    Object? modelOutputPricePerM = _unspecified,
    Set<ModelModality>? modelModalities,
    List<String>? modelReasoningEfforts,
    Object? modelReasoningSupported = _unspecified,
    Object? modelToolCallsSupported = _unspecified,
  }) {
    return AppSettings(
      themeMode: themeMode ?? this.themeMode,
      localeCode: identical(localeCode, _unspecified)
          ? this.localeCode
          : localeCode as String?,
      maxTokens: identical(maxTokens, _unspecified)
          ? this.maxTokens
          : maxTokens as int?,
      timeoutSeconds: timeoutSeconds ?? this.timeoutSeconds,
      systemPrompt: systemPrompt ?? this.systemPrompt,
      contextLimit: identical(contextLimit, _unspecified)
          ? this.contextLimit
          : contextLimit as int?,
      historyDepth: identical(historyDepth, _unspecified)
          ? this.historyDepth
          : historyDepth as int?,
      accentColor: accentColor ?? this.accentColor,
      reasoningEffort: reasoningEffort ?? this.reasoningEffort,
      linuxBackend: linuxBackend ?? this.linuxBackend,
      allowShellCommands: allowShellCommands ?? this.allowShellCommands,
      confirmShellCommands: confirmShellCommands ?? this.confirmShellCommands,
      runRootShell: runRootShell ?? this.runRootShell,
      confirmRootShellCommands:
          confirmRootShellCommands ?? this.confirmRootShellCommands,
      agentModeEnabled: agentModeEnabled ?? this.agentModeEnabled,
      selectedProviderId: selectedProviderId ?? this.selectedProviderId,
      selectedModelId: identical(selectedModelId, _unspecified)
          ? this.selectedModelId
          : selectedModelId as String?,
      modelContextWindow: identical(modelContextWindow, _unspecified)
          ? this.modelContextWindow
          : modelContextWindow as int?,
      modelContextApproximate: identical(modelContextApproximate, _unspecified)
          ? this.modelContextApproximate
          : modelContextApproximate as bool,
      modelInputPricePerM: identical(modelInputPricePerM, _unspecified)
          ? this.modelInputPricePerM
          : modelInputPricePerM as double?,
      modelOutputPricePerM: identical(modelOutputPricePerM, _unspecified)
          ? this.modelOutputPricePerM
          : modelOutputPricePerM as double?,
      modelModalities: modelModalities ?? this.modelModalities,
      modelReasoningEfforts:
          modelReasoningEfforts ?? this.modelReasoningEfforts,
      modelReasoningSupported: identical(modelReasoningSupported, _unspecified)
          ? this.modelReasoningSupported
          : modelReasoningSupported as bool?,
      modelToolCallsSupported: identical(modelToolCallsSupported, _unspecified)
          ? this.modelToolCallsSupported
          : modelToolCallsSupported as bool?,
    );
  }

  AppSettings withoutModel() {
    return copyWith(
      selectedModelId: null,
      modelContextWindow: null,
      modelContextApproximate: true,
      modelInputPricePerM: null,
      modelOutputPricePerM: null,
      modelModalities: const <ModelModality>{},
      modelReasoningEfforts: const <String>[],
      modelReasoningSupported: null,
      modelToolCallsSupported: null,
      reasoningEffort: '',
    );
  }

  Future<void> persist(SharedPreferences prefs) async {
    final saved = await prefs.setString(
      'settings_snapshot',
      jsonEncode({
        'theme_mode': themeMode,
        'locale_code': localeCode,
        'max_tokens': maxTokens,
        'timeout_seconds': timeoutSeconds,
        'system_prompt': systemPrompt,
        'context_limit': contextLimit,
        'history_depth': historyDepth,
        'accent_color': accentColor,
        'reasoning_effort': reasoningEffort,
        'linux_backend': linuxBackend,
        'allow_shell_commands': allowShellCommands,
        'confirm_shell_commands': confirmShellCommands,
        'run_root_shell': runRootShell,
        'confirm_root_shell_commands': confirmRootShellCommands,
        'agent_mode_enabled': agentModeEnabled,
        'selected_provider': selectedProviderId,
        'selected_model': selectedModelId,
        'model_context_window': modelContextWindow,
        'model_context_approx': modelContextApproximate,
        'model_input_price': modelInputPricePerM,
        'model_output_price': modelOutputPricePerM,
        'model_modalities': modelModalities
            .map((value) => value.name)
            .join(' '),
        'model_reasoning_efforts': modelReasoningEfforts.join(' '),
        'model_reasoning_supported': modelReasoningSupported,
        'model_tool_calls_supported': modelToolCallsSupported,
      }),
    );
    if (!saved) throw StateError('Could not save app settings');
  }
}
