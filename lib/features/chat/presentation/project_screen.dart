import 'dart:convert';
import 'dart:typed_data';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/foundation.dart' show compute;
import 'package:flutter/material.dart';

import '../../../core/widgets/expressive_loader.dart';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../app_providers.dart';
import '../../../core/storage/db.dart';
import '../../../l10n/app_localizations.dart';
import '../../settings/state/settings_controller.dart';
import '../data/chat_media.dart';
import '../data/project_repository.dart';
import '../state/project_state.dart';
import 'widgets/attachment_view.dart';
import 'widgets/pdf_preview.dart';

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
    if (!mounted) return;
    final repository = ref.read(projectRepositoryProvider);
    var tooLarge = false;
    for (final file in files) {
      final buffer = BytesBuilder(copy: false);
      var exceedsLimit = false;
      await for (final chunk in file.readAsByteStream()) {
        if (!mounted) return;
        if (buffer.length + chunk.length > ProjectRepository.maxFileBytes) {
          exceedsLimit = true;
          break;
        }
        buffer.add(chunk);
      }
      if (exceedsLimit) {
        tooLarge = true;
        continue;
      }
      final prepared = await ChatMedia.prepareProjectFile(
        file.name,
        buffer.takeBytes(),
      );
      if (!mounted) return;
      await repository.saveDocument(
        id,
        file.name,
        prepared.text,
        file: prepared.file,
      );
    }
    if (tooLarge && mounted) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(AppLocalizations.of(context).attachmentTooBig)),
      );
    }
  }

  Future<void> _saveFile(ProjectDocumentRow document) async {
    final stored = document.file;
    final hash = stored?.blobRef;
    final data = hash == null
        ? null
        : await ref.read(messageRepositoryProvider).attachmentData(hash);
    if (hash != null && data == null) throw StateError('Missing attachment');
    final bytes = data == null
        ? utf8.encode(document.content)
        : await compute(base64Decode, data);
    if (!mounted) return;
    await FilePicker.saveFile(
      dialogTitle: AppLocalizations.of(context).projectSaveFile,
      fileName: document.name,
      mimeType: stored?.mimeType ?? 'text/plain',
      bytes: bytes,
    );
  }

  Future<void> _openDocument(ProjectDocumentRow document) async {
    final file = document.file;
    final hash = file?.blobRef;
    final repository = ref.read(messageRepositoryProvider);
    if (file?.isPdf == true && hash != null) {
      await showPdfPreview(
        context,
        name: document.name,
        load: () => repository.attachmentData(hash),
      );
      return;
    }
    if (file?.isImage == true && hash != null) {
      final preview = repository
          .attachmentData(hash)
          .then(
            (data) async => data == null ? null : compute(base64Decode, data),
          );
      await showDialog<void>(
        context: context,
        builder: (dialog) => AlertDialog(
          title: Text(document.name),
          content: SizedBox(
            width: 440,
            height: 320,
            child: FutureBuilder<Uint8List?>(
              future: preview,
              builder: (_, snapshot) {
                final bytes = snapshot.data;
                final unavailable = Text(
                  AppLocalizations.of(dialog).projectFileStored,
                );
                if (bytes == null) {
                  return Center(
                    child: snapshot.connectionState == ConnectionState.done
                        ? unavailable
                        : const ExpressiveLoader(),
                  );
                }
                return InteractiveViewer(
                  child: Center(
                    child: Image.memory(
                      bytes,
                      cacheWidth: 1080,
                      errorBuilder: (_, _, _) => unavailable,
                    ),
                  ),
                );
              },
            ),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(dialog),
              child: Text(AppLocalizations.of(dialog).cancel),
            ),
          ],
        ),
      );
      return;
    }
    if (document.content.isEmpty) {
      await _perform(() => _saveFile(document));
      return;
    }
    await showDialog<void>(
      context: context,
      builder: (dialog) => AlertDialog(
        scrollable: true,
        title: Text(document.name),
        content: SelectableText(document.content),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(dialog),
            child: Text(AppLocalizations.of(dialog).cancel),
          ),
        ],
      ),
    );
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
    if (mounted) {
      if (ref.read(draftProjectProvider) == id) {
        ref.read(draftProjectProvider.notifier).select(null);
      }
      if (ref.read(historyProjectProvider) == id) {
        ref.read(historyProjectProvider.notifier).select(null);
      }
      Navigator.pop(context);
    }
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
              onChanged:
                  _busy ||
                      (_model == null &&
                          (selectedModel == null || selectedProvider.isEmpty))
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
            Padding(
              padding: const EdgeInsets.only(top: 4),
              child: Text(
                l10n.projectFilesHint,
                style: theme.textTheme.bodySmall,
              ),
            ),
            const SizedBox(height: 8),
            for (final document
                in documents?.value ?? const <ProjectDocumentRow>[])
              _documentTile(document, l10n),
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

  Widget _documentTile(ProjectDocumentRow document, AppLocalizations l10n) {
    final file = document.file;
    final media =
        file != null && (file.isImage || file.isAudio || file.isVideo);
    final subtitle = document.content.trim().isNotEmpty
        ? l10n.projectFileReference
        : media
        ? l10n.projectFileMedia
        : l10n.projectFileStored;
    return Card(
      child: ListTile(
        leading: Icon(
          file == null ? Icons.description_outlined : iconForAttachment(file),
        ),
        title: Text(
          document.name,
          maxLines: 2,
          overflow: TextOverflow.ellipsis,
        ),
        subtitle: Text(subtitle),
        onTap: _busy ? null : () => _openDocument(document),
        trailing: PopupMenuButton<bool>(
          enabled: !_busy,
          icon: const Icon(Icons.more_horiz_rounded),
          onSelected: (save) => _perform(
            () => save
                ? _saveFile(document)
                : ref
                      .read(projectRepositoryProvider)
                      .deleteDocument(document.projectId, document.id),
          ),
          itemBuilder: (_) => [
            PopupMenuItem(value: true, child: Text(l10n.projectSaveFile)),
            PopupMenuItem(value: false, child: Text(l10n.delete)),
          ],
        ),
      ),
    );
  }
}
