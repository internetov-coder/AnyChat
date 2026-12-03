import 'package:flutter/material.dart';

import '../theme/segmented_surface.dart';

Future<T?> showChoiceSheet<T>(
  BuildContext context, {
  required String title,
  required T selected,
  required Map<T, String> options,
}) {
  return showModalBottomSheet<T>(
    context: context,
    showDragHandle: true,
    useSafeArea: true,
    isScrollControlled: true,
    constraints: const BoxConstraints(maxWidth: 560),
    builder: (context) {
      final theme = Theme.of(context);
      final entries = options.entries.toList();
      return SafeArea(
        top: false,
        child: ConstrainedBox(
          constraints: BoxConstraints(
            maxHeight: MediaQuery.sizeOf(context).height * .75,
          ),
          child: ListView(
            shrinkWrap: true,
            padding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
            children: [
              Padding(
                padding: const EdgeInsets.fromLTRB(8, 0, 8, 12),
                child: Text(title, style: theme.textTheme.titleLarge),
              ),
              for (final (index, entry) in entries.indexed)
                SegmentedSurface(
                  first: index == 0,
                  last: index == entries.length - 1,
                  selected: entry.key == selected,
                  child: ListTile(
                    shape: const RoundedRectangleBorder(),
                    selected: entry.key == selected,
                    selectedTileColor: Colors.transparent,
                    selectedColor: theme.colorScheme.onSecondaryContainer,
                    title: Text(entry.value),
                    trailing: entry.key == selected
                        ? const Icon(Icons.check_rounded)
                        : null,
                    onTap: () => Navigator.of(context).pop(entry.key),
                  ),
                ),
            ],
          ),
        ),
      );
    },
  );
}
