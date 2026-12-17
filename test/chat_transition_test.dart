import 'dart:async';

import 'package:anychat/app_providers.dart';
import 'package:anychat/core/errors/api_error.dart';
import 'package:anychat/features/chat/data/chat_repository.dart';
import 'package:anychat/features/chat/domain/models.dart';
import 'package:anychat/features/chat/domain/chat_chart.dart';
import 'package:anychat/features/chat/presentation/widgets/chat_error.dart';
import 'package:anychat/features/chat/presentation/widgets/chat_header.dart';
import 'package:anychat/features/chat/presentation/widgets/context_circle.dart';
import 'package:anychat/features/chat/state/chat_providers.dart';
import 'package:anychat/features/chat/state/chat_session.dart';
import 'package:anychat/features/chat/state/current_chat.dart';
import 'package:anychat/features/home/main_shell.dart';
import 'package:anychat/features/providers/state/providers_state.dart';
import 'package:anychat/l10n/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

class _NewChat extends CurrentChat {
  @override
  Future<int?> build() async => null;
}

class _ChatRepositoryFake extends Fake implements ChatRepository {
  @override
  Future<({int chatId, int branchId})> createChat({
    required String title,
    String? systemPrompt,
  }) async => (chatId: 1, branchId: 1);
}

class _ChatSessionFake extends ChatSession {
  final sending = Completer<bool>();

  @override
  Future<bool> send(
    int chatId,
    String text, {
    List<ChatAttachment> attachments = const [],
    VoidCallback? onAccepted,
  }) {
    state = const ChatSessionState(
      isStreaming: true,
      streamingChatId: 1,
      streamingMessageId: 2,
      streamText: 'Partial reply',
      streamReasoning: 'Reasoning details from the test provider.',
    );
    onAccepted?.call();
    return sending.future;
  }

  void fail() {
    state = const ChatSessionState(
      lastError: ApiError(type: ApiErrorType.timeout),
      failedMessageId: 2,
      streamText: 'Partial reply',
      streamReasoning: 'Reasoning details from the test provider.',
    );
    sending.complete(true);
  }
}

void main() {
  testWidgets(
    'first send keeps the editor focused and a failed reply shows one inline error',
    (tester) async {
      SharedPreferences.setMockInitialValues({});
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(320, 640);
      tester.view.viewInsets = const FakeViewPadding(bottom: 280);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetViewInsets);

      final session = _ChatSessionFake();
      final chat = StreamController<Chat?>.broadcast();
      final messages = StreamController<List<Message>>.broadcast();
      addTearDown(chat.close);
      addTearDown(messages.close);
      await tester.pumpWidget(
        ProviderScope(
          overrides: [
            currentChatProvider.overrideWith(_NewChat.new),
            chatSessionProvider.overrideWith(() => session),
            chatRepositoryProvider.overrideWithValue(_ChatRepositoryFake()),
            customProvidersProvider.overrideWith((ref) => Stream.value([])),
            chatByIdProvider(1).overrideWith((ref) => chat.stream),
            chatTranscriptProvider(1)
                .overrideWith((ref) => messages.stream.map(ChatTranscript.new)),
            chatHistoryEstimateProvider((
              branchId: 1,
              depth: null,
              systemPrompt: '\n${chatChartInstructions.trim()}',
              includeAgentTools: false,
            )).overrideWith((ref) => Stream.value((used: 0, fileTokens: 0))),
            chatMessageIndexProvider(1).overrideWith((ref) => messages.stream),
            chatBranchesProvider(1).overrideWith((ref) => Stream.value([])),
          ],
          child: MaterialApp(
            locale: const Locale('en'),
            supportedLocales: AppLocalizations.supportedLocales,
            localizationsDelegates: AppLocalizations.localizationsDelegates,
            home: const MainShell(),
          ),
        ),
      );
      await tester.pumpAndSettle();

      final field = find.byType(TextField);
      final editor = tester.widget<TextField>(field);
      await tester.enterText(field, 'First message');
      await tester.pump();
      expect(editor.focusNode!.hasFocus, isTrue);
      await tester.tap(find.byTooltip('Send'));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 250));

      final stillFocused = tester.widget<TextField>(field);
      expect(stillFocused.controller, same(editor.controller));
      expect(stillFocused.controller!.text, isEmpty);
      expect(stillFocused.focusNode, same(editor.focusNode));
      expect(stillFocused.focusNode!.hasFocus, isTrue);
      expect(find.byType(ChatWelcome), findsOneWidget);
      expect(find.byTooltip('Stop'), findsOneWidget);

      final now = DateTime.utc(2026);
      chat.add(
        Chat(id: 1, title: 'First message', activeBranchId: 1, createdAt: now),
      );
      await tester.pump();
      messages.add([
        Message(
          id: 1,
          chatId: 1,
          branchId: 1,
          role: 'user',
          content: 'First message',
          createdAt: now,
        ),
        Message(
          id: 2,
          chatId: 1,
          branchId: 1,
          role: 'assistant',
          createdAt: now,
        ),
      ]);
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      expect(find.byType(ChatWelcome), findsNothing);
      expect(find.text('Partial reply'), findsOneWidget);
      final panel = find.text('Model reasoning');
      expect(panel, findsOneWidget);
      final reasoning = find.text('Reasoning details from the test provider.');
      expect(reasoning, findsNothing);
      await tester.tap(panel);
      await tester.pumpAndSettle();
      expect(reasoning, findsOneWidget);

      session.fail();
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 260));
      final error = find.byType(ChatErrorCard);
      expect(error, findsOneWidget);
      expect(
        find.descendant(of: error, matching: find.text('Retry')),
        findsOneWidget,
      );
      expect(find.text('Partial reply'), findsOneWidget);
      expect(reasoning, findsOneWidget);
      expect(find.byType(SnackBar), findsNothing);
      expect(tester.takeException(), isNull);

      await tester.pumpWidget(const SizedBox.shrink());
    },
  );
}
