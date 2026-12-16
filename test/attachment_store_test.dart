import 'dart:convert';

import 'package:anychat/core/storage/db.dart';
import 'package:anychat/features/chat/data/chat_repository.dart';
import 'package:anychat/features/chat/data/message_repository.dart';
import 'package:anychat/features/chat/domain/models.dart' as dm;
import 'package:drift/drift.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test(
    'stores attachment payloads once and resolves them per branch',
    () async {
      final db = AppDatabase.memory();
      addTearDown(db.close);
      final chats = ChatRepository(db);
      final messages = MessageRepository(db);
      final chat = await chats.createChat(title: 'Attach');
      final payload = base64Encode(utf8.encode('same bytes'));
      final attachment = dm.ChatAttachment(
        name: 'note.txt',
        mimeType: 'text/plain',
        data: payload,
      );
      await messages.insertMessage(
        chatId: chat.chatId,
        branchId: chat.branchId,
        role: 'user',
        content: 'look',
        attachments: dm.Message.encodeAttachments([attachment]),
      );
      final reply = await messages.insertMessage(
        chatId: chat.chatId,
        branchId: chat.branchId,
        role: 'assistant',
        content: 'ok',
      );
      final variant = await chats.forkBranchFrom(
        chatId: chat.chatId,
        sourceBranchId: chat.branchId,
        messageId: reply,
        name: 'v2',
      );
      await messages.insertMessage(
        chatId: chat.chatId,
        branchId: variant,
        role: 'user',
        content: 'again',
        attachments: dm.Message.encodeAttachments([attachment]),
      );

      final blobs = await db.select(db.attachmentBlobs).get();
      expect(blobs, hasLength(1));
      expect(blobs.single.data, payload);

      final active = await messages.messagesInBranch(chat.branchId);
      expect(active.first.attachments.single.data, payload);
      final forked = await messages.messagesInBranch(variant);
      expect(forked.first.attachments.single.data, payload);

      final raw = await db.select(db.messages).get();
      for (final row in raw) {
        expect(row.attachments ?? '', isNot(contains(payload)));
      }
    },
  );

  test(
    'long transcript reads the latest turns without hydrating blobs',
    () async {
      final db = AppDatabase.memory();
      addTearDown(db.close);
      final chats = ChatRepository(db);
      final messages = MessageRepository(db);
      final chat = await chats.createChat(title: 'Long chat');
      final attachment = dm.ChatAttachment.fromBytes(
        name: 'notes.txt',
        mimeType: 'text/plain',
        bytes: utf8.encode('Attachment text'),
      );
      final ids = <int>[];
      for (var i = 0; i < 80; i++) {
        ids.add(
          await messages.insertMessage(
            chatId: chat.chatId,
            branchId: chat.branchId,
            role: i.isEven ? 'user' : 'assistant',
            content: 'message $i',
            attachments: i == 78
                ? dm.Message.encodeAttachments([attachment])
                : null,
          ),
        );
        if (i == 49) {
          await messages.insertAgentToolBatch(
            chatId: chat.chatId,
            branchId: chat.branchId,
            assistantId: ids.last,
            contents: ['tool output'],
          );
        }
      }
      final recent = await messages.watchTranscript(chat.branchId).first;
      expect(recent.hasOlder, isTrue);
      expect(recent.messages.first.id, ids[48]);
      expect(recent.messages.last.id, ids.last);
      expect(
        recent.messages.where((row) => row.role == 'tool').single.parentId,
        ids[49],
      );
      final preview =
          recent.messages[recent.messages.length - 2].attachments.single;
      expect(preview.data, isEmpty);
      expect(await messages.attachmentData(preview.blobRef!), attachment.data);

      final olderStart = await messages.previousTranscriptStart(
        chat.branchId,
        ids[48],
      );
      expect(olderStart, ids[16]);
      final expanded = await messages
          .watchTranscript(chat.branchId, fromId: olderStart)
          .first;
      expect(expanded.messages.first.id, ids[16]);
      expect(expanded.messages.last.id, ids.last);

      // References written before the transcript stored sizes still count.
      await (db.update(db.messages)..where((t) => t.id.equals(ids[78]))).write(
        MessagesCompanion(
          attachments: Value(
            jsonEncode([
              {
                'name': attachment.name,
                'mime': attachment.mimeType,
                'ref': preview.blobRef,
              },
            ]),
          ),
        ),
      );
      final context = await messages
          .watchContextMessages(chat.branchId, includeAgentTools: false)
          .first;
      expect(context, hasLength(80));
      final textFile = context[78].attachments.single;
      expect(textFile.data, isEmpty);
      expect(textFile.encodedLength, attachment.data.length);
    },
  );
}
