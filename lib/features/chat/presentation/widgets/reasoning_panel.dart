import 'package:flutter/material.dart';

import '../../../../l10n/app_localizations.dart';

class ReasoningPanel extends StatelessWidget {
  const ReasoningPanel({
    super.key,
    required this.isThinking,
    this.tokens,
    this.body,
    this.preview,
  });

  final bool isThinking;
  final int? tokens;
  final Widget? body;
  final String? preview;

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
                subtitle: Text(
                  [?subtitle, l10n.reasoningTextUnavailable].join(' · '),
                ),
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
                subtitle: preview == null
                    ? null
                    : Text(
                        preview!,
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                      ),
                children: [
                  content,
                  if (subtitle != null)
                    Padding(
                      padding: const EdgeInsets.only(top: 8),
                      child: Text(
                        subtitle,
                        style: theme.textTheme.labelSmall?.copyWith(
                          color: colors.onSurfaceVariant,
                        ),
                      ),
                    ),
                ],
              ),
      ),
    );
  }
}
