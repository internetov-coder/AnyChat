import 'dart:typed_data';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../../l10n/app_localizations.dart';
import '../../../providers/domain/model_info.dart';
import '../../../providers/state/providers_state.dart';
import '../../../settings/app_settings.dart';
import '../../../settings/state/settings_controller.dart';
import '../../domain/models.dart';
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
  });

  final TextEditingController? controller;
  final FocusNode? focusNode;
  final bool isBusy;
  final bool canStop;
  final bool keyboardVisible;
  final VoidCallback onStop;
  final Future<bool> Function(String text, List<ChatAttachment> attachments)
  onSend;
  final int? contextUsed;
  final int? contextLimit;
  final VoidCallback? onContextTap;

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
    final modelId = settings.selectedModelId ?? '';
    final modalities = mediaModalitiesFor(
      modelId,
      declared: settings.modelModalities,
    );
    final providers = ref.read(customProvidersProvider).asData?.value;
    final provider = providers
        ?.where((entry) => entry.id == settings.selectedProviderId)
        .firstOrNull;
    return provider?.usesResponsesApi == true
        ? modalities.intersection(const {ModelModality.image})
        : modalities;
  }

  Set<ModelModality> _supportedNow() {
    final settings = ref
        .read(settingsControllerProvider)
        .when(
          data: (AppSettings value) => value,
          loading: () => const AppSettings(),
          error: (Object error, StackTrace stack) => const AppSettings(),
        );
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
    ScaffoldMessenger.of(context)
        .showSnackBar(SnackBar(content: Text(message)));
  }

  Future<void> _pickAttachment() async {
    final l10n = AppLocalizations.of(context);
    final supported = _supportedNow();
    final extensions = <String>{};
    if (supported.contains(ModelModality.image)) {
      extensions.addAll(const <String>['jpg', 'jpeg', 'png', 'webp', 'gif']);
    }
    if (supported.contains(ModelModality.video)) {
      extensions.addAll(const <String>['mp4', 'mov', 'webm']);
    }
    if (supported.contains(ModelModality.audio)) {
      extensions.addAll(const <String>['mp3', 'wav']);
    }
    if (extensions.isEmpty) return;

    List<PlatformFile> files;
    try {
      files = await FilePicker.pickFiles(
        type: FileType.custom,
        allowedExtensions: extensions.toList(),
        dialogTitle: l10n.attach,
      );
    } catch (e) {
      if (mounted) _snack(l10n.errUnknown('$e'));
      return;
    }
    if (files.isEmpty) return;
    final file = files.first;
    final size = await file.length();
    if (!mounted) return;
    if (size == null || size > _maxAttachmentBytes) {
      _snack(l10n.attachmentTooBig);
      return;
    }
    final Uint8List fileBytes;
    try {
      fileBytes = await file.readAsBytes();
    } catch (e) {
      if (mounted) _snack(l10n.errUnknown('$e'));
      return;
    }
    if (!mounted) return;
    final mime = _mimeForExtension((file.extension ?? '').toLowerCase());
    if (mime == null) return;
    final kind = mime.split('/').first;
    final ModelModality? modality = switch (kind) {
      'image' => ModelModality.image,
      'video' => ModelModality.video,
      'audio' => ModelModality.audio,
      _ => null,
    };
    if (modality == null || !supported.contains(modality)) {
      _snack(l10n.unsupportedForModel);
      return;
    }
    setState(() {
      _pending.add(
        ChatAttachment.fromBytes(
          mimeType: mime,
          name: file.name,
          bytes: fileBytes,
        ),
      );
    });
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
      final accepted = await widget.onSend(text, attachments);
      if (!mounted || !accepted) return;
      if (_controller.text == text) _controller.clear();
      setState(() => _pending.removeWhere(attachments.contains));
      _focus.requestFocus();
    } finally {
      if (mounted) setState(() => _submitting = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final settings = ref
        .watch(settingsControllerProvider)
        .when(
          data: (AppSettings value) => value,
          loading: () => const AppSettings(),
          error: (Object error, StackTrace stack) => const AppSettings(),
        );
    final providers = ref.watch(customProvidersProvider).asData?.value;
    final format = providers
        ?.where((provider) => provider.id == settings.selectedProviderId)
        .firstOrNull
        ?.format;
    final efforts = format == null
        ? const <String>[]
        : reasoningEffortsFor(
            format,
            settings.selectedModelId ?? '',
            settings.modelReasoningEfforts,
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
      supportedModalities: _supportedFor(settings),
      onAttach: _pickAttachment,
      onRemoveAttachment: _removePending,
      contextUsed: widget.contextUsed,
      contextLimit: widget.contextLimit,
      onContextTap: widget.onContextTap,
    );
  }
}
