import 'package:flutter/material.dart';

import '../../../../l10n/app_localizations.dart';

class ReasoningPanel extends StatelessWidget {
  const ReasoningPanel({
    super.key,
    required this.isThinking,
    this.tokens,
    this.body,
  });

  final bool isThinking;
  final int? tokens;
  final Widget? body;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final l10n = AppLocalizations.of(context);
    final shape = RoundedRectangleBorder(
      borderRadius: BorderRadius.circular(18),
    );
    final leading = DecoratedBox(
      decoration: BoxDecoration(
        color: colors.tertiaryContainer,
        borderRadius: BorderRadius.circular(10),
      ),
      child: Padding(
        padding: const EdgeInsets.all(6),
        child: isThinking && !MediaQuery.disableAnimationsOf(context)
            ? SizedBox.square(
                dimension: 18,
                child: CircularProgressIndicator(
                  strokeWidth: 2,
                  color: colors.onTertiaryContainer,
                ),
              )
            : Icon(
                Icons.psychology_outlined,
                size: 18,
                color: colors.onTertiaryContainer,
              ),
      ),
    );
    final title = Text(
      isThinking ? l10n.reasoningInProgress : l10n.reasoningDetails,
      style: theme.textTheme.labelLarge,
    );
    final tokenCount = tokens;
    final subtitle = tokenCount != null && tokenCount > 0
        ? l10n.reasoningTokenCount(tokenCount)
        : null;
    final content = body;
    final tokenLine =
        subtitle ?? (isThinking ? l10n.reasoningTokensPending : null);
    final unavailable = !isThinking && content == null;
    final detail = [?tokenLine, if (unavailable) l10n.reasoningTextUnavailable]
        .join(' · ');

    return Padding(
      padding: const EdgeInsets.only(bottom: 8),
      child: Material(
        color: colors.surfaceContainerHigh,
        shape: shape,
        clipBehavior: Clip.antiAlias,
        child: content == null
            ? ListTile(
                minTileHeight: 48,
                leading: leading,
                title: title,
                subtitle: detail.isEmpty ? null : Text(detail),
              )
            : ExpansionTile(
                shape: shape,
                collapsedShape: shape,
                collapsedBackgroundColor: colors.surfaceContainerHigh,
                backgroundColor: colors.surfaceContainerHigh,
                expansionAnimationStyle: MediaQuery.disableAnimationsOf(context)
                    ? AnimationStyle.noAnimation
                    : null,
                minTileHeight: 48,
                tilePadding: const EdgeInsets.symmetric(horizontal: 12),
                childrenPadding: const EdgeInsets.fromLTRB(12, 2, 12, 12),
                expandedCrossAxisAlignment: CrossAxisAlignment.stretch,
                leading: leading,
                title: title,
                subtitle: Text(subtitle ?? ''),
                children: [content],
              ),
      ),
    );
  }
}
