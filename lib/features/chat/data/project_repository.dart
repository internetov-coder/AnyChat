import 'package:drift/drift.dart';

import '../../../core/storage/db.dart';

class ProjectRepository {
  ProjectRepository(this._db);

  final AppDatabase _db;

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

  Future<String> getReferenceText(int projectId) async {
    final documents = await _documents(projectId).get();
    final text = StringBuffer();
    const maxLength = 48 * 1024;
    for (final doc in documents) {
      final remaining = maxLength - text.length;
      final heading = '### ${doc.name}\n';
      if (remaining <= heading.length + 3) break;
      final content = doc.content;
      final available = remaining - heading.length - 3;
      text
        ..write(heading)
        ..writeln(
          content.length > available
              ? '${String.fromCharCodes(content.runes.take(available ~/ 2))}…'
              : content,
        )
        ..writeln();
    }
    return text.toString();
  }

  SimpleSelectStatement<ProjectDocuments, ProjectDocumentRow> _documents(
    int projectId,
  ) => _db.select(_db.projectDocuments)
    ..where((d) => d.projectId.equals(projectId))
    ..orderBy([(d) => OrderingTerm.asc(d.id)]);

  Future<void> saveDocument(int projectId, String name, String content) async {
    if (content.length > 48 * 1024) {
      throw const FormatException('Document too large');
    }
    await _db.transaction(() async {
      if (await getProject(projectId) == null) {
        throw StateError('Project removed');
      }
      final length = _db.projectDocuments.content.length;
      final sum = length.sum();
      final query = _db.selectOnly(_db.projectDocuments)
        ..addColumns([sum])
        ..where(_db.projectDocuments.projectId.equals(projectId));
      final currentLength = (await query.getSingle()).read(sum) ?? 0;
      if (currentLength + content.length > 48 * 1024) {
        throw const FormatException('Project document limit exceeded');
      }
      await _db
          .into(_db.projectDocuments)
          .insert(
            ProjectDocumentsCompanion.insert(
              projectId: projectId,
              name: name,
              content: content,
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
