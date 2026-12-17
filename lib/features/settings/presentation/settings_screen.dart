import 'package:flutter/material.dart';

import '../../../core/widgets/expressive_loader.dart';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:intl/intl.dart';

import '../../../core/errors/debug_log.dart';
import '../../../core/theme/accent_colors.dart';
import '../../../core/theme/segmented_surface.dart';
import '../../../core/widgets/choice_sheet.dart';
import '../../../core/widgets/screen_notice.dart';
import '../../../l10n/app_localizations.dart';
import '../../agent/presentation/agent_screen.dart';
import '../../models/presentation/models_screen.dart';
import '../../providers/domain/custom_provider.dart';
import '../../providers/presentation/providers_screen.dart';
import '../../providers/state/providers_state.dart';
import '../app_settings.dart';
import '../state/settings_controller.dart';

enum _SettingsSection { providers, chat, appearance }

class SettingsScreen extends StatelessWidget {
  const SettingsScreen({super.key});

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final colors = Theme.of(context).colorScheme;
    final entries = [
      (
        Icons.hub_outlined,
        l10n.providersAndModels,
        const _SettingsSectionScreen(section: _SettingsSection.providers),
      ),
      (
        Icons.forum_outlined,
        l10n.chatSettings,
        const _SettingsSectionScreen(section: _SettingsSection.chat),
      ),
      (
        Icons.palette_outlined,
        l10n.appearanceSection,
        const _SettingsSectionScreen(section: _SettingsSection.appearance),
      ),
      (Icons.smart_toy_outlined, l10n.agentSettings, const AgentScreen()),
    ];

    return Scaffold(
      appBar: AppBar(title: Text(l10n.settingsTitle)),
      body: SafeArea(
        top: false,
        child: ListView(
          padding: const EdgeInsets.all(12),
          children: [
            for (final (index, (icon, title, screen)) in entries.indexed)
              SegmentedSurface(
                first: index == 0,
                last: index == entries.length - 1,
                child: ListTile(
                  shape: const RoundedRectangleBorder(),
                  minTileHeight: 62,
                  leading: CircleAvatar(
                    backgroundColor: colors.secondaryContainer,
                    foregroundColor: colors.onSecondaryContainer,
                    child: Icon(icon, size: 20),
                  ),
                  title: Text(title),
                  trailing: const Icon(Icons.chevron_right_rounded),
                  onTap: () => Navigator.of(context)
                      .push(MaterialPageRoute<void>(builder: (_) => screen)),
                ),
              ),
          ],
        ),
      ),
    );
  }
}

class _SettingsSectionScreen extends ConsumerStatefulWidget {
  const _SettingsSectionScreen({required this.section});

  final _SettingsSection section;

  @override
  ConsumerState<_SettingsSectionScreen> createState() =>
      _SettingsSectionScreenState();
}

class _SettingsSectionScreenState
    extends ConsumerState<_SettingsSectionScreen> {
  final TextEditingController _maxTokensController = TextEditingController();
  final TextEditingController _timeoutController = TextEditingController(
    text: '90',
  );
  final TextEditingController _systemPromptController = TextEditingController();
  final TextEditingController _contextLimitController = TextEditingController();
  final TextEditingController _historyDepthController = TextEditingController();
  bool _synced = false;

  @override
  void dispose() {
    _maxTokensController.dispose();
    _timeoutController.dispose();
    _systemPromptController.dispose();
    _contextLimitController.dispose();
    _historyDepthController.dispose();
    super.dispose();
  }

  void _syncFromSettings(AppSettings settings) {
    _synced = true;
    _maxTokensController.text = settings.maxTokens?.toString() ?? '';
    _timeoutController.text = settings.timeoutSeconds.toString();
    _systemPromptController.text = settings.systemPrompt;
    _contextLimitController.text = settings.contextLimit?.toString() ?? '';
    _historyDepthController.text = settings.historyDepth?.toString() ?? '';
  }

  SettingsController get _controller =>
      ref.read(settingsControllerProvider.notifier);

  void _onMaxTokensChanged(String value) {
    final parsed = int.tryParse(value.trim());
    if (value.trim().isEmpty) {
      _controller.setMaxTokens(null);
      return;
    }
    if (parsed != null && parsed > 0) {
      _controller.setMaxTokens(parsed);
    }
  }

  void _onTimeoutChanged(String value) {
    final parsed = int.tryParse(value.trim());
    if (parsed == null || parsed <= 0) return;
    final clamped = parsed < 1 ? 1 : (parsed > 600 ? 600 : parsed);
    if (clamped != parsed) {
      final text = clamped.toString();
      _timeoutController.value = TextEditingValue(
        text: text,
        selection: TextSelection.collapsed(offset: text.length),
      );
    }
    _controller.setTimeoutSeconds(clamped);
  }

  void _restoreNumericFields() {
    final settings = ref.read(settingsControllerProvider).value;
    if (settings == null) return;
    void restore(TextEditingController field, String value) {
      if (field.text == value) return;
      field.value = TextEditingValue(
        text: value,
        selection: TextSelection.collapsed(offset: value.length),
      );
    }

    restore(_maxTokensController, settings.maxTokens?.toString() ?? '');
    restore(_timeoutController, settings.timeoutSeconds.toString());
    restore(_contextLimitController, settings.contextLimit?.toString() ?? '');
    restore(_historyDepthController, settings.historyDepth?.toString() ?? '');
  }

  String _accentLabel(AppLocalizations l10n, String key) {
    switch (key) {
      case 'black':
        return l10n.accentBlack;
      case 'blue':
        return l10n.accentBlue;
      case 'lightBlue':
        return l10n.accentLightBlue;
      case 'green':
        return l10n.accentGreen;
      case 'pink':
        return l10n.accentPink;
      case 'red':
        return l10n.accentRed;
      case 'orange':
        return l10n.accentOrange;
      case 'purple':
        return l10n.accentPurple;
      default:
        return key;
    }
  }

  void _onContextLimitChanged(String value) {
    final raw = value.trim();
    if (raw.isEmpty) {
      _controller.setContextLimit(null);
      return;
    }
    final parsed = int.tryParse(raw);
    if (parsed != null && parsed >= 1) {
      _controller.setContextLimit(parsed);
    }
  }

  void _onHistoryDepthChanged(String value) {
    final raw = value.trim();
    if (raw.isEmpty) {
      _controller.setHistoryDepth(null);
      return;
    }
    final parsed = int.tryParse(raw);
    if (parsed != null && parsed >= 1) {
      _controller.setHistoryDepth(parsed);
    }
  }

  Future<void> _showDebugLog() async {
    await showDialog<void>(
      context: context,
      builder: (BuildContext dialogContext) {
        final l10n = AppLocalizations.of(dialogContext);
        return Consumer(
          builder: (BuildContext ctx, WidgetRef refs, Widget? child) {
            final entries = refs.watch(debugLogProvider);
            final reversed = entries.reversed.toList();
            return AlertDialog(
              scrollable: true,
              title: Text(l10n.debugLog),
              content: SizedBox(
                width: double.maxFinite,
                height: 320,
                child: entries.isEmpty
                    ? Center(child: Text(l10n.debugLogEmpty))
                    : ListView.builder(
                        itemCount: reversed.length,
                        itemBuilder: (BuildContext itemContext, int index) {
                          final entry = reversed[index];
                          return ListTile(
                            dense: true,
                            title: Text(
                              entry.raw,
                              maxLines: 6,
                              overflow: TextOverflow.ellipsis,
                            ),
                            subtitle: Text(
                              DateFormat('dd.MM.yyyy HH:mm:ss')
                                  .format(entry.time),
                            ),
                          );
                        },
                      ),
              ),
              actions: <Widget>[
                TextButton(
                  onPressed: () => refs.read(debugLogProvider.notifier).clear(),
                  child: Text(l10n.clearLog),
                ),
                FilledButton(
                  onPressed: () => Navigator.of(dialogContext).pop(),
                  child: Text(l10n.cancel),
                ),
              ],
            );
          },
        );
      },
    );
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final theme = Theme.of(context);
    final title = switch (widget.section) {
      _SettingsSection.providers => l10n.providersAndModels,
      _SettingsSection.chat => l10n.chatSettings,
      _SettingsSection.appearance => l10n.appearanceSection,
    };
    final settingsAsync = ref.watch(settingsControllerProvider);
    final settings = settingsAsync.asData?.value;
    if (settings == null) {
      final error = settingsAsync.error;
      return Scaffold(
        appBar: AppBar(title: Text(title)),
        body: error == null
            ? const Center(child: ExpressiveLoader())
            : Center(
                child: SingleChildScrollView(
                  padding: const EdgeInsets.all(16),
                  child: ScreenNotice(
                    icon: Icons.error_outline_rounded,
                    message: l10n.errUnknown('$error'),
                    isError: true,
                    action: OutlinedButton(
                      onPressed: () =>
                          ref.invalidate(settingsControllerProvider),
                      child: Text(l10n.retry),
                    ),
                  ),
                ),
              ),
      );
    }
    if (!_synced) _syncFromSettings(settings);
    final providers = widget.section == _SettingsSection.providers
        ? ref.watch(customProvidersProvider).value ?? const <CustomProvider>[]
        : const <CustomProvider>[];
    CustomProvider? provider;
    for (final candidate in providers) {
      if (candidate.id == settings.selectedProviderId) {
        provider = candidate;
      }
    }
    return Scaffold(
      appBar: AppBar(title: Text(title)),
      body: SafeArea(
        top: false,
        child: ListView(
          keyboardDismissBehavior: ScrollViewKeyboardDismissBehavior.onDrag,
          padding: const EdgeInsets.only(bottom: 16),
          children: <Widget>[
            if (widget.section == _SettingsSection.providers)
              _section(
                context,
                l10n.providerSection,
                Icons.hub_outlined,
                <Widget>[
                  ListTile(
                    leading: const Icon(Icons.dns_outlined),
                    title: Text(l10n.providersTitle),
                    subtitle: Text(provider?.name ?? l10n.errNoProvider),
                    trailing: const Icon(Icons.chevron_right),
                    onTap: () => Navigator.of(context).push(
                      MaterialPageRoute<void>(
                        builder: (BuildContext routeContext) =>
                            const ProvidersScreen(),
                      ),
                    ),
                  ),
                  const Divider(height: 1, indent: 12, endIndent: 12),
                  ListTile(
                    leading: const Icon(Icons.auto_awesome_outlined),
                    title: Text(l10n.modelsTitle),
                    subtitle: Text(
                      settings.selectedModelId ?? l10n.errNoModel,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                    ),
                    trailing: const Icon(Icons.chevron_right),
                    onTap: () => Navigator.of(context).push(
                      MaterialPageRoute<void>(
                        builder: (BuildContext routeContext) =>
                            const ModelsScreen(),
                      ),
                    ),
                  ),
                ],
              ),
            if (widget.section == _SettingsSection.chat)
              _section(
                context,
                l10n.generateSection,
                Icons.auto_awesome_outlined,
                <Widget>[
                  TextField(
                    controller: _maxTokensController,
                    keyboardType: TextInputType.number,
                    onChanged: _onMaxTokensChanged,
                    onTapOutside: (_) => _restoreNumericFields(),
                    decoration: InputDecoration(
                      labelText: 'max_tokens',
                      isDense: true,
                      contentPadding: const EdgeInsets.symmetric(
                        horizontal: 16,
                        vertical: 12,
                      ),
                    ),
                  ),
                  TextField(
                    controller: _timeoutController,
                    keyboardType: TextInputType.number,
                    onChanged: _onTimeoutChanged,
                    onTapOutside: (_) => _restoreNumericFields(),
                    decoration: InputDecoration(
                      labelText: l10n.timeoutLabel,
                      isDense: true,
                      contentPadding: const EdgeInsets.symmetric(
                        horizontal: 16,
                        vertical: 12,
                      ),
                    ),
                  ),
                  TextField(
                    controller: _systemPromptController,
                    minLines: 2,
                    maxLines: 6,
                    onChanged: (String value) =>
                        _controller.setSystemPrompt(value),
                    decoration: InputDecoration(
                      labelText: l10n.systemPromptLabel,
                      helperText: l10n.systemPromptHint,
                      isDense: true,
                      contentPadding: const EdgeInsets.symmetric(
                        horizontal: 16,
                        vertical: 12,
                      ),
                    ),
                  ),
                  const SizedBox(height: 8),
                ],
              ),
            if (widget.section == _SettingsSection.chat)
              _section(
                context,
                l10n.advancedSettings,
                Icons.tune_rounded,
                <Widget>[
                  TextField(
                    controller: _contextLimitController,
                    keyboardType: TextInputType.number,
                    onChanged: _onContextLimitChanged,
                    onTapOutside: (_) => _restoreNumericFields(),
                    decoration: InputDecoration(
                      labelText: l10n.contextLimitLabel,
                      helperText: l10n.contextLimitHint,
                      isDense: true,
                      contentPadding: const EdgeInsets.symmetric(
                        horizontal: 16,
                        vertical: 12,
                      ),
                    ),
                  ),
                  TextField(
                    controller: _historyDepthController,
                    keyboardType: TextInputType.number,
                    onChanged: _onHistoryDepthChanged,
                    onTapOutside: (_) => _restoreNumericFields(),
                    decoration: InputDecoration(
                      labelText: l10n.historyDepthLabel,
                      helperText: l10n.historyDepthHint,
                      isDense: true,
                      contentPadding: const EdgeInsets.symmetric(
                        horizontal: 16,
                        vertical: 12,
                      ),
                    ),
                  ),
                ],
              ),
            if (widget.section == _SettingsSection.appearance)
              _section(
                context,
                l10n.appearanceSection,
                Icons.palette_outlined,
                <Widget>[
                  _choice(
                    l10n.language,
                    settings.localeCode ?? 'auto',
                    {
                      'auto': l10n.langAuto,
                      'en': 'English',
                      'ru': 'Русский',
                      'uk': 'Українська',
                    },
                    (value) =>
                        _controller.setLocale(value == 'auto' ? null : value),
                  ),
                  _choice(l10n.themeMode, settings.themeMode, {
                    'system': l10n.themeSystem,
                    'light': l10n.themeLight,
                    'dark': l10n.themeDark,
                  }, _controller.setThemeMode),
                  Padding(
                    padding: const EdgeInsets.fromLTRB(16, 8, 16, 12),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: <Widget>[
                        Text(
                          l10n.accentColor,
                          style: theme.textTheme.titleSmall?.copyWith(
                            color: theme.colorScheme.primary,
                          ),
                        ),
                        const SizedBox(height: 8),
                        Wrap(
                          spacing: 4,
                          runSpacing: 8,
                          children: <Widget>[
                            ChoiceChip(
                              showCheckmark: false,
                              avatar: Icon(
                                settings.accentColor == 'system'
                                    ? Icons.check_rounded
                                    : Icons.wallpaper_outlined,
                                size: 16,
                              ),
                              label: Text(l10n.themeSystem),
                              selected: settings.accentColor == 'system',
                              onSelected: (bool selected) =>
                                  _controller.setAccentColor('system'),
                            ),
                            for (final MapEntry<String, Color> entry
                                in kAccentColors.entries)
                              ChoiceChip(
                                showCheckmark: false,
                                avatar: Container(
                                  width: 16,
                                  height: 16,
                                  decoration: BoxDecoration(
                                    color: entry.value,
                                    shape: BoxShape.circle,
                                  ),
                                  child: settings.accentColor == entry.key
                                      ? Icon(
                                          Icons.check_rounded,
                                          size: 12,
                                          color:
                                              entry.value.computeLuminance() >
                                                  .45
                                              ? Colors.black
                                              : Colors.white,
                                        )
                                      : null,
                                ),
                                label: Text(_accentLabel(l10n, entry.key)),
                                selected: settings.accentColor == entry.key,
                                onSelected: (bool selected) =>
                                    _controller.setAccentColor(entry.key),
                              ),
                          ],
                        ),
                      ],
                    ),
                  ),
                ],
              ),
            if (widget.section == _SettingsSection.chat)
              Padding(
                padding: const EdgeInsets.fromLTRB(12, 8, 12, 0),
                child: ListTile(
                  title: Text(l10n.debugLog),
                  leading: const Icon(Icons.bug_report_outlined),
                  trailing: const Icon(Icons.chevron_right),
                  onTap: _showDebugLog,
                ),
              ),
          ],
        ),
      ),
    );
  }

  Widget _choice(
    String label,
    String value,
    Map<String, String> options,
    ValueChanged<String> onSelected,
  ) {
    return ListTile(
      title: Text(label),
      subtitle: Text(options[value] ?? value),
      trailing: const Icon(Icons.keyboard_arrow_down_rounded),
      onTap: () async {
        final selected = await showChoiceSheet<String>(
          context,
          title: label,
          selected: value,
          options: options,
        );
        if (mounted && selected != null && selected != value) {
          onSelected(selected);
        }
      },
    );
  }

  Widget _section(
    BuildContext context,
    String title,
    IconData icon,
    List<Widget> children,
  ) {
    final theme = Theme.of(context);
    return Padding(
      padding: const EdgeInsets.fromLTRB(12, 14, 12, 0),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[
          Padding(
            padding: const EdgeInsetsDirectional.only(start: 8, end: 8),
            child: Row(
              children: [
                Container(
                  alignment: Alignment.center,
                  width: 32,
                  height: 32,
                  decoration: BoxDecoration(
                    color: theme.colorScheme.secondaryContainer,
                    borderRadius: BorderRadius.circular(11),
                  ),
                  child: Icon(
                    icon,
                    size: 18,
                    color: theme.colorScheme.onSecondaryContainer,
                  ),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: Text(title, style: theme.textTheme.titleMedium),
                ),
              ],
            ),
          ),
          const SizedBox(height: 8),
          Material(
            color: theme.colorScheme.surfaceContainerLow,
            borderRadius: BorderRadius.circular(24),
            clipBehavior: Clip.antiAlias,
            child: Padding(
              padding: const EdgeInsets.all(8),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                spacing: 6,
                children: children,
              ),
            ),
          ),
        ],
      ),
    );
  }
}
