import 'package:flutter/material.dart';

import '../../../l10n/app_localizations.dart';
import '../domain/agent_models.dart';

Future<bool> showAgentApproval(
  BuildContext context,
  AgentApproval request,
) async {
  final l10n = AppLocalizations.of(context);
  final call = request.call;
  final isShell = call.tool == AgentTool.runShell;
  final command = request.command;
  if (isShell && (command == null || command.isEmpty)) return false;
  final title = switch (call.tool) {
    AgentTool.deleteFile => l10n.agentDeleteFile,
    AgentTool.installPackage => l10n.agentInstallPackage,
    AgentTool.runShell => l10n.agentRunLinuxCommand,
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
                _LinuxCommandPreview(command: command, distro: request.distro)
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

class _LinuxCommandPreview extends StatelessWidget {
  const _LinuxCommandPreview({required this.command, required this.distro});

  final List<String> command;
  final AgentDistro? distro;

  static final _plainArgument = RegExp(r'^[a-zA-Z0-9_./:=+-]+$');

  static String _quote(String value) => _plainArgument.hasMatch(value)
      ? value
      : "'${value.replaceAll("'", "'\\''")}'";

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      mainAxisSize: MainAxisSize.min,
      children: [
        Align(
          alignment: AlignmentDirectional.centerStart,
          child: Text(
            [distro?.label ?? AgentDistro.alpine.label, 'PRoot'].join(' · '),
            style: theme.textTheme.labelMedium?.copyWith(
              color: theme.colorScheme.onSurfaceVariant,
            ),
          ),
        ),
        const SizedBox(height: 8),
        DecoratedBox(
          decoration: BoxDecoration(
            color: theme.colorScheme.surfaceContainerHighest,
            borderRadius: BorderRadius.circular(12),
          ),
          child: Padding(
            padding: const EdgeInsets.all(12),
            child: SelectableText(
              command.map(_quote).join(' '),
              style: theme.textTheme.bodyMedium?.copyWith(
                fontFamily: 'monospace',
              ),
            ),
          ),
        ),
        const SizedBox(height: 8),
        Text(
          AppLocalizations.of(context).agentLinuxCommandLimits,
          style: theme.textTheme.bodySmall?.copyWith(
            color: theme.colorScheme.onSurfaceVariant,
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
