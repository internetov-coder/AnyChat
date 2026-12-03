import 'package:flutter/material.dart';

class ScreenNotice extends StatelessWidget {
  const ScreenNotice({
    super.key,
    required this.icon,
    required this.message,
    this.action,
    this.isError = false,
  });

  final IconData icon;
  final String message;
  final Widget? action;
  final bool isError;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final foreground = isError ? colors.onErrorContainer : colors.onSurface;
    return Center(
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 420),
        child: Container(
          width: double.infinity,
          padding: const EdgeInsets.all(16),
          decoration: BoxDecoration(
            color: isError ? colors.errorContainer : colors.surfaceContainerLow,
            borderRadius: BorderRadius.circular(24),
          ),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(
                icon,
                color: isError ? foreground : colors.primary,
                size: 24,
              ),
              const SizedBox(height: 8),
              Text(
                message,
                textAlign: TextAlign.center,
                style: theme.textTheme.bodyMedium?.copyWith(color: foreground),
              ),
              if (action case final button?) ...[
                const SizedBox(height: 12),
                button,
              ],
            ],
          ),
        ),
      ),
    );
  }
}
