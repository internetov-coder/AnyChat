import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../../core/theme/anychat_mark.dart';
import '../../../../core/theme/segmented_surface.dart';
import '../../../../l10n/app_localizations.dart';
import '../../../models/presentation/models_screen.dart';
import '../../../settings/state/settings_controller.dart';

class ChatHeader extends ConsumerWidget implements PreferredSizeWidget {
  const ChatHeader({
    super.key,
    this.title,
    this.onNewChat,
    this.branchMenu,
    this.toolMenu,
  });

  final String? title;
  final VoidCallback? onNewChat;
  final Widget? branchMenu;
  final Widget? toolMenu;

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
        icon: const Icon(Icons.menu_rounded),
      ),
      titleSpacing: 4,
      title: TextButton(
        style: TextButton.styleFrom(
          padding: const EdgeInsets.symmetric(horizontal: 10),
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(16),
          ),
          minimumSize: const Size(48, 48),
          alignment: AlignmentDirectional.centerStart,
          foregroundColor: scheme.onSecondaryContainer,
          backgroundColor: scheme.secondaryContainer,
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
                      color: scheme.onSecondaryContainer,
                      height: 1.05,
                    ),
                  ),
                  Text(
                    model ?? l10n.modelsTitle,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: theme.textTheme.labelSmall?.copyWith(
                      color: scheme.onSecondaryContainer,
                      height: 1.15,
                    ),
                  ),
                ],
              ),
            ),
            const SizedBox(width: 4),
            Icon(
              Icons.keyboard_arrow_down_rounded,
              size: 18,
              color: scheme.onSecondaryContainer,
            ),
          ],
        ),
      ),
      actions: <Widget>[
        ?branchMenu,
        ?toolMenu,
        if (onNewChat != null)
          IconButton.filledTonal(
            tooltip: l10n.newChat,
            onPressed: onNewChat,
            icon: const Icon(Icons.add_comment_outlined, size: 20),
          ),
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
    final suggestions = [
      (
        Icons.lightbulb_outline_rounded,
        l10n.starterExplain,
        l10n.promptExplain,
      ),
      (Icons.edit_outlined, l10n.starterWrite, l10n.promptWrite),
      (Icons.code_rounded, l10n.starterCode, l10n.promptCode),
    ];
    return Center(
      child: SingleChildScrollView(
        padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 16),
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 420),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            mainAxisSize: MainAxisSize.min,
            children: [
              Container(
                padding: const EdgeInsets.all(20),
                decoration: BoxDecoration(
                  color: scheme.primaryContainer,
                  borderRadius: const BorderRadiusDirectional.only(
                    topStart: Radius.circular(32),
                    topEnd: Radius.circular(32),
                    bottomStart: Radius.circular(32),
                    bottomEnd: Radius.circular(10),
                  ),
                ),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const AnyChatMark(size: 48),
                    const SizedBox(height: 12),
                    Text(
                      l10n.startWith,
                      style: theme.textTheme.headlineMedium?.copyWith(
                        color: scheme.onPrimaryContainer,
                        fontWeight: FontWeight.w800,
                        height: 1.08,
                      ),
                    ),
                    const SizedBox(height: 6),
                    Text(
                      l10n.emptyChatHint,
                      style: theme.textTheme.bodyMedium?.copyWith(
                        color: scheme.onPrimaryContainer,
                      ),
                    ),
                  ],
                ),
              ),
              if (onPrompt case final select?) ...[
                const SizedBox(height: 10),
                for (final (index, (icon, label, prompt))
                    in suggestions.indexed)
                  SegmentedSurface(
                    first: index == 0,
                    last: index == suggestions.length - 1,
                    child: ListTile(
                      shape: const RoundedRectangleBorder(),
                      minTileHeight: 48,
                      contentPadding: const EdgeInsets.symmetric(
                        horizontal: 14,
                      ),
                      leading: Icon(icon, size: 18, color: scheme.primary),
                      title: Text(label, style: theme.textTheme.bodyMedium),
                      trailing: const Icon(
                        Icons.arrow_forward_rounded,
                        size: 18,
                      ),
                      onTap: () => select(prompt),
                    ),
                  ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}
