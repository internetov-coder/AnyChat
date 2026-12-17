import 'dart:convert';

import 'package:flutter/foundation.dart' show compute;
import 'package:flutter/services.dart';

import '../domain/archive_attachment.dart';
import '../domain/models.dart';

String? attachmentMediaType(String extension) => switch (extension) {
  'jpg' || 'jpeg' => 'image/jpeg',
  'png' => 'image/png',
  'webp' => 'image/webp',
  'gif' => 'image/gif',
  'mp4' => 'video/mp4',
  'mov' => 'video/quicktime',
  'webm' => 'video/webm',
  'mp3' => 'audio/mpeg',
  'wav' => 'audio/wav',
  _ => null,
};

String _projectText(Uint8List bytes) {
  const limit = 96 * 1024;
  final length = bytes.length.clamp(0, limit);
  final incomplete = bytes.length > limit;
  // A truncated UTF-8 prefix may end in the middle of a character.
  for (var trim = 0; trim <= (incomplete ? 3 : 0); trim++) {
    try {
      final text = utf8.decode(Uint8List.sublistView(bytes, 0, length - trim));
      if (text.codeUnits.any(
        (unit) => unit < 32 && unit != 9 && unit != 10 && unit != 13,
      )) {
        return '';
      }
      return incomplete ? '${text.trimRight()}…' : text;
    } on FormatException {
      continue;
    }
  }
  return '';
}

String _archiveText(({String name, Uint8List bytes}) file) =>
    zipTextFromBytes(file.name, file.bytes) ?? '';

String _encodeAttachment(Uint8List bytes) => base64Encode(bytes);

abstract final class ChatMedia {
  static const _platform = MethodChannel('anychat/chat-media');

  static Future<String?> _pdfText(Uint8List bytes) =>
      _platform.invokeMethod<String>('pdfText', {'bytes': bytes});

  static Future<ChatAttachment> loadPdf(String name, Uint8List bytes) async {
    final text = await _pdfText(bytes);
    if (text == null || text.trim().isEmpty) {
      throw PlatformException(code: 'pdf_no_text');
    }
    return ChatAttachment(
      mimeType: 'application/pdf',
      name: name,
      data: base64Encode(bytes),
      documentText: text,
    );
  }

  static Future<({ChatAttachment file, String text})> prepareProjectFile(
    String name,
    Uint8List bytes,
  ) async {
    final dot = name.lastIndexOf('.');
    final extension = dot == -1 ? '' : name.substring(dot + 1).toLowerCase();
    final media = attachmentMediaType(extension);
    var mime = media ?? 'application/octet-stream';
    var text = '';
    if (extension == 'pdf') {
      mime = 'application/pdf';
      try {
        text = await _pdfText(bytes) ?? '';
      } on PlatformException {
        // Preserve the original, including scanned and password-protected files.
      }
    } else if (extension == 'zip') {
      mime = 'application/zip';
      text = await compute(_archiveText, (name: name, bytes: bytes));
    } else if (media == null) {
      text = bytes.length > 64 * 1024
          ? await compute(_projectText, bytes)
          : _projectText(bytes);
      if (text.trim().isNotEmpty) mime = 'text/plain';
    }
    final data = bytes.length > 64 * 1024
        ? await compute(_encodeAttachment, bytes)
        : _encodeAttachment(bytes);
    return (
      file: ChatAttachment(mimeType: mime, name: name, data: data),
      text: text.trim(),
    );
  }

  static Future<({Uint8List image, int count})> renderPdf(
    Uint8List bytes,
    int page,
  ) async {
    final rendered = await _platform.invokeMapMethod<String, dynamic>(
      'pdfPage',
      {'bytes': bytes, 'page': page},
    );
    final image = rendered?['bytes'];
    final count = rendered?['pages'];
    if (image is! Uint8List || count is! int) {
      throw PlatformException(code: 'pdf_invalid');
    }
    return (image: image, count: count);
  }

  static Future<String?> dictate(String locale) =>
      _platform.invokeMethod<String>('dictate', {'locale': locale});

  static Future<void> speak(String text, String locale) =>
      _platform.invokeMethod<void>('speak', {'text': text, 'locale': locale});

  static Future<void> stopSpeaking() =>
      _platform.invokeMethod<void>('stopSpeaking');
}
