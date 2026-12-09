import 'package:drift/drift.dart';

import '../../../core/storage/db.dart';
import '../domain/models.dart' as dm;

class MessageRepository {
  MessageRepository(this._db);

  final AppDatabase _db;

  Stream<List<dm.Message>> watchMessages(int chatId) {
    final query = _db.select(_db.messages)
      ..where((t) => t.chatId.equals(chatId))
      ..orderBy([(t) => OrderingTerm.asc(t.id)]);
    return query.watch().map((rows) => rows.map(dm.Message.fromRow).toList());
  }

  /// Full messages of a single branch — everything the transcript renders.
  Stream<List<dm.Message>> watchBranchMessages(int branchId) {
    final query = _db.select(_db.messages)
      ..where((t) => t.branchId.equals(branchId))
      ..orderBy([(t) => OrderingTerm.asc(t.id)]);
    return query.watch().map((rows) => rows.map(dm.Message.fromRow).toList());
  }

  /// Lightweight index (id, branch, role) across the whole chat. It is enough
  /// to map answer variants without transferring every branch's full text and
  /// attachments to the UI isolate.
  Stream<List<dm.Message>> watchMessageIndex(int chatId) {
    final query = _db.selectOnly(_db.messages)
      ..addColumns([
        _db.messages.id,
        _db.messages.branchId,
        _db.messages.role,
      ])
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

  Future<List<dm.Message>> messagesInBranch(int branchId) {
    final query = _db.select(_db.messages)
      ..where((t) => t.branchId.equals(branchId))
      ..orderBy([(t) => OrderingTerm.asc(t.id)]);
    return query.get().then((rows) => rows.map(dm.Message.fromRow).toList());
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
  }) {
    return _db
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
            attachments: Value(attachments),
          ),
        );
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

  Future<void> updateMessageContent(int messageId, String content) {
    return (_db.update(
      _db.messages,
    )..where((t) => t.id.equals(messageId))).write(
      MessagesCompanion(content: Value(content)),
    );
  }

  /// Removes everything that followed [messageId] in the branch, used when an
  /// edited or regenerated message replaces the tail in place.
  Future<void> deleteMessagesAfter({
    required int branchId,
    required int messageId,
  }) {
    return (_db.delete(_db.messages)..where(
          (t) =>
              t.branchId.equals(branchId) & t.id.isBiggerThanValue(messageId),
        ))
        .go();
  }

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
