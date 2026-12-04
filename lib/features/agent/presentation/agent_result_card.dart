import 'package:flutter/material.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../../l10n/app_localizations.dart';
import '../domain/agent_models.dart';
import '../domain/agent_result.dart';

class AgentResultCard extends StatelessWidget {
  const AgentResultCard({super.key, required this.result});

  final AgentResult result;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final colors = Theme.of(context).colorScheme;
    final search = result.call.tool == AgentTool.webSearch;
    final title = switch (result.call.tool) {
      AgentTool.listFiles => l10n.agentListFiles,
      AgentTool.readFile => l10n.agentReadFile,
      AgentTool.writeFile => l10n.agentWriteFile,
      AgentTool.deleteFile => l10n.agentDeleteFile,
      AgentTool.installPackage => l10n.agentInstallPackage,
      AgentTool.webSearch => l10n.agentWebSearch,
      AgentTool.runShell => l10n.agentLinuxCheck,
      AgentTool.loadSkill => l10n.agentSkills,
      AgentTool.mcpCall => l10n.agentMcp,
    };
    final status = switch (result.outcome) {
      AgentOutcome.success =>
        search && result.hits.isEmpty ? l10n.agentNoResults : null,
      AgentOutcome.declined => l10n.agentDeclined,
      AgentOutcome.failed => l10n.agentOperationFailed,
      AgentOutcome.needsWorkspace => l10n.agentNoWorkspace,
      AgentOutcome.needsEnvironment => l10n.agentProbeRequired,
      AgentOutcome.needsSearchKey => l10n.agentSearchKeyHint,
    };
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 4),
      child: Card(
        margin: EdgeInsets.zero,
        color: colors.surfaceContainerHigh,
        clipBehavior: Clip.antiAlias,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            ListTile(
              leading: Icon(
                search
                    ? Icons.travel_explore_rounded
                    : Icons.smart_toy_outlined,
                color: colors.primary,
              ),
              title: Text(title),
              subtitle: SelectableText(
                result.call.argument.isEmpty ? '/' : result.call.argument,
              ),
            ),
            if (status != null)
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 0, 16, 12),
                child: Text(
                  status,
                  style: Theme.of(context).textTheme.bodySmall,
                ),
              ),
            if (result.data case {
              'exitCode': final int exitCode,
              'stdout': final String stdout,
              'stderr': final String stderr,
            })
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 0, 16, 12),
                child: SelectableText(
                  [
                    l10n.agentExitCode(exitCode),
                    if (stdout.trim().isNotEmpty) stdout.trimRight(),
                    if (stderr.trim().isNotEmpty) stderr.trimRight(),
                  ].join('\n'),
                  style: Theme.of(context).textTheme.bodySmall
                      ?.copyWith(fontFamily: 'monospace'),
                ),
              ),
            if (result.hits.isNotEmpty) const Divider(height: 1),
            for (final hit in result.hits)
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
                  } catch (_) {
                    // Show the same feedback when Android has no handler.
                  }
                  if (!opened && context.mounted) {
                    ScaffoldMessenger.of(context).showSnackBar(
                      SnackBar(content: Text(l10n.agentOperationFailed)),
                    );
                  }
                },
              ),
          ],
        ),
      ),
    );
  }
}
