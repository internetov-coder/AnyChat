import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../../core/theme/anychat_mark.dart';
import '../../../../l10n/app_localizations.dart';
import '../../../models/presentation/models_screen.dart';
import '../../../settings/state/settings_controller.dart';

class ChatHeader extends ConsumerWidget implements PreferredSizeWidget {
  const ChatHeader({super.key, this.title, this.onNewChat, this.branchMenu});

  final String? title;
  final VoidCallback? onNewChat;
  final Widget? branchMenu;

  static const double _height = 64;

  @override
  Size get preferredSize => const Size.fromHeight(_height);

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = AppLocalizations.of(context);
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final settings = ref.watch(settingsControllerProvider).asData?.value;
    final model = settings?.selectedModelId;
    return AppBar(
      toolbarHeight: _height,
      leadingWidth: 48,
      leading: IconButton(
        tooltip: l10n.menu,
        onPressed: () => Scaffold.of(context).openDrawer(),
        icon: const Icon(Icons.menu_open_rounded),
      ),
      titleSpacing: 4,
      title: TextButton(
        style: TextButton.styleFrom(
          padding: const EdgeInsets.symmetric(horizontal: 6),
          minimumSize: const Size(48, 48),
          alignment: AlignmentDirectional.centerStart,
          foregroundColor: scheme.onSurface,
          backgroundColor: scheme.surfaceContainerLow,
        ),
        onPressed: () => Navigator.of(
          context,
        ).push(MaterialPageRoute<void>(builder: (_) => const ModelsScreen())),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Flexible(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    title ?? l10n.appTitle,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: theme.textTheme.titleSmall?.copyWith(
                      color: scheme.onSurface,
                    ),
                  ),
                  Text(
                    model ?? l10n.modelsTitle,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: theme.textTheme.labelSmall?.copyWith(
                      color: scheme.primary,
                    ),
                  ),
                ],
              ),
            ),
            const SizedBox(width: 4),
            Icon(
              Icons.keyboard_arrow_down_rounded,
              size: 18,
              color: scheme.primary,
            ),
          ],
        ),
      ),
      actions: <Widget>[
        ?branchMenu,
        if (onNewChat != null)
          IconButton.filledTonal(
            tooltip: l10n.newChat,
            onPressed: onNewChat,
            icon: const Icon(Icons.add_comment_outlined, size: 20),
          ),
        const SizedBox(width: 4),
      ],
    );
  }
}

class ChatWelcome extends StatelessWidget {
  const ChatWelcome({super.key, this.onPrompt});

  final ValueChanged<String>? onPrompt;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    return Center(
      child: SingleChildScrollView(
        padding: const EdgeInsets.all(24),
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 420),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: <Widget>[
              const AnyChatMark(size: 56),
              const SizedBox(height: 12),
              Text(
                l10n.startWith,
                textAlign: TextAlign.center,
                style: theme.textTheme.headlineSmall?.copyWith(
                  fontWeight: FontWeight.w700,
                  letterSpacing: -0.6,
                ),
              ),
              const SizedBox(height: 8),
              Text(
                l10n.emptyChatHint,
                textAlign: TextAlign.center,
                style: theme.textTheme.bodyMedium?.copyWith(
                  color: scheme.onSurfaceVariant,
                ),
              ),
              if (onPrompt case final select?) ...[
                const SizedBox(height: 18),
                Wrap(
                  alignment: WrapAlignment.center,
                  spacing: 8,
                  runSpacing: 4,
                  children: [
                    _starter(
                      context,
                      Icons.lightbulb_outline_rounded,
                      l10n.starterExplain,
                      l10n.promptExplain,
                      select,
                    ),
                    _starter(
                      context,
                      Icons.edit_outlined,
                      l10n.starterWrite,
                      l10n.promptWrite,
                      select,
                    ),
                    _starter(
                      context,
                      Icons.code_rounded,
                      l10n.starterCode,
                      l10n.promptCode,
                      select,
                    ),
                  ],
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }

  Widget _starter(
    BuildContext context,
    IconData icon,
    String label,
    String prompt,
    ValueChanged<String> select,
  ) {
    final colors = Theme.of(context).colorScheme;
    return OutlinedButton.icon(
      onPressed: () => select(prompt),
      style: OutlinedButton.styleFrom(
        minimumSize: const Size(48, 40),
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
        backgroundColor: colors.secondaryContainer,
        foregroundColor: colors.onSecondaryContainer,
        side: BorderSide(color: colors.outlineVariant),
      ),
      icon: Icon(icon, size: 16),
      label: Text(label),
    );
  }
}
