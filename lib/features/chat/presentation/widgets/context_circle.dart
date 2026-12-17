import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../../app_providers.dart';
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
  ({int used, int fileTokens})? historyEstimate,
}) {
  final override = settings.contextLimit;
  final reportedWindow = settings.modelContextWindow;
  final window = reportedWindow != null && reportedWindow > 0
      ? reportedWindow
      : null;
  final hardLimit = override != null && override > 0 ? override : null;
  final limit = hardLimit == null
      ? (window ?? 128000)
      : (window != null && window < hardLimit ? window : hardLimit);
  final approximate =
      hardLimit == null && (window == null || settings.modelContextApproximate);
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
  final (:used, :fileTokens) =
      historyEstimate ??
      _estimateHistory((
        messages: messages,
        depth: settings.historyDepth,
        systemPrompt: systemPrompt,
        includeAgentTools: includeAgentTools,
      ));
  return (
    used: used,
    limit: limit,
    approximate: approximate || fileTokens > 0 || includeAgentTools,
  );
}

typedef _HistoryEstimate = ({int used, int fileTokens});
typedef _HistoryInput = ({
  List<Message> messages,
  int? depth,
  String systemPrompt,
  bool includeAgentTools,
});

final chatHistoryEstimateProvider = StreamProvider.autoDispose
    .family<
      _HistoryEstimate,
      ({int branchId, int? depth, String systemPrompt, bool includeAgentTools})
    >(
      (ref, query) => ref
          .watch(messageRepositoryProvider)
          .watchContextMessages(
            query.branchId,
            includeAgentTools: query.includeAgentTools,
          )
          .asyncMap(
            (messages) => compute(_estimateHistory, (
              messages: messages,
              depth: query.depth,
              systemPrompt: query.systemPrompt,
              includeAgentTools: query.includeAgentTools,
            )),
          ),
    );

_HistoryEstimate _estimateHistory(_HistoryInput input) {
  final (:messages, :depth, :systemPrompt, :includeAgentTools) = input;
  final conversation = messages
      .where(
        (message) =>
            message.errorType == null &&
            (message.role == 'user' || message.role == 'assistant'),
      )
      .toList();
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
        (total, attachment) =>
            total + (attachment.encodedLength * 3 + 15) ~/ 16,
      );
  return (used: used + fileTokens, fileTokens: fileTokens);
}

class ContextCircle extends StatelessWidget {
  const ContextCircle({
    super.key,
    required this.used,
    required this.limit,
    this.onTap,
  });

  final int used;
  final int limit;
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
    final progress = ratio.clamp(0.0, 1.0);
    final percent = '${(progress * 100).round()}%';
    final background = scheme.surfaceContainerHighest;
    final track = Color.alphaBlend(
      scheme.onSurface.withValues(alpha: .22),
      background,
    );

    return Tooltip(
      message: l10n.contextDetails,
      excludeFromSemantics: true,
      child: IconButton(
        onPressed: onTap,
        style: IconButton.styleFrom(
          minimumSize: const Size.square(48),
          padding: EdgeInsets.zero,
        ),
        icon: Semantics(
          label: l10n.contextDetails,
          value: percent,
          excludeSemantics: true,
          child: SizedBox.square(
            dimension: 42,
            child: DecoratedBox(
              decoration: BoxDecoration(
                color: background,
                shape: BoxShape.circle,
              ),
              child: Stack(
                alignment: Alignment.center,
                children: [
                  Positioned.fill(
                    child: CircularProgressIndicator(
                      value: progress,
                      padding: const EdgeInsets.all(3),
                      strokeWidth: 3.5,
                      strokeAlign: CircularProgressIndicator.strokeAlignInside,
                      trackGap: 1,
                      backgroundColor: track,
                      color: progress == 0 ? Colors.transparent : color,
                    ),
                  ),
                  SizedBox(
                    width: 30,
                    child: FittedBox(
                      fit: BoxFit.scaleDown,
                      child: Text(
                        percent,
                        style: Theme.of(context).textTheme.labelMedium
                            ?.copyWith(
                              height: 1,
                              letterSpacing: -.3,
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
