import 'package:anychat/core/storage/db.dart' show ChatProjectRow;
import 'package:anychat/features/chat/domain/models.dart';
import 'package:anychat/features/chat/presentation/widgets/chat_header.dart';
import 'package:anychat/features/chat/state/chat_providers.dart';
import 'package:anychat/features/chat/state/current_chat.dart';
import 'package:anychat/features/chat/state/project_state.dart';
import 'package:anychat/features/home/chat_scaffold.dart';
import 'package:anychat/l10n/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

class _CurrentChat extends CurrentChat {
  @override
  Future<int?> build() async => null;
}

void main() {
  testWidgets(
    'opening a chat preserves the project filter and Back closes history',
    (tester) async {
      SharedPreferences.setMockInitialValues({});
      await tester.pumpWidget(
        ProviderScope(
          overrides: [
            currentChatProvider.overrideWith(_CurrentChat.new),
            chatProjectsProvider.overrideWith(
              (_) => Stream.value([
                const ChatProjectRow(
                  id: 1,
                  name: 'My project',
                  instructions: '',
                ),
              ]),
            ),
            chatListProvider.overrideWith(
              (_) => Stream.value([
                Chat(
                  id: 1,
                  title: 'Project entry',
                  projectId: 1,
                  createdAt: DateTime.utc(2026),
                ),
                Chat(
                  id: 2,
                  title: 'Outside the project',
                  createdAt: DateTime.utc(2026),
                ),
              ]),
            ),
          ],
          child: MaterialApp(
            locale: const Locale('en'),
            supportedLocales: AppLocalizations.supportedLocales,
            localizationsDelegates: AppLocalizations.localizationsDelegates,
            home: const ChatScaffold(
              appBar: ChatHeader(),
              body: Text('Chat screen'),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      Future<void> showHistory() async {
        await tester.tap(find.byTooltip('Menu'));
        await tester.pumpAndSettle();
      }

      await showHistory();
      await tester.tap(find.text('All chats'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('My project'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Project entry'));
      await tester.pumpAndSettle();
      expect(find.text('Recent chats'), findsNothing);

      await showHistory();
      expect(find.text('My project'), findsOneWidget);
      expect(find.text('Outside the project'), findsNothing);
      expect(await tester.binding.handlePopRoute(), isTrue);
      await tester.pumpAndSettle();
      expect(find.text('Chat screen'), findsOneWidget);
      expect(find.text('Recent chats'), findsNothing);
    },
  );
}
