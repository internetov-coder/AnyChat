import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:yaml/yaml.dart';

const _maxBytes = 48 * 1024;
const _disabledKey = 'agent_disabled_skills';
final _skillName = RegExp(r'^[a-z0-9][a-z0-9_-]{0,62}$');

class AgentSkill {
  const AgentSkill({
    required this.name,
    required this.description,
    required this.triggers,
    required this.markdown,
    this.enabled = true,
    this.sourcePath,
  });

  static const template = '''
---
name: example
description: Describe when the agent should use this skill.
triggers: [example]
---

Write the Markdown instructions here.
''';

  final String name;
  final String description;
  final List<String> triggers;
  final String markdown;
  final bool enabled;
  final String? sourcePath;

  factory AgentSkill.parse(String markdown, {bool enabled = true}) {
    final source = markdown.replaceAll('\r\n', '\n').trim();
    if (utf8.encode(source).length > _maxBytes || !source.startsWith('---\n')) {
      throw const FormatException('Missing or oversized Markdown frontmatter.');
    }
    final end = source.indexOf('\n---\n', 4);
    if (end < 0) throw const FormatException('Missing closing frontmatter.');
    final Object? metadata;
    try {
      metadata = loadYaml(source.substring(4, end));
    } on YamlException {
      throw const FormatException('Invalid YAML frontmatter.');
    }
    if (metadata
        case {
          'name': final String name,
          'description': final String description,
        }
        when _skillName.hasMatch(name) &&
            description.trim().isNotEmpty &&
            description.length <= 256) {
      final triggers = switch (metadata['triggers']) {
        final List values => values.whereType<String>(),
        final String value => [value],
        _ => const <String>[],
      };
      return AgentSkill(
        name: name,
        description: description.trim(),
        triggers: triggers
            .map((value) => value.trim())
            .where((value) => value.isNotEmpty && value.length <= 80)
            .take(12)
            .toList(),
        markdown: source,
        enabled: enabled,
      );
    }
    throw const FormatException('A skill needs a name and description.');
  }
}

final _skillWords = RegExp(r'[\p{L}\p{N}_]+', unicode: true);

List<AgentSkill> matchingSkills(String prompt, Iterable<AgentSkill> skills) {
  String normalize(String text) => _skillWords
      .allMatches(text.toLowerCase())
      .map((match) => match.group(0)!)
      .join(' ');

  final words = ' ${normalize(prompt)} ';
  return skills
      .where((skill) {
        if (!skill.enabled) return false;
        return [skill.name, ...skill.triggers].any((phrase) {
          final normalized = normalize(phrase);
          return normalized.isNotEmpty && words.contains(' $normalized ');
        });
      })
      .take(2)
      .toList();
}

class AgentSkillStore {
  const AgentSkillStore();

  Future<Directory> _directory() async {
    const channel = MethodChannel('anychat/skills');
    final path = await channel.invokeMethod<String>('directory');
    if (path == null) {
      throw const FileSystemException('Skills directory unavailable');
    }
    return Directory(path).create(recursive: true);
  }

  Future<List<AgentSkill>> list() async {
    final directory = await _directory();
    final disabled =
        (await SharedPreferences.getInstance()).getStringList(_disabledKey) ??
        const [];
    final skills = <AgentSkill>[];
    final seen = <String>{};
    var scanned = 0;
    final files = <File>[];
    await for (final entity in directory.list(
      recursive: true,
      followLinks: false,
    )) {
      if (scanned++ >= 1000) break;
      if (entity is! File || !entity.path.toLowerCase().endsWith('.md')) {
        continue;
      }
      final relative = entity.path.substring(directory.path.length + 1);
      if (relative.split('/').any((part) => part.startsWith('.draft-'))) {
        continue;
      }
      files.add(entity);
    }
    files.sort((a, b) => a.path.compareTo(b.path));
    for (final file in files) {
      try {
        if (await file.length() > _maxBytes) continue;
        final parsed = AgentSkill.parse(await file.readAsString());
        if (!seen.add(parsed.name)) continue;
        skills.add(
          AgentSkill(
            name: parsed.name,
            description: parsed.description,
            triggers: parsed.triggers,
            markdown: parsed.markdown,
            enabled: !disabled.contains(parsed.name),
            sourcePath: file.path,
          ),
        );
      } on FormatException {
        continue;
      } on FileSystemException {
        continue;
      }
    }
    skills.sort((first, second) => first.name.compareTo(second.name));
    return skills;
  }

  Future<void> save(
    AgentSkill skill, {
    String? previousName,
    String? sourcePath,
  }) async {
    final directory = await _directory();
    if (!_skillName.hasMatch(skill.name) ||
        previousName != null && !_skillName.hasMatch(previousName)) {
      throw const FormatException('Invalid skill name.');
    }
    final existing = await list();
    if (previousName != skill.name &&
        existing.any((entry) => entry.name == skill.name)) {
      throw const FormatException('A skill with this name already exists.');
    }
    final old = previousName == null
        ? null
        : File(sourcePath ?? '${directory.path}/$previousName.md');
    if (old != null) {
      final root = await directory.resolveSymbolicLinks();
      final resolved = await old.resolveSymbolicLinks();
      if (!resolved.startsWith('$root/') ||
          await FileSystemEntity.type(old.path, followLinks: false) !=
              FileSystemEntityType.file ||
          AgentSkill.parse(await old.readAsString()).name != previousName) {
        throw const FormatException('Invalid skill source.');
      }
    }
    final target = old != null && previousName == skill.name
        ? old
        : File('${directory.path}/${skill.name}.md');
    if (previousName != skill.name &&
        await FileSystemEntity.type(target.path, followLinks: false) !=
            FileSystemEntityType.notFound) {
      throw const FormatException('A skill with this name already exists.');
    }
    final stage = await directory.createTemp('.draft-');
    try {
      final draft = File('${stage.path}/skill.md');
      await draft.writeAsString('${skill.markdown}\n', flush: true);
      await draft.rename(target.path);
      if (previousName != null && previousName != skill.name) {
        await old!.delete();
        await enable(previousName, true);
      }
      await enable(skill.name, skill.enabled);
    } finally {
      await stage.delete(recursive: true);
    }
  }

  Future<void> enable(String name, bool enabled) async {
    final prefs = await SharedPreferences.getInstance();
    final disabled = {...?prefs.getStringList(_disabledKey)};
    if (enabled) {
      disabled.remove(name);
    } else {
      disabled.add(name);
    }
    await prefs.setStringList(_disabledKey, disabled.toList());
  }
}

final agentSkillStoreProvider = Provider((ref) => const AgentSkillStore());
final agentSkillsProvider = FutureProvider<List<AgentSkill>>(
  (ref) => ref.watch(agentSkillStoreProvider).list(),
);
