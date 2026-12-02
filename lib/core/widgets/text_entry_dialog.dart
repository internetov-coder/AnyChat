import 'package:flutter/material.dart';

/// Keeps a dialog's controller alive until its exit animation has ended.
Future<String?> showTextEntryDialog(
  BuildContext context,
  String initialText,
  Widget Function(BuildContext, TextEditingController) builder,
) async {
  final controller = TextEditingController(text: initialText);
  final navigator = Navigator.of(context, rootNavigator: true);
  final route = DialogRoute<String>(
    context: context,
    themes: InheritedTheme.capture(from: context, to: navigator.context),
    builder: (context) => builder(context, controller),
  );
  try {
    final result = await navigator.push(route);
    await route.completed;
    return result;
  } finally {
    controller.dispose();
  }
}
