import 'package:flutter/material.dart';

import '../../../../l10n/app_localizations.dart';
import '../../../providers/domain/model_info.dart';
import '../../domain/models.dart';
import 'attachment_view.dart';
import 'context_circle.dart';

class InputBar extends StatefulWidget {
  const InputBar({
    super.key,
    required this.controller,
    required this.focusNode,
    required this.isBusy,
    required this.onSend,
    required this.onStop,
    required this.keyboardVisible,
    this.attachments = const <ChatAttachment>[],
    this.supportedModalities = const <ModelModality>{},
    this.onAttach,
    this.onRemoveAttachment,
    this.contextUsed,
    this.contextLimit,
    this.onContextTap,
  });

  final TextEditingController controller;
  final FocusNode focusNode;
  final bool isBusy;
  final bool keyboardVisible;
  final VoidCallback onSend;
  final VoidCallback onStop;
  final List<ChatAttachment> attachments;
  final Set<ModelModality> supportedModalities;
  final VoidCallback? onAttach;
  final ValueChanged<int>? onRemoveAttachment;
  final int? contextUsed;
  final int? contextLimit;
  final VoidCallback? onContextTap;

  @override
  State<InputBar> createState() => _InputBarState();
}

class _InputBarState extends State<InputBar> {
  bool _hasText = false;

  @override
  void initState() {
    super.initState();
    _hasText = widget.controller.text.trim().isNotEmpty;
    widget.controller.addListener(_onTextChanged);
  }

  @override
  void dispose() {
    widget.controller.removeListener(_onTextChanged);
    super.dispose();
  }

  void _onTextChanged() {
    final hasText = widget.controller.text.trim().isNotEmpty;
    if (hasText != _hasText) {
      setState(() => _hasText = hasText);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final scheme = Theme.of(context).colorScheme;
    final remove = widget.onRemoveAttachment;
    final canAttach =
        !widget.isBusy &&
        widget.supportedModalities.isNotEmpty &&
        widget.onAttach != null;
    final sendReady =
        (_hasText || widget.attachments.isNotEmpty) && !widget.isBusy;
    final compact =
        widget.keyboardVisible || MediaQuery.sizeOf(context).height < 480;
    final used = widget.contextUsed;
    final limit = widget.contextLimit;

    return Center(
      heightFactor: 1,
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 840),
        child: Padding(
          padding: EdgeInsets.fromLTRB(12, 6, 12, compact ? 6 : 12),
          child: Material(
            color: scheme.surfaceContainerLow,
            shape: RoundedRectangleBorder(
              borderRadius: BorderRadius.circular(24),
              side: BorderSide(color: scheme.outlineVariant),
            ),
            clipBehavior: Clip.antiAlias,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              mainAxisSize: MainAxisSize.min,
              children: <Widget>[
                if (widget.attachments.isNotEmpty)
                  SingleChildScrollView(
                    scrollDirection: Axis.horizontal,
                    padding: const EdgeInsets.fromLTRB(12, 10, 12, 0),
                    child: Row(
                      children: <Widget>[
                        for (var i = 0; i < widget.attachments.length; i++)
                          Padding(
                            padding: const EdgeInsets.only(right: 8),
                            child: AttachmentChip(
                              attachment: widget.attachments[i],
                              onRemove: remove == null ? null : () => remove(i),
                            ),
                          ),
                      ],
                    ),
                  ),
                TextField(
                  controller: widget.controller,
                  focusNode: widget.focusNode,
                  minLines: 1,
                  maxLines: compact ? 2 : 4,
                  textInputAction: TextInputAction.newline,
                  decoration: InputDecoration(
                    hintText: l10n.messageInputHint,
                    hintMaxLines: 1,
                    filled: false,
                    contentPadding: const EdgeInsets.fromLTRB(16, 14, 16, 4),
                    border: InputBorder.none,
                    enabledBorder: InputBorder.none,
                    focusedBorder: InputBorder.none,
                  ),
                ),
                Padding(
                  padding: const EdgeInsets.fromLTRB(8, 0, 8, 6),
                  child: Row(
                    children: <Widget>[
                      IconButton(
                        icon: const Icon(Icons.attach_file_rounded),
                        tooltip: widget.supportedModalities.isEmpty
                            ? l10n.unsupportedForModel
                            : l10n.attach,
                        onPressed: canAttach ? widget.onAttach : null,
                      ),
                      const Spacer(),
                      if (used != null &&
                          limit != null &&
                          widget.onContextTap != null)
                        Padding(
                          padding: const EdgeInsets.only(right: 8),
                          child: ContextCircle(
                            used: used,
                            limit: limit,
                            onTap: widget.onContextTap,
                            size: 36,
                          ),
                        ),
                      if (widget.isBusy)
                        IconButton.filled(
                          onPressed: widget.onStop,
                          tooltip: l10n.stop,
                          icon: const Icon(Icons.stop_rounded),
                          style: IconButton.styleFrom(
                            backgroundColor: scheme.error,
                            foregroundColor: scheme.onError,
                          ),
                        )
                      else
                        IconButton.filled(
                          onPressed: sendReady ? widget.onSend : null,
                          tooltip: l10n.send,
                          icon: const Icon(Icons.arrow_upward_rounded),
                        ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
