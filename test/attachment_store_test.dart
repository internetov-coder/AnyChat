import 'dart:convert';

import 'package:anychat/core/storage/db.dart';
import 'package:anychat/features/chat/data/chat_repository.dart';
import 'package:anychat/features/chat/data/message_repository.dart';
import 'package:anychat/features/chat/domain/models.dart' as dm;
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('stores attachment payloads once and resolves them per branch', () async {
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
  });
}
