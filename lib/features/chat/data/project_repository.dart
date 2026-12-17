import 'dart:convert';

import 'package:drift/drift.dart';

import '../../../core/storage/db.dart';
import '../domain/models.dart' as dm;
import 'message_repository.dart';

extension ProjectDocumentAttachment on ProjectDocumentRow {
  dm.ChatAttachment? get file =>
      dm.Message.parseAttachments(attachments).firstOrNull;
}

class ProjectRepository {
  ProjectRepository(this._db) : _files = MessageRepository(_db);

  final AppDatabase _db;
  final MessageRepository _files;
  static const maxReferenceLength = 48 * 1024;
  static const maxFileBytes = 20 * 1024 * 1024;

  Stream<List<ChatProjectRow>> watchProjects() => (_db.select(
    _db.chatProjects,
  )..orderBy([(p) => OrderingTerm.asc(p.name)])).watch();

  Future<ChatProjectRow?> getProject(int id) => (_db.select(
    _db.chatProjects,
  )..where((p) => p.id.equals(id))).getSingleOrNull();

  Future<int> saveProject({
    int? id,
    required String name,
    required String instructions,
    String? providerId,
    String? modelId,
  }) async {
    final project = ChatProjectsCompanion.insert(
      name: name.trim(),
      instructions: Value(instructions.trim()),
      providerId: Value(providerId),
      modelId: Value(modelId),
    );
    if (id == null) return _db.into(_db.chatProjects).insert(project);
    await (_db.update(
      _db.chatProjects,
    )..where((p) => p.id.equals(id))).write(project);
    return id;
  }

  Future<void> deleteProject(int id) => _db.transaction(() async {
    await (_db.update(_db.chats)..where((t) => t.projectId.equals(id))).write(
      const ChatsCompanion(projectId: Value(null)),
    );
    await (_db.delete(
      _db.projectDocuments,
    )..where((d) => d.projectId.equals(id))).go();
    await (_db.delete(_db.chatProjects)..where((p) => p.id.equals(id))).go();
  });

  Stream<List<ProjectDocumentRow>> watchDocuments(int projectId) =>
      _documents(projectId).watch();

  Future<String> getReferenceText(int projectId) =>
      _referenceDocuments(projectId).get().then(_referenceText);

  Stream<String> watchReferenceText(int projectId) =>
      _referenceDocuments(projectId).watch().map(_referenceText);

  Selectable<QueryRow> _referenceDocuments(int projectId) => _db.customSelect(
    '''
    WITH context AS (
      SELECT id, name, content, attachments, coalesce(sum(length(content) + length(name) + 6)
        OVER (ORDER BY id ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING), 0) AS preceding
      FROM project_documents WHERE project_id = ? AND content != ''
    )
    SELECT name, content, attachments FROM context WHERE preceding < ? ORDER BY id
    ''',
    variables: [Variable(projectId), Variable(maxReferenceLength)],
    readsFrom: {_db.projectDocuments},
  );

  String _referenceText(List<QueryRow> documents) {
    final text = StringBuffer();
    for (final doc in documents) {
      final remaining = maxReferenceLength - text.length;
      final file = dm.Message.parseAttachments(
        doc.readNullable<String>('attachments'),
      ).firstOrNull;
      final hash = file?.blobRef;
      final citation = file?.isPdf == true && hash != null
          ? '${dm.pdfCitationInstructions(hash)}\n\n'
          : '';
      final heading = '### ${doc.read<String>('name')}\n$citation';
      if (remaining <= heading.length + 3) break;
      final content = doc.read<String>('content');
      final available = remaining - heading.length - 3;
      text
        ..write(heading)
        ..writeln(limitReferenceText(content, available))
        ..writeln();
    }
    return text.toString();
  }

  static String limitReferenceText(String content, int limit) {
    if (content.length <= limit) return content;
    var end = limit - 1;
    if (end > 0 &&
        content.codeUnitAt(end) >= 0xdc00 &&
        content.codeUnitAt(end) <= 0xdfff) {
      end--;
    }
    return '${content.substring(0, end)}…';
  }

  Future<dm.ChatAttachment?> findPdf(int projectId, String hash) async {
    for (final file in await _filesFor(projectId)) {
      if (file.isPdf && file.blobRef == hash) return file;
    }
    return null;
  }

  Future<List<dm.ChatAttachment>> getMediaAttachments(
    int projectId,
    bool Function(dm.ChatAttachment) supports,
  ) async {
    var remaining = ((maxFileBytes + 2) ~/ 3) * 4;
    final selected = <dm.ChatAttachment>[];
    for (final file in await _filesFor(projectId)) {
      if (file.blobRef == null ||
          !supports(file) ||
          !(file.isImage || file.isAudio || file.isVideo) ||
          file.encodedLength <= 0 ||
          file.encodedLength > remaining) {
        continue;
      }
      selected.add(file);
      remaining -= file.encodedLength;
    }
    final blobs = await _files.loadAttachmentData({
      for (final file in selected) file.blobRef!,
    });
    return [
      for (final file in selected)
        if (blobs[file.blobRef] case final data?) file.withData(data),
    ];
  }

  Future<List<dm.ChatAttachment>> _filesFor(int projectId) async {
    final column = _db.projectDocuments.attachments;
    final query = _db.selectOnly(_db.projectDocuments)
      ..addColumns([column])
      ..where(
        _db.projectDocuments.projectId.equals(projectId) & column.isNotNull(),
      )
      ..orderBy([OrderingTerm.asc(_db.projectDocuments.id)]);
    return [
      for (final row in await query.get())
        ...dm.Message.parseAttachments(row.read(column)),
    ];
  }

  SimpleSelectStatement<ProjectDocuments, ProjectDocumentRow> _documents(
    int projectId,
  ) => _db.select(_db.projectDocuments)
    ..where((d) => d.projectId.equals(projectId))
    ..orderBy([(d) => OrderingTerm.asc(d.id)]);

  Future<void> saveDocument(
    int projectId,
    String name,
    String content, {
    dm.ChatAttachment? file,
  }) async {
    await _db.transaction(() async {
      if (await getProject(projectId) == null) {
        throw StateError('Project removed');
      }
      final metadata = file == null
          ? null
          : jsonEncode([await _files.storeAttachment(file)]);
      await _db
          .into(_db.projectDocuments)
          .insert(
            ProjectDocumentsCompanion.insert(
              projectId: projectId,
              name: name,
              content: limitReferenceText(content, maxReferenceLength),
              attachments: Value(metadata),
            ),
          );
    });
  }

  Future<void> deleteDocument(int projectId, int documentId) =>
      (_db.delete(_db.projectDocuments)..where(
            (d) => d.id.equals(documentId) & d.projectId.equals(projectId),
          ))
          .go();
}
