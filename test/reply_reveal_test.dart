import 'package:anychat/features/chat/presentation/widgets/reply_reveal.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

Widget _reply(
  ValueNotifier<ReplyFrame> frames, {
  bool streaming = true,
  bool reduced = false,
}) => MaterialApp(
  home: MediaQuery(
    data: MediaQueryData(disableAnimations: reduced),
    child: ReplyReveal(
      frames: frames,
      streaming: streaming,
      builder: (text, _, active) => Text(text, key: ValueKey(active)),
    ),
  ),
);

void main() {
  testWidgets('unpacks a burst gradually and finishes without a final jump', (
    tester,
  ) async {
    const text = '🧑‍🚀 This reply arrived in a single network packet.';
    final frames = ValueNotifier<ReplyFrame>((text: '', reasoning: ''));
    addTearDown(frames.dispose);
    await tester.pumpWidget(_reply(frames));
    frames.value = (text: text, reasoning: '');
    await tester.pump(const Duration(milliseconds: 30));
    final first = tester.widget<Text>(find.byKey(const ValueKey(true))).data!;
    expect(first, startsWith('🧑‍🚀 '));
    expect(first.length, lessThan(text.length));

    await tester.pumpWidget(_reply(frames, streaming: false));
    await tester.pump(const Duration(milliseconds: 30));
    final second = tester.widget<Text>(find.byKey(const ValueKey(true))).data!;
    expect(second.length, greaterThan(first.length));
    expect(second.length, lessThan(text.length));

    await tester.pump(const Duration(milliseconds: 350));
    expect(find.byKey(const ValueKey(false)), findsOneWidget);
    expect(find.text(text), findsOneWidget);
  });

  testWidgets('reduced motion shows incoming text immediately', (tester) async {
    final frames = ValueNotifier<ReplyFrame>((text: '', reasoning: ''));
    addTearDown(frames.dispose);
    await tester.pumpWidget(_reply(frames, reduced: true));
    frames.value = (text: 'Immediate', reasoning: '');
    await tester.pump();
    expect(find.text('Immediate'), findsOneWidget);
  });
}
