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
        (t) => OrderingTerm.desc(coalesce([t.lastUserAt, t.createdAt])),
        (t) => OrderingTerm.desc(t.lastUserMessageId),
        (t) => OrderingTerm.desc(t.id),
      ]);
    return query.watch().map((rows) => rows.map(dm.Chat.fromRow).toList());
  }

  Future<List<dm.ChatSearchHit>> search(String input, {int? projectId}) async {
    final query = input.trim();
    if (query.isEmpty) return const [];
    final pattern =
        '%${query.replaceAll('!', '!!').replaceAll('%', '!%').replaceAll('_', '!_')}%';
    final words = query
        .split(RegExp(r'\s+'))
        .where(
          (word) => word.runes.any(
            (rune) =>
                rune >= 128 ||
                rune >= 48 && rune <= 57 ||
                rune >= 65 && rune <= 90 ||
                rune >= 97 && rune <= 122,
          ),
        );
    final match = words
        .map((word) => '"${word.replaceAll('"', '""')}"*')
        .join(' ');
    await _db.customSelect('SELECT 1').getSingle();
    final useFts = _db.supportsMessageSearch && match.isNotEmpty;
    final titles = await _db
        .customSelect(
          '''
      SELECT id, title FROM chats
      WHERE (lower(title) LIKE lower(?) ESCAPE '!'
        ${useFts ? 'OR id IN (SELECT -rowid FROM message_search WHERE message_search MATCH ? AND rowid < 0)' : ''})
        AND (? IS NULL OR project_id = ?)
      ORDER BY coalesce(last_user_at, created_at) DESC, last_user_message_id DESC, id DESC
      LIMIT 16
      ''',
          variables: [
            Variable(pattern),
            if (useFts) Variable(match),
            Variable<int>(projectId),
            Variable<int>(projectId),
          ],
          readsFrom: {_db.chats},
        )
        .get();
    final rows = await _db
        .customSelect(
          useFts
              ? '''
        SELECT m.chat_id, m.branch_id, m.id, c.title,
               snippet(message_search, 0, '', '', '…', 16) AS excerpt
        FROM message_search JOIN messages m ON m.id = message_search.rowid
        JOIN chats c ON c.id = m.chat_id
        WHERE message_search MATCH ? AND (? IS NULL OR c.project_id = ?)
        ORDER BY rank, (m.branch_id = c.active_branch_id) DESC, m.id DESC LIMIT 60
        '''
              : r'''
        SELECT m.chat_id, m.branch_id, m.id, c.title,
        substr(m.content, max(1, instr(lower(m.content), lower(?)) - 42), 160) AS excerpt
        FROM messages m JOIN chats c ON c.id = m.chat_id
        WHERE m.role IN ('user', 'assistant') AND lower(m.content) LIKE lower(?) ESCAPE '!'
          AND (? IS NULL OR c.project_id = ?)
        ORDER BY m.id DESC LIMIT 40
        ''',
          variables: [
            if (!useFts) Variable(query),
            Variable(useFts ? match : pattern),
            Variable<int>(projectId),
            Variable<int>(projectId),
          ],
          readsFrom: {_db.chats, _db.messages},
        )
        .get();
    final shown = <(int, String)>{};
    return <dm.ChatSearchHit>[
      for (final row in titles)
        (
          chatId: row.read<int>('id'),
          title: row.read<String>('title'),
          branchId: null,
          messageId: null,
          excerpt: null,
        ),
      for (final row in rows)
        if (shown.add((row.read<int>('chat_id'), row.read<String>('excerpt'))))
          (
            chatId: row.read<int>('chat_id'),
            title: row.read<String>('title'),
            branchId: row.read<int>('branch_id'),
            messageId: row.read<int>('id'),
            excerpt: row.read<String>('excerpt'),
          ),
    ];
  }

  Future<void> moveToProject(int chatId, int? projectId) =>
      _db.transaction(() async {
        if (projectId != null &&
            await (_db.select(
                  _db.chatProjects,
                )..where((p) => p.id.equals(projectId))).getSingleOrNull() ==
                null) {
          throw StateError('Project removed');
        }
        await (_db.update(_db.chats)..where((t) => t.id.equals(chatId))).write(
          ChatsCompanion(projectId: Value(projectId)),
        );
      });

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
      await (_db.delete(_db.messages)..where((t) => t.chatId.isIn(ids))).go();
      await (_db.delete(_db.branches)..where((t) => t.chatId.isIn(ids))).go();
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

  Future<void> setActiveBranch(int chatId, int branchId) => _db.transaction(
    () async {
      final branch =
          await (_db.select(_db.branches)
                ..where((b) => b.id.equals(branchId) & b.chatId.equals(chatId)))
              .getSingleOrNull();
      if (branch == null) throw StateError('Branch is no longer in this chat');
      await (_db.update(_db.chats)..where((t) => t.id.equals(chatId))).write(
        ChatsCompanion(activeBranchId: Value(branchId)),
      );
    },
  );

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
      forkKind: 'through',
    );
  }

  Future<int> forkBranchBefore({
    required int chatId,
    required int sourceBranchId,
    required int messageId,
    required String name,
    String? replacementText,
  }) {
    return _fork(
      chatId: chatId,
      sourceBranchId: sourceBranchId,
      name: name,
      forkedFromMessageId: messageId,
      forkKind: 'replace',
      replacementText: replacementText,
    );
  }

  Future<int> _fork({
    required int chatId,
    required int sourceBranchId,
    required String name,
    required int forkedFromMessageId,
    required String forkKind,
    String? replacementText,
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
              forkKind: Value(forkKind),
            ),
          );
      // Keep the branch copy inside SQLite and remap tool parents in the same statement.
      await _db.customInsert(
        '''
        WITH copied AS MATERIALIZED (
          SELECT id, row_number() OVER (ORDER BY id) +
            coalesce((SELECT seq FROM sqlite_sequence WHERE name = 'messages'), 0) AS new_id
          FROM messages WHERE branch_id = ? AND
            (id < ? OR (? AND (id = ? OR (parent_id = ? AND role = 'tool'))))
        )
        INSERT INTO messages (
          id, chat_id, branch_id, parent_id, role, content, reasoning_text,
          reasoning_tokens, model, error_type, error_details, attachments, created_at
        )
        SELECT copied.new_id, original.chat_id, ?, parent.new_id,
          original.role, original.content, original.reasoning_text,
          original.reasoning_tokens, original.model, original.error_type,
          original.error_details, original.attachments, original.created_at
        FROM copied JOIN messages original ON original.id = copied.id
        LEFT JOIN copied parent ON parent.id = original.parent_id
        ORDER BY copied.new_id
        ''',
        variables: [
          Variable(sourceBranchId),
          Variable(forkedFromMessageId),
          Variable(forkKind == 'through'),
          Variable(forkedFromMessageId),
          Variable(forkedFromMessageId),
          Variable(newBranchId),
        ],
        updates: {_db.messages},
      );
      int? editedId;
      final now = DateTime.now();
      if (replacementText != null) {
        if (source.role != 'user') {
          throw StateError('Only prompts can be edited');
        }
        editedId = await _db
            .into(_db.messages)
            .insert(
              MessagesCompanion.insert(
                chatId: chatId,
                branchId: newBranchId,
                role: 'user',
                content: Value(replacementText),
                attachments: Value(source.attachments),
                createdAt: Value(now),
              ),
            );
      }
      await (_db.update(_db.chats)..where((t) => t.id.equals(chatId))).write(
        ChatsCompanion(
          activeBranchId: Value(newBranchId),
          lastUserAt: editedId == null ? const Value.absent() : Value(now),
          lastUserMessageId: Value.absentIfNull(editedId),
        ),
      );
      return newBranchId;
    });
  }
}
