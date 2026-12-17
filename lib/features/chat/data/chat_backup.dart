import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:crypto/crypto.dart';
import 'package:drift/drift.dart';
import 'package:flutter/foundation.dart' show compute;

import '../../../core/storage/db.dart';
import '../domain/models.dart' as dm;

const _maxBackupBytes = 96 * 1024 * 1024;
const _backupFormat = 'anychat-backup';

typedef _Snapshot = Map<String, dynamic>;

class ChatBackup {
  ChatBackup(this._db);
  final AppDatabase _db;

  Future<Uint8List> export() async {
    final snapshot = await _db.transaction(() async {
      final chats = await _db.select(_db.chats).get();
      final projects = await _db.select(_db.chatProjects).get();
      final documents = await _db.select(_db.projectDocuments).get();
      final branches = await _db.select(_db.branches).get();
      final branchIds = {for (final branch in branches) branch.id};
      final messages = (await _db.select(_db.messages).get())
          .where((message) => branchIds.contains(message.branchId))
          .toList();
      final hashes = {
        for (final message in messages)
          ...dm.Message.attachmentRefs(message.attachments),
        for (final document in documents)
          ...dm.Message.attachmentRefs(document.attachments),
      }.toList();
      final blobs = <AttachmentBlob>[];
      var total = 0;
      for (var start = 0; start < hashes.length; start += 200) {
        final keys = hashes.skip(start).take(200).toList();
        final rows = await _db
            .customSelect(
              'SELECT coalesce(sum(octet_length(data)), 0) AS bytes '
              'FROM attachment_blobs WHERE hash IN (${List.filled(keys.length, '?').join(', ')})',
              variables: keys.map(Variable<String>.new).toList(),
              readsFrom: {_db.attachmentBlobs},
            )
            .getSingle();
        total += rows.read<int>('bytes');
        if (total > _maxBackupBytes) {
          throw const FormatException('Backup too large');
        }
        blobs.addAll(
          await (_db.select(
            _db.attachmentBlobs,
          )..where((t) => t.hash.isIn(keys))).get(),
        );
      }
      if (blobs.length != hashes.length) {
        throw const FormatException('Missing attachment');
      }
      return <String, dynamic>{
        'format': _backupFormat,
        'version': 2,
        'projects': [for (final row in projects) row.toJson()],
        'documents': [for (final row in documents) row.toJson()],
        'chats': [for (final row in chats) row.toJson()],
        'branches': [for (final row in branches) row.toJson()],
        'messages': [for (final row in messages) row.toJson()],
        'blobs': [for (final row in blobs) row.toJson()],
      };
    });
    return compute(_packBackup, snapshot);
  }

  Future<int> restore(Stream<List<int>> input) async {
    final compressed = _BoundedBytes();
    await for (final chunk in input) {
      compressed.add(chunk);
    }
    final data = await compute(_unpackBackup, compressed.takeBytes());
    List<T> rows<T>(String key, T Function(Map<String, dynamic>) parse) =>
        (data[key] as List)
            .map((row) => parse(row as Map<String, dynamic>))
            .toList();

    final projects = rows('projects', ChatProjectRow.fromJson);
    final documents = rows('documents', ProjectDocumentRow.fromJson);
    final chats = rows('chats', Chat.fromJson);
    final branches = rows('branches', Branch.fromJson);
    final messages = rows('messages', Message.fromJson)
      ..sort((a, b) => a.id.compareTo(b.id));
    final blobs = rows('blobs', AttachmentBlob.fromJson);

    return _db.transaction(() async {
      final projectIds = <int, int>{};
      final chatIds = <int, int>{};
      final branchIds = <int, int>{};
      final messageIds = <int, int>{};
      final availableProviders = {
        for (final row in await _db.select(_db.providersConfig).get())
          row.providerId,
      };

      for (final project in projects) {
        final pinned = availableProviders.contains(project.providerId);
        projectIds[project.id] = await _db
            .into(_db.chatProjects)
            .insert(
              ChatProjectsCompanion.insert(
                name: project.name,
                instructions: Value(project.instructions),
                providerId: Value(pinned ? project.providerId : null),
                modelId: Value(pinned ? project.modelId : null),
              ),
            );
      }
      for (final document in documents) {
        await _db
            .into(_db.projectDocuments)
            .insert(
              ProjectDocumentsCompanion.insert(
                projectId: _mapped(projectIds, document.projectId)!,
                name: document.name,
                content: document.content,
                attachments: Value(document.attachments),
              ),
            );
      }
      for (final chat in chats) {
        chatIds[chat.id] = await _db
            .into(_db.chats)
            .insert(
              ChatsCompanion.insert(
                title: Value(chat.title),
                systemPrompt: Value(chat.systemPrompt),
                createdAt: Value(chat.createdAt),
                lastUserAt: Value(chat.lastUserAt),
                projectId: Value(_mapped(projectIds, chat.projectId)),
                usageInput: Value(chat.usageInput),
                usageOutput: Value(chat.usageOutput),
                usageThinking: Value(chat.usageThinking),
                usageCacheRead: Value(chat.usageCacheRead),
              ),
            );
      }
      for (final branch in branches) {
        branchIds[branch.id] = await _db
            .into(_db.branches)
            .insert(
              BranchesCompanion.insert(
                chatId: _mapped(chatIds, branch.chatId)!,
                name: Value(branch.name),
                forkKind: Value(branch.forkKind),
                createdAt: Value(branch.createdAt),
              ),
            );
      }
      final branchesById = {for (final branch in branches) branch.id: branch};
      final messagesById = {
        for (final message in messages) message.id: message,
      };
      for (final message in messages) {
        if (branchesById[message.branchId]?.chatId != message.chatId) {
          throw const FormatException('Invalid message branch');
        }
        messageIds[message.id] = await _db
            .into(_db.messages)
            .insert(
              MessagesCompanion.insert(
                chatId: _mapped(chatIds, message.chatId)!,
                branchId: _mapped(branchIds, message.branchId)!,
                role: message.role,
                content: Value(message.content),
                model: Value(message.model),
                reasoningText: Value(message.reasoningText),
                reasoningTokens: Value(message.reasoningTokens),
                errorType: Value(message.errorType),
                errorDetails: Value(message.errorDetails),
                attachments: Value(message.attachments),
                createdAt: Value(message.createdAt),
              ),
            );
      }
      for (final message in messages) {
        final parent = message.parentId;
        if (parent != null) {
          if (messagesById[parent]?.branchId != message.branchId) {
            throw const FormatException('Invalid parent message');
          }
          await (_db.update(
            _db.messages,
          )..where((t) => t.id.equals(messageIds[message.id]!))).write(
            MessagesCompanion(parentId: Value(_mapped(messageIds, parent))),
          );
        }
      }
      for (final branch in branches) {
        final origin = branch.forkedFromMessageId;
        if (origin != null) {
          if (messagesById[origin]?.chatId != branch.chatId) {
            throw const FormatException('Invalid fork');
          }
          await (_db.update(
            _db.branches,
          )..where((t) => t.id.equals(branchIds[branch.id]!))).write(
            BranchesCompanion(
              forkedFromMessageId: Value(_mapped(messageIds, origin)),
            ),
          );
        }
      }
      for (final chat in chats) {
        if (chat.activeBranchId != null &&
            branchesById[chat.activeBranchId]?.chatId != chat.id) {
          throw const FormatException('Invalid active branch');
        }
        await (_db.update(
          _db.chats,
        )..where((t) => t.id.equals(chatIds[chat.id]!))).write(
          ChatsCompanion(
            activeBranchId: Value(_mapped(branchIds, chat.activeBranchId)),
            lastUserMessageId: Value(messageIds[chat.lastUserMessageId]),
          ),
        );
      }
      await _db.batch((batch) {
        batch.insertAll(
          _db.attachmentBlobs,
          blobs,
          mode: InsertMode.insertOrIgnore,
        );
      });
      return chats.length;
    });
  }

  static int? _mapped(Map<int, int> mappings, int? id) => id == null
      ? null
      : mappings[id] ??
            (throw const FormatException('Broken backup reference'));
}

Uint8List _packBackup(_Snapshot snapshot) {
  final bytes = utf8.encode(jsonEncode(snapshot));
  if (bytes.length > _maxBackupBytes) {
    throw const FormatException('Backup too large');
  }
  return Uint8List.fromList(gzip.encode(bytes));
}

_Snapshot _unpackBackup(Uint8List bytes) {
  final plain = _BoundedBytes();
  final decoder = gzip.decoder.startChunkedConversion(plain);
  decoder.add(bytes);
  decoder.close();
  final data = jsonDecode(utf8.decode(plain.takeBytes()));
  if (data is! Map<String, dynamic> ||
      data['format'] != _backupFormat ||
      (data['version'] != 1 && data['version'] != 2)) {
    throw const FormatException('Unknown backup format');
  }
  final referenced = <String>{};
  for (final table in ['messages', 'documents']) {
    for (final row in data[table] as List) {
      referenced.addAll(
        dm.Message.attachmentRefs(row['attachments'] as String?),
      );
    }
  }
  final found = <String>{};
  for (final blob in data['blobs'] as List) {
    final hash = blob['hash'] as String;
    final payload = blob['data'] as String;
    if (sha256.convert(utf8.encode(payload)).toString() != hash ||
        !referenced.contains(hash) ||
        !found.add(hash)) {
      throw const FormatException('Invalid attachment in backup');
    }
  }
  if (found.length != referenced.length) {
    throw const FormatException('Missing attachment');
  }
  for (final key in [
    'projects',
    'documents',
    'chats',
    'branches',
    'messages',
  ]) {
    final rows = data[key] as List;
    if ({for (final row in rows) row['id'] as int}.length != rows.length) {
      throw const FormatException('Duplicate backup IDs');
    }
  }
  return data;
}

class _BoundedBytes implements Sink<List<int>> {
  final _bytes = BytesBuilder(copy: false);

  @override
  void add(List<int> bytes) {
    if (_bytes.length + bytes.length > _maxBackupBytes) {
      throw const FormatException('Backup too large');
    }
    _bytes.add(bytes);
  }

  @override
  void close() {}

  Uint8List takeBytes() => _bytes.takeBytes();
}
