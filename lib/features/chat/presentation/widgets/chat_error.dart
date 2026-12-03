import 'package:flutter/material.dart';

import '../../../../l10n/app_localizations.dart';

void showChatError(BuildContext context, String message) {
  final colors = Theme.of(context).colorScheme;
  final media = MediaQuery.of(context);
  final visibleHeight =
      media.size.height - media.viewInsets.bottom - media.padding.vertical;
  final maxHeight = (visibleHeight * .25).clamp(32.0, 112.0).toDouble();

  ScaffoldMessenger.of(context).showSnackBar(
    SnackBar(
      behavior: SnackBarBehavior.floating,
      backgroundColor: colors.errorContainer,
      showCloseIcon: true,
      closeIconColor: colors.onErrorContainer,
      duration: const Duration(seconds: 6),
      content: ConstrainedBox(
        constraints: BoxConstraints(maxHeight: maxHeight),
        child: SingleChildScrollView(child: _ErrorMessage(message: message)),
      ),
    ),
    snackBarAnimationStyle: media.disableAnimations
        ? AnimationStyle.noAnimation
        : const AnimationStyle(
            duration: Duration(milliseconds: 260),
            reverseDuration: Duration(milliseconds: 180),
          ),
  );
}

class ChatErrorCard extends StatelessWidget {
  const ChatErrorCard({
    super.key,
    required this.message,
    this.showRetry = false,
    this.onRetry,
  });

  final String message;
  final bool showRetry;
  final VoidCallback? onRetry;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final colors = Theme.of(context).colorScheme;
    return Padding(
      padding: const EdgeInsets.only(top: 6),
      child: Material(
        color: colors.errorContainer,
        borderRadius: BorderRadius.circular(20),
        child: Padding(
          padding: const EdgeInsets.all(12),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisSize: MainAxisSize.min,
            children: [
              Semantics(
                liveRegion: true,
                child: _ErrorMessage(message: message),
              ),
              if (showRetry) ...[
                const SizedBox(height: 8),
                FilledButton.icon(
                  onPressed: onRetry,
                  style: FilledButton.styleFrom(
                    backgroundColor: colors.error,
                    foregroundColor: colors.onError,
                  ),
                  icon: const Icon(Icons.refresh_rounded, size: 18),
                  label: Text(l10n.retry),
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}

class _ErrorMessage extends StatelessWidget {
  const _ErrorMessage({required this.message});

  final String message;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final foreground = theme.colorScheme.onErrorContainer;
    return Row(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Padding(
          padding: const EdgeInsets.only(top: 1),
          child: Icon(Icons.error_outline_rounded, color: foreground, size: 20),
        ),
        const SizedBox(width: 10),
        Flexible(
          child: Text(
            message,
            style: theme.textTheme.bodyMedium?.copyWith(color: foreground),
          ),
        ),
      ],
    );
  }
}
