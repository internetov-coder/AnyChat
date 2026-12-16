import 'dart:convert';
import 'dart:typed_data';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../app_providers.dart';
import '../../../core/storage/db.dart';
import '../../../l10n/app_localizations.dart';
import '../../settings/state/settings_controller.dart';
import '../data/chat_media.dart';
import '../state/project_state.dart';

class ProjectScreen extends ConsumerStatefulWidget {
  const ProjectScreen({super.key, this.project});

  final ChatProjectRow? project;

  @override
  ConsumerState<ProjectScreen> createState() => _ProjectScreenState();
}

class _ProjectScreenState extends ConsumerState<ProjectScreen> {
  late final _name = TextEditingController(text: widget.project?.name);
  late final _instructions = TextEditingController(
    text: widget.project?.instructions,
  );
  late int? _id = widget.project?.id;
  late String? _provider = widget.project?.providerId;
  late String? _model = widget.project?.modelId;
  bool _busy = false;

  @override
  void dispose() {
    _name.dispose();
    _instructions.dispose();
    super.dispose();
  }

  Future<void> _perform(Future<void> Function() operation) async {
    if (_busy) return;
    setState(() => _busy = true);
    try {
      await operation();
    } catch (_) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(AppLocalizations.of(context).projectOperationFailed),
          ),
        );
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _save() async {
    final name = _name.text.trim();
    if (name.isEmpty) return;
    final repository = ref.read(projectRepositoryProvider);
    final id = await repository.saveProject(
      id: _id,
      name: name,
      instructions: _instructions.text,
      providerId: _provider,
      modelId: _model,
    );
    if (!mounted) return;
    setState(() => _id = id);
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(content: Text(AppLocalizations.of(context).projectSaved)),
    );
  }

  Future<void> _addDocument(int id) async {
    final files = await FilePicker.pickFiles(type: FileType.any);
    if (files.isEmpty || !mounted) return;
    final file = files.first;
    final pdf = file.extension?.toLowerCase() == 'pdf';
    final limit = pdf ? 20 * 1024 * 1024 : 120 * 1024;
    final bytes = BytesBuilder(copy: false);
    await for (final chunk in file.readAsByteStream()) {
      if (!mounted) return;
      if (bytes.length + chunk.length > limit) throw const FormatException();
      bytes.add(chunk);
    }
    final data = bytes.takeBytes();
    final content = pdf
        ? (await ChatMedia.loadPdf(file.name, data)).documentText!
        : utf8.decode(data).trim();
    if (!mounted) return;
    if (content.isEmpty || content.contains('\u0000')) {
      throw const FormatException();
    }
    await ref
        .read(projectRepositoryProvider)
        .saveDocument(id, file.name, content);
  }

  Future<void> _delete(int id) async {
    final l10n = AppLocalizations.of(context);
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialog) => AlertDialog(
        title: Text(l10n.projectDelete),
        content: Text(l10n.projectDeleteHint),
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
    if (confirmed != true || !mounted) return;
    await ref.read(projectRepositoryProvider).deleteProject(id);
    if (mounted) Navigator.pop(context);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final theme = Theme.of(context);
    final id = _id;
    final settings = ref.watch(settingsControllerProvider).value;
    final selectedModel = settings?.selectedModelId;
    final selectedProvider = settings?.selectedProviderId ?? '';
    final documents = id == null
        ? null
        : ref.watch(projectDocumentsProvider(id));
    return Scaffold(
      appBar: AppBar(
        title: Text(id == null ? l10n.projectNew : l10n.projectSettings),
        actions: [
          if (id != null)
            IconButton(
              tooltip: l10n.projectDelete,
              onPressed: _busy ? null : () => _perform(() => _delete(id)),
              icon: const Icon(Icons.delete_outline_rounded),
            ),
        ],
      ),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(16, 4, 16, 24),
        children: [
          TextField(
            controller: _name,
            maxLength: 80,
            decoration: InputDecoration(labelText: l10n.projectName),
          ),
          const SizedBox(height: 10),
          TextField(
            controller: _instructions,
            minLines: 3,
            maxLines: 6,
            maxLength: 8000,
            decoration: InputDecoration(labelText: l10n.projectInstructions),
          ),
          const SizedBox(height: 8),
          Card(
            child: SwitchListTile(
              secondary: const Icon(Icons.model_training_rounded),
              title: Text(l10n.projectPinModel),
              subtitle: Text(_model ?? selectedModel ?? l10n.modelsTitle),
              value: _model != null,
              onChanged: _busy
                  ? null
                  : (pin) {
                      if (pin &&
                          (selectedModel == null || selectedProvider.isEmpty)) {
                        return;
                      }
                      setState(() {
                        _provider = pin ? selectedProvider : null;
                        _model = pin ? selectedModel : null;
                      });
                    },
            ),
          ),
          const SizedBox(height: 12),
          FilledButton(
            onPressed: _busy ? null : () => _perform(_save),
            child: Text(l10n.save),
          ),
          if (id != null) ...[
            const SizedBox(height: 20),
            Text(l10n.projectDocuments, style: theme.textTheme.titleMedium),
            const SizedBox(height: 8),
            for (final document
                in documents?.value ?? const <ProjectDocumentRow>[])
              Card(
                child: ListTile(
                  leading: const Icon(Icons.description_outlined),
                  title: Text(
                    document.name,
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                  ),
                  onTap: () => showDialog<void>(
                    context: context,
                    builder: (dialog) => AlertDialog(
                      scrollable: true,
                      title: Text(document.name),
                      content: SelectableText(document.content),
                      actions: [
                        TextButton(
                          onPressed: () => Navigator.pop(dialog),
                          child: Text(l10n.cancel),
                        ),
                      ],
                    ),
                  ),
                  trailing: IconButton(
                    tooltip: l10n.delete,
                    onPressed: _busy
                        ? null
                        : () => _perform(
                            () => ref
                                .read(projectRepositoryProvider)
                                .deleteDocument(id, document.id),
                          ),
                    icon: const Icon(Icons.close_rounded),
                  ),
                ),
              ),
            OutlinedButton.icon(
              onPressed: _busy ? null : () => _perform(() => _addDocument(id)),
              icon: const Icon(Icons.attach_file_rounded),
              label: Text(l10n.projectAddDocument),
            ),
          ],
          if (_busy) const LinearProgressIndicator(minHeight: 2),
        ],
      ),
    );
  }
}
