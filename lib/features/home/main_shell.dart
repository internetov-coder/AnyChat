import 'package:flutter/material.dart';

import '../../core/widgets/expressive_loader.dart';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/widgets/screen_notice.dart';
import '../../l10n/app_localizations.dart';
import '../chat/presentation/chat_screen.dart';
import '../chat/presentation/widgets/chat_header.dart';
import '../chat/state/current_chat.dart';
import 'chat_scaffold.dart';

class MainShell extends ConsumerWidget {
  const MainShell({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = AppLocalizations.of(context);
    final current = ref.watch(currentChatProvider);
    return current.when<Widget>(
      loading: () => const Scaffold(body: Center(child: ExpressiveLoader())),
      error: (error, _) => ChatScaffold(
        appBar: const ChatHeader(),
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
      data: (chatId) => ChatScreen(chatId: chatId),
    );
  }
}
