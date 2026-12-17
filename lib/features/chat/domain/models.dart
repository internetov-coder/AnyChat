import '../../../core/storage/db.dart' as db;

import 'dart:convert';

/// Domain models for the chat feature.
///
/// Deliberately hand-written instead of reusing the drift row classes:
/// `riverpod_generator` cannot resolve types generated into `db.g.dart`
/// (a `part` file), which failed with `InvalidTypeException` during
/// code generation. Repositories map rows via the `fromRow` factories.
class Chat {
  const Chat({
    required this.id,
    required this.title,
    this.systemPrompt,
    this.activeBranchId,
    required this.createdAt,
    this.lastUserAt,
    this.projectId,
    this.usageInput = 0,
    this.usageOutput = 0,
    this.usageThinking = 0,
    this.usageCacheRead,
  });

  final int id;
  final String title;
  final String? systemPrompt;
  final int? activeBranchId;
  final DateTime createdAt;
  final DateTime? lastUserAt;
  final int? projectId;

  DateTime get activityAt => lastUserAt ?? createdAt;

  /// Cumulative usage over the whole chat (reported or estimated).
  final int usageInput;
  final int usageOutput;
  final int usageThinking;
  final int? usageCacheRead;

  factory Chat.fromRow(db.Chat row) => Chat(
    id: row.id,
    title: row.title,
    systemPrompt: row.systemPrompt,
    activeBranchId: row.activeBranchId,
    createdAt: row.createdAt,
    lastUserAt: row.lastUserAt,
    projectId: row.projectId,
    usageInput: row.usageInput,
    usageOutput: row.usageOutput,
    usageThinking: row.usageThinking,
    usageCacheRead: row.usageCacheRead,
  );
}

String pdfCitationInstructions(String hash) =>
    'To cite a page from this file, use a Markdown link '
    '[page N](anychat-pdf:$hash#N), with the actual page number.';

/// One file attachment carried by a message (photos, video, audio).
class ChatAttachment {
  const ChatAttachment({
    required this.mimeType,
    required this.name,
    required this.data,
    this.blobRef,
    this.storedLength,
    this.documentText,
  });

  /// e.g. `image/png`, `video/mp4`, `audio/mpeg`.
  final String mimeType;

  /// Original file name, shown in chips and bubbles.
  final String name;

  /// Base64 payload.
  final String data;
  final String? blobRef;
  final int? storedLength;
  final String? documentText;
  int get encodedLength => storedLength ?? data.length;

  ChatAttachment withData(String payload) => ChatAttachment(
    mimeType: mimeType,
    name: name,
    data: payload,
    blobRef: blobRef,
    storedLength: storedLength,
    documentText: documentText,
  );

  factory ChatAttachment.fromBytes({
    required String mimeType,
    required String name,
    required List<int> bytes,
  }) =>
      ChatAttachment(mimeType: mimeType, name: name, data: base64Encode(bytes));

  factory ChatAttachment.fromJson(
    Map<String, dynamic> json, {
    Map<String, String> blobs = const <String, String>{},
  }) => ChatAttachment(
    mimeType: json['mime'] is String
        ? json['mime'] as String
        : 'application/octet-stream',
    name: json['name'] is String ? json['name'] as String : 'file',
    blobRef: json['ref'] is String ? json['ref'] as String : null,
    storedLength: json['length'] is int ? json['length'] as int : null,
    documentText: json['documentText'] is String
        ? json['documentText'] as String
        : null,
    data: json['data'] is String
        ? json['data'] as String
        : switch (json['ref']) {
            final String ref => blobs[ref] ?? '',
            _ => '',
          },
  );

  Map<String, dynamic> toJson() => <String, dynamic>{
    'mime': mimeType,
    'name': name,
    'data': data,
    if (documentText != null) 'documentText': documentText,
  };

  String get kind => mimeType.split('/').first;

  bool get isPdf => mimeType == 'application/pdf';

  bool get isText => mimeType == 'text/plain' || isPdf && documentText != null;

  String? get textContent {
    if (isPdf) {
      final text = documentText;
      if (text == null || blobRef == null) return text;
      return '${pdfCitationInstructions(blobRef!)}\n\n$text';
    }
    if (!isText) return null;
    try {
      final value = utf8.decode(base64Decode(data));
      if (value.codeUnits.any(
        (unit) => unit < 32 && unit != 9 && unit != 10 && unit != 13,
      )) {
        return null;
      }
      return value;
    } on FormatException {
      return null;
    }
  }

  bool get isImage => kind == 'image';
  bool get isVideo => kind == 'video';
  bool get isAudio => kind == 'audio';
}

class ChatTranscript {
  const ChatTranscript(this.messages, {this.hasOlder = false});

  final List<Message> messages;
  final bool hasOlder;
}

class Message {
  const Message({
    required this.id,
    required this.chatId,
    required this.branchId,
    this.parentId,
    required this.role,
    this.content = '',
    this.reasoningText,
    this.reasoningTokens,
    this.model,
    this.errorType,
    this.errorDetails,
    this.attachments = const <ChatAttachment>[],
    required this.createdAt,
  });

  final int id;
  final int chatId;
  final int branchId;
  final int? parentId;

  /// `system`, `user` or `assistant`.
  final String role;
  final String content;
  final String? reasoningText;
  final int? reasoningTokens;
  final String? model;

  /// [ApiErrorType.name] of the last failure, if the reply failed.
  final String? errorType;
  final String? errorDetails;

  /// Media attached to a user message (empty for text-only messages).
  final List<ChatAttachment> attachments;

  final DateTime createdAt;

  /// Copy with fresh content, used to show the streamed answer until the
  /// stored row catches up.
  Message withContent(String newContent, {String? newReasoning}) => Message(
    id: id,
    chatId: chatId,
    branchId: branchId,
    parentId: parentId,
    role: role,
    content: newContent,
    reasoningText: newReasoning ?? reasoningText,
    reasoningTokens: reasoningTokens,
    model: model,
    errorType: errorType,
    errorDetails: errorDetails,
    attachments: attachments,
    createdAt: createdAt,
  );

  factory Message.fromRow(
    db.Message row, {
    Map<String, String> blobs = const <String, String>{},
  }) => Message(
    id: row.id,
    chatId: row.chatId,
    branchId: row.branchId,
    parentId: row.parentId,
    role: row.role,
    content: row.content,
    reasoningText: row.reasoningText,
    reasoningTokens: row.reasoningTokens,
    model: row.model,
    errorType: row.errorType,
    errorDetails: row.errorDetails,
    attachments: parseAttachments(row.attachments, blobs: blobs),
    createdAt: row.createdAt,
  );

  /// Lenient JSON parse: malformed payloads yield no attachments.
  static List<ChatAttachment> parseAttachments(
    String? raw, {
    Map<String, String> blobs = const <String, String>{},
  }) {
    if (raw == null || raw.isEmpty) return const <ChatAttachment>[];
    try {
      final decoded = jsonDecode(raw);
      if (decoded is List) {
        return <ChatAttachment>[
          for (final item in decoded)
            if (item is Map<String, dynamic>)
              ChatAttachment.fromJson(item, blobs: blobs),
        ];
      }
    } on FormatException {
      return const <ChatAttachment>[];
    }
    return const <ChatAttachment>[];
  }

  /// Content hashes referenced by stored attachments.
  static Set<String> attachmentRefs(String? raw) {
    if (raw == null || raw.isEmpty) return const <String>{};
    try {
      final decoded = jsonDecode(raw);
      if (decoded is List) {
        return <String>{
          for (final item in decoded)
            if (item is Map && item['ref'] is String) item['ref'] as String,
        };
      }
    } on FormatException {
      return const <String>{};
    }
    return const <String>{};
  }

  /// Serializes [attachments] for the storage layer.
  static String? encodeAttachments(List<ChatAttachment> attachments) {
    if (attachments.isEmpty) return null;
    return jsonEncode(<Map<String, dynamic>>[
      for (final a in attachments) a.toJson(),
    ]);
  }
}

class Branch {
  const Branch({
    required this.id,
    required this.chatId,
    this.name = 'main',
    this.forkedFromMessageId,
    this.forkKind,
    required this.createdAt,
  });

  final int id;
  final int chatId;
  final String name;
  final int? forkedFromMessageId;
  final String? forkKind;
  final DateTime createdAt;

  factory Branch.fromRow(db.Branch row) => Branch(
    id: row.id,
    chatId: row.chatId,
    name: row.name,
    forkedFromMessageId: row.forkedFromMessageId,
    forkKind: row.forkKind,
    createdAt: row.createdAt,
  );
}

typedef ChatSearchHit = ({
  int chatId,
  int? branchId,
  int? messageId,
  String title,
  String? excerpt,
});

/// Derives a chat title from the first user message: whitespace-normalized
/// and cut at a word boundary around 40 characters.
String deriveChatTitle(String text) {
  final normalized = text.replaceAll(RegExp(r'\s+'), ' ').trim();
  if (normalized.isEmpty) return 'New chat';
  if (normalized.length <= 40) return normalized;
  final cut = normalized.substring(0, 40);
  final lastSpace = cut.lastIndexOf(' ');
  if (lastSpace > 10) return cut.substring(0, lastSpace).trimRight();
  return cut.trimRight();
}

String deriveShortChatTitle(String text) {
  final normalized = text.replaceAll(RegExp(r'\s+'), ' ').trim();
  if (normalized.isEmpty) return 'New chat';
  final words = normalized.split(' ').take(6).join(' ');
  if (words.length <= 48) return words;
  final cut = words.substring(0, 48);
  final lastSpace = cut.lastIndexOf(' ');
  return (lastSpace > 12 ? cut.substring(0, lastSpace) : cut).trimRight();
}
