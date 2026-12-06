import 'dart:typed_data';

import 'package:anychat/features/chat/domain/archive_attachment.dart';
import 'package:archive/archive.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('ZIP attachments become searchable text and skip binary entries', () {
    final archive = Archive()
      ..addFile(ArchiveFile.string('README.md', '# Project\nHello'))
      ..addFile(ArchiveFile.string('src/main.dart', 'void main() {}'))
      ..addFile(ArchiveFile.string('assets/logo.png', '\u0000binary'));
    final bytes = ZipEncoder().encodeBytes(archive);

    final text = zipTextFromBytes('project.zip', bytes);
    expect(text, contains('Archive: project.zip'));
    expect(text, contains('--- README.md ---'));
    expect(text, contains('# Project'));
    expect(text, contains('--- src/main.dart ---'));
    expect(text, contains('void main()'));
    expect(text, isNot(contains('binary')));

    final attachment = zipAttachmentFromBytes('project.zip', bytes);
    expect(attachment?.name, 'project.zip');
    expect(attachment?.isText, isTrue);
    expect(attachment?.textContent, contains('void main()'));
  });

  test('damaged ZIP bytes are rejected', () {
    expect(
      zipTextFromBytes('broken.zip', Uint8List.fromList([1, 2, 3, 4])),
      isNull,
    );
  });
}
