import 'dart:convert';

import 'package:anychat/core/storage/db.dart';
import 'package:anychat/features/chat/data/chat_backup.dart';
import 'package:anychat/features/chat/data/chat_media.dart';
import 'package:anychat/features/chat/data/chat_repository.dart';
import 'package:anychat/features/chat/data/message_repository.dart';
import 'package:anychat/features/chat/data/project_repository.dart';
import 'package:anychat/features/chat/domain/answer_variants.dart';
import 'package:anychat/features/chat/domain/models.dart' as domain;
import 'package:flutter_test/flutter_test.dart';

import 'dart:typed_data';

void main() {
  test(
    'history uses user sends, and search opens at the older matching turn',
    () async {
      final db = AppDatabase.memory();
      addTearDown(db.close);
      final chats = ChatRepository(db);
      final messages = MessageRepository(db);
      final first = await chats.createChat(title: 'First chat');
      final second = await chats.createChat(title: 'Second chat');
      await messages.insertMessage(
        chatId: second.chatId,
        branchId: second.branchId,
        role: 'user',
      );
      final hit = await messages.insertMessage(
        chatId: first.chatId,
        branchId: first.branchId,
        role: 'user',
        content: 'Складний запит про вкладення',
      );
      await messages.insertMessage(
        chatId: second.chatId,
        branchId: second.branchId,
        role: 'assistant',
      );
      await chats.renameChat(second.chatId, 'Renamed');
      expect((await chats.watchChats().first).map((c) => c.id), [
        first.chatId,
        second.chatId,
      ]);
      final results = await chats.search('вкладення');
      expect(results.single.messageId, hit);
      for (var i = 0; i < 40; i++) {
        await messages.insertMessage(
          chatId: first.chatId,
          branchId: first.branchId,
          role: 'assistant',
          content: 'newer reply $i',
        );
      }
      final anchored = await messages
          .watchTranscript(first.branchId, throughId: hit)
          .first;
      expect(anchored.messages.map((row) => row.id), [hit]);
      expect((await chats.search('nonexistent')).isEmpty, isTrue);
    },
  );

  test(
    'backup restores projects, branch links and the original attachment',
    () async {
      final source = AppDatabase.memory();
      final target = AppDatabase.memory();
      addTearDown(source.close);
      addTearDown(target.close);
      final chats = ChatRepository(source);
      final projects = ProjectRepository(source);
      final messages = MessageRepository(source);
      final project = await projects.saveProject(
        name: 'Project',
        instructions: 'Keep it short.',
      );
      await projects.saveDocument(
        project,
        'reference.txt',
        'Some reference text.',
      );
      final opaque = await ChatMedia.prepareProjectFile(
        'payload.bin',
        Uint8List.fromList([0, 255, 19]),
      );
      expect(opaque.text, isEmpty);
      await projects.saveDocument(
        project,
        opaque.file.name,
        opaque.text,
        file: opaque.file,
      );
      final image = await ChatMedia.prepareProjectFile(
        'sample.png',
        Uint8List.fromList([137, 80, 78, 71]),
      );
      await projects.saveDocument(
        project,
        image.file.name,
        image.text,
        file: image.file,
      );
      final chat = await chats.createChat(title: 'Portable chat');
      await chats.moveToProject(chat.chatId, project);
      final file = domain.ChatAttachment.fromBytes(
        name: 'notes.txt',
        mimeType: 'text/plain',
        bytes: utf8.encode('file bytes'),
      );
      final prompt = await messages.insertMessage(
        chatId: chat.chatId,
        branchId: chat.branchId,
        role: 'user',
        content: 'Original prompt',
        attachments: domain.Message.encodeAttachments([file]),
      );
      await messages.insertMessage(
        chatId: chat.chatId,
        branchId: chat.branchId,
        role: 'assistant',
        content: 'Existing reply',
      );
      final editedBranch = await chats.forkBranchBefore(
        chatId: chat.chatId,
        sourceBranchId: chat.branchId,
        messageId: prompt,
        name: 'v2',
        replacementText: 'Edited prompt',
      );
      final existingTarget = await ChatRepository(target)
          .createChat(title: 'Keep this');
      final bytes = await ChatBackup(source).export();
      expect(await ChatBackup(target).restore(Stream.value(bytes)), 1);

      final restoredChats = ChatRepository(target);
      final all = await restoredChats.watchChats().first;
      expect(
        all.map((item) => item.title),
        containsAll(['Keep this', 'Portable chat']),
      );
      final restored = all.singleWhere(
        (item) => item.id != existingTarget.chatId,
      );
      final restoredMessages = MessageRepository(target);
      final restoredBranches = await restoredChats.getBranches(restored.id);
      expect(restored.activeBranchId, isNot(editedBranch));
      expect(
        await ProjectRepository(target).getReferenceText(restored.projectId!),
        contains('Some reference text.'),
      );
      final restoredProjects = ProjectRepository(target);
      final docs = await restoredProjects
          .watchDocuments(restored.projectId!)
          .first;
      final stored = docs
          .singleWhere((doc) => doc.name == opaque.file.name)
          .file!;
      expect(stored.data, isEmpty);
      expect(
        await restoredMessages.attachmentData(stored.blobRef!),
        opaque.file.data,
      );
      expect(
        await restoredProjects.getMediaAttachments(
          restored.projectId!,
          (_) => false,
        ),
        isEmpty,
      );
      final compatible = await restoredProjects.getMediaAttachments(
        restored.projectId!,
        (file) => file.isImage,
      );
      expect(compatible.single.data, image.file.data);
      final original = await restoredMessages.messagesInBranch(
        restoredBranches.first.id,
      );
      final modified = await restoredMessages.messagesInBranch(
        restored.activeBranchId!,
      );
      expect(original.map((m) => m.content), [
        'Original prompt',
        'Existing reply',
      ]);
      expect(modified.single.content, 'Edited prompt');
      expect(modified.single.attachments.single.data, file.data);
      expect(await target.select(target.attachmentBlobs).get(), hasLength(3));
      expect(restoredBranches.last.forkedFromMessageId, original.first.id);
      final alternatives = answerVariantTargets(
        branches: restoredBranches,
        messages: await restoredMessages.watchMessageIndex(restored.id).first,
        activeBranchId: restored.activeBranchId,
      );
      expect(
        alternatives[modified.single.id]?[restoredBranches.first.id],
        original.first.id,
      );
    },
  );

  test('invalid backup does not alter existing history', () async {
    final db = AppDatabase.memory();
    addTearDown(db.close);
    final chats = ChatRepository(db);
    await chats.createChat(title: 'Keep this');
    await expectLater(
      ChatBackup(db).restore(Stream.value([1, 2, 3])),
      throwsA(anything),
    );
    expect((await chats.watchChats().first).single.title, 'Keep this');
  });
}
