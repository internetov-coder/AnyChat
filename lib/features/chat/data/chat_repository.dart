import 'dart:convert';

import 'package:drift/drift.dart';

import '../../../core/storage/db.dart';
import '../domain/models.dart' as dm;

class ChatRepository {
  ChatRepository(this._db);

  final AppDatabase _db;

  Stream<List<dm.Chat>> watchChats() {
    final query = _db.select(_db.chats)
      ..orderBy([
        (t) => OrderingTerm.desc(t.createdAt),
        (t) => OrderingTerm.desc(t.id),
      ]);
    return query.watch().map((rows) => rows.map(dm.Chat.fromRow).toList());
  }

  Stream<dm.Chat?> watchChat(int chatId) {
    final query = _db.select(_db.chats)..where((t) => t.id.equals(chatId));
    return query.watchSingleOrNull().map(
      (row) => row == null ? null : dm.Chat.fromRow(row),
    );
  }

  Future<dm.Chat?> getChat(int chatId) {
    final query = _db.select(_db.chats)..where((t) => t.id.equals(chatId));
    return query.getSingleOrNull().then(
      (row) => row == null ? null : dm.Chat.fromRow(row),
    );
  }

  Future<({String title, Map<String, Object?> json})?> exportChat(int chatId) {
    return _db.transaction(() async {
      final chat = await getChat(chatId);
      if (chat == null) return null;
      final branches = await getBranches(chatId);
      // Project attachment metadata in SQLite to keep file payloads out of memory.
      final rows = await _db
          .customSelect(
            r'''
        SELECT id, branch_id, parent_id, role, content, model, error_type,
               created_at, reasoning_text, reasoning_tokens, (
          SELECT json_group_array(json_object(
            'name', json_extract(value, '$.name'),
            'mimeType', json_extract(value, '$.mime')
          ))
          FROM json_each(
            CASE WHEN json_valid(messages.attachments) THEN
              CASE WHEN json_type(messages.attachments) = 'array'
                   THEN messages.attachments END
            END
          )
          WHERE type = 'object'
        ) AS attachment_metadata
        FROM messages
        WHERE chat_id = ?
        ORDER BY id
        ''',
            variables: [Variable<int>(chatId)],
            readsFrom: {_db.messages},
          )
          .get();
      final messagesByBranch = <int, List<Map<String, Object?>>>{};
      for (final row in rows) {
        final branchId = row.read<int>('branch_id');
        (messagesByBranch[branchId] ??= []).add({
          'id': row.read<int>('id'),
          'parentId': ?row.readNullable<int>('parent_id'),
          'role': row.read<String>('role'),
          'content': row.read<String>('content'),
          'reasoningText': ?row.readNullable<String>('reasoning_text'),
          'reasoningTokens': ?row.readNullable<int>('reasoning_tokens'),
          'model': ?row.readNullable<String>('model'),
          'errorType': ?row.readNullable<String>('error_type'),
          'createdAt': row
              .read<DateTime>('created_at')
              .toUtc()
              .toIso8601String(),
          'attachments': jsonDecode(row.read<String>('attachment_metadata')),
        });
      }

      return (
        title: chat.title,
        json: {
          'format': 'anychat-chat',
          'version': 1,
          'chat': {
            'id': chat.id,
            'title': chat.title,
            'createdAt': chat.createdAt.toUtc().toIso8601String(),
            'systemPrompt': ?chat.systemPrompt,
            'activeBranchId': ?chat.activeBranchId,
            'usage': {
              'inputTokens': chat.usageInput,
              'outputTokens': chat.usageOutput,
              'thinkingTokens': chat.usageThinking,
              'cachedInputTokens': ?chat.usageCacheRead,
            },
          },
          'branches': [
            for (final branch in branches)
              {
                'id': branch.id,
                'name': branch.name,
                'createdAt': branch.createdAt.toUtc().toIso8601String(),
                'forkedFromMessageId': ?branch.forkedFromMessageId,
                'messages': messagesByBranch[branch.id] ?? const [],
              },
          ],
        },
      );
    });
  }

  Future<({int chatId, int branchId})> createChat({
    required String title,
    String? systemPrompt,
  }) {
    return _db.transaction(() async {
      final chatId = await _db
          .into(_db.chats)
          .insert(
            ChatsCompanion.insert(
              title: Value(title),
              systemPrompt: Value(systemPrompt),
            ),
          );
      final branchId = await _db
          .into(_db.branches)
          .insert(BranchesCompanion.insert(chatId: chatId));
      await (_db.update(_db.chats)..where((t) => t.id.equals(chatId))).write(
        ChatsCompanion(activeBranchId: Value(branchId)),
      );
      return (chatId: chatId, branchId: branchId);
    });
  }

  Future<void> renameChat(int chatId, String title) {
    return (_db.update(_db.chats)..where((t) => t.id.equals(chatId))).write(
      ChatsCompanion(title: Value(title)),
    );
  }

  Future<void> setSystemPrompt(int chatId, String? prompt) {
    final normalized = (prompt ?? '').trim();
    return (_db.update(_db.chats)..where((t) => t.id.equals(chatId))).write(
      ChatsCompanion(
        systemPrompt: Value(normalized.isEmpty ? null : normalized),
      ),
    );
  }

  Future<bool> isChatEmpty(int chatId) async {
    final row = await _db
        .customSelect(
          'SELECT COUNT(*) AS total FROM messages WHERE chat_id = ?',
          variables: [Variable<int>(chatId)],
          readsFrom: {_db.messages},
        )
        .getSingle();
    return row.read<int>('total') == 0;
  }

  Future<void> deleteChat(int chatId) => deleteChats([chatId]);

  Future<void> deleteChats(Iterable<int> chatIds) async {
    final ids = chatIds.toSet().toList();
    if (ids.isEmpty) return;
    await _db.transaction(() async {
      await (_db.delete(
        _db.messages,
      )..where((t) => t.chatId.isIn(ids))).go();
      await (_db.delete(
        _db.branches,
      )..where((t) => t.chatId.isIn(ids))).go();
      await (_db.delete(_db.chats)..where((t) => t.id.isIn(ids))).go();
    });
  }

  Future<void> addUsage(
    int chatId, {
    required int input,
    required int output,
    required int thinking,
    required int? cached,
  }) async {
    await _db.customUpdate(
      'UPDATE chats SET usage_input = usage_input + ?, '
      'usage_output = usage_output + ?, usage_thinking = usage_thinking + ?, '
      'usage_cache_read = CASE WHEN ? IS NULL THEN usage_cache_read '
      'ELSE COALESCE(usage_cache_read, 0) + ? END WHERE id = ?',
      variables: [
        Variable<int>(input),
        Variable<int>(output),
        Variable<int>(thinking),
        Variable<int>(cached),
        Variable<int>(cached),
        Variable<int>(chatId),
      ],
      updates: {_db.chats},
    );
  }

  Future<void> setActiveBranch(int chatId, int branchId) {
    return (_db.update(_db.chats)..where((t) => t.id.equals(chatId))).write(
      ChatsCompanion(activeBranchId: Value(branchId)),
    );
  }

  Future<int> ensureActiveBranch(int chatId, dm.Chat chat) async {
    final existing = chat.activeBranchId;
    if (existing != null) return existing;
    final branchId = await _db
        .into(_db.branches)
        .insert(BranchesCompanion.insert(chatId: chatId));
    await setActiveBranch(chatId, branchId);
    return branchId;
  }

  Stream<List<dm.Branch>> watchBranches(int chatId) {
    final query = _db.select(_db.branches)
      ..where((t) => t.chatId.equals(chatId))
      ..orderBy([(t) => OrderingTerm.asc(t.id)]);
    return query.watch().map((rows) => rows.map(dm.Branch.fromRow).toList());
  }

  Future<List<dm.Branch>> getBranches(int chatId) {
    final query = _db.select(_db.branches)
      ..where((t) => t.chatId.equals(chatId))
      ..orderBy([(t) => OrderingTerm.asc(t.id)]);
    return query.get().then((rows) => rows.map(dm.Branch.fromRow).toList());
  }

  Future<int> forkBranchFrom({
    required int chatId,
    required int sourceBranchId,
    required int messageId,
    required String name,
  }) {
    return _fork(
      chatId: chatId,
      sourceBranchId: sourceBranchId,
      name: name,
      forkedFromMessageId: messageId,
      include: (t) =>
          t.id.isSmallerOrEqualValue(messageId) |
          (t.parentId.equals(messageId) & t.role.equals('tool')),
    );
  }

  Future<int> forkBranchBefore({
    required int chatId,
    required int sourceBranchId,
    required int messageId,
    required String name,
  }) {
    return _fork(
      chatId: chatId,
      sourceBranchId: sourceBranchId,
      name: name,
      forkedFromMessageId: messageId,
      include: (t) => t.id.isSmallerThanValue(messageId),
    );
  }

  Future<int> _fork({
    required int chatId,
    required int sourceBranchId,
    required String name,
    required int forkedFromMessageId,
    required Expression<bool> Function(Messages t) include,
  }) {
    return _db.transaction(() async {
      final source =
          await (_db.select(_db.messages)..where(
                (t) =>
                    t.id.equals(forkedFromMessageId) &
                    t.chatId.equals(chatId) &
                    t.branchId.equals(sourceBranchId),
              ))
              .getSingleOrNull();
      if (source == null) {
        throw StateError('Cannot fork from a message outside this branch');
      }
      final newBranchId = await _db
          .into(_db.branches)
          .insert(
            BranchesCompanion.insert(
              chatId: chatId,
              name: Value(name),
              forkedFromMessageId: Value(forkedFromMessageId),
            ),
          );
      final query = _db.select(_db.messages)
        ..where((t) => t.branchId.equals(sourceBranchId) & include(t))
        ..orderBy([(t) => OrderingTerm.asc(t.id)]);
      final sourceMessages = await query.get();
      final idMap = <int, int>{};
      for (final message in sourceMessages) {
        final newId = await _db
            .into(_db.messages)
            .insert(
              MessagesCompanion.insert(
                chatId: message.chatId,
                branchId: newBranchId,
                parentId: Value(
                  message.parentId == null ? null : idMap[message.parentId],
                ),
                role: message.role,
                content: Value(message.content),
                reasoningText: Value(message.reasoningText),
                reasoningTokens: Value(message.reasoningTokens),
                model: Value(message.model),
                errorType: Value(message.errorType),
                errorDetails: Value(message.errorDetails),
                attachments: Value(message.attachments),
                createdAt: Value(message.createdAt),
              ),
            );
        idMap[message.id] = newId;
      }
      await (_db.update(_db.chats)..where((t) => t.id.equals(chatId))).write(
        ChatsCompanion(activeBranchId: Value(newBranchId)),
      );
      return newBranchId;
    });
  }
}
