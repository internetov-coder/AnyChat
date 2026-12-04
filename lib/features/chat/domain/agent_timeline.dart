import 'models.dart';

/// Associates current and legacy tool rows with their assistant reply.
Map<int, List<Message>> agentStepsByReply(List<Message> messages) {
  final replies = {
    for (final message in messages)
      if (message.role == 'assistant') message.id,
  };
  final byReply = <int, List<Message>>{};
  final legacy = <Message>[];
  var afterPrompt = false;

  for (final message in messages) {
    switch (message.role) {
      case 'user':
        afterPrompt = true;
        legacy.clear();
      case 'tool':
        final parent = message.parentId;
        if (parent != null && replies.contains(parent)) {
          byReply.putIfAbsent(parent, () => []).add(message);
        } else if (parent == null && afterPrompt) {
          legacy.add(message);
        }
      case 'assistant':
        if (legacy.isNotEmpty) {
          byReply.putIfAbsent(message.id, () => []).addAll(legacy);
          legacy.clear();
        }
        afterPrompt = false;
    }
  }
  return byReply;
}
