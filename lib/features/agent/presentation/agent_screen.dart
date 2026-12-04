import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../app_providers.dart';
import '../../../core/theme/segmented_surface.dart';
import '../../../core/widgets/choice_sheet.dart';
import '../../../core/widgets/screen_notice.dart';
import '../../../core/widgets/text_entry_dialog.dart';
import '../../../l10n/app_localizations.dart';
import '../data/agent_platform.dart';
import '../domain/agent_models.dart';
import '../domain/agent_protocol.dart';
import '../state/agent_state.dart';
import '../mcp/mcp_screen.dart';
import '../skills/agent_skills_screen.dart';
import 'agent_approval.dart';

class AgentScreen extends ConsumerStatefulWidget {
  const AgentScreen({super.key});

  @override
  ConsumerState<AgentScreen> createState() => _AgentScreenState();
}

class _AgentScreenState extends ConsumerState<AgentScreen> {
  bool _busy = false;
  bool _verified = false;
  bool _installed = false;
  String? _status;
  String? _diagnostic;
  bool _failed = false;

  AgentPlatform get _platform => ref.read(agentPlatformProvider);
  AppLocalizations get _l10n => AppLocalizations.of(context);

  Future<void> _working(String label, Future<void> Function() operation) async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _status = label;
      _failed = false;
      _diagnostic = null;
    });
    try {
      await operation();
    } on PlatformException catch (error) {
      if (!mounted) return;
      _failed = true;
      _status = switch (error.code) {
        'probe_required' => _l10n.agentProbeRequired,
        _ => _l10n.agentOperationFailed,
      };
      _diagnostic = error.message;
    } catch (_) {
      if (mounted) {
        _failed = true;
        _status = _l10n.agentOperationFailed;
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _check(AgentDistro distro) =>
      _working(_l10n.agentChecking, () async {
        final tested = await _platform.environment('probe');
        if (!mounted) return;
        _verified = tested.ok;
        _installed = false;
        if (!tested.ok) {
          _failed = true;
          _status = _l10n.agentProbeRequired;
          _diagnostic = tested.output;
          return;
        }
        await _refresh(distro);
      });

  Future<void> _refresh(AgentDistro distro) async {
    final status = await _platform.environment('status', distro: distro);
    if (!mounted) return;
    _installed = status.ok;
    _status = status.ok ? _l10n.agentInstalled : _l10n.agentReady;
  }

  Future<void> _environmentAction(AgentDistro distro, String action) async {
    final l10n = _l10n;
    final remove = action == 'remove';
    if (remove &&
        await showDialog<bool>(
              context: context,
              builder: (dialog) => AlertDialog(
                title: Text(l10n.agentRemoveEnvironment),
                content: Text('AnyChat · ${distro.label}'),
                actions: [
                  TextButton(
                    onPressed: () => Navigator.pop(dialog, false),
                    child: Text(l10n.cancel),
                  ),
                  FilledButton(
                    onPressed: () => Navigator.pop(dialog, true),
                    child: Text(l10n.delete),
                  ),
                ],
              ),
            ) !=
            true) {
      return;
    }
    if (!mounted) return;
    await _working(
      remove ? l10n.agentRemoving : l10n.agentInstalling,
      () async {
        final result = await _platform.environment(action, distro: distro);
        if (!mounted) return;
        if (!result.ok) {
          _status = l10n.agentOperationFailed;
          _failed = true;
          _diagnostic = result.output;
          return;
        }
        await _refresh(distro);
      },
    );
  }

  Future<void> _installPackage(AgentDistro distro) async {
    final name = await _textPrompt(
      _l10n.agentInstallPackage,
      _l10n.agentPackageName,
    );
    if (!mounted || name == null) return;
    final l10n = _l10n;
    if (!isPackageName(name)) {
      setState(() {
        _status = l10n.agentInvalidPackage;
        _failed = true;
      });
      return;
    }
    final approval = AgentApproval(
      call: AgentCall(AgentTool.installPackage, name),
      distro: distro,
    );
    if (!await showAgentApproval(context, approval) || !mounted) return;
    await _working(l10n.agentInstalling, () async {
      final result = await _platform.environment(
        'package',
        distro: distro,
        package: name,
      );
      if (!mounted) return;
      _failed = !result.ok;
      _status = result.ok
          ? l10n.agentPackageInstalled
          : l10n.agentOperationFailed;
      _diagnostic = result.ok ? null : result.output;
    });
  }

  Future<String?> _textPrompt(
    String title,
    String label, {
    bool secret = false,
  }) => showTextEntryDialog(context, '', (dialog, controller) {
    final l10n = AppLocalizations.of(dialog);
    return AlertDialog(
      scrollable: true,
      title: Text(title),
      content: TextField(
        controller: controller,
        obscureText: secret,
        autocorrect: false,
        enableSuggestions: !secret,
        decoration: InputDecoration(labelText: label),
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

  Future<void> _chooseSearch(SearchProvider current) async {
    final next = await showChoiceSheet(
      context,
      title: _l10n.agentSearchProvider,
      selected: current,
      options: {
        for (final provider in SearchProvider.values) provider: provider.label,
      },
    );
    if (!mounted || next == null || next == current) return;
    await _working(_l10n.loading, () async {
      await saveSearchProvider(next);
      if (mounted) {
        ref.invalidate(agentSearchProvider);
        _status = null;
      }
    });
  }

  Future<void> _configureSearch(SearchProvider provider) async {
    final key = await _textPrompt(
      provider.label,
      _l10n.apiKeyLabel,
      secret: true,
    );
    if (!mounted || key == null) return;
    final keys = ref.read(keyStoreProvider);
    await _working(_l10n.loading, () async {
      if (key.isEmpty) {
        await keys.deleteKey(searchKeyFor(provider));
      } else {
        await keys.writeKey(searchKeyFor(provider), key);
      }
      if (mounted) {
        ref.invalidate(agentSearchConfiguredProvider);
        _status = null;
      }
    });
  }

  @override
  Widget build(BuildContext context) {
    final l10n = _l10n;
    final distro = ref.watch(agentDistroProvider).value;
    final workspace = ref.watch(agentWorkspaceProvider);
    final searchProvider = ref.watch(agentSearchProvider).value;
    final search = ref.watch(agentSearchConfiguredProvider).value ?? false;
    final theme = Theme.of(context);
    final skipApproval = ref.watch(skipLinuxCommandApprovalProvider).value;

    return Scaffold(
      appBar: AppBar(title: Text(l10n.agentSettings)),
      body: SafeArea(
        top: false,
        child: ListView(
          padding: const EdgeInsets.all(12),
          children: [
            SegmentedSurface(
              first: true,
              last: true,
              child: ListTile(
                leading: const Icon(Icons.folder_open_rounded),
                title: Text(l10n.agentWorkspace),
                subtitle: Text(workspace.value?.name ?? l10n.agentNoWorkspace),
                trailing: const Icon(Icons.chevron_right_rounded),
                onTap: _busy
                    ? null
                    : () => _working(l10n.loading, () async {
                        await _platform.workspace(choose: true);
                        if (mounted) {
                          ref.invalidate(agentWorkspaceProvider);
                          _status = null;
                        }
                      }),
              ),
            ),
            const SizedBox(height: 16),
            Card(
              child: Padding(
                padding: const EdgeInsets.all(12),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    ListTile(
                      leading: const Icon(Icons.terminal_rounded),
                      title: Text(l10n.agentEnvironment),
                      subtitle: Text(distro?.label ?? l10n.loading),
                    ),
                    Wrap(
                      spacing: 8,
                      runSpacing: 6,
                      children: [
                        OutlinedButton(
                          onPressed: _busy || distro == null
                              ? null
                              : () => _check(distro),
                          child: Text(l10n.agentCheckProot),
                        ),
                        if (_verified && distro != null) ...[
                          if (!_installed)
                            FilledButton(
                              onPressed: _busy
                                  ? null
                                  : () => _environmentAction(distro, 'install'),
                              child: Text(l10n.agentInstallEnvironment),
                            ),
                          if (_installed)
                            FilledButton(
                              onPressed: _busy
                                  ? null
                                  : () => _installPackage(distro),
                              child: Text(l10n.agentInstallPackage),
                            ),
                          if (_installed)
                            OutlinedButton(
                              onPressed: _busy
                                  ? null
                                  : () => _environmentAction(distro, 'remove'),
                              child: Text(l10n.agentRemoveEnvironment),
                            ),
                        ],
                      ],
                    ),
                    const SizedBox(height: 8),
                    Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 12),
                      child: Text(
                        l10n.agentLinuxSetup,
                        style: theme.textTheme.bodySmall,
                      ),
                    ),
                    const SizedBox(height: 8),
                    SwitchListTile(
                      value: skipApproval ?? false,
                      onChanged: _busy || skipApproval == null
                          ? null
                          : (value) => _working(l10n.loading, () async {
                              await saveSkipLinuxCommandApproval(value);
                              if (mounted) {
                                ref.invalidate(
                                  skipLinuxCommandApprovalProvider,
                                );
                                _status = null;
                              }
                            }),
                      title: Text(l10n.agentSkipLinuxCommandApproval),
                    ),
                  ],
                ),
              ),
            ),
            if (_busy) ...[
              const SizedBox(height: 12),
              const LinearProgressIndicator(),
            ],
            if (_status case final status?) ...[
              const SizedBox(height: 12),
              ScreenNotice(
                icon: _failed
                    ? Icons.error_outline_rounded
                    : Icons.info_outline_rounded,
                message: status,
                isError: _failed,
              ),
            ],
            if (_diagnostic case final text? when text.isNotEmpty)
              Padding(
                padding: const EdgeInsets.all(12),
                child: SelectableText(text, style: theme.textTheme.bodySmall),
              ),
            const SizedBox(height: 12),
            SegmentedSurface(
              first: true,
              last: false,
              child: ListTile(
                leading: const Icon(Icons.travel_explore_rounded),
                title: Text(l10n.agentSearchProvider),
                subtitle: Text(searchProvider?.label ?? l10n.loading),
                trailing: const Icon(Icons.expand_more_rounded),
                onTap: _busy || searchProvider == null
                    ? null
                    : () => _chooseSearch(searchProvider),
              ),
            ),
            SegmentedSurface(
              first: false,
              last: true,
              child: ListTile(
                leading: const Icon(Icons.key_rounded),
                title: Text(l10n.apiKeyLabel),
                subtitle: Text(
                  search ? l10n.agentSearchConfigured : l10n.agentSearchKeyHint,
                ),
                trailing: const Icon(Icons.chevron_right_rounded),
                onTap: _busy || searchProvider == null
                    ? null
                    : () => _configureSearch(searchProvider),
              ),
            ),
            const SizedBox(height: 12),
            Card(
              child: ListTile(
                leading: const Icon(Icons.auto_awesome_outlined),
                title: Text(l10n.agentSkills),
                trailing: const Icon(Icons.chevron_right_rounded),
                onTap: () => Navigator.of(context).push<void>(
                  MaterialPageRoute(builder: (_) => const AgentSkillsScreen()),
                ),
              ),
            ),
            Card(
              child: ListTile(
                leading: const Icon(Icons.cable_rounded),
                title: Text(l10n.agentMcp),
                trailing: const Icon(Icons.chevron_right_rounded),
                onTap: () => Navigator.of(context).push<void>(
                  MaterialPageRoute(builder: (_) => const McpScreen()),
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}
