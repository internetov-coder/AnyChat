import 'package:anychat/core/storage/db.dart';
import 'package:anychat/features/chat/data/chat_repository.dart';
import 'package:anychat/features/chat/data/message_repository.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('bulk delete removes selected chats with their messages', () async {
    final db = AppDatabase.memory();
    addTearDown(db.close);
    final chats = ChatRepository(db);
    final messages = MessageRepository(db);

    final first = await chats.createChat(title: 'First');
    final second = await chats.createChat(title: 'Second');
    final keep = await chats.createChat(title: 'Keep');
    await messages.insertMessage(
      chatId: first.chatId,
      branchId: first.branchId,
      role: 'user',
      content: 'hello',
    );
    await messages.insertMessage(
      chatId: second.chatId,
      branchId: second.branchId,
      role: 'user',
      content: 'world',
    );

    expect(await chats.isChatEmpty(first.chatId), isFalse);
    expect(await chats.isChatEmpty(keep.chatId), isTrue);

    await chats.deleteChats([first.chatId, second.chatId]);

    expect(await chats.getChat(first.chatId), isNull);
    expect(await chats.getChat(second.chatId), isNull);
    expect(await chats.getChat(keep.chatId), isNotNull);
    expect(await messages.messagesInBranch(first.branchId), isEmpty);
    expect(await messages.messagesInBranch(second.branchId), isEmpty);
  });
}
