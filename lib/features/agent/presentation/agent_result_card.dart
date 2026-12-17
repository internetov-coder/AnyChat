import 'package:flutter/material.dart';

import '../../../core/widgets/expressive_loader.dart';

import 'package:url_launcher/url_launcher.dart';

import '../../../l10n/app_localizations.dart';
import '../domain/agent_models.dart';
import '../domain/agent_result.dart';

class AgentResultCard extends StatelessWidget {
  const AgentResultCard({
    super.key,
    required this.call,
    this.result,
    this.inline = false,
  });

  final AgentCall call;
  final AgentResult? result;
  final bool inline;

  static final _terminalDecoration = RegExp(
    r'\x1b(?:\[[0-?]*[ -/]*[@-~]|\][^\x07\x1b]*(?:\x07|\x1b\\))|\r(?!\n)',
  );

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final (name, icon) = switch (call.tool) {
      AgentTool.listFiles => (l10n.agentListFiles, Icons.folder_open_rounded),
      AgentTool.readFile => (l10n.agentReadFile, Icons.description_outlined),
      AgentTool.writeFile => (l10n.agentWriteFile, Icons.difference_outlined),
      AgentTool.deleteFile => (
        l10n.agentDeleteFile,
        Icons.delete_outline_rounded,
      ),
      AgentTool.installPackage => (
        l10n.agentInstallPackage,
        Icons.inventory_2_outlined,
      ),
      AgentTool.webSearch => (
        l10n.agentWebSearch,
        Icons.travel_explore_rounded,
      ),
      AgentTool.runShell => (l10n.agentLinuxCheck, Icons.terminal_rounded),
      AgentTool.runRootShell => (l10n.agentRootShell, Icons.gpp_maybe_rounded),
      AgentTool.loadSkill => (l10n.agentSkillUsed, Icons.auto_awesome_outlined),
      AgentTool.mcpCall => (l10n.agentMcp, Icons.cable_rounded),
    };
    final hits = result?.hits ?? const [];
    final status = switch (result?.outcome) {
      AgentOutcome.success =>
        call.tool == AgentTool.webSearch && hits.isEmpty
            ? l10n.agentNoResults
            : null,
      AgentOutcome.declined => l10n.agentDeclined,
      AgentOutcome.failed => l10n.agentOperationFailed,
      AgentOutcome.needsWorkspace => l10n.agentNoWorkspace,
      AgentOutcome.needsEnvironment => l10n.agentEnvironmentRequired,
      AgentOutcome.needsSearchKey => l10n.agentSearchKeyHint,
      null => null,
    };
    final title = Text(
      inline
          ? (result == null
                ? l10n.agentUsingTool(name)
                : l10n.agentUsedTool(name))
          : name,
      style: theme.textTheme.labelLarge,
    );
    final isRootShell = call.tool == AgentTool.runRootShell;
    final isShell = call.tool == AgentTool.runShell || isRootShell;
    final LinuxBackend? shellBackend =
        call.backend ??
        switch (result?.data) {
          {'backend': final String name} =>
            LinuxBackend.values.asNameMap()[name],
          _ => null,
        };
    final AgentDistro? shellDistro =
        call.distro ??
        switch (result?.data) {
          {'distro': final String name} => AgentDistro.values.asNameMap()[name],
          _ => null,
        };
    final arg = call.argument.isEmpty ? '/' : call.argument;
    final detail = Text(
      [?status, arg].join(' · '),
      maxLines: isRootShell ? null : 2,
      overflow: isRootShell ? TextOverflow.visible : TextOverflow.ellipsis,
    );
    final subtitle = isShell
        ? Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              if (status != null) Text(status),
              SelectableText(
                arg,
                key: const PageStorageKey('tool-command-scroll'),
                maxLines: inline ? 3 : null,
                style: theme.textTheme.bodySmall?.copyWith(
                  fontFamily: 'monospace',
                ),
              ),
              const SizedBox(height: 4),
              DecoratedBox(
                decoration: BoxDecoration(
                  color: isRootShell
                      ? colors.errorContainer
                      : colors.surfaceContainerHighest,
                  borderRadius: BorderRadius.circular(8),
                ),
                child: Padding(
                  padding: const EdgeInsets.symmetric(
                    horizontal: 8,
                    vertical: 3,
                  ),
                  child: Text(
                    isRootShell
                        ? l10n.agentRootBadge
                        : shellBackend == null
                        ? shellDistro?.label ?? AgentDistro.alpine.label
                        : '${shellDistro?.label ?? AgentDistro.alpine.label} · ${shellBackend.label}',
                    style: theme.textTheme.labelSmall?.copyWith(
                      color: isRootShell
                          ? colors.onErrorContainer
                          : colors.onSurfaceVariant,
                      fontWeight: isRootShell ? FontWeight.w600 : null,
                    ),
                  ),
                ),
              ),
            ],
          )
        : detail;
    final shape = RoundedRectangleBorder(
      borderRadius: BorderRadius.circular(16),
    );
    final leading = result == null
        ? SizedBox.square(
            dimension: 18,
            child: MediaQuery.disableAnimationsOf(context)
                ? Icon(icon, size: 18, color: colors.primary)
                : const ExpressiveLoader(size: 18),
          )
        : Icon(icon, size: 20, color: colors.primary);
    final output = switch (result?.data) {
      {
        'exitCode': final int code,
        'stdout': final String stdout,
        'stderr': final String stderr,
      } =>
        [
          if (result?.data case {'timedOut': true}) l10n.agentCommandTimeout,
          l10n.agentExitCode(code),
          if (stdout.trim().isNotEmpty) stdout.trimRight(),
          if (stderr.trim().isNotEmpty) stderr.trimRight(),
          if (result?.data case {'truncated': true}) l10n.agentOutputTruncated,
        ].join('\n').replaceAll(_terminalDecoration, ''),
      final String text
          when call.tool == AgentTool.installPackage &&
              text.trim().isNotEmpty =>
        text.trimRight().replaceAll(_terminalDecoration, ''),
      _ => null,
    };
    final expandable = hits.isNotEmpty || output != null;
    return Padding(
      padding: EdgeInsets.symmetric(horizontal: inline ? 0 : 12, vertical: 3),
      child: Material(
        color: colors.surfaceContainerLow,
        shape: shape,
        clipBehavior: Clip.antiAlias,
        child: expandable
            ? ExpansionTile(
                tilePadding: const EdgeInsets.symmetric(horizontal: 12),
                minTileHeight: 48,
                shape: shape,
                collapsedShape: shape,
                leading: leading,
                title: title,
                subtitle: subtitle,
                initiallyExpanded: !inline,
                expandedCrossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  if (output != null)
                    Padding(
                      padding: const EdgeInsets.fromLTRB(12, 2, 12, 12),
                      child: ConstrainedBox(
                        constraints: const BoxConstraints(maxHeight: 200),
                        child: SingleChildScrollView(
                          key: const PageStorageKey('tool-output-scroll'),
                          primary: false,
                          child: SelectionArea(
                            child: Text(
                              output,
                              style: theme.textTheme.bodySmall?.copyWith(
                                fontFamily: 'monospace',
                              ),
                            ),
                          ),
                        ),
                      ),
                    ),
                  for (final hit in hits)
                    ListTile(
                      minTileHeight: 48,
                      title: Text(
                        hit.title,
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                      ),
                      subtitle: Text(
                        hit.url.host,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                      ),
                      trailing: const Icon(Icons.open_in_new_rounded, size: 18),
                      onTap: () async {
                        var opened = false;
                        try {
                          opened = await launchUrl(
                            hit.url,
                            mode: LaunchMode.externalApplication,
                          );
                        } on Exception {
                          // Report failed launches on either platform path.
                        }
                        if (!opened && context.mounted) {
                          ScaffoldMessenger.of(context).showSnackBar(
                            SnackBar(content: Text(l10n.agentOperationFailed)),
                          );
                        }
                      },
                    ),
                ],
              )
            : ListTile(
                contentPadding: const EdgeInsets.symmetric(horizontal: 12),
                minTileHeight: 48,
                leading: leading,
                title: title,
                subtitle: subtitle,
              ),
      ),
    );
  }
}
