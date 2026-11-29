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
          return const _EmptyHome();
        }
        return ChatScreen(key: ValueKey<int>(chatId), chatId: chatId);
      },
    );
  }
}

class _EmptyHome extends ConsumerStatefulWidget {
  const _EmptyHome();

  @override
  ConsumerState<_EmptyHome> createState() => _EmptyHomeState();
}

class _EmptyHomeState extends ConsumerState<_EmptyHome> {
  final _draft = TextEditingController();
  final _focus = FocusNode();

  @override
  void dispose() {
    _draft.dispose();
    _focus.dispose();
    super.dispose();
  }

  void _insertPrompt(String prompt) {
    final draft = _draft.text.trimRight();
    final text = draft.isEmpty ? prompt : '$draft\n$prompt';
    _draft.value = TextEditingValue(
      text: text,
      selection: TextSelection.collapsed(offset: text.length),
    );
    _focus.requestFocus();
  }

  Future<void> _send(String text, List<ChatAttachment> attachments) async {
    final shell = ref.read(currentChatProvider.notifier);
    final session = ref.read(chatSessionProvider.notifier);
    final newChatId = await shell.startNewChat(
      AppLocalizations.of(context).newChat,
    );
    await session.send(newChatId, text, attachments: attachments);
  }

  @override
  Widget build(BuildContext context) {
    final keyboardVisible = MediaQuery.viewInsetsOf(context).bottom > 0;
    return Scaffold(
      appBar: const ChatHeader(),
      drawer: const ChatDrawer(),
      body: SafeArea(
        top: false,
        child: Column(
          children: <Widget>[
            Expanded(
              child: ChatWelcome(
                onPrompt: keyboardVisible ? null : _insertPrompt,
              ),
            ),
            ChatComposer(
              isBusy: false,
              keyboardVisible: keyboardVisible,
              controller: _draft,
              focusNode: _focus,
              onStop: () {},
              onSend: _send,
            ),
          ],
        ),
      ),
    );
  }
}
