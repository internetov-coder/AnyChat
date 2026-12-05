import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../app_providers.dart';
import '../../../core/theme/segmented_surface.dart';
import '../../../core/widgets/choice_sheet.dart';
import '../../../core/widgets/screen_notice.dart';
import '../../../core/widgets/text_entry_dialog.dart';
import '../../../l10n/app_localizations.dart';
import '../domain/agent_models.dart';
import '../state/agent_state.dart';

class AgentSearchScreen extends ConsumerStatefulWidget {
  const AgentSearchScreen({super.key});

  @override
  ConsumerState<AgentSearchScreen> createState() => _AgentSearchScreenState();
}

class _AgentSearchScreenState extends ConsumerState<AgentSearchScreen> {
  bool _busy = false;

  Future<void> _save(Future<void> Function() operation) async {
    if (_busy || !mounted) return;
    setState(() => _busy = true);
    try {
      await operation();
    } on Exception {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(AppLocalizations.of(context).agentOperationFailed),
          ),
        );
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _choose(SearchProvider current) async {
    final next = await showChoiceSheet(
      context,
      title: AppLocalizations.of(context).agentSearchProvider,
      selected: current,
      options: {
        for (final provider in SearchProvider.values) provider: provider.label,
      },
    );
    if (next == null || next == current) return;
    await _save(() async {
      await saveSearchProvider(next);
      if (mounted) ref.invalidate(agentSearchProvider);
    });
  }

  Future<void> _configureKey(SearchProvider provider) async {
    final key = await showTextEntryDialog(context, '', (dialog, controller) {
      final l10n = AppLocalizations.of(dialog);
      return AlertDialog(
        scrollable: true,
        title: Text(provider.label),
        content: TextField(
          controller: controller,
          obscureText: true,
          autocorrect: false,
          enableSuggestions: false,
          decoration: InputDecoration(labelText: l10n.apiKeyLabel),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(dialog),
            child: Text(l10n.cancel),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(dialog, controller.text.trim()),
            child: Text(l10n.save),
          ),
        ],
      );
    });
    if (key == null) return;
    await _save(() async {
      final keys = ref.read(keyStoreProvider);
      final storageId = searchKeyFor(provider);
      if (key.isEmpty) {
        await keys.deleteKey(storageId);
      } else {
        await keys.writeKey(storageId, key);
      }
      if (mounted) ref.invalidate(agentSearchConfiguredProvider);
    });
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final provider = ref.watch(agentSearchProvider);
    final key = ref.watch(agentSearchConfiguredProvider);
    return Scaffold(
      appBar: AppBar(title: Text(l10n.agentWebSearch)),
      body: SafeArea(
        top: false,
        child: ListView(
          padding: const EdgeInsets.all(12),
          children: [
            SegmentedSurface(
              first: true,
              last: false,
              child: ListTile(
                leading: const Icon(Icons.travel_explore_rounded),
                title: Text(l10n.agentSearchProvider),
                subtitle: Text(provider.value?.label ?? l10n.loading),
                trailing: const Icon(Icons.expand_more_rounded),
                onTap: _busy || provider.value == null
                    ? null
                    : () => _choose(provider.value!),
              ),
            ),
            SegmentedSurface(
              first: false,
              last: true,
              child: ListTile(
                leading: const Icon(Icons.key_rounded),
                title: Text(l10n.apiKeyLabel),
                subtitle: Text(
                  key.when(
                    data: (configured) => configured
                        ? l10n.agentSearchConfigured
                        : l10n.agentSearchKeyMissing,
                    error: (_, _) => l10n.agentOperationFailed,
                    loading: () => l10n.loading,
                  ),
                ),
                trailing: const Icon(Icons.chevron_right_rounded),
                onTap: _busy || provider.value == null
                    ? null
                    : () => _configureKey(provider.value!),
              ),
            ),
            if (provider.hasError)
              ScreenNotice(
                icon: Icons.error_outline_rounded,
                message: l10n.agentOperationFailed,
                isError: true,
              ),
            if (_busy) const LinearProgressIndicator(),
          ],
        ),
      ),
    );
  }
}
