import 'package:anychat/features/chat/domain/models.dart';
import 'package:anychat/features/chat/presentation/widgets/chat_timeline.dart';
import 'package:anychat/l10n/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  testWidgets('scrolling inside a long live reply holds the visible lines', (
    tester,
  ) async {
    final height = ValueNotifier<double>(1400);
    addTearDown(height.dispose);
    final messages = [
      for (final (id, role) in [(1, 'user'), (2, 'assistant')])
        Message(
          id: id,
          chatId: 1,
          branchId: 1,
          role: role,
          content: '',
          createdAt: DateTime.utc(2026),
        ),
    ];
    await tester.pumpWidget(
      MaterialApp(
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: ValueListenableBuilder<double>(
            valueListenable: height,
            builder: (_, extent, _) => ChatTimeline(
              messages: messages,
              itemBuilder: (message, _) => message.id == 1
                  ? const SizedBox(height: 100, child: Text('Earlier'))
                  : SizedBox(
                      height: extent,
                      child: const Column(
                        children: [SizedBox(height: 620), Text('Visible line')],
                      ),
                    ),
            ),
          ),
        ),
      ),
    );
    await tester.drag(find.byType(CustomScrollView), const Offset(0, 320));
    await tester.pumpAndSettle();
    final line = find.text('Visible line');
    expect(line.hitTestable(), findsOneWidget);
    expect(find.text('Earlier').hitTestable(), findsNothing);
    final before = tester.getTopLeft(line);

    height.value += 130;
    await tester.pump();
    await tester.pump();
    expect(tester.getTopLeft(line).dy, closeTo(before.dy, 1));

    await tester.tap(find.byTooltip('Jump to latest'));
    await tester.pumpAndSettle();
    height.value += 100;
    await tester.pump();
    final position = tester
        .state<ScrollableState>(find.byType(Scrollable))
        .position;
    expect(position.pixels, 0);
  });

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
        localizationsDelegates: AppLocalizations.localizationsDelegates,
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
    await tester.drag(find.byType(CustomScrollView), const Offset(0, 190));
    await tester.pumpAndSettle();
    expect(position.pixels, greaterThan(32));
    final anchor = find.text('m17');
    final before = tester.getTopLeft(anchor);

    height.value = 265;
    await tester.pump();
    await tester.pump();

    expect(tester.getTopLeft(anchor).dy, closeTo(before.dy, 1));
    await tester.tap(find.byTooltip('Jump to latest'));
    await tester.pumpAndSettle();
    expect(position.pixels, 0);
  });

  testWidgets('earlier messages extend the transcript above the viewport', (
    tester,
  ) async {
    final oldest = ValueNotifier(70);
    addTearDown(oldest.dispose);
    final all = [
      for (var id = 1; id <= 100; id++)
        Message(
          id: id,
          chatId: 1,
          branchId: 1,
          role: 'user',
          createdAt: DateTime.utc(2026),
        ),
    ];
    await tester.pumpWidget(
      MaterialApp(
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: ValueListenableBuilder<int>(
            valueListenable: oldest,
            builder: (_, start, _) => ChatTimeline(
              messages: all.sublist(start - 1),
              onLoadOlder: () => oldest.value = 40,
              itemBuilder: (message, _) =>
                  SizedBox(height: 80, child: Text('message ${message.id}')),
            ),
          ),
        ),
      ),
    );
    expect(find.text('message 100').hitTestable(), findsOneWidget);
    final scrollView = find.byType(CustomScrollView);
    final older = find.text('Load earlier messages');
    await tester.scrollUntilVisible(
      older,
      450,
      scrollable: find.byType(Scrollable),
    );
    await tester.pumpAndSettle();
    final before = tester.getTopLeft(find.text('message 70'));
    await tester.tap(older);
    await tester.pumpAndSettle();
    expect(tester.getTopLeft(find.text('message 70')), before);
    expect(find.text('message 69').hitTestable(), findsOneWidget);
    expect(tester.widget<CustomScrollView>(scrollView).reverse, isTrue);
  });
}
