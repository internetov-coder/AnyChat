import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:intl/intl.dart';

import '../../../core/theme/segmented_surface.dart';
import '../../../core/widgets/screen_notice.dart';
import '../../../core/widgets/text_entry_dialog.dart';
import '../../../l10n/app_localizations.dart';
import '../data/agent_platform.dart';
import '../domain/agent_models.dart';
import '../domain/agent_protocol.dart';
import '../state/agent_state.dart';
import '../../settings/app_settings.dart';
import '../../settings/state/settings_controller.dart';
import '../mcp/mcp_screen.dart';
import '../mcp/mcp_state.dart';
import '../skills/agent_skills.dart';
import '../skills/agent_skills_screen.dart';
import 'agent_approval.dart';
import 'agent_search_screen.dart';

class AgentScreen extends ConsumerStatefulWidget {
  const AgentScreen({super.key});

  @override
  ConsumerState<AgentScreen> createState() => _AgentScreenState();
}

class _AgentScreenState extends ConsumerState<AgentScreen> {
  bool _busy = false;
  bool _verified = false;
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

  Future<void> _check(AgentDistro distro, LinuxBackend backend) =>
      _working(
        backend == LinuxBackend.chroot
            ? _l10n.agentCheckingRoot
            : _l10n.agentChecking,
        () async {
          final tested = backend == LinuxBackend.chroot
              ? await _platform.environment('checkRoot')
              : await _platform.environment('probe');
          if (!mounted) return;
          _verified = tested.ok;
          if (!tested.ok) {
            _failed = true;
            _status = backend == LinuxBackend.chroot
                ? _l10n.agentRootUnavailable
                : _l10n.agentProbeRequired;
            _diagnostic = tested.output;
            return;
          }
          await _refresh(distro, backend);
        },
      );

  Future<void> _refresh(AgentDistro distro, LinuxBackend backend) async {
    final status = await _platform.environment(
      'status',
      distro: distro,
      backend: backend,
    );
    if (!mounted) return;
    _status = status.ok
        ? null
        : (backend == LinuxBackend.chroot
              ? _l10n.agentReadyRoot
              : _l10n.agentReady);
    ref.invalidate(agentEnvironmentInfoProvider);
  }

  Future<void> _environmentAction(
    AgentDistro distro,
    String action,
    LinuxBackend backend,
  ) async {
    final l10n = _l10n;
    final remove = action == 'remove';
    final reinstall = action == 'reinstall';
    if ((remove || reinstall) &&
        await showDialog<bool>(
              context: context,
              builder: (dialog) => AlertDialog(
                title: Text(
                  remove ? l10n.agentRemoveEnvironment : l10n.agentReinstall,
                ),
                content: Text(l10n.agentResetEnvironmentHint(distro.label)),
                actions: [
                  TextButton(
                    onPressed: () => Navigator.pop(dialog, false),
                    child: Text(l10n.cancel),
                  ),
                  FilledButton(
                    onPressed: () => Navigator.pop(dialog, true),
                    child: Text(remove ? l10n.delete : l10n.agentReinstall),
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
        final result = await _platform.environment(
          action,
          distro: distro,
          backend: backend,
        );
        if (!mounted) return;
        if (!result.ok) {
          _status = l10n.agentOperationFailed;
          _failed = true;
          _diagnostic = result.output;
          return;
        }
        await _refresh(distro, backend);
      },
    );
  }

  Future<void> _installPackage(
    AgentDistro distro,
    LinuxBackend backend,
  ) async {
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
      backend: backend,
    );
    if (!await showAgentApproval(context, approval) || !mounted) return;
    await _working(l10n.agentInstalling, () async {
      final result = await _platform.environment(
        'package',
        distro: distro,
        backend: backend,
        package: name,
      );
      if (!mounted) return;
      _failed = !result.ok;
      _status = result.ok
          ? l10n.agentPackageInstalled
          : l10n.agentOperationFailed;
      _diagnostic = result.ok ? null : result.output;
      if (result.ok) ref.invalidate(agentEnvironmentInfoProvider);
    });
  }

  void _notice(String message, {bool error = true}) {
    if (!mounted) return;
    final colors = Theme.of(context).colorScheme;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          message,
          style: error ? TextStyle(color: colors.onError) : null,
        ),
        backgroundColor: error ? colors.error : null,
      ),
    );
  }

  Future<void> _selectBackend(LinuxBackend next) async {
    if (_busy) return;
    final controller = ref.read(settingsControllerProvider.notifier);
    if (next != LinuxBackend.chroot) {
      await _working(_l10n.loading, () async {
        await controller.setLinuxBackend(next.name);
        _verified = false;
        _failed = false;
        _status = null;
        _diagnostic = null;
      });
      return;
    }
    await _working(_l10n.agentCheckingRoot, () async {
      final root = await _platform.environment('checkRoot');
      if (!mounted) return;
      if (!root.ok) {
        await controller.setLinuxBackend(LinuxBackend.proot.name);
        _verified = false;
        _failed = true;
        _status = _l10n.agentRootUnavailable;
        _diagnostic = root.output;
        _notice(_l10n.agentRootUnavailable);
        return;
      }
      await controller.setLinuxBackend(next.name);
      _verified = true;
      _failed = false;
      _status = null;
      _diagnostic = null;
    });
  }

  Future<void> _selectDistro(AgentDistro next) async {
    if (_busy) return;
    final current = ref.read(agentDistroProvider).value;
    if (current == next) return;
    await _working(_l10n.loading, () async {
      await saveAgentDistro(next);
      if (!mounted) return;
      ref.invalidate(agentDistroProvider);
      ref.invalidate(agentEnvironmentInfoProvider);
      _verified = false;
      _failed = false;
      _status = null;
      _diagnostic = null;
    });
  }

  Future<void> _enableRootShell() async {
    final l10n = _l10n;
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialog) => AlertDialog(
        icon: Icon(
          Icons.gpp_maybe_rounded,
          color: Theme.of(dialog).colorScheme.error,
        ),
        title: Text(l10n.agentRootShellWarningTitle),
        content: Text(l10n.agentRootShellWarning),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(dialog, false),
            child: Text(l10n.cancel),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(dialog, true),
            child: Text(l10n.agentEnable),
          ),
        ],
      ),
    );
    if (confirmed != true || !mounted) return;
    await _working(l10n.agentCheckingRoot, () async {
      final root = await _platform.environment('checkRoot');
      if (!mounted) return;
      if (!root.ok) {
        _failed = true;
        _status = l10n.agentRootUnavailable;
        _diagnostic = root.output;
        _notice(l10n.agentRootUnavailable);
        return;
      }
      await ref
          .read(settingsControllerProvider.notifier)
          .setRunRootShell(true);
      _failed = false;
      _status = null;
      _diagnostic = null;
    });
  }

  Future<String?> _textPrompt(String title, String label) =>
      showTextEntryDialog(context, '', (dialog, controller) {
        final l10n = AppLocalizations.of(dialog);
        return AlertDialog(
          scrollable: true,
          title: Text(title),
          content: TextField(
            controller: controller,
            autocorrect: false,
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

  @override
  Widget build(BuildContext context) {
    final l10n = _l10n;
    final distro = ref.watch(agentDistroProvider).value;
    final workspace = ref.watch(agentWorkspaceProvider);
    final environment = ref.watch(agentEnvironmentInfoProvider);
    final installed = environment.value?.installed ?? false;
    final size = environment.value?.sizeBytes;
    final search = ref.watch(agentSearchProvider).value;
    final skills = ref.watch(agentSkillsProvider);
    final servers = ref.watch(mcpServersProvider);
    final mcpChecks = ref.watch(mcpCheckStatusProvider);
    final enabledServers = servers.value?.where((server) => server.enabled);
    final reachable =
        enabledServers
            ?.where(
              (server) => mcpChecks[server.name] == McpCheckStatus.reachable,
            )
            .length ??
        0;
    final failed =
        enabledServers
            ?.where((server) => mcpChecks[server.name] == McpCheckStatus.failed)
            .length ??
        0;
    final enabled = enabledServers?.length ?? 0;
    final settings =
        ref.watch(settingsControllerProvider).value ?? const AppSettings();
    final backend =
        LinuxBackend.values.asNameMap()[settings.linuxBackend] ??
        LinuxBackend.proot;
    final theme = Theme.of(context);

    void open(Widget page) =>
        Navigator.of(context)
            .push<void>(MaterialPageRoute(builder: (_) => page));

    return Scaffold(
      appBar: AppBar(title: Text(l10n.agentSettings)),
      body: SafeArea(
        top: false,
        child: ListView(
          padding: const EdgeInsets.all(12),
          children: [
            _AgentSection(
              title: l10n.agentEnvironment,
              icon: Icons.terminal_rounded,
              children: [
                ListTile(
                  title: Text(distro?.label ?? l10n.loading),
                  leading: const Icon(Icons.storage_outlined),
                  subtitle: Text(
                    [
                      backend.label,
                      if (environment.isLoading)
                        l10n.loading
                      else if (environment.hasError && !_busy)
                        l10n.agentOperationFailed
                      else if (installed)
                        l10n.agentInstalled
                      else
                        l10n.agentNotInstalled,
                      if (size != null)
                        l10n.agentEnvironmentSize(
                          NumberFormat.decimalPatternDigits(
                            locale: l10n.localeName,
                            decimalDigits: 1,
                          ).format(size / (1024 * 1024)),
                        ),
                    ].join(' · '),
                  ),
                ),
                if (distro != null) ...[
                  Padding(
                    padding: const EdgeInsets.fromLTRB(16, 0, 16, 4),
                    child: Align(
                      alignment: AlignmentDirectional.centerStart,
                      child: Text(
                        l10n.agentDistribution,
                        style: theme.textTheme.labelMedium?.copyWith(
                          color: theme.colorScheme.onSurfaceVariant,
                        ),
                      ),
                    ),
                  ),
                  Padding(
                    padding: const EdgeInsets.fromLTRB(16, 0, 16, 8),
                    child: SegmentedButton<AgentDistro>(
                      showSelectedIcon: false,
                      segments: [
                        for (final option in AgentDistro.values)
                          ButtonSegment(
                            value: option,
                            label: Text(option.label),
                          ),
                      ],
                      selected: {distro},
                      onSelectionChanged: _busy
                          ? null
                          : (selection) => _selectDistro(selection.first),
                    ),
                  ),
                ],
                Padding(
                  padding: const EdgeInsets.fromLTRB(16, 0, 16, 12),
                  child: SegmentedButton<LinuxBackend>(
                    showSelectedIcon: false,
                    segments: [
                      for (final option in LinuxBackend.values)
                        ButtonSegment(
                          value: option,
                          label: Text(option.label),
                        ),
                    ],
                    selected: {backend},
                    onSelectionChanged: _busy || distro == null
                        ? null
                        : (selection) => _selectBackend(selection.first),
                  ),
                ),
                ListTile(
                  leading: const Icon(Icons.folder_open_rounded),
                  title: Text(l10n.agentWorkspace),
                  subtitle: Text(
                    workspace.value?.name ?? l10n.agentNoWorkspace,
                  ),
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
                Padding(
                  padding: const EdgeInsets.fromLTRB(16, 4, 16, 12),
                  child: Wrap(
                    spacing: 8,
                    runSpacing: 6,
                    children: [
                      if (!installed)
                        OutlinedButton(
                          onPressed: _busy || distro == null
                              ? null
                              : () => _check(distro, backend),
                          child: Text(
                            backend == LinuxBackend.chroot
                                ? l10n.agentCheckRoot
                                : l10n.agentCheckProot,
                          ),
                        ),
                      if (!installed && _verified && distro != null)
                        FilledButton(
                          onPressed: _busy
                              ? null
                              : () => _environmentAction(
                                  distro,
                                  'install',
                                  backend,
                                ),
                          child: Text(l10n.agentInstallEnvironment),
                        ),
                      if (installed && distro != null) ...[
                        FilledButton.tonal(
                          onPressed: _busy
                              ? null
                              : () => _installPackage(distro, backend),
                          child: Text(l10n.agentInstallPackage),
                        ),
                        OutlinedButton(
                          onPressed: _busy
                              ? null
                              : () => _environmentAction(
                                  distro,
                                  'reinstall',
                                  backend,
                                ),
                          child: Text(l10n.agentReinstall),
                        ),
                        TextButton(
                          style: TextButton.styleFrom(
                            foregroundColor: theme.colorScheme.error,
                          ),
                          onPressed: _busy
                              ? null
                              : () => _environmentAction(
                                  distro,
                                  'remove',
                                  backend,
                                ),
                          child: Text(l10n.agentRemoveEnvironment),
                        ),
                      ],
                    ],
                  ),
                ),
                if (_busy) const LinearProgressIndicator(),
                if (_status case final status?)
                  Padding(
                    padding: const EdgeInsets.fromLTRB(12, 2, 12, 10),
                    child: ScreenNotice(
                      icon: _failed
                          ? Icons.error_outline_rounded
                          : Icons.info_outline_rounded,
                      message: status,
                      isError: _failed,
                    ),
                  ),
                if (_diagnostic case final text? when text.isNotEmpty)
                  Padding(
                    padding: const EdgeInsets.fromLTRB(16, 0, 16, 12),
                    child: SelectableText(
                      text,
                      style: theme.textTheme.bodySmall,
                    ),
                  ),
              ],
            ),
            _AgentSection(
              title: l10n.agentShellPermissions,
              icon: Icons.admin_panel_settings_outlined,
              children: [
                SwitchListTile(
                  secondary: const Icon(Icons.terminal_rounded),
                  title: Text(l10n.agentShellAllowCommands),
                  subtitle: Text(l10n.agentShellAllowCommandsHint),
                  value: settings.allowShellCommands,
                  onChanged: _busy
                      ? null
                      : (value) => ref
                            .read(settingsControllerProvider.notifier)
                            .setAllowShellCommands(value),
                ),
                SwitchListTile(
                  secondary: const Icon(Icons.verified_user_outlined),
                  title: Text(l10n.agentShellManualApproval),
                  value: settings.confirmShellCommands,
                  onChanged: _busy
                      ? null
                      : (value) => ref
                            .read(settingsControllerProvider.notifier)
                            .setConfirmShellCommands(value),
                ),
                SwitchListTile(
                  secondary: Icon(
                    Icons.gpp_maybe_rounded,
                    color: theme.colorScheme.error,
                  ),
                  title: Text(l10n.agentRootShell),
                  subtitle: Text(l10n.agentRootShellHint),
                  value: settings.runRootShell,
                  onChanged: _busy
                      ? null
                      : (value) {
                          if (value) {
                            _enableRootShell();
                          } else {
                            ref
                                .read(settingsControllerProvider.notifier)
                                .setRunRootShell(false);
                          }
                        },
                ),
                SwitchListTile(
                  secondary: const Icon(Icons.lock_open_rounded),
                  title: Text(l10n.agentRootAlwaysAllow),
                  subtitle: Text(l10n.agentRootAlwaysAllowHint),
                  value: !settings.confirmRootShellCommands,
                  onChanged: _busy || !settings.runRootShell
                      ? null
                      : (value) => ref
                            .read(settingsControllerProvider.notifier)
                            .setConfirmRootShellCommands(!value),
                ),
              ],
            ),
            _AgentSection(
              title: l10n.agentExtensions,
              icon: Icons.extension_outlined,
              children: [
                ListTile(
                  leading: const Icon(Icons.travel_explore_rounded),
                  title: Text(l10n.agentWebSearch),
                  subtitle: Text(search?.label ?? l10n.loading),
                  trailing: const Icon(Icons.chevron_right_rounded),
                  onTap: () => open(const AgentSearchScreen()),
                ),
                ListTile(
                  leading: const Icon(Icons.auto_awesome_outlined),
                  title: Text(l10n.agentSkills),
                  subtitle: Text(
                    skills.when(
                      data: (entries) => l10n.agentActiveSkills(
                        entries.where((skill) => skill.enabled).length,
                      ),
                      error: (_, _) => l10n.agentOperationFailed,
                      loading: () => l10n.loading,
                    ),
                  ),
                  trailing: const Icon(Icons.chevron_right_rounded),
                  onTap: () => open(const AgentSkillsScreen()),
                ),
                ListTile(
                  leading: const Icon(Icons.cable_rounded),
                  title: Text(l10n.agentMcp),
                  subtitle: Text(
                    servers.when(
                      data: (_) => enabled == 0
                          ? l10n.agentMcpDisabled
                          : l10n.agentMcpOverview(reachable, enabled, failed),
                      error: (_, _) => l10n.agentOperationFailed,
                      loading: () => l10n.loading,
                    ),
                  ),
                  trailing: const Icon(Icons.chevron_right_rounded),
                  onTap: () => open(const McpScreen()),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _AgentSection extends StatelessWidget {
  const _AgentSection({
    required this.title,
    required this.icon,
    required this.children,
  });

  final String title;
  final IconData icon;
  final List<Widget> children;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    return Padding(
      padding: const EdgeInsets.only(bottom: 12),
      child: SegmentedSurface(
        first: true,
        last: true,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(16, 14, 16, 6),
              child: Row(
                children: [
                  Icon(icon, color: colors.primary, size: 20),
                  const SizedBox(width: 10),
                  Expanded(
                    child: Text(title, style: theme.textTheme.titleMedium),
                  ),
                ],
              ),
            ),
            ...children,
          ],
        ),
      ),
    );
  }
}
