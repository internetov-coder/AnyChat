import 'package:flutter/material.dart';

import '../../../../core/storage/token_estimator.dart';
import '../../../../l10n/app_localizations.dart';
import '../../../settings/app_settings.dart';
import '../../../providers/data/provider_adapter.dart';
import '../../domain/agent_timeline.dart';
import '../../domain/agent_tool_turn.dart';
import '../../domain/models.dart';

({int used, int limit, bool approximate}) computeContextUsage(
  AppSettings settings,
  List<Message> messages,
  String systemPrompt, {
  bool includeAgentTools = false,
  UsageSnapshot? requestUsage,
  int? requestInputEstimate,
  String liveReply = '',
}) {
  final override = settings.contextLimit;
  final window = settings.modelContextWindow;
  final hardLimit = override != null && override > 0 ? override : null;
  final limit = hardLimit == null
      ? (window ?? 128000)
      : (window != null && window > 0 && window < hardLimit
            ? window
            : hardLimit);
  final approximate =
      override == null && (window == null || settings.modelContextApproximate);
  final requestInput = requestUsage?.input ?? requestInputEstimate;
  if (requestInput != null) {
    return (
      used: requestInput + (requestUsage?.output ?? estimateTokens(liveReply)),
      limit: limit,
      approximate:
          approximate ||
          requestUsage?.input == null ||
          requestUsage?.output == null,
    );
  }
  final conversation = messages
      .where(
        (message) =>
            message.errorType == null &&
            (message.role == 'user' || message.role == 'assistant'),
      )
      .toList();
  final depth = settings.historyDepth;
  final recent = depth != null && depth > 0 && conversation.length > depth
      ? conversation.sublist(conversation.length - depth)
      : conversation;
  final steps = includeAgentTools
      ? agentStepsByReply(messages)
      : const <int, List<Message>>{};
  final used = estimateConversationTokens(<String>[
    if (systemPrompt.trim().isNotEmpty) systemPrompt,
    for (final message in messages)
      if (message.role == 'system' && message.content.trim().isNotEmpty)
        message.content,
    for (final message in recent) ...[
      for (final turn in replayAgentToolTurns(
        steps[message.id] ?? const [],
      )) ...[
        if (turn.content.isNotEmpty) turn.content,
        for (final call in turn.toolCalls) call.arguments,
      ],
      if (message.content.trim().isNotEmpty) message.content,
    ],
  ]);
  final fileTokens = recent
      .expand((message) => message.attachments)
      .where((attachment) => attachment.isText)
      .fold<int>(
        0,
        (total, attachment) => total + (attachment.data.length * 3 + 15) ~/ 16,
      );
  return (
    used: used + fileTokens,
    limit: limit,
    approximate: approximate || fileTokens > 0 || includeAgentTools,
  );
}

/// Compact determinate progress ring (MD3 proportions) showing how much of
/// the context window the current conversation already uses. Meant to sit
/// inside the composer, right before the send button.
class ContextCircle extends StatelessWidget {
  const ContextCircle({
    super.key,
    required this.used,
    required this.limit,
    this.size = 30,
    this.onTap,
  });

  final int used;
  final int limit;
  final double size;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final scheme = Theme.of(context).colorScheme;
    final ratio = limit <= 0 ? 0.0 : used / limit;
    final color = switch (ratio) {
      < 0.6 => scheme.primary,
      <= 0.85 => scheme.tertiary,
      _ => scheme.error,
    };
    final percent = '${(ratio.clamp(0.0, 1.0) * 100).toStringAsFixed(0)}%';

    return Tooltip(
      message: l10n.statUsed,
      child: InkWell(
        customBorder: const CircleBorder(),
        onTap: onTap,
        child: SizedBox.square(
          dimension: 48,
          child: Center(
            child: SizedBox.square(
              dimension: size,
              child: Stack(
                alignment: Alignment.center,
                children: [
                  Positioned.fill(
                    child: CircularProgressIndicator(
                      value: ratio.clamp(0.0, 1.0),
                      strokeWidth: 3,
                      strokeCap: StrokeCap.round,
                      backgroundColor: scheme.outlineVariant,
                      color: color,
                    ),
                  ),
                  Padding(
                    padding: const EdgeInsets.all(5),
                    child: FittedBox(
                      fit: BoxFit.scaleDown,
                      child: Text(
                        percent,
                        style: Theme.of(context).textTheme.labelSmall?.copyWith(
                          fontSize: 9,
                          height: 1,
                          fontWeight: FontWeight.w700,
                          color: scheme.onSurface,
                        ),
                      ),
                    ),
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
