import 'package:anychat/features/chat/domain/models.dart';
import 'package:anychat/features/chat/presentation/widgets/chat_timeline.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  testWidgets('streaming growth keeps the scrolled viewport in place', (
    tester,
  ) async {
    final messages = [
      for (var id = 1; id <= 20; id++)
        Message(
          id: id,
          chatId: 1,
          branchId: 1,
          role: id == 20 ? 'assistant' : 'user',
          content: 'm$id',
          createdAt: DateTime.utc(2026),
        ),
    ];
    final height = ValueNotifier<double>(100);
    addTearDown(height.dispose);

    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: ValueListenableBuilder<double>(
            valueListenable: height,
            builder: (context, latestHeight, _) => ChatTimeline(
              messages: messages,
              itemBuilder: (message, _) => SizedBox(
                height: message.id == 20 ? latestHeight : 100,
                child: Text('m${message.id}'),
              ),
            ),
          ),
        ),
      ),
    );
    await tester.pump();

    final position = tester
        .state<ScrollableState>(find.byType(Scrollable))
        .position;
    await tester.drag(find.byType(ListView), const Offset(0, -500));
    await tester.pumpAndSettle();
    if (position.pixels == 0) {
      await tester.drag(find.byType(ListView), const Offset(0, 500));
      await tester.pumpAndSettle();
    }
    expect(position.pixels, greaterThan(32));
    final before = position.pixels;

    height.value = 300;
    await tester.pump();
    await tester.pump();

    expect(position.pixels, closeTo(before + 200, 2));
  });
}
