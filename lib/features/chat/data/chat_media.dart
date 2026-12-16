import 'dart:convert';

import 'package:flutter/services.dart';

import '../domain/models.dart';

abstract final class ChatMedia {
  static const _platform = MethodChannel('anychat/chat-media');

  static Future<ChatAttachment> loadPdf(String name, Uint8List bytes) async {
    final text = await _platform.invokeMethod<String>('pdfText', {
      'bytes': bytes,
    });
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
