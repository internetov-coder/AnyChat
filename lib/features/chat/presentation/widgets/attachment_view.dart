import 'dart:convert';

import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../../app_providers.dart';
import '../../../../l10n/app_localizations.dart';
import '../../domain/models.dart';
import 'pdf_preview.dart';

ImageProvider? _imageFor(ChatAttachment attachment) {
  try {
    return ResizeImage(MemoryImage(base64Decode(attachment.data)), width: 288);
  } on FormatException {
    return null;
  }
}

final _storedPreviewProvider = FutureProvider.autoDispose
    .family<ImageProvider?, String>((ref, hash) async {
      final data = await ref
          .watch(messageRepositoryProvider)
          .attachmentData(hash);
      if (data == null || data.isEmpty) return null;
      try {
        final bytes = await compute(base64Decode, data);
        return ResizeImage(MemoryImage(bytes), width: 288);
      } on FormatException {
        return null;
      }
    });

IconData iconForAttachment(ChatAttachment attachment) {
  if (attachment.isPdf) return Icons.picture_as_pdf_outlined;
  if (attachment.name.toLowerCase().endsWith('.zip')) return Icons.folder_zip;
  if (attachment.isVideo) return Icons.videocam;
  if (attachment.isAudio) return Icons.music_note;
  if (attachment.isImage) return Icons.image;
  return Icons.attach_file;
}

class AttachmentPreview extends ConsumerWidget {
  const AttachmentPreview({super.key, required this.attachment});

  final ChatAttachment attachment;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final theme = Theme.of(context);
    final blobRef = attachment.blobRef;
    if (attachment.isPdf) {
      return Semantics(
        button: true,
        child: InkWell(
          borderRadius: BorderRadius.circular(12),
          onTap: () {
            final repository = ref.read(messageRepositoryProvider);
            showPdfPreview(
              context,
              name: attachment.name,
              load: () async => blobRef == null
                  ? attachment.data
                  : repository.attachmentData(blobRef),
            );
          },
          child: _fileCard(theme),
        ),
      );
    }
    final preview = attachment.isImage && blobRef != null
        ? ref.watch(_storedPreviewProvider(blobRef))
        : null;
    final image = preview != null
        ? preview.value
        : attachment.isImage
        ? _imageFor(attachment)
        : null;
    if (preview?.isLoading == true) {
      return Container(
        width: 96,
        height: 96,
        decoration: BoxDecoration(
          color: theme.colorScheme.surfaceContainerHighest,
          borderRadius: BorderRadius.circular(12),
        ),
        child: const Icon(Icons.image_outlined),
      );
    }
    if (image != null) {
      return ClipRRect(
        borderRadius: BorderRadius.circular(12),
        child: Image(
          image: image,
          width: 96,
          height: 96,
          fit: BoxFit.cover,
          errorBuilder: (BuildContext ctx, Object error, StackTrace? stack) =>
              _fileCard(theme),
        ),
      );
    }
    return _fileCard(theme);
  }

  Widget _fileCard(ThemeData theme) {
    return Container(
      width: 150,
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 8),
      decoration: BoxDecoration(
        color: theme.colorScheme.surfaceContainerHighest,
        borderRadius: BorderRadius.circular(12),
      ),
      child: Row(
        children: <Widget>[
          Icon(iconForAttachment(attachment), size: 20),
          const SizedBox(width: 6),
          Expanded(
            child: Text(
              attachment.name,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: theme.textTheme.bodySmall,
            ),
          ),
        ],
      ),
    );
  }
}

class AttachmentChip extends StatelessWidget {
  const AttachmentChip({super.key, required this.attachment, this.onRemove});

  final ChatAttachment attachment;
  final VoidCallback? onRemove;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final image = attachment.isImage ? _imageFor(attachment) : null;
    return SizedBox(
      width: 170,
      child: InputChip(
        onPressed: attachment.isPdf
            ? () => showPdfPreview(
                context,
                name: attachment.name,
                load: () async => attachment.data,
              )
            : null,
        avatar: image != null
            ? ClipRRect(
                borderRadius: BorderRadius.circular(4),
                child: Image(
                  image: image,
                  width: 20,
                  height: 20,
                  fit: BoxFit.cover,
                  errorBuilder: (
                    BuildContext ctx,
                    Object error,
                    StackTrace? stack,
                  ) => Icon(iconForAttachment(attachment), size: 18),
                ),
              )
            : Icon(iconForAttachment(attachment), size: 18),
        label: Text(
          attachment.name,
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
        ),
        onDeleted: onRemove,
        deleteButtonTooltipMessage: l10n.removeAttachment,
      ),
    );
  }
}
