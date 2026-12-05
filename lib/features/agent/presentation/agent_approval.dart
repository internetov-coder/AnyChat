import 'package:flutter/material.dart';

import '../../../l10n/app_localizations.dart';
import '../domain/agent_models.dart';

Future<bool> showAgentApproval(
  BuildContext context,
  AgentApproval request,
) async {
  final l10n = AppLocalizations.of(context);
  final call = request.call;
  final isRootShell = call.tool == AgentTool.runRootShell;
  final isShell = call.tool == AgentTool.runShell || isRootShell;
  final command = request.command;
  if (isShell && (command == null || command.isEmpty)) return false;
  final title = switch (call.tool) {
    AgentTool.deleteFile => l10n.agentDeleteFile,
    AgentTool.installPackage => l10n.agentInstallPackage,
    AgentTool.runShell => l10n.agentRunLinuxCommand,
    AgentTool.runRootShell => l10n.agentRunRootCommand,
    AgentTool.mcpCall => l10n.agentMcpApproval,
    _ => l10n.agentWriteFile,
  };
  return await showDialog<bool>(
        context: context,
        builder: (dialog) => AlertDialog(
          icon: Icon(switch (call.tool) {
            AgentTool.deleteFile => Icons.delete_outline_rounded,
            AgentTool.installPackage => Icons.inventory_2_outlined,
            AgentTool.runShell => Icons.terminal_rounded,
            AgentTool.runRootShell => Icons.gpp_maybe_rounded,
            AgentTool.mcpCall => Icons.cable_rounded,
            _ => Icons.difference_outlined,
          }),
          title: Text(title),
          scrollable: true,
          content: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            mainAxisSize: MainAxisSize.min,
            children: [
              if (isShell && command != null)
                _ShellCommandPreview(
                  command: command,
                  distro: request.distro,
                  backend: request.backend,
                  root: isRootShell,
                )
              else ...[
                SelectableText(call.argument),
                if ((request.scope ?? request.distro?.label) case final scope?)
                  Text(scope, style: Theme.of(dialog).textTheme.bodySmall),
              ],
              if (call.content case final next?) ...[
                const SizedBox(height: 12),
                if (call.tool == AgentTool.mcpCall)
                  SelectableText(
                    next,
                    style: const TextStyle(fontFamily: 'monospace'),
                  )
                else
                  _FileDiff(
                    previous: request.previousContent ?? '',
                    next: next,
                  ),
              ],
            ],
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(dialog, false),
              child: Text(l10n.cancel),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(dialog, true),
              child: Text(isShell ? l10n.agentExecute : l10n.agentConfirm),
            ),
          ],
        ),
      ) ??
      false;
}

class _ShellCommandPreview extends StatelessWidget {
  const _ShellCommandPreview({
    required this.command,
    required this.distro,
    required this.backend,
    required this.root,
  });

  final String command;
  final AgentDistro? distro;
  final LinuxBackend? backend;
  final bool root;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final badgeColor = root
        ? colors.errorContainer
        : colors.secondaryContainer;
    final badgeText = root
        ? l10n.agentRootBadge
        : [distro?.label ?? AgentDistro.alpine.label, (backend ?? LinuxBackend.proot).label].join(' · ');
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      mainAxisSize: MainAxisSize.min,
      children: [
        Align(
          alignment: AlignmentDirectional.centerStart,
          child: DecoratedBox(
            decoration: BoxDecoration(
              color: badgeColor,
              borderRadius: BorderRadius.circular(8),
            ),
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
              child: Text(
                badgeText,
                style: theme.textTheme.labelMedium?.copyWith(
                  color: root ? colors.onErrorContainer : colors.onSecondaryContainer,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ),
          ),
        ),
        const SizedBox(height: 8),
        DecoratedBox(
          decoration: BoxDecoration(
            color: colors.surfaceContainerHighest,
            borderRadius: BorderRadius.circular(12),
          ),
          child: Padding(
            padding: const EdgeInsets.all(12),
            child: SelectableText(
              command,
              style: theme.textTheme.bodyMedium?.copyWith(
                fontFamily: 'monospace',
              ),
            ),
          ),
        ),
        const SizedBox(height: 8),
        Text(
          root ? l10n.agentRootCommandLimits : l10n.agentLinuxCommandLimits,
          style: theme.textTheme.bodySmall?.copyWith(
            color: colors.onSurfaceVariant,
          ),
        ),
      ],
    );
  }
}

class _FileDiff extends StatelessWidget {
  const _FileDiff({required this.previous, required this.next});

  final String previous;
  final String next;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final old = previous.isEmpty ? <String>[] : previous.split('\n');
    final updated = next.isEmpty ? <String>[] : next.split('\n');
    var start = 0;
    while (start < old.length &&
        start < updated.length &&
        old[start] == updated[start]) {
      start++;
    }
    var oldEnd = old.length;
    var newEnd = updated.length;
    while (oldEnd > start &&
        newEnd > start &&
        old[oldEnd - 1] == updated[newEnd - 1]) {
      oldEnd--;
      newEnd--;
    }
    final style = theme.textTheme.bodySmall?.copyWith(fontFamily: 'monospace');
    return DecoratedBox(
      decoration: BoxDecoration(
        color: colors.surfaceContainerLow,
        borderRadius: BorderRadius.circular(16),
      ),
      child: Padding(
        padding: const EdgeInsets.all(10),
        child: SelectionArea(
          child: Text.rich(
            TextSpan(
              style: style,
              children: [
                if (start == oldEnd && start == newEnd)
                  TextSpan(text: AppLocalizations.of(context).agentNoChanges),
                if (start != oldEnd || start != newEnd) ...[
                  if (start > 0) TextSpan(text: '  ${old[start - 1]}\n'),
                  for (var line = start; line < oldEnd; line++)
                    TextSpan(
                      text: '- ${old[line]}\n',
                      style: TextStyle(color: colors.error),
                    ),
                  for (var line = start; line < newEnd; line++)
                    TextSpan(
                      text: '+ ${updated[line]}\n',
                      style: TextStyle(color: colors.primary),
                    ),
                  if (oldEnd < old.length) TextSpan(text: '  ${old[oldEnd]}'),
                ],
              ],
            ),
          ),
        ),
      ),
    );
  }
}
