import 'package:flutter/material.dart';

import '../../../../core/widgets/expressive_loader.dart';

import '../../../../core/widgets/choice_sheet.dart';
import '../../../../l10n/app_localizations.dart';
import '../../domain/models.dart';
import 'attachment_view.dart';
import 'chat_timeline.dart';
import 'context_circle.dart';

class InputBar extends StatefulWidget {
  const InputBar({
    super.key,
    required this.controller,
    required this.focusNode,
    required this.isBusy,
    this.canStop = false,
    required this.onSend,
    required this.onStop,
    required this.keyboardVisible,
    this.attachments = const <ChatAttachment>[],
    this.onAttach,
    this.onRemoveAttachment,
    this.contextUsed,
    this.contextLimit,
    this.onContextTap,
    this.reasoningEfforts = const [],
    this.reasoningEffort = '',
    this.onReasoningSelected,
  });

  final TextEditingController controller;
  final FocusNode focusNode;
  final bool isBusy;
  final bool canStop;
  final bool keyboardVisible;
  final VoidCallback onSend;
  final VoidCallback onStop;
  final List<ChatAttachment> attachments;
  final VoidCallback? onAttach;
  final ValueChanged<int>? onRemoveAttachment;
  final int? contextUsed;
  final int? contextLimit;
  final VoidCallback? onContextTap;

  final List<String> reasoningEfforts;
  final String reasoningEffort;
  final ValueChanged<String>? onReasoningSelected;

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
    widget.focusNode.addListener(_onFocusChanged);
  }

  @override
  void didUpdateWidget(covariant InputBar oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.controller != widget.controller) {
      oldWidget.controller.removeListener(_onTextChanged);
      _hasText = widget.controller.text.trim().isNotEmpty;
      widget.controller.addListener(_onTextChanged);
    }
    if (oldWidget.focusNode != widget.focusNode) {
      oldWidget.focusNode.removeListener(_onFocusChanged);
      widget.focusNode.addListener(_onFocusChanged);
    }
  }

  void _onFocusChanged() => setState(() {});

  @override
  void dispose() {
    widget.controller.removeListener(_onTextChanged);
    widget.focusNode.removeListener(_onFocusChanged);
    super.dispose();
  }

  void _onTextChanged() {
    final hasText = widget.controller.text.trim().isNotEmpty;
    if (hasText != _hasText) {
      setState(() => _hasText = hasText);
    }
  }

  Future<void> _chooseReasoning() async {
    final l10n = AppLocalizations.of(context);
    final selected = await showChoiceSheet<String>(
      context,
      title: l10n.reasoningMode,
      selected: widget.reasoningEfforts.contains(widget.reasoningEffort)
          ? widget.reasoningEffort
          : '',
      options: {
        '': l10n.reasoningOff,
        for (final effort in widget.reasoningEfforts)
          effort: switch (effort) {
            'low' => l10n.reasoningLow,
            'medium' => l10n.reasoningMedium,
            'high' => l10n.reasoningHigh,
            _ => effort,
          },
      },
    );
    if (!mounted || widget.isBusy || selected == null) return;
    if (selected.isEmpty || widget.reasoningEfforts.contains(selected)) {
      widget.onReasoningSelected?.call(selected);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final scheme = Theme.of(context).colorScheme;
    final remove = widget.onRemoveAttachment;
    final canAttach = !widget.isBusy && widget.onAttach != null;
    final sendReady =
        (_hasText || widget.attachments.isNotEmpty) && !widget.isBusy;
    final compact =
        widget.keyboardVisible || MediaQuery.sizeOf(context).height < 480;
    final thinkingSelected = widget.reasoningEfforts.contains(
      widget.reasoningEffort,
    );
    final used = widget.contextUsed;
    final limit = widget.contextLimit;
    final motion = chatMotionDuration(context);
    final Widget sendIcon = widget.isBusy && !widget.canStop
        ? const SizedBox.square(
            key: ValueKey('send-pending'),
            dimension: 18,
            child: ExpressiveLoader(size: 18),
          )
        : Icon(
            widget.canStop ? Icons.stop_rounded : Icons.arrow_upward_rounded,
            key: ValueKey(widget.canStop),
            size: 20,
          );

    return Center(
      heightFactor: 1,
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 840),
        child: Padding(
          padding: EdgeInsets.fromLTRB(10, 4, 10, compact ? 4 : 10),
          child: AnimatedSize(
            duration: motion,
            curve: Curves.easeOutCubic,
            alignment: Alignment.bottomCenter,
            child: Material(
              animationDuration: motion,
              color: scheme.surfaceContainerHigh,
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(26),
                side: BorderSide(
                  color: widget.focusNode.hasFocus
                      ? scheme.primary
                      : Colors.transparent,
                ),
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
                                onRemove: remove == null
                                    ? null
                                    : () => remove(i),
                              ),
                            ),
                        ],
                      ),
                    ),
                  Row(
                    crossAxisAlignment: CrossAxisAlignment.end,
                    children: [
                      if (widget.onAttach != null)
                        IconButton(
                          icon: const Icon(Icons.attach_file_rounded, size: 20),
                          tooltip: l10n.attach,
                          onPressed: canAttach ? widget.onAttach : null,
                        )
                      else
                        const SizedBox(width: 10),
                      Expanded(
                        child: TextField(
                          controller: widget.controller,
                          focusNode: widget.focusNode,
                          minLines: 1,
                          maxLines: compact ? 2 : 4,
                          textInputAction: TextInputAction.newline,
                          decoration: InputDecoration(
                            hintText: l10n.messageInputHint,
                            hintMaxLines: 1,
                            filled: false,
                            contentPadding: EdgeInsets.symmetric(
                              horizontal: 4,
                              vertical: compact ? 12 : 14,
                            ),
                            border: InputBorder.none,
                            enabledBorder: InputBorder.none,
                            focusedBorder: InputBorder.none,
                          ),
                        ),
                      ),
                      if (widget.reasoningEfforts.isNotEmpty)
                        IconButton.filledTonal(
                          tooltip: l10n.reasoningMode,
                          onPressed: widget.isBusy ? null : _chooseReasoning,
                          isSelected: thinkingSelected,
                          style: IconButton.styleFrom(
                            shape: RoundedRectangleBorder(
                              borderRadius: BorderRadius.circular(16),
                            ),
                            backgroundColor: thinkingSelected
                                ? scheme.tertiaryContainer
                                : scheme.surfaceContainerHighest,
                            foregroundColor: thinkingSelected
                                ? scheme.onTertiaryContainer
                                : scheme.onSurfaceVariant,
                          ),
                          icon: const Icon(Icons.psychology_outlined, size: 21),
                          selectedIcon: const Icon(
                            Icons.psychology_rounded,
                            size: 21,
                          ),
                        ),
                      if (used != null &&
                          limit != null &&
                          widget.onContextTap != null)
                        ContextCircle(
                          used: used,
                          limit: limit,
                          onTap: widget.onContextTap,
                          size: 30,
                        ),
                      IconButton.filled(
                        onPressed: widget.canStop
                            ? widget.onStop
                            : sendReady
                            ? widget.onSend
                            : null,
                        tooltip: widget.canStop
                            ? l10n.stop
                            : widget.isBusy
                            ? l10n.loading
                            : l10n.send,
                        icon: SizedBox.square(
                          dimension: 20,
                          child: AnimatedSwitcher(
                            duration: motion,
                            child: sendIcon,
                          ),
                        ),
                        style: IconButton.styleFrom(
                          shape: RoundedRectangleBorder(
                            borderRadius: BorderRadius.circular(16),
                          ),
                          backgroundColor: widget.canStop
                              ? scheme.error
                              : scheme.primary,
                          foregroundColor: widget.canStop
                              ? scheme.onError
                              : scheme.onPrimary,
                        ),
                      ),
                    ],
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}
