import 'dart:convert';

import 'package:crypto/crypto.dart';
import 'package:drift/drift.dart';
import 'package:drift/native.dart';
import 'package:drift_flutter/drift_flutter.dart';

part 'db.g.dart';

class Chats extends Table {
  IntColumn get id => integer().autoIncrement()();
  TextColumn get title => text().withDefault(const Constant('New chat'))();
  TextColumn get systemPrompt => text().nullable()();
  IntColumn get activeBranchId => integer().nullable()();
  DateTimeColumn get createdAt => dateTime().withDefault(currentDateAndTime)();
  DateTimeColumn get lastUserAt => dateTime().nullable()();
  IntColumn get lastUserMessageId => integer().nullable()();
  IntColumn get projectId => integer().nullable()();

  /// Cumulative usage reported by the provider (or estimated locally).
  IntColumn get usageCacheRead => integer().nullable()();
  IntColumn get usageInput => integer().withDefault(const Constant(0))();
  IntColumn get usageOutput => integer().withDefault(const Constant(0))();
  IntColumn get usageThinking => integer().withDefault(const Constant(0))();
}

@DataClassName('ChatProjectRow')
class ChatProjects extends Table {
  IntColumn get id => integer().autoIncrement()();
  TextColumn get name => text()();
  TextColumn get instructions => text().withDefault(const Constant(''))();
  TextColumn get providerId => text().nullable()();
  TextColumn get modelId => text().nullable()();
}

@DataClassName('ProjectDocumentRow')
class ProjectDocuments extends Table {
  IntColumn get id => integer().autoIncrement()();
  IntColumn get projectId => integer()();
  TextColumn get name => text()();
  TextColumn get content => text()();
  TextColumn get attachments => text().nullable()();
}

@DataClassName('Branch')
class Branches extends Table {
  IntColumn get id => integer().autoIncrement()();
  IntColumn get chatId => integer()();
  TextColumn get name => text().withDefault(const Constant('main'))();
  IntColumn get forkedFromMessageId => integer().nullable()();
  TextColumn get forkKind => text().nullable()();
  DateTimeColumn get createdAt => dateTime().withDefault(currentDateAndTime)();
}

class Messages extends Table {
  IntColumn get id => integer().autoIncrement()();
  IntColumn get chatId => integer()();
  IntColumn get branchId => integer()();
  IntColumn get parentId => integer().nullable()();
  TextColumn get role => text()();
  TextColumn get content => text().withDefault(const Constant(''))();

  /// JSON array of {@link ChatAttachment} objects (base64 payloads) —
  /// added in schema v2 for multimodal input.
  TextColumn get attachments => text().nullable()();
  TextColumn get model => text().nullable()();
  TextColumn get errorType => text().nullable()();
  TextColumn get errorDetails => text().nullable()();
  TextColumn get reasoningText => text().nullable()();
  IntColumn get reasoningTokens => integer().nullable()();
  DateTimeColumn get createdAt => dateTime().withDefault(currentDateAndTime)();
}

/// Content-addressed attachment payloads (base64), shared by every message and
/// branch that references the same file.
@DataClassName('AttachmentBlob')
class AttachmentBlobs extends Table {
  TextColumn get hash => text()();
  TextColumn get data => text()();

  @override
  Set<Column> get primaryKey => {hash};
}

/// User-defined providers (never holds API keys).
///
/// `baseUrlOverride` is a legacy column from the preset-provider era; the
/// migration (schema v3 -> v4) copies it into [baseUrl] and fills
/// [name]/[format] from the old registry.
@DataClassName('ProviderConfig')
class ProvidersConfig extends Table {
  IntColumn get id => integer().autoIncrement()();
  TextColumn get providerId => text().unique()();
  TextColumn get baseUrlOverride => text().nullable()();
  TextColumn get name => text().withDefault(const Constant(''))();
  TextColumn get baseUrl => text().withDefault(const Constant(''))();
  TextColumn get userAgent => text().nullable()();
  BoolColumn get usesResponsesApi =>
      boolean().withDefault(const Constant(false))();
  BoolColumn get usesApiKeyHeader =>
      boolean().withDefault(const Constant(false))();
  TextColumn get format => text().withDefault(const Constant('openai'))();
}

@DriftDatabase(
  tables: [
    Chats,
    Messages,
    Branches,
    ProvidersConfig,
    AttachmentBlobs,
    ChatProjects,
    ProjectDocuments,
  ],
)
class AppDatabase extends _$AppDatabase {
  AppDatabase() : super(driftDatabase(name: 'anychat'));

  /// In-memory database for unit tests.
  AppDatabase.memory() : super(NativeDatabase.memory());

  @override
  int get schemaVersion => 13;

  bool supportsMessageSearch = false;

  @override
  MigrationStrategy get migration => MigrationStrategy(
    onCreate: (m) async {
      await m.createAll();
      await _ensureIndexes();
      await _createMessageSearch();
    },
    onUpgrade: (m, from, to) async {
      if (from < 2) {
        await m.addColumn(messages, messages.attachments);
      }
      if (from < 3) {
        await m.addColumn(chats, chats.usageInput);
        await m.addColumn(chats, chats.usageOutput);
        await m.addColumn(chats, chats.usageThinking);
      }
      if (from < 9) {
        await m.addColumn(messages, messages.reasoningText);
        await m.addColumn(messages, messages.reasoningTokens);
      }
      if (from < 8) {
        await m.addColumn(providersConfig, providersConfig.userAgent);
      }
      if (from < 7) {
        await m.addColumn(providersConfig, providersConfig.usesResponsesApi);
      }
      if (from < 6) {
        await m.addColumn(chats, chats.usageCacheRead);
      }
      if (from < 5) {
        await m.addColumn(providersConfig, providersConfig.usesApiKeyHeader);
      }
      if (from < 4) {
        await m.addColumn(providersConfig, providersConfig.name);
        await m.addColumn(providersConfig, providersConfig.baseUrl);
        await m.addColumn(providersConfig, providersConfig.format);
        await _backfillCustomProviders();
      }
      if (from < 10) {
        await _ensureIndexes();
      }
      if (from < 11) {
        await m.createTable(attachmentBlobs);
        await _migrateAttachmentsToBlobs();
      }
      if (from < 12) {
        await m.addColumn(chats, chats.lastUserAt);
        await m.addColumn(chats, chats.lastUserMessageId);
        await m.addColumn(chats, chats.projectId);
        await m.addColumn(branches, branches.forkKind);
        await m.createTable(chatProjects);
        await m.createTable(projectDocuments);
        await customStatement('''
          UPDATE chats SET (last_user_at, last_user_message_id) = (
            SELECT created_at, id FROM messages
            WHERE chat_id = chats.id AND role = 'user'
            ORDER BY created_at DESC, id DESC LIMIT 1
          )
          ''');
        await _createMessageSearch();
      }
      if (from == 12) {
        await m.addColumn(projectDocuments, projectDocuments.attachments);
      }
    },
    beforeOpen: (_) async {
      supportsMessageSearch =
          (await customSelect(
            "SELECT 1 FROM sqlite_master WHERE name = 'message_search'",
          ).getSingleOrNull()) !=
          null;
    },
  );

  Future<void> _createMessageSearch() async {
    await customStatement('''
      CREATE INDEX IF NOT EXISTS idx_chats_activity ON chats
        (coalesce(last_user_at, created_at) DESC, last_user_message_id DESC, id DESC)
      ''');
    try {
      await customStatement(
        'CREATE VIRTUAL TABLE message_search USING fts5(content)',
      );
    } on SqliteException catch (error) {
      if (!error.message.contains('no such module')) rethrow;
      return;
    }
    await customStatement('''
      INSERT INTO message_search(rowid, content)
      SELECT id, content FROM messages
      WHERE role IN ('user', 'assistant') AND content != ''
      ''');
    await customStatement('''
      INSERT INTO message_search(rowid, content) SELECT -id, title FROM chats
      ''');
    await customStatement('''
      CREATE TRIGGER chat_search_insert AFTER INSERT ON chats
        BEGIN
          INSERT INTO message_search(rowid, content) VALUES (-NEW.id, NEW.title);
        END
      ''');
    await customStatement('''
      CREATE TRIGGER chat_search_delete AFTER DELETE ON chats
        BEGIN
          DELETE FROM message_search WHERE rowid = -OLD.id;
        END
      ''');
    await customStatement('''
      CREATE TRIGGER chat_search_update AFTER UPDATE OF title ON chats
        BEGIN
          DELETE FROM message_search WHERE rowid = -OLD.id;
          INSERT INTO message_search(rowid, content) VALUES (-NEW.id, NEW.title);
        END
      ''');
    await customStatement('''
      CREATE TRIGGER message_search_insert AFTER INSERT ON messages
        WHEN NEW.role IN ('user', 'assistant') AND NEW.content != ''
        BEGIN
          INSERT INTO message_search(rowid, content) VALUES (NEW.id, NEW.content);
        END
      ''');
    await customStatement('''
      CREATE TRIGGER message_search_delete AFTER DELETE ON messages
        WHEN OLD.role IN ('user', 'assistant') AND OLD.content != ''
        BEGIN
          DELETE FROM message_search WHERE rowid = OLD.id;
        END
      ''');
    await customStatement('''
      CREATE TRIGGER message_search_update AFTER UPDATE OF content, role ON messages
        BEGIN
          DELETE FROM message_search WHERE rowid = OLD.id;
          INSERT INTO message_search(rowid, content)
            SELECT NEW.id, NEW.content
            WHERE NEW.role IN ('user', 'assistant') AND NEW.content != '';
        END
      ''');
  }

  /// Moves inline base64 attachment payloads into the shared blob table and
  /// leaves small content-hash references in `messages.attachments`.
  Future<void> _migrateAttachmentsToBlobs() async {
    final knownHashes = <String>{};
    final existing = await customSelect('SELECT hash FROM attachment_blobs')
        .get();
    knownHashes.addAll(existing.map((row) => row.read<String>('hash')));

    var lastId = 0;
    while (true) {
      final rows = await customSelect(
        'SELECT id, attachments FROM messages '
        "WHERE id > ? AND attachments IS NOT NULL AND attachments != '' "
        'ORDER BY id LIMIT 10',
        variables: [Variable<int>(lastId)],
        readsFrom: {messages},
      ).get();
      if (rows.isEmpty) break;
      for (final row in rows) {
        final id = row.read<int>('id');
        lastId = id;
        final raw = row.read<String>('attachments');
        final List<dynamic> decoded;
        try {
          final value = jsonDecode(raw);
          if (value is! List) continue;
          decoded = value;
        } on FormatException {
          continue;
        }
        var changed = false;
        final out = <dynamic>[];
        for (final item in decoded) {
          if (item is Map && item['data'] is String && item['ref'] is! String) {
            final data = item['data'] as String;
            if (data.isEmpty) {
              out.add(item);
              continue;
            }
            final hash = sha256.convert(utf8.encode(data)).toString();
            if (knownHashes.add(hash)) {
              await into(attachmentBlobs).insert(
                AttachmentBlobsCompanion.insert(hash: hash, data: data),
                mode: InsertMode.insertOrIgnore,
              );
            }
            out.add(<String, dynamic>{
              'mime': item['mime'] ?? 'application/octet-stream',
              'name': item['name'] ?? 'file',
              'ref': hash,
              'length': data.length,
            });
            changed = true;
          } else {
            out.add(item);
          }
        }
        if (changed) {
          await (update(messages)..where((t) => t.id.equals(id))).write(
            MessagesCompanion(attachments: Value(jsonEncode(out))),
          );
        }
      }
    }
  }

  /// Speeds up the per-chat and per-branch lookups used while opening a chat
  /// and streaming replies. Safe to call repeatedly.
  Future<void> _ensureIndexes() async {
    await customStatement(
      'CREATE INDEX IF NOT EXISTS idx_messages_chat_id ON messages (chat_id)',
    );
    await customStatement(
      'CREATE INDEX IF NOT EXISTS idx_messages_branch_id ON messages (branch_id)',
    );
    await customStatement(
      'CREATE INDEX IF NOT EXISTS idx_branches_chat_id ON branches (chat_id)',
    );
  }

  /// Fills the new custom-provider columns for rows created while presets
  /// still existed (keeps the stored API keys working under the same id).
  Future<void> _backfillCustomProviders() async {
    final rows = await select(providersConfig).get();
    for (final row in rows) {
      final legacy = _legacyProviders[row.providerId];
      if (legacy == null) continue;
      await (update(providersConfig)..where((t) => t.id.equals(row.id))).write(
        ProvidersConfigCompanion(
          name: Value(legacy.name),
          baseUrl: Value(row.baseUrlOverride ?? legacy.baseUrl),
          format: Value(legacy.format),
        ),
      );
    }
  }
}

/// Old built-in registry, used only to migrate existing installations.
const Map<String, ({String name, String baseUrl, String format})>
_legacyProviders = <String, ({String name, String baseUrl, String format})>{
  'openai': (
    name: 'OpenAI',
    baseUrl: 'https://api.openai.com/v1',
    format: 'openai',
  ),
  'openrouter': (
    name: 'OpenRouter',
    baseUrl: 'https://openrouter.ai/api/v1',
    format: 'openai',
  ),
  'deepseek': (
    name: 'DeepSeek',
    baseUrl: 'https://api.deepseek.com/v1',
    format: 'openai',
  ),
  'xiaomi': (
    name: 'Xiaomi MiMo',
    baseUrl: 'https://api.xiaomimimo.com/v1',
    format: 'openai',
  ),
  'together': (
    name: 'Together AI',
    baseUrl: 'https://api.together.xyz/v1',
    format: 'openai',
  ),
  'groq': (
    name: 'Groq',
    baseUrl: 'https://api.groq.com/openai/v1',
    format: 'openai',
  ),
  'fireworks': (
    name: 'Fireworks',
    baseUrl: 'https://api.fireworks.ai/inference/v1',
    format: 'openai',
  ),
  'novita': (
    name: 'Novita AI',
    baseUrl: 'https://api.novita.ai/v3/openai',
    format: 'openai',
  ),
  'deepinfra': (
    name: 'DeepInfra',
    baseUrl: 'https://api.deepinfra.com/v1/openai',
    format: 'openai',
  ),
  'mistral': (
    name: 'Mistral',
    baseUrl: 'https://api.mistral.ai/v1',
    format: 'openai',
  ),
  'xai': (name: 'xAI', baseUrl: 'https://api.x.ai/v1', format: 'openai'),
  'perplexity': (
    name: 'Perplexity',
    baseUrl: 'https://api.perplexity.ai',
    format: 'openai',
  ),
  'hyperbolic': (
    name: 'Hyperbolic',
    baseUrl: 'https://api.hyperbolic.xyz/v1',
    format: 'openai',
  ),
  'cerebras': (
    name: 'Cerebras',
    baseUrl: 'https://api.cerebras.ai/v1',
    format: 'openai',
  ),
  'sambanova': (
    name: 'SambaNova',
    baseUrl: 'https://api.sambanova.ai/v1',
    format: 'openai',
  ),
  'lambda': (
    name: 'Lambda',
    baseUrl: 'https://api.lambdalabs.com/v1',
    format: 'openai',
  ),
  'cohere': (
    name: 'Cohere',
    baseUrl: 'https://api.cohere.com/compatibility/v1',
    format: 'openai',
  ),
  'ollama': (
    name: 'Ollama (local)',
    baseUrl: 'http://10.0.2.2:11434/v1',
    format: 'openai',
  ),
  'vercel': (
    name: 'Vercel AI Gateway',
    baseUrl: 'https://ai-gateway.vercel.sh/v1',
    format: 'openai',
  ),
  'anthropic': (
    name: 'Anthropic',
    baseUrl: 'https://api.anthropic.com/v1',
    format: 'anthropic',
  ),
  'gemini': (
    name: 'Google Gemini',
    baseUrl: 'https://generativelanguage.googleapis.com/v1beta',
    format: 'gemini',
  ),
};
