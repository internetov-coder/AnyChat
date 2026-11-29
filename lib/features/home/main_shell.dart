import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/app_localizations.dart';
import '../chat/presentation/chat_screen.dart';
import '../chat/presentation/widgets/chat_header.dart';
import '../chat/presentation/widgets/chat_composer.dart';
import '../chat/state/chat_session.dart';
import '../chat/state/current_chat.dart';
import '../chat/domain/models.dart';
import 'chat_drawer.dart';

class MainShell extends ConsumerWidget {
  const MainShell({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = AppLocalizations.of(context);
    final current = ref.watch(currentChatProvider);
    return current.when<Widget>(
      loading: () =>
          const Scaffold(body: Center(child: CircularProgressIndicator())),
      error: (Object error, StackTrace stack) =>
          Scaffold(body: Center(child: Text(l10n.errUnknown('$error')))),
      data: (int? chatId) {
        if (chatId == null) {
          return _EmptyHome(l10n: l10n);
        }
        return ChatScreen(key: ValueKey<int>(chatId), chatId: chatId);
      },
    );
  }
}

class _EmptyHome extends ConsumerWidget {
  const _EmptyHome({required this.l10n});

  final AppLocalizations l10n;

  Future<void> _send(
    WidgetRef ref,
    String text,
    List<ChatAttachment> attachments,
  ) async {
    final shell = ref.read(currentChatProvider.notifier);
    await shell.startNewChat(l10n.newChat);
    final current = ref.read(currentChatProvider);
    final newChatId = current.when<int?>(
      data: (int? value) => value,
      loading: () => null,
      error: (Object error, StackTrace stack) => null,
    );
    if (newChatId == null) return;
    await ref
        .read(chatSessionProvider.notifier)
        .send(newChatId, text, attachments: attachments);
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    return Scaffold(
      appBar: const ChatHeader(),
      drawer: const ChatDrawer(),
      body: SafeArea(
        top: false,
        child: Column(
          children: <Widget>[
            const Expanded(child: ChatWelcome()),
            ChatComposer(
              isBusy: false,
              keyboardVisible: MediaQuery.viewInsetsOf(context).bottom > 0,
              onStop: () {},
              onSend: (text, attachments) => _send(ref, text, attachments),
            ),
          ],
        ),
      ),
    );
  }
}
