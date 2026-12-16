import 'dart:typed_data';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../../l10n/app_localizations.dart';
import '../../../providers/domain/model_info.dart';
import '../../../providers/state/providers_state.dart';
import '../../../settings/app_settings.dart';
import '../../../settings/state/settings_controller.dart';
import '../../domain/archive_attachment.dart';
import '../../domain/models.dart';
import '../../data/chat_media.dart';
import 'chat_error.dart';
import 'input_bar.dart';

class ChatComposer extends ConsumerStatefulWidget {
  const ChatComposer({
    super.key,
    required this.isBusy,
    this.canStop = false,
    required this.onStop,
    required this.keyboardVisible,
    required this.onSend,
    this.controller,
    this.focusNode,
    this.contextUsed,
    this.contextLimit,
    this.onContextTap,
    this.modelSettings,
  });

  final TextEditingController? controller;
  final FocusNode? focusNode;
  final bool isBusy;
  final bool canStop;
  final bool keyboardVisible;
  final VoidCallback onStop;
  final Future<bool> Function(
    String text,
    List<ChatAttachment> attachments,
    VoidCallback onAccepted,
  )
  onSend;
  final int? contextUsed;
  final int? contextLimit;
  final VoidCallback? onContextTap;
  final AppSettings? modelSettings;

  @override
  ConsumerState<ChatComposer> createState() => _ChatComposerState();
}

class _ChatComposerState extends ConsumerState<ChatComposer> {
  static const int _maxAttachmentBytes = 20 * 1024 * 1024;

  final _localController = TextEditingController();
  final _localFocus = FocusNode();

  TextEditingController get _controller =>
      widget.controller ?? _localController;
  FocusNode get _focus => widget.focusNode ?? _localFocus;

  bool _submitting = false;
  final List<ChatAttachment> _pending = <ChatAttachment>[];

  @override
  void dispose() {
    _localController.dispose();
    _localFocus.dispose();
    super.dispose();
  }

  Set<ModelModality> _supportedFor(AppSettings settings) {
    final providers = ref.read(customProvidersProvider).asData?.value;
    final provider = providers
        ?.where((entry) => entry.id == settings.selectedProviderId)
        .firstOrNull;
    if (provider == null) return const {};
    return chatMediaModalities(
      settings.selectedModelId ?? '',
      format: provider.format,
      usesResponsesApi: provider.usesResponsesApi,
      declared: settings.modelModalities,
    );
  }

  Set<ModelModality> _supportedNow() {
    final settings =
        widget.modelSettings ??
        ref.read(settingsControllerProvider).value ??
        const AppSettings();
    return _supportedFor(settings);
  }

  static String? _mimeForExtension(String extension) {
    switch (extension) {
      case 'jpg':
      case 'jpeg':
        return 'image/jpeg';
      case 'png':
        return 'image/png';
      case 'webp':
        return 'image/webp';
      case 'gif':
        return 'image/gif';
      case 'mp4':
        return 'video/mp4';
      case 'mov':
        return 'video/quicktime';
      case 'webm':
        return 'video/webm';
      case 'mp3':
        return 'audio/mpeg';
      case 'wav':
        return 'audio/wav';
      default:
        return null;
    }
  }

  void _snack(String message) {
    if (!mounted) return;
    showChatError(context, message);
  }

  Future<void> _pickAttachment() async {
    final l10n = AppLocalizations.of(context);
    try {
      final files = await FilePicker.pickFiles(
        type: FileType.any,
        dialogTitle: l10n.attach,
      );
      if (files.isEmpty || !mounted) return;
      final file = files.first;
      final size = await file.length();
      if (!mounted) return;
      if (size != null && size > _maxAttachmentBytes) {
        _snack(l10n.attachmentTooBig);
        return;
      }
      final extension = (file.extension ?? '').toLowerCase();
      final mime = _mimeForExtension(extension) ?? 'text/plain';
      // Stop reading as soon as the byte limit is exceeded, including when length is unknown.
      final bytes = BytesBuilder(copy: false);
      await for (final chunk in file.readAsByteStream()) {
        if (!mounted) return;
        if (bytes.length + chunk.length > _maxAttachmentBytes) {
          _snack(l10n.attachmentTooBig);
          return;
        }
        bytes.add(chunk);
      }
      if (!mounted) return;
      final payload = bytes.takeBytes();
      if (extension == 'zip') {
        final attachment = await zipAttachmentFromBytesAsync(
          file.name,
          payload,
        );
        if (!mounted) return;
        if (attachment == null) {
          _snack(l10n.unsupportedArchive);
          return;
        }
        setState(() => _pending.add(attachment));
        return;
      }
      final attachment = extension == 'pdf'
          ? await ChatMedia.loadPdf(file.name, payload)
          : ChatAttachment.fromBytes(
              mimeType: mime,
              name: file.name,
              bytes: payload,
            );
      if (!mounted) return;
      if (!attachment.isText &&
          !_supportedNow().any(
            (modality) => modality.name == attachment.kind,
          )) {
        _snack(l10n.unsupportedForModel);
        return;
      }
      if (attachment.isText && attachment.textContent == null) {
        _snack(l10n.unsupportedFileType);
        return;
      }
      setState(() => _pending.add(attachment));
    } on PlatformException catch (error) {
      if (!mounted) return;
      _snack(switch (error.code) {
        'pdf_android_15' => l10n.pdfRequiresAndroid15,
        'pdf_no_text' => l10n.pdfNoText,
        'pdf_invalid' => l10n.pdfReadFailed,
        _ => l10n.errUnknown(error.message ?? error.code),
      });
    } catch (error) {
      if (mounted) _snack(l10n.errUnknown('$error'));
    }
  }

  void _removePending(int index) {
    setState(() {
      if (index >= 0 && index < _pending.length) {
        _pending.removeAt(index);
      }
    });
  }

  Future<void> _send() async {
    final text = _controller.text;
    final attachments = List<ChatAttachment>.of(_pending);
    if (widget.isBusy ||
        _submitting ||
        (text.trim().isEmpty && attachments.isEmpty)) {
      return;
    }
    setState(() => _submitting = true);
    try {
      await widget.onSend(text, attachments, () {
        if (!mounted) return;
        if (_controller.text == text) _controller.clear();
        setState(() => _pending.removeWhere(attachments.contains));
      });
    } catch (error) {
      if (mounted) _snack(AppLocalizations.of(context).errUnknown('$error'));
    } finally {
      if (mounted) setState(() => _submitting = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final settings =
        widget.modelSettings ??
        ref.watch(settingsControllerProvider).value ??
        const AppSettings();
    final providers = ref.watch(customProvidersProvider).asData?.value;
    final selectedProvider = providers
        ?.where((provider) => provider.id == settings.selectedProviderId)
        .firstOrNull;
    final efforts = selectedProvider == null
        ? const <String>[]
        : reasoningEffortsFor(
            selectedProvider.format,
            settings.selectedModelId ?? '',
            settings.modelReasoningEfforts,
            baseUrl: selectedProvider.baseUrl,
          );
    return InputBar(
      reasoningEfforts: efforts,
      reasoningEffort: settings.reasoningEffort,
      onReasoningSelected: ref
          .read(settingsControllerProvider.notifier)
          .setReasoningEffort,
      controller: _controller,
      focusNode: _focus,
      isBusy: widget.isBusy || _submitting,
      canStop: widget.canStop,
      keyboardVisible: widget.keyboardVisible,
      onSend: _send,
      onStop: widget.onStop,
      attachments: _pending,
      onAttach: _pickAttachment,
      onRemoveAttachment: _removePending,
      contextUsed: widget.contextUsed,
      contextLimit: widget.contextLimit,
      onContextTap: widget.onContextTap,
    );
  }
}
