import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../app_providers.dart';
import '../../core/errors/error_localizer.dart';
import '../../core/widgets/screen_notice.dart';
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
      error: (error, _) => Scaffold(
        appBar: const ChatHeader(),
        drawer: const ChatDrawer(),
        body: Center(
          child: SingleChildScrollView(
            padding: const EdgeInsets.all(16),
            child: ScreenNotice(
              icon: Icons.error_outline_rounded,
              message: l10n.errUnknown('$error'),
              isError: true,
              action: OutlinedButton(
                onPressed: () => ref.invalidate(currentChatProvider),
                child: Text(l10n.retry),
              ),
            ),
          ),
        ),
      ),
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

  Future<bool> _send(
    String text,
    List<ChatAttachment> attachments,
    VoidCallback onAccepted,
  ) async {
    final shell = ref.read(currentChatProvider.notifier);
    final session = ref.read(chatSessionProvider.notifier);
    final repo = ref.read(chatRepositoryProvider);
    final l10n = AppLocalizations.of(context);
    final created = await repo.createChat(title: l10n.newChat);
    var saved = false;
    try {
      return await session.send(
        created.chatId,
        text,
        attachments: attachments,
        onAccepted: () {
          saved = true;
          onAccepted();
          if (mounted) shell.open(created.chatId);
        },
      );
    } finally {
      if (!saved) await repo.deleteChat(created.chatId);
    }
  }

  @override
  Widget build(BuildContext context) {
    ref.listen(chatSessionProvider, (previous, next) {
      if (!next.hasFailure) return;
      final l10n = AppLocalizations.of(context);
      final error = next.lastError;
      final message = error != null
          ? localizeApiError(l10n, error)
          : switch (next.lastIssue) {
              ChatIssue.noKey => l10n.keyMissing,
              ChatIssue.noProvider => l10n.errNoProvider,
              ChatIssue.noModel => l10n.errNoModel,
              ChatIssue.unsupportedAttachment => l10n.unsupportedForModel,
              _ => l10n.errNoChat,
            };
      ScaffoldMessenger.of(context)
          .showSnackBar(SnackBar(content: Text(message)));
    });
    final session = ref.watch(chatSessionProvider);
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
              isBusy: session.isStreaming || session.busy,
              canStop: session.isStreaming || session.cancellable,
              keyboardVisible: keyboardVisible,
              controller: _draft,
              focusNode: _focus,
              onStop: () => ref.read(chatSessionProvider.notifier).stop(),
              onSend: _send,
            ),
          ],
        ),
      ),
    );
  }
}
