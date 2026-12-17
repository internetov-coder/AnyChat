import 'package:anychat/features/chat/domain/chat_chart.dart';
import 'package:anychat/features/chat/presentation/widgets/chat_chart_card.dart';
import 'package:anychat/features/chat/presentation/widgets/chat_markdown.dart';
import 'package:anychat/l10n/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_markdown/flutter_markdown.dart';
import 'package:flutter_test/flutter_test.dart';

const source = '''
{"type":"line","title":"Measurements","labels":["one","five","eight"],
"x":[1,5,8],"series":[{"name":"Temperature","values":[2,-4,8]}]}
''';

void main() {
  testWidgets('long ordered lists keep their numbering while streaming', (
    tester,
  ) async {
    final source = List.generate(
      24,
      (index) =>
          '${100 + index}. Item ${100 + index} with some text that is long enough to wrap across the screen.',
    ).join('\n\n');
    Widget reply(bool streaming) => MaterialApp(
      home: Scaffold(
        body: SingleChildScrollView(
          child: SizedBox(
            width: 265,
            child: ChatMarkdown(content: source, streaming: streaming),
          ),
        ),
      ),
    );
    await tester.pumpWidget(reply(true));
    final markdown = find.byWidgetPredicate((widget) => widget is MarkdownBody);
    expect(markdown, findsNWidgets(2));
    expect(find.text('100.'), findsOneWidget);
    final last = find.text('123.');
    expect(last, findsOneWidget);
    final position = tester.getTopLeft(last);

    await tester.pumpWidget(reply(false));
    expect(markdown, findsOneWidget);
    expect(tester.getTopLeft(last).dy, closeTo(position.dy, 1));
  });

  test('validates data, numerical positions and pie constraints', () {
    final chart = ChatChart.tryParse(source)!;
    expect(chart.x, [1, 5, 8]);
    expect(chart.series.single.values, [2, -4, 8]);
    expect(
      ChatChart.tryParse(source.replaceFirst('[1,5,8]', '[1,1,8]')),
      isNull,
    );
    expect(
      ChatChart.tryParse(source.replaceFirst('[2,-4,8]', '[2,1e309,8]')),
      isNull,
    );
    expect(
      ChatChart.tryParse(source.replaceFirst('[2,-4,8]', '[2,8]')),
      isNull,
    );
    expect(
      ChatChart.tryParse('''
      {"type":"pie","title":"Share","labels":["One","Two"],
      "series":[{"name":"Votes","values":[0,0]}]}
    '''),
      isNull,
    );
  });

  testWidgets('renders a chart and its data on a narrow dark screen', (
    tester,
  ) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(320, 640);
    addTearDown(tester.view.resetDevicePixelRatio);
    addTearDown(tester.view.resetPhysicalSize);
    await tester.pumpWidget(
      MaterialApp(
        theme: ThemeData(brightness: Brightness.dark),
        locale: const Locale('en'),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        builder: (context, child) => MediaQuery(
          data: MediaQuery.of(context)
              .copyWith(textScaler: const TextScaler.linear(1.55)),
          child: child!,
        ),
        home: const Scaffold(
          body: SingleChildScrollView(
            child: Padding(
              padding: EdgeInsets.all(12),
              child: ChatMarkdown(
                content:
                    '## Sample\n\n| Field | Value |\n| --- | --- |\n| A wide field | A wide value |\n\n'
                    '```anychat-chart\n'
                    '$source'
                    '```',
              ),
            ),
          ),
        ),
      ),
    );
    expect(find.byType(ChatChartCard), findsOneWidget);
    expect(find.text('Measurements'), findsOneWidget);
    expect(tester.takeException(), isNull);
    await tester.ensureVisible(find.text('View data'));
    await tester.tap(find.text('View data'));
    await tester.pumpAndSettle();
    expect(find.text('Temperature · -4'), findsOneWidget);
    await tester.tap(find.text('five'));
    await tester.pumpAndSettle();
    expect(find.text('Temperature · -4'), findsOneWidget);
  });
}
