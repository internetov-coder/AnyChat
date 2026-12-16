import 'package:riverpod_annotation/riverpod_annotation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart'
    show Notifier, NotifierProvider;

import '../../../app_providers.dart';

part 'current_chat.g.dart';

enum NewChatResult { created, alreadyNew }

typedef ChatJump = ({int chatId, int branchId, int messageId});

final chatJumpProvider = NotifierProvider<ChatJumpController, ChatJump?>(
  ChatJumpController.new,
);

class ChatJumpController extends Notifier<ChatJump?> {
  @override
  ChatJump? build() => null;

  void show(ChatJump? jump) => state = jump;
}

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

  void open(int chatId, {ChatJump? jump}) {
    ref.read(chatJumpProvider.notifier).show(jump);
    state = AsyncData(chatId);
  }

  Future<NewChatResult> startNewChat() async {
    final current = state.value;
    if (current == null) return NewChatResult.alreadyNew;
    final repo = ref.read(chatRepositoryProvider);
    if (await repo.isChatEmpty(current)) return NewChatResult.alreadyNew;
    ref.read(chatJumpProvider.notifier).show(null);
    state = const AsyncData(null);
    return NewChatResult.created;
  }

  void closeChat() {
    ref.read(chatJumpProvider.notifier).show(null);
    state = const AsyncData(null);
  }
}
