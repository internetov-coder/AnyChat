import 'dart:convert';

import 'package:crypto/crypto.dart';
import 'package:drift/drift.dart';
import 'package:flutter/foundation.dart' show compute;

import '../../../core/storage/db.dart';
import '../domain/models.dart' as dm;

String _attachmentHash(String data) =>
    sha256.convert(utf8.encode(data)).toString();

class MessageRepository {
  MessageRepository(this._db);

  final AppDatabase _db;

  Future<String?> _normalizeAttachments(String? raw) async {
    if (raw == null || raw.isEmpty) return raw;
    final List<dynamic> decoded;
    try {
      final value = jsonDecode(raw);
      if (value is! List) return raw;
      decoded = value;
    } on FormatException {
      return raw;
    }
    var changed = false;
    final out = <dynamic>[];
    for (final item in decoded) {
      if (item is Map && item['data'] is String && item['data'] != '') {
        out.add(
          await storeAttachment(
            dm.ChatAttachment.fromJson(Map<String, dynamic>.from(item)),
          ),
        );
        changed = true;
      } else {
        out.add(item);
      }
    }
    return changed ? jsonEncode(out) : raw;
  }

  Future<Map<String, Object?>> storeAttachment(
    dm.ChatAttachment attachment,
  ) async {
    final data = attachment.data;
    final hash = data.length > 64 * 1024
        ? await compute(_attachmentHash, data)
        : _attachmentHash(data);
    await _db
        .into(_db.attachmentBlobs)
        .insert(
          AttachmentBlobsCompanion.insert(hash: hash, data: data),
          mode: InsertMode.insertOrIgnore,
        );
    return {
      'mime': attachment.mimeType,
      'name': attachment.name,
      'ref': hash,
      'length': data.length,
      'documentText': ?attachment.documentText,
    };
  }

  Future<Map<String, String>> loadAttachmentData(Set<String> refs) async {
    if (refs.isEmpty) return const <String, String>{};
    final result = <String, String>{};
    final list = refs.toList();
    for (var i = 0; i < list.length; i += 400) {
      final end = i + 400 > list.length ? list.length : i + 400;
      final chunk = list.sublist(i, end);
      final blobs = await (_db.select(
        _db.attachmentBlobs,
      )..where((t) => t.hash.isIn(chunk))).get();
      for (final blob in blobs) {
        result[blob.hash] = blob.data;
      }
    }
    return result;
  }

  Future<List<dm.Message>> _resolve(List<Message> rows) async {
    final blobs = await loadAttachmentData({
      for (final row in rows) ...dm.Message.attachmentRefs(row.attachments),
    });
    return rows.map((row) => dm.Message.fromRow(row, blobs: blobs)).toList();
  }

  Stream<List<dm.Message>> watchMessages(int chatId) {
    final query = _db.select(_db.messages)
      ..where((t) => t.chatId.equals(chatId))
      ..orderBy([(t) => OrderingTerm.asc(t.id)]);
    return query.watch().asyncMap(_resolve);
  }

  static const _transcriptPageSize = 32;

  /// A window of the transcript. The cutoff moves back to the user message
  /// when it would otherwise split a turn and its tool results.
  Stream<dm.ChatTranscript> watchTranscript(
    int branchId, {
    int? fromId,
    int? throughId,
  }) => _db
      .customSelect(
        '''
        WITH cutoff AS (
          SELECT coalesce(?, (
            SELECT min(id) FROM (
              SELECT id FROM messages WHERE branch_id = ?
                AND (role != 'tool' OR parent_id IS NULL)
                AND id <= coalesce(?, 9223372036854775807)
              ORDER BY id DESC LIMIT $_transcriptPageSize
            )
          ), 0) AS id
        ), first AS (
          SELECT coalesce((
            SELECT id FROM messages WHERE branch_id = ?
              AND id <= cutoff.id AND role = 'user'
            ORDER BY id DESC LIMIT 1
          ), cutoff.id) AS id FROM cutoff
        )
        SELECT messages.*, EXISTS (
          SELECT 1 FROM messages WHERE branch_id = ? AND id < (SELECT id FROM first)
        ) AS has_older
        FROM messages WHERE branch_id = ? AND id >= (SELECT id FROM first)
          AND (id <= coalesce(?, 9223372036854775807)
               OR (parent_id = ? AND role = 'tool'))
        ORDER BY id
        ''',
        variables: [
          Variable<int>(fromId),
          Variable<int>(branchId),
          Variable<int>(throughId),
          Variable<int>(branchId),
          Variable<int>(branchId),
          Variable<int>(branchId),
          Variable<int>(throughId),
          Variable<int>(throughId),
        ],
        readsFrom: {_db.messages},
      )
      .watch()
      .map(
        (rows) => dm.ChatTranscript([
          for (final row in rows)
            dm.Message.fromRow(_db.messages.map(row.data)),
        ], hasOlder: rows.firstOrNull?.read<bool>('has_older') ?? false),
      );

  Future<int?> previousTranscriptStart(int branchId, int beforeId) async {
    final row = await _db
        .customSelect(
          '''
      SELECT min(id) AS first_id FROM (
        SELECT id FROM messages WHERE branch_id = ? AND id < ?
          AND (role != 'tool' OR parent_id IS NULL)
        ORDER BY id DESC LIMIT $_transcriptPageSize
      )
      ''',
          variables: [Variable<int>(branchId), Variable<int>(beforeId)],
          readsFrom: {_db.messages},
        )
        .getSingle();
    return row.readNullable<int>('first_id');
  }

  Future<String?> attachmentData(String ref) async {
    final row = await (_db.select(
      _db.attachmentBlobs,
    )..where((t) => t.hash.equals(ref))).getSingleOrNull();
    return row?.data;
  }

  Future<dm.ChatAttachment?> pdfInBranch(int branchId, String hash) async {
    final row = await _db
        .customSelect(
          r'''
      SELECT item.value AS attachment FROM messages, json_each(
        CASE WHEN json_valid(messages.attachments) THEN messages.attachments END
      ) AS item
      WHERE branch_id = ? AND item.type = 'object'
        AND json_extract(item.value, '$.mime') = 'application/pdf'
        AND json_extract(item.value, '$.ref') = ?
      LIMIT 1
      ''',
          variables: [Variable(branchId), Variable(hash)],
          readsFrom: {_db.messages},
        )
        .getSingleOrNull();
    if (row == null) return null;
    return dm.ChatAttachment.fromJson(
      jsonDecode(row.read<String>('attachment')) as Map<String, dynamic>,
    );
  }

  /// All rows for the context estimate, without transferring file payloads.
  Stream<List<dm.Message>> watchContextMessages(
    int branchId, {
    required bool includeAgentTools,
  }) => _db
      .customSelect(
        r'''
        SELECT id, chat_id, branch_id, parent_id, role, content, error_type,
               created_at, (
          SELECT json_group_array(json_object(
            'mime', 'text/plain',
            'length', coalesce(
              (length(json_extract(value, '$.documentText')) * 4 + 2) / 3,
              json_extract(value, '$.length'),
              octet_length(json_extract(value, '$.data')),
              (SELECT octet_length(data) FROM attachment_blobs
               WHERE hash = json_extract(value, '$.ref'))
            )
          ))
          FROM json_each(
            CASE WHEN json_valid(messages.attachments) THEN
              CASE WHEN json_type(messages.attachments) = 'array'
                   THEN messages.attachments END
            END
          )
          WHERE type = 'object' AND (
            json_extract(value, '$.mime') = 'text/plain' OR
            json_extract(value, '$.documentText') IS NOT NULL
          )
        ) AS attachments
        FROM messages WHERE branch_id = ?
          AND (role IN ('user', 'assistant', 'system') OR (? AND role = 'tool'))
        ORDER BY id
        ''',
        variables: [Variable<int>(branchId), Variable<bool>(includeAgentTools)],
        readsFrom: {_db.messages},
      )
      .watch()
      .map(
        (rows) => [
          for (final row in rows)
            dm.Message.fromRow(_db.messages.map(row.data)),
        ],
      );

  Future<bool> hasUserMessage(int branchId) async {
    final query = _db.selectOnly(_db.messages)
      ..addColumns([_db.messages.id])
      ..where(
        _db.messages.branchId.equals(branchId) &
            _db.messages.role.equals('user'),
      )
      ..limit(1);
    return await query.getSingleOrNull() != null;
  }

  /// Lightweight index (id, branch, role) across the whole chat. It is enough
  /// to map answer variants without transferring every branch's full text and
  /// attachments to the UI isolate.
  Stream<List<dm.Message>> watchMessageIndex(int chatId) {
    final query = _db.selectOnly(_db.messages)
      ..addColumns([_db.messages.id, _db.messages.branchId, _db.messages.role])
      ..where(_db.messages.chatId.equals(chatId))
      ..orderBy([OrderingTerm.asc(_db.messages.id)]);
    return query.watch().map(
      (rows) => <dm.Message>[
        for (final row in rows)
          dm.Message(
            id: row.read(_db.messages.id)!,
            chatId: chatId,
            branchId: row.read(_db.messages.branchId)!,
            role: row.read(_db.messages.role)!,
            content: '',
            createdAt: DateTime.fromMillisecondsSinceEpoch(0),
          ),
      ],
    );
  }

  Future<List<dm.Message>> messagesInBranch(
    int branchId, {
    bool resolveAttachments = true,
  }) async {
    final query = _db.select(_db.messages)
      ..where((t) => t.branchId.equals(branchId))
      ..orderBy([(t) => OrderingTerm.asc(t.id)]);
    final rows = await query.get();
    return resolveAttachments
        ? _resolve(rows)
        : rows.map(dm.Message.fromRow).toList();
  }

  Future<int> insertMessage({
    required int chatId,
    required int branchId,
    required String role,
    String content = '',
    String? model,
    int? parentId,
    String? attachments,
    String? reasoningText,
    int? reasoningTokens,
  }) async {
    final storedAttachments = await _normalizeAttachments(attachments);
    return _db.transaction(() async {
      final now = DateTime.now();
      final id = await _db
          .into(_db.messages)
          .insert(
            MessagesCompanion.insert(
              chatId: chatId,
              branchId: branchId,
              parentId: Value(parentId),
              role: role,
              content: Value(content),
              model: Value(model),
              reasoningText: Value(reasoningText),
              reasoningTokens: Value(reasoningTokens),
              attachments: Value(storedAttachments),
              createdAt: Value(now),
            ),
          );
      if (role == 'user') {
        await (_db.update(_db.chats)..where((t) => t.id.equals(chatId))).write(
          ChatsCompanion(lastUserAt: Value(now), lastUserMessageId: Value(id)),
        );
      }
      return id;
    });
  }

  Future<void> insertAgentToolBatch({
    required int chatId,
    required int branchId,
    required int assistantId,
    required List<String> contents,
    String? reasoningText,
    int? reasoningTokens,
  }) => _db.batch((batch) {
    batch.insertAll(_db.messages, [
      for (final (index, content) in contents.indexed)
        MessagesCompanion.insert(
          chatId: chatId,
          branchId: branchId,
          role: 'tool',
          parentId: Value(assistantId),
          content: Value(content),
          reasoningText: Value(index == 0 ? reasoningText : null),
          reasoningTokens: Value(index == 0 ? reasoningTokens : null),
        ),
    ]);
  });

  Future<void> setContent(
    int messageId,
    String content, {
    String? reasoningText,
    int? reasoningTokens,
    String? model,
  }) {
    return (_db.update(
      _db.messages,
    )..where((t) => t.id.equals(messageId))).write(
      MessagesCompanion(
        content: Value(content),
        errorType: const Value(null),
        errorDetails: const Value(null),
        model: Value.absentIfNull(model),
        reasoningText: Value(reasoningText),
        reasoningTokens: Value(reasoningTokens),
      ),
    );
  }

  Future<void> setError(
    int messageId, {
    String? content,
    String? reasoningText,
    int? reasoningTokens,
    String? model,
    required String? errorType,
    required String? errorDetails,
  }) {
    return (_db.update(
      _db.messages,
    )..where((t) => t.id.equals(messageId))).write(
      MessagesCompanion(
        content: content == null ? const Value.absent() : Value(content),
        model: Value.absentIfNull(model),
        reasoningText: Value(reasoningText),
        reasoningTokens: Value(reasoningTokens),
        errorType: Value(errorType),
        errorDetails: Value(errorDetails),
      ),
    );
  }

  Future<void> deleteMessage(int messageId) {
    return (_db.delete(
      _db.messages,
    )..where((t) => t.id.equals(messageId))).go();
  }
}
