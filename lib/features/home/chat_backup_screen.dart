import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../app_providers.dart';
import '../../l10n/app_localizations.dart';
import '../chat/data/chat_backup.dart';
import '../chat/state/chat_session.dart';

class ChatBackupScreen extends ConsumerStatefulWidget {
  const ChatBackupScreen({super.key});

  @override
  ConsumerState<ChatBackupScreen> createState() => _ChatBackupScreenState();
}

class _ChatBackupScreenState extends ConsumerState<ChatBackupScreen> {
  bool _busy = false;

  Future<void> _run(bool restore) async {
    if (_busy) return;
    setState(() => _busy = true);
    final l10n = AppLocalizations.of(context);
    final backup = ChatBackup(ref.read(databaseProvider));
    String? notice;
    try {
      if (restore) {
        final files = await FilePicker.pickFiles(
          type: FileType.any,
          dialogTitle: l10n.backupImport,
        );
        if (files.isEmpty || !mounted) return;
        final count = await backup.restore(files.first.readAsByteStream());
        notice = l10n.backupRestored(count);
      } else {
        final data = await backup.export();
        if (!mounted) return;
        final date = DateTime.now().toIso8601String().split('T').first;
        final saved = await FilePicker.saveFile(
          dialogTitle: l10n.backupExport,
          fileName: 'AnyChat-$date.anychat.gz',
          mimeType: 'application/gzip',
          bytes: data,
        );
        if (saved != null) notice = l10n.backupSaved;
      }
    } catch (_) {
      notice = restore ? l10n.backupImportFailed : l10n.backupExportFailed;
    } finally {
      if (mounted) {
        setState(() => _busy = false);
        if (notice != null) {
          ScaffoldMessenger.of(context)
              .showSnackBar(SnackBar(content: Text(notice)));
        }
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final streaming = ref.watch(
      chatSessionProvider.select((state) => state.isStreaming || state.busy),
    );
    return Scaffold(
      appBar: AppBar(title: Text(l10n.backupTitle)),
      body: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(12, 4, 12, 12),
            child: Text(l10n.backupHint),
          ),
          Card(
            child: ListTile(
              leading: const Icon(Icons.file_download_outlined),
              title: Text(l10n.backupExport),
              onTap: _busy || streaming ? null : () => _run(false),
            ),
          ),
          Card(
            child: ListTile(
              leading: const Icon(Icons.file_upload_outlined),
              title: Text(l10n.backupImport),
              onTap: _busy || streaming ? null : () => _run(true),
            ),
          ),
          if (_busy) const LinearProgressIndicator(minHeight: 2),
        ],
      ),
    );
  }
}
