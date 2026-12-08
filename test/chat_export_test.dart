import 'dart:convert';
import 'dart:typed_data';

import 'package:anychat/app_providers.dart';
import 'package:anychat/core/storage/db.dart';
import 'package:anychat/features/chat/data/chat_repository.dart';
import 'package:anychat/features/chat/data/message_repository.dart';
import 'package:anychat/features/chat/domain/models.dart' as dm;
import 'package:anychat/features/chat/state/chat_providers.dart';
import 'package:anychat/features/chat/state/current_chat.dart';
import 'package:anychat/features/home/chat_drawer.dart';
import 'package:anychat/l10n/app_localizations.dart';
import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

class _NoCurrentChat extends CurrentChat {
  @override
  Future<int?> build() async => null;
}

class _ExportRepository extends Fake implements ChatRepository {
  @override
  Future<({String title, Map<String, Object?> json})?> exportChat(
    int chatId,
  ) async => (title: 'Чат / тест', json: {'chatId': chatId, 'text': 'Вітаю!'});
}

class _SavePicker extends FilePickerPlatform {
  String? name;
  String? type;
  Uint8List? payload;
  Uri? destination;

  @override
  Future<Uri?> saveFile({
    required String fileName,
    required Uint8List bytes,
    required String mimeType,
    List<String>? allowedExtensions,
    String? dialogTitle,
    String? initialDirectory,
    Function(FilePickerStatus)? onFileSaving,
    DarwinOptions darwinOptions = const DarwinOptions(),
    WindowsOptions windowsOptions = const WindowsOptions(),
    LinuxOptions linuxOptions = const LinuxOptions(),
    WebOptions webOptions = const WebOptions(),
  }) async {
    name = fileName;
    type = mimeType;
    payload = bytes;
    return destination;
  }
}

void main() {
  test(
    'exports stored branches, message order and attachment metadata',
    () async {
      final db = AppDatabase.memory();
      addTearDown(db.close);
      final chats = ChatRepository(db);
      final messages = MessageRepository(db);

      final main = await chats.createChat(
        title: 'Вітаю, world 👋',
        systemPrompt: 'A prompt for this chat',
      );
      final questionId = await messages.insertMessage(
        chatId: main.chatId,
        branchId: main.branchId,
        role: 'user',
        content: 'Питання?',
        attachments: dm.Message.encodeAttachments([
          dm.ChatAttachment(
            name: 'деталі.txt',
            mimeType: 'text/plain',
            data: base64Encode(utf8.encode('private file contents')),
          ),
        ]),
      );
      final replyId = await messages.insertMessage(
        chatId: main.chatId,
        branchId: main.branchId,
        parentId: questionId,
        role: 'assistant',
        content: '**Перша відповідь**',
        model: 'model-a',
      );
      await messages.setError(
        replyId,
        reasoningText: 'Міркування',
        reasoningTokens: 5,
        errorType: 'timeout',
        errorDetails: 'Internal provider diagnostics',
      );
      final variant = await chats.forkBranchFrom(
        chatId: main.chatId,
        sourceBranchId: main.branchId,
        messageId: replyId,
        name: 'v2',
      );
      await messages.insertMessage(
        chatId: main.chatId,
        branchId: variant,
        role: 'assistant',
        content: 'Друга відповідь',
        model: 'model-b',
        attachments: 'broken old data',
      );
      final otherChat = await chats.createChat(title: 'Separate chat');
      await messages.insertMessage(
        chatId: otherChat.chatId,
        branchId: otherChat.branchId,
        role: 'user',
        content: 'Outside this export',
      );
      await chats.addUsage(
        main.chatId,
        input: 12,
        output: 34,
        thinking: 5,
        cached: 2,
      );

      final result = (await chats.exportChat(main.chatId))!;
      final data = result.json;
      expect(result.title, 'Вітаю, world 👋');
      expect(data['format'], 'anychat-chat');
      expect(data['version'], 1);
      expect(data['chat'], containsPair('activeBranchId', variant));
      expect(
        data['chat'],
        containsPair('systemPrompt', 'A prompt for this chat'),
      );
      expect(
        data['chat'],
        containsPair('usage', {
          'inputTokens': 12,
          'outputTokens': 34,
          'thinkingTokens': 5,
          'cachedInputTokens': 2,
        }),
      );

      final branches = data['branches'] as List<Map<String, Object?>>;
      expect(branches.map((branch) => branch['name']), ['main', 'v2']);
      expect(branches.last['forkedFromMessageId'], replyId);
      final original = branches.first['messages'] as List<Map<String, Object?>>;
      expect(original.map((message) => message['role']), ['user', 'assistant']);
      expect(original.first['attachments'], [
        {'name': 'деталі.txt', 'mimeType': 'text/plain'},
      ]);
      expect(original.last['content'], '**Перша відповідь**');
      expect(original.last['reasoningText'], 'Міркування');
      expect(original.last['reasoningTokens'], 5);
      expect(original.last['model'], 'model-a');
      expect(original.last['errorType'], 'timeout');
      expect(original.last['parentId'], questionId);
      expect(
        DateTime.parse(original.last['createdAt'] as String).isUtc,
        isTrue,
      );
      final alternate = branches.last['messages'] as List<Map<String, Object?>>;
      expect(alternate[1]['reasoningText'], 'Міркування');
      expect(alternate[1]['reasoningTokens'], 5);
      expect(alternate.last['content'], 'Друга відповідь');
      expect(alternate.last['attachments'], isEmpty);
      final encoded = jsonEncode(data);
      expect(encoded, isNot(contains('Outside this export')));
      expect(encoded, isNot(contains('Internal provider diagnostics')));
      expect(
        encoded,
        isNot(contains(base64Encode(utf8.encode('private file contents')))),
      );
    },
  );

  test('exports an empty chat and returns null for a deleted chat', () async {
    final db = AppDatabase.memory();
    addTearDown(db.close);
    final chats = ChatRepository(db);
    final chat = await chats.createChat(title: 'Empty chat');
    final result = (await chats.exportChat(chat.chatId))!;
    final branches = result.json['branches'] as List<Map<String, Object?>>;
    expect(branches.single['messages'], isEmpty);
    await chats.deleteChat(chat.chatId);
    expect(await chats.exportChat(chat.chatId), isNull);
  });

  testWidgets('history menu saves UTF-8 JSON and treats cancel as neutral', (
    tester,
  ) async {
    final oldPicker = FilePickerPlatform.instance;
    final picker = _SavePicker();
    FilePickerPlatform.instance = picker;
    addTearDown(() => FilePickerPlatform.instance = oldPicker);
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          currentChatProvider.overrideWith(_NoCurrentChat.new),
          chatRepositoryProvider.overrideWithValue(_ExportRepository()),
          chatListProvider.overrideWith(
            (ref) => Stream.value([
              dm.Chat(
                id: 7,
                title: 'Чат / тест',
                createdAt: DateTime.utc(2026),
              ),
            ]),
          ),
        ],
        child: MaterialApp(
          locale: const Locale('en'),
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          supportedLocales: AppLocalizations.supportedLocales,
          home: const Scaffold(body: ChatDrawer()),
        ),
      ),
    );
    await tester.pumpAndSettle();

    Future<void> export() async {
      await tester.tap(find.byIcon(Icons.more_horiz_rounded));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Export to JSON'));
      await tester.pumpAndSettle();
    }

    await export();
    expect(find.byType(SnackBar), findsNothing);
    expect(picker.name, 'AnyChat-7-Чат - тест.json');
    expect(picker.type, 'application/json');

    picker.destination = Uri.parse('content://test/chat.json');
    await export();
    expect(
      utf8.decode(picker.payload!),
      '{\n  "chatId": 7,\n  "text": "Вітаю!"\n}\n',
    );
    expect(find.text('Chat exported.'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
