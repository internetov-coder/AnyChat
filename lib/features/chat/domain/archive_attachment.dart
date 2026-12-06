import 'dart:convert';
import 'dart:isolate';
import 'dart:typed_data';

import 'package:archive/archive.dart';

import 'models.dart';

const _maxListingEntries = 500;
const _maxTextFiles = 64;
const _maxTextBytes = 256 * 1024;
const _maxPerFileBytes = 64 * 1024;

const _textExtensions = {
  'arb',
  'bat',
  'c',
  'cfg',
  'conf',
  'cpp',
  'cs',
  'css',
  'csv',
  'dart',
  'env',
  'go',
  'gradle',
  'h',
  'hpp',
  'htm',
  'html',
  'ini',
  'java',
  'js',
  'json',
  'jsonl',
  'jsx',
  'kt',
  'kts',
  'less',
  'lock',
  'log',
  'md',
  'markdown',
  'php',
  'properties',
  'ps1',
  'py',
  'rb',
  'rs',
  'scss',
  'sh',
  'sql',
  'swift',
  'toml',
  'ts',
  'tsx',
  'tsv',
  'txt',
  'xml',
  'yaml',
  'yml',
  'zsh',
};

const _textFileNames = {
  'dockerfile',
  'gemfile',
  'makefile',
  'podfile',
  'procfile',
  'readme',
};

bool _isTextEntry(String name) {
  final lower = name.toLowerCase();
  final base = lower.split('/').last;
  if (_textFileNames.contains(base)) return true;
  final dot = base.lastIndexOf('.');
  return dot >= 0 && _textExtensions.contains(base.substring(dot + 1));
}

bool _looksText(String value) => !value.contains('\u0000');

String? _zipTextFromBytes(String name, Uint8List bytes) {
  final Archive archive;
  try {
    archive = ZipDecoder().decodeBytes(bytes);
  } catch (_) {
    return null;
  }
  final files = [for (final entry in archive) if (entry.isFile) entry];
  final buffer = StringBuffer()
    ..writeln('Archive: $name')
    ..writeln('Files: ${files.length}');
  if (files.isEmpty) return buffer.toString();
  buffer.writeln('Entries:');
  for (final file in files.take(_maxListingEntries)) {
    buffer.writeln('- ${file.name} (${file.size} bytes)');
  }
  if (files.length > _maxListingEntries) {
    buffer.writeln('- ... ${files.length - _maxListingEntries} more files');
  }

  var textFiles = 0;
  var textBytes = 0;
  var skipped = 0;
  var truncated = false;
  for (final file in files) {
    if (!_isTextEntry(file.name) || file.size > _maxPerFileBytes) {
      skipped++;
      continue;
    }
    if (textFiles >= _maxTextFiles || textBytes >= _maxTextBytes) {
      truncated = true;
      break;
    }
    Uint8List? data;
    try {
      data = file.readBytes();
    } catch (_) {
      skipped++;
      continue;
    }
    if (data == null) {
      skipped++;
      continue;
    }
    final remaining = _maxTextBytes - textBytes;
    final chunk = data.length > remaining ? data.sublist(0, remaining) : data;
    String text;
    try {
      text = utf8.decode(chunk);
    } on FormatException {
      skipped++;
      continue;
    }
    if (!_looksText(text)) {
      skipped++;
      continue;
    }
    textBytes += chunk.length;
    textFiles++;
    buffer
      ..writeln()
      ..writeln('--- ${file.name} ---')
      ..write(text);
    if (!text.endsWith('\n')) buffer.writeln();
    if (data.length > remaining) truncated = true;
  }
  if (skipped > 0) buffer.writeln('\nSkipped $skipped non-text or oversized files.');
  if (truncated) buffer.writeln('\nArchive text was truncated at 256 KiB.');
  return buffer.toString();
}

String? zipTextFromBytes(String name, Uint8List bytes) =>
    _zipTextFromBytes(name, bytes);

ChatAttachment? zipAttachmentFromBytes(String name, Uint8List bytes) {
  final text = _zipTextFromBytes(name, bytes);
  if (text == null || text.trim().isEmpty) return null;
  return ChatAttachment.fromBytes(
    mimeType: 'text/plain',
    name: name,
    bytes: utf8.encode(text),
  );
}

Future<ChatAttachment?> zipAttachmentFromBytesAsync(
  String name,
  Uint8List bytes,
) async {
  final text = await Isolate.run(() => _zipTextFromBytes(name, bytes));
  if (text == null || text.trim().isEmpty) return null;
  return ChatAttachment.fromBytes(
    mimeType: 'text/plain',
    name: name,
    bytes: utf8.encode(text),
  );
}
