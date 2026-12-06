import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/theme/segmented_surface.dart';
import '../../../core/widgets/screen_notice.dart';
import '../../../core/widgets/text_entry_dialog.dart';
import '../../../l10n/app_localizations.dart';
import 'mcp_client.dart';
import 'mcp_state.dart';

class McpScreen extends ConsumerStatefulWidget {
  const McpScreen({super.key});

  @override
  ConsumerState<McpScreen> createState() => _McpScreenState();
}

class _McpScreenState extends ConsumerState<McpScreen> {
  bool _busy = false;
  AppLocalizations get _l10n => AppLocalizations.of(context);

  Future<void> _update(Future<void> Function() operation) async {
    if (_busy) return;
    setState(() => _busy = true);
    try {
      await operation();
      if (mounted) ref.invalidate(mcpServersProvider);
    } on Exception {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(_l10n.agentOperationFailed)));
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _edit([McpServer? server]) async {
    final draft = server == null
        ? McpServer.template
        : const JsonEncoder.withIndent('  ').convert(server.toJson());
    final parsed = await showDialog<McpServer>(
      context: context,
      builder: (dialog) => _McpEditorDialog(
        title: _l10n.agentMcpConfig,
        draft: draft,
      ),
    );
    if (parsed == null || !mounted) return;
    await _update(() async {
      await saveMcpServer(parsed, previousName: server?.name);
      if (mounted && server != null) {
        ref.read(mcpCheckStatusProvider.notifier).clear(server.name);
      }
    });
  }

  Future<void> _showTools(McpServer server) => _update(() async {
    final l10n = _l10n;
    final status = ref.read(mcpCheckStatusProvider.notifier);
    status.set(server.name, McpCheckStatus.checking);
    final List<McpTool> tools;
    try {
      tools = await ref.read(mcpClientProvider).list(server);
    } on Exception {
      status.set(server.name, McpCheckStatus.failed);
      rethrow;
    }
    status.set(server.name, McpCheckStatus.reachable);
    if (!mounted) return;
    await showModalBottomSheet<void>(
      context: context,
      useSafeArea: true,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (context) => SafeArea(
        top: false,
        child: ListView(
          shrinkWrap: true,
          padding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
          children: [
            Text(
              l10n.agentMcpTools,
              style: Theme.of(context).textTheme.titleLarge,
            ),
            if (tools.isEmpty) ListTile(title: Text(l10n.agentMcpNoTools)),
            for (final tool in tools)
              ListTile(
                title: Text(tool.name),
                subtitle: Text(tool.description),
              ),
          ],
        ),
      ),
    );
  });

  Future<void> _remove(McpServer server) async {
    final l10n = _l10n;
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialog) => AlertDialog(
        title: Text(l10n.delete),
        content: Text(server.name),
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
    );
    if (confirmed == true && mounted) {
      await _update(() async {
        await removeMcpServer(server.name);
        if (mounted) {
          ref.read(mcpCheckStatusProvider.notifier).clear(server.name);
        }
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = _l10n;
    final servers = ref.watch(mcpServersProvider);
    final statuses = ref.watch(mcpCheckStatusProvider);
    return Scaffold(
      appBar: AppBar(title: Text(l10n.agentMcp)),
      body: SafeArea(
        top: false,
        child: ListView(
          padding: const EdgeInsets.all(12),
          children: [
            Align(
              alignment: AlignmentDirectional.centerStart,
              child: FilledButton.icon(
                onPressed: _busy || servers.isLoading ? null : () => _edit(),
                icon: const Icon(Icons.add_rounded),
                label: Text(l10n.agentMcpAdd),
              ),
            ),
            const SizedBox(height: 12),
            ...servers.when(
              loading: () => [const LinearProgressIndicator()],
              error: (_, _) => [
                ScreenNotice(
                  icon: Icons.error_outline_rounded,
                  message: l10n.agentOperationFailed,
                  isError: true,
                ),
              ],
              data: (entries) => [
                if (entries.isEmpty)
                  ScreenNotice(
                    icon: Icons.cable_rounded,
                    message: l10n.agentMcpEmpty,
                  ),
                for (final (index, server) in entries.indexed)
                  SegmentedSurface(
                    first: index == 0,
                    last: index == entries.length - 1,
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        SwitchListTile(
                          value: server.enabled,
                          onChanged: _busy
                              ? null
                              : (enabled) => _update(() async {
                                  final updated = McpServer.parse(
                                    jsonEncode({
                                      ...server.toJson(),
                                      'enabled': enabled,
                                    }),
                                  );
                                  await saveMcpServer(
                                    updated,
                                    previousName: server.name,
                                  );
                                  if (mounted) {
                                    ref
                                        .read(mcpCheckStatusProvider.notifier)
                                        .clear(server.name);
                                  }
                                }),
                          title: Text(server.name),
                          subtitle: Text(
                            [
                              server.url.host,
                              if (server.description.isNotEmpty)
                                server.description,
                              if (statuses[server.name] case final status?)
                                switch (status) {
                                  McpCheckStatus.checking => l10n.loading,
                                  McpCheckStatus.reachable =>
                                    l10n.agentMcpConnected,
                                  McpCheckStatus.failed =>
                                    l10n.agentOperationFailed,
                                },
                            ].join('\n'),
                          ),
                        ),
                        Padding(
                          padding: const EdgeInsets.symmetric(horizontal: 12),
                          child: Wrap(
                            spacing: 4,
                            children: [
                              TextButton(
                                onPressed: _busy
                                    ? null
                                    : () => _showTools(server),
                                child: Text(l10n.agentMcpTools),
                              ),
                              TextButton(
                                onPressed: _busy ? null : () => _edit(server),
                                child: Text(l10n.editMessage),
                              ),
                              IconButton(
                                onPressed: _busy ? null : () => _remove(server),
                                tooltip: l10n.delete,
                                icon: const Icon(Icons.delete_outline_rounded),
                              ),
                            ],
                          ),
                        ),
                      ],
                    ),
                  ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _McpEditorDialog extends StatefulWidget {
  const _McpEditorDialog({required this.title, required this.draft});

  final String title;
  final String draft;

  @override
  State<_McpEditorDialog> createState() => _McpEditorDialogState();
}

class _McpEditorDialogState extends State<_McpEditorDialog> {
  late final _controller = TextEditingController(text: widget.draft);
  String? _error;

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  void _save() {
    try {
      final parsed = McpServer.parse(_controller.text);
      Navigator.pop(context, parsed);
    } on FormatException {
      setState(() {
        _error = AppLocalizations.of(context).agentInvalidMcp;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    return AlertDialog(
      scrollable: true,
      title: Text(widget.title),
      content: TextField(
        controller: _controller,
        maxLines: 12,
        minLines: 5,
        autocorrect: false,
        style: const TextStyle(fontFamily: 'monospace'),
        decoration: InputDecoration(
          labelText: 'JSON / Markdown',
          errorText: _error,
          errorMaxLines: 3,
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.pop(context),
          child: Text(l10n.cancel),
        ),
        FilledButton(onPressed: _save, child: Text(l10n.save)),
      ],
    );
  }
}
