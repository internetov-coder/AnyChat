import 'dart:io';

import 'package:anychat/features/agent/skills/agent_skills.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('loads Markdown skills from nested folders', () async {
    final directory = Directory.systemTemp.createTempSync('anychat-skills-');
    addTearDown(() => directory.delete(recursive: true));
    SharedPreferences.setMockInitialValues({});
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(
      const MethodChannel('anychat/skills'),
      (call) async => directory.path,
    );
    addTearDown(
      () => messenger.setMockMethodCallHandler(
        const MethodChannel('anychat/skills'),
        null,
      ),
    );
    final nested = Directory('${directory.path}/pack')..createSync();
    File('${nested.path}/SKILL.md').writeAsStringSync('''
---
name: nested-skill
description: Loaded from a nested skill folder.
triggers: [nested]
---

Use the nested instructions.
''');

    File('${directory.path}/bad.md').writeAsBytesSync([0xff, 0xfe, 0xfd]);
    final skills = await const AgentSkillStore().list();
    expect(skills.single.name, 'nested-skill');
    expect(skills.single.description, 'Loaded from a nested skill folder.');
    expect(skills.single.triggers, ['nested']);

    final store = const AgentSkillStore();
    await expectLater(
      store.save(AgentSkill.parse(skills.single.markdown)),
      throwsFormatException,
    );
    final renamed = AgentSkill.parse(
      skills.single.markdown.replaceFirst(
        'name: nested-skill',
        'name: renamed',
      ),
      enabled: false,
    );
    await store.save(
      renamed,
      previousName: skills.single.name,
      sourcePath: skills.single.sourcePath,
    );
    expect((await store.list()).single.name, 'renamed');
    expect((await store.list()).single.enabled, isFalse);
    expect(File('${nested.path}/SKILL.md').existsSync(), isFalse);
  });
}
