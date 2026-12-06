import 'dart:convert';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/theme/segmented_surface.dart';
import '../../../core/widgets/screen_notice.dart';
import '../../../l10n/app_localizations.dart';
import 'agent_skills.dart';

class AgentSkillsScreen extends ConsumerStatefulWidget {
  const AgentSkillsScreen({super.key});

  @override
  ConsumerState<AgentSkillsScreen> createState() => _AgentSkillsScreenState();
}

class _AgentSkillsScreenState extends ConsumerState<AgentSkillsScreen> {
  bool _busy = false;

  Future<void> _update(Future<void> Function() action) async {
    if (_busy) return;
    setState(() => _busy = true);
    try {
      await action();
      if (mounted) ref.invalidate(agentSkillsProvider);
    } on Exception {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(AppLocalizations.of(context).agentOperationFailed),
          ),
        );
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _edit({AgentSkill? existing, String? imported}) async {
    await Navigator.of(context).push<void>(
      MaterialPageRoute(
        builder: (_) => _SkillEditor(
          existing: existing,
          markdown: imported ?? existing?.markdown ?? AgentSkill.template,
        ),
      ),
    );
  }

  Future<void> _import() => _update(() async {
    final files = await FilePicker.pickFiles(type: FileType.any);
    if (files.isEmpty || !mounted) return;
    final file = files.single;
    final size = await file.length();
    if (file.extension?.toLowerCase() != 'md' ||
        size != null && size > 48 * 1024) {
      throw const FormatException('Expected a Markdown file up to 48 KiB.');
    }
    final bytes = <int>[];
    await for (final chunk in file.readAsByteStream()) {
      if (bytes.length + chunk.length > 48 * 1024) {
        throw const FormatException('Markdown file is too large.');
      }
      bytes.addAll(chunk);
    }
    final markdown = utf8.decode(bytes);
    if (mounted) await _edit(imported: markdown);
  });

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final skills = ref.watch(agentSkillsProvider);
    return Scaffold(
      appBar: AppBar(title: Text(l10n.agentSkills)),
      body: SafeArea(
        top: false,
        child: ListView(
          padding: const EdgeInsets.all(12),
          children: [
            Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                FilledButton.icon(
                  onPressed: _busy ? null : () => _edit(),
                  icon: const Icon(Icons.add_rounded),
                  label: Text(l10n.agentNewSkill),
                ),
                OutlinedButton.icon(
                  onPressed: _busy ? null : _import,
                  icon: const Icon(Icons.file_open_outlined),
                  label: Text(l10n.agentImportSkill),
                ),
              ],
            ),
            const SizedBox(height: 12),
            ...skills.when(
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
                    icon: Icons.auto_awesome_outlined,
                    message: l10n.agentNoSkills,
                  ),
                for (final (index, skill) in entries.indexed)
                  SegmentedSurface(
                    first: index == 0,
                    last: index == entries.length - 1,
                    child: ListTile(
                      title: Text(skill.name),
                      subtitle: Text(skill.description),
                      onTap: _busy ? null : () => _edit(existing: skill),
                      trailing: Switch(
                        value: skill.enabled,
                        onChanged: _busy
                            ? null
                            : (enabled) => _update(
                                () => ref
                                    .read(agentSkillStoreProvider)
                                    .enable(skill.name, enabled),
                              ),
                      ),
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

class _SkillEditor extends ConsumerStatefulWidget {
  const _SkillEditor({required this.existing, required this.markdown});

  final AgentSkill? existing;
  final String markdown;

  @override
  ConsumerState<_SkillEditor> createState() => _SkillEditorState();
}

class _SkillEditorState extends ConsumerState<_SkillEditor> {
  late final _controller = TextEditingController(text: widget.markdown);
  bool _saving = false;
  bool _invalid = false;

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  Future<void> _save() async {
    final l10n = AppLocalizations.of(context);
    setState(() {
      _saving = true;
      _invalid = false;
    });
    try {
      final skill = AgentSkill.parse(
        _controller.text,
        enabled: widget.existing?.enabled ?? true,
      );
      await ref
          .read(agentSkillStoreProvider)
          .save(
            skill,
            previousName: widget.existing?.name,
            sourcePath: widget.existing?.sourcePath,
          );
      if (!mounted) return;
      ref.invalidate(agentSkillsProvider);
      Navigator.pop(context);
    } on FormatException {
      if (mounted) setState(() => _invalid = true);
    } on Exception {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(l10n.agentOperationFailed)));
      }
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    return Scaffold(
      appBar: AppBar(title: Text(widget.existing?.name ?? l10n.agentNewSkill)),
      body: SafeArea(
        top: false,
        child: Padding(
          padding: const EdgeInsets.all(12),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Expanded(
                child: TextField(
                  controller: _controller,
                  enabled: !_saving,
                  expands: true,
                  minLines: null,
                  maxLines: null,
                  textAlignVertical: TextAlignVertical.top,
                  style: const TextStyle(fontFamily: 'monospace'),
                  autocorrect: false,
                  decoration: InputDecoration(
                    labelText: 'Markdown',
                    alignLabelWithHint: true,
                    errorText: _invalid ? l10n.agentInvalidSkill : null,
                  ),
                ),
              ),
              const SizedBox(height: 12),
              FilledButton(
                onPressed: _saving ? null : _save,
                child: Text(l10n.save),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
