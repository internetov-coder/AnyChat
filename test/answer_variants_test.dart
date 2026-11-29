import 'package:anychat/features/chat/domain/answer_variants.dart';
import 'package:anychat/features/chat/domain/models.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  final date = DateTime.utc(2026);

  Branch branch(int id, [int? fork]) =>
      Branch(id: id, chatId: 1, forkedFromMessageId: fork, createdAt: date);

  Message message(int id, int branchId, String role, String content) => Message(
    id: id,
    chatId: 1,
    branchId: branchId,
    role: role,
    content: content,
    createdAt: date,
  );

  test(
    'keeps the chooser under the regenerated reply when an older fork exists',
    () {
      final branches = [branch(1), branch(2, 2), branch(3, 6)];
      final messages = [
        message(1, 1, 'user', 'First question'),
        message(2, 1, 'assistant', 'Original first reply'),
        message(3, 2, 'user', 'First question'),
        message(4, 2, 'assistant', 'Alternate first reply'),
        message(5, 2, 'user', 'Second question'),
        message(6, 2, 'assistant', 'Second reply'),
        message(7, 3, 'user', 'First question'),
        message(8, 3, 'assistant', 'Alternate first reply'),
        message(9, 3, 'user', 'Second question'),
        message(10, 3, 'assistant', 'Second reply'),
      ];

      expect(
        answerVariants(
          branches: branches,
          messages: messages,
          activeBranchId: 3,
        ),
        {
          10: [2, 3],
        },
      );
      expect(
        answerVariants(
          branches: branches,
          messages: messages,
          activeBranchId: 2,
        ),
        {
          4: [1, 2],
          6: [2, 3],
        },
      );
    },
  );

  test('retains three variants when regenerating from a later version', () {
    final branches = [branch(1), branch(2, 2), branch(3, 4)];
    final messages = [
      message(1, 1, 'user', 'Question'),
      message(2, 1, 'assistant', 'First reply'),
      message(3, 2, 'user', 'Question'),
      message(4, 2, 'assistant', 'Second reply'),
      message(5, 3, 'user', 'Question'),
      message(6, 3, 'assistant', 'Third reply'),
    ];

    expect(
      answerVariants(branches: branches, messages: messages, activeBranchId: 3),
      {
        6: [1, 2, 3],
      },
    );
  });
}
