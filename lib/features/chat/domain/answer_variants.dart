import 'models.dart';

/// Finds alternative replies and edited prompts in the active branch.
Map<int, List<int>> answerVariants({
  required List<Branch> branches,
  required List<Message> messages,
  required int? activeBranchId,
}) => answerVariantTargets(
  branches: branches,
  messages: messages,
  activeBranchId: activeBranchId,
).map((id, alternatives) => MapEntry(id, alternatives.keys.toList()..sort()));

Map<int, Map<int, int>> answerVariantTargets({
  required List<Branch> branches,
  required List<Message> messages,
  required int? activeBranchId,
}) {
  if (activeBranchId == null || branches.length < 2) return {};

  final messagesByBranch = <int, List<Message>>{};
  final messagesById = <int, Message>{};
  final indexById = <int, int>{};
  for (final message in messages) {
    final history = messagesByBranch.putIfAbsent(message.branchId, () => []);
    indexById[message.id] = history.length;
    history.add(message);
    messagesById[message.id] = message;
  }

  final orderedBranches = [...branches]..sort((a, b) => a.id.compareTo(b.id));
  final slotByMessageId = <int, int>{};
  final branchesBySlot = <int, Set<int>>{};
  for (final branch in orderedBranches) {
    final source = messagesById[branch.forkedFromMessageId];
    final history = messagesByBranch[branch.id];
    if (source == null || history == null) continue;

    final sourceHistory = messagesByBranch[source.branchId]!;
    final forkIndex = indexById[source.id]!;
    for (var i = 0; i < forkIndex && i < history.length; i++) {
      final original = sourceHistory[i];
      slotByMessageId[history[i].id] =
          slotByMessageId[original.id] ?? original.id;
    }

    if (branch.forkKind == 'through' ||
        source.role != 'assistant' &&
            (source.role != 'user' || branch.forkKind != 'replace') ||
        forkIndex >= history.length) {
      continue;
    }
    var answerIndex = forkIndex;
    while (answerIndex < history.length &&
        history[answerIndex].role == 'tool') {
      answerIndex++;
    }
    if (answerIndex >= history.length) continue;
    final answer = history[answerIndex];
    if (answer.role != source.role) continue;

    final slot = slotByMessageId[source.id] ?? source.id;
    slotByMessageId[answer.id] = slot;
    branchesBySlot.putIfAbsent(slot, () => {}).addAll([
      source.branchId,
      branch.id,
    ]);
  }

  final targetsBySlot = <int, Map<int, int>>{};
  for (final message in messages) {
    final slot = slotByMessageId[message.id] ?? message.id;
    if (branchesBySlot[slot]?.contains(message.branchId) ?? false) {
      targetsBySlot.putIfAbsent(slot, () => {})[message.branchId] = message.id;
    }
  }
  final variants = <int, Map<int, int>>{};
  for (final message in messagesByBranch[activeBranchId] ?? const <Message>[]) {
    final group = branchesBySlot[slotByMessageId[message.id] ?? message.id];
    if (group == null || !group.contains(activeBranchId)) continue;
    variants[message.id] =
        targetsBySlot[slotByMessageId[message.id] ?? message.id]!;
  }
  return variants;
}
