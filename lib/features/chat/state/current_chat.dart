import 'package:riverpod_annotation/riverpod_annotation.dart';

import '../../../app_providers.dart';

part 'current_chat.g.dart';

enum NewChatResult { created, alreadyNew }

@Riverpod(keepAlive: true)
class CurrentChat extends _$CurrentChat {
  @override
  Future<int?> build() async {
    final chats = await ref.read(chatRepositoryProvider).watchChats().first;
    if (chats.isEmpty) {
      return null;
    }
    return chats.first.id;
  }

  void open(int chatId) {
    state = AsyncData(chatId);
  }

  Future<NewChatResult> startNewChat() async {
    final current = state.value;
    if (current == null) return NewChatResult.alreadyNew;
    final repo = ref.read(chatRepositoryProvider);
    if (await repo.isChatEmpty(current)) return NewChatResult.alreadyNew;
    state = const AsyncData(null);
    return NewChatResult.created;
  }

  void closeChat() {
    state = const AsyncData(null);
  }
}
