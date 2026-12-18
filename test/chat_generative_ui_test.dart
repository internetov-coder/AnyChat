import 'dart:convert';

import 'package:anychat/features/chat/domain/chat_chart.dart';
import 'package:anychat/features/chat/domain/chat_math.dart';
import 'package:anychat/features/chat/domain/chat_svg.dart';
import 'package:anychat/features/chat/domain/chat_ui.dart';
import 'package:anychat/features/chat/presentation/widgets/chat_markdown.dart';
import 'package:anychat/features/chat/presentation/widgets/chat_math_plane.dart';
import 'package:anychat/features/chat/presentation/widgets/chat_native_ui.dart';
import 'package:anychat/features/chat/presentation/widgets/chat_visual_block.dart';
import 'package:anychat/l10n/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_math_fork/flutter_math.dart' as tex;
import 'package:flutter_test/flutter_test.dart';

const _calculator = '''
{"version":1,"root":{"type":"simulation","title":"Distance","formula":"speed*time",
"inputs":[{"type":"slider","id":"speed","label":"Speed","min":0,"max":20,"step":1,"value":4},
{"type":"input","id":"time","label":"Time","value":3,"numeric":true}]}}
''';

Widget _chat(String message, {bool streaming = false}) => MaterialApp(
  locale: const Locale('en'),
  theme: ThemeData(colorSchemeSeed: Colors.teal, brightness: Brightness.dark),
  localizationsDelegates: AppLocalizations.localizationsDelegates,
  supportedLocales: AppLocalizations.supportedLocales,
  home: Scaffold(
    body: SingleChildScrollView(
      padding: const EdgeInsets.all(8),
      child: ChatMarkdown(content: message, streaming: streaming),
    ),
  ),
);

void main() {
  test(
    'safe arithmetic honors precedence, coefficients and numeric constants',
    () {
      expect(MathFormula.parse('-2^2 + 2^3^2')!.evaluate({}), 508);
      expect(
        MathFormula.parse(
          'sin(pi/2)+a*x',
          variables: {'a', 'x'},
        )!.evaluate({'a': 2, 'x': 3}),
        closeTo(7, 1e-9),
      );
      expect(MathFormula.parse('x=5', variables: {'x'}), isNull);
      expect(MathFormula.parse('globalThis.foo'), isNull);
      expect(MathFormula.parse('${List.filled(60, '(').join()}1'), isNull);
    },
  );

  test('UI schema verifies controls, nesting, bindings and typed actions', () {
    final document = ChatUiDocument.parse(_calculator)!;
    expect(document.controls.keys, ['speed', 'time']);
    expect(
      document.formulas.values.single.evaluate({'speed': 4, 'time': 3}),
      12,
    );
    expect(
      ChatUiDocument.parse(_calculator.replaceFirst('speed*time', 'missing*5')),
      isNull,
    );
    for (final (action, value) in [('send', true), ('set', 5)]) {
      expect(
        ChatUiDocument.parse(
          jsonEncode({
            'version': 1,
            'root': {
              'type': 'column',
              'children': [
                {'type': 'toggle', 'id': 'enabled', 'label': 'Enabled'},
                {
                  'type': 'button',
                  'label': 'Click',
                  'action': {
                    'type': action,
                    'target': 'enabled',
                    'value': value,
                  },
                },
              ],
            },
          }),
        ),
        isNull,
      );
    }
    expect(
      ChatUiDocument.parse(
        '{"version":2,"root":{"type":"text","text":"Unsupported"}}',
      ),
      isNull,
    );
  });

  test(
    'histograms bin raw samples and scatter accepts unordered x coordinates',
    () {
      final histogram = ChatChart.tryParse('''
      {"type":"histogram","title":"Samples","bins":2,"series":[{"name":"N","values":[1,2,3,4,5]}]}
    ''')!;
      expect(histogram.series.single.values, [2, 3]);
      final scatter = ChatChart.tryParse('''
      {"type":"scatter","title":"Scatter","labels":["A","B","C"],"x":[1,3,2],"series":[{"name":"N","values":[1,2,3]}],"xAxis":{"min":0,"max":4,"ticks":4}}
    ''')!;
      expect(scatter.xAxis?.ticks, 4);
      expect(
        ChatChart.tryParse('''
      {"type":"heatmap","title":"Heatmap","labels":["A","B"],"series":[{"name":"N","values":[1,2]}]}
    ''')?.type,
        ChatChartType.heatmap,
      );
    },
  );

  test(
    'SVG uses local geometry and rejects markup with external resources',
    () {
      expect(
        validatedChatSvg(
          '<svg viewBox="0 0 20 20"><circle cx="10" cy="10" r="9" fill="red"/></svg>',
        ),
        isNotNull,
      );
      for (final source in [
        '<svg><script>1</script></svg>',
        '<svg><circle onload="x" /></svg>',
        '<svg><image href="https://example.org/s.svg"/></svg>',
        '<svg><rect fill="url(https://example.org/a)"/></svg>',
        '<!DOCTYPE svg><svg/>',
      ]) {
        expect(validatedChatSvg(source), isNull, reason: source);
      }
    },
  );

  testWidgets(
    'active fences wait and closed UI keeps local state across stream updates',
    (tester) async {
      const start = '```anychat-ui\n$_calculator';
      await tester.pumpWidget(_chat(start, streaming: true));
      expect(find.byType(ChatNativeUi), findsNothing);
      expect(find.byType(GenerativePending), findsOneWidget);

      const closed = '$start```\n';
      await tester.pumpWidget(_chat(closed, streaming: true));
      final ui = find.byType(ChatNativeUi);
      expect(ui, findsOneWidget);
      final state = tester.state(ui);
      expect(find.text('12'), findsOneWidget);

      await tester.enterText(find.byType(TextField), '5');
      await tester.pump();
      expect(find.text('20'), findsOneWidget);
      await tester.pumpWidget(
        _chat('$closed\nMore text after the block.', streaming: true),
      );
      expect(tester.state(ui), same(state));
      expect(find.text('20'), findsOneWidget);
      final grown =
          '$closed\n${List.filled(3, List.filled(45, 'word').join(' ')).join('\n\n')}\n';
      await tester.pumpWidget(_chat(grown, streaming: true));
      expect(tester.state(ui), same(state));
      await tester.pumpWidget(_chat(grown));
      expect(tester.state(ui), same(state));
      expect(find.text('20'), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets(
    'Mermaid asks the platform to render once after its closing fence',
    (tester) async {
      const channel = MethodChannel('anychat/mermaid');
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      var calls = 0;
      messenger.setMockMethodCallHandler(channel, (call) async {
        expect(call.method, 'render');
        expect(
          call.arguments,
          containsPair('source', 'flowchart LR\nStart --> Result'),
        );
        expect(call.arguments, containsPair('dark', true));
        final colors = call.arguments['colors'] as List;
        expect(colors.take(2), ['#ef4400', '#03a879']);
        expect(colors.toSet(), hasLength(12));
        calls++;
        return base64Decode(
          'iVBORw0KGgoAAAANSUhEUgAAAPAAAAAYCAYAAADEQnB9AAAAU0lEQVR42u3TQQ0AMAgAsTEteOCHf1egg6SVcMlFVs8DTvoSgIEBAwMGBgMDBgYMDBgYDAwYGDAwGBgwMGBgwMBgYMDAgIEBA4OBAQMDBgYDA5csZjgByEbAuw4AAAAASUVORK5CYII=',
        );
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      const open =
          '```mermaid\n'
          r'{"source":"flowchart LR\nStart --> Result","colors":["#ef4400","#03A879"]}'
          '\n';
      await tester.pumpWidget(_chat(open, streaming: true));
      expect(calls, 0);
      const closed = '$open```\n\n';
      await tester.pumpWidget(_chat(closed, streaming: true));
      await tester.pump();
      expect(calls, 1);
      expect(find.byTooltip('Full screen'), findsOneWidget);
      await tester.pumpWidget(_chat('${closed}Explanation', streaming: true));
      expect(calls, 1);
      expect(find.byTooltip('Save to file'), findsOneWidget);
      final render = find.byType(Image);
      expect(render, findsOneWidget);
      expect(tester.getSize(render).height, lessThan(112));
      await tester.tap(find.text('Code'));
      await tester.pumpAndSettle();
      expect(render, findsNothing);
      expect(find.text('mermaid'), findsOneWidget);
      await tester.tap(find.text('Visualization'));
      await tester.pumpAndSettle();
      expect(render, findsOneWidget);
      expect(calls, 1);
    },
  );

  testWidgets(
    'Mermaid recovers a completed plain fence and keeps code available after a failed render',
    (tester) async {
      const channel = MethodChannel('anychat/mermaid');
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(channel, (call) async => null);
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      const answer = '```text\nflowchart TD\nInput --> Output';
      await tester.pumpWidget(_chat(answer, streaming: true));
      expect(find.byType(ChatDiagram), findsNothing);
      await tester.pumpWidget(_chat(answer));
      await tester.pumpAndSettle();
      expect(find.byType(ChatDiagram), findsOneWidget);
      expect(find.text('Visualization'), findsOneWidget);
      expect(find.byIcon(Icons.refresh_rounded), findsOneWidget);
      await tester.tap(find.text('Code'));
      await tester.pumpAndSettle();
      expect(find.text('mermaid'), findsOneWidget);
    },
  );

  testWidgets('inline and display LaTeX parse and render at a narrow width', (
    tester,
  ) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(320, 720);
    addTearDown(tester.view.resetDevicePixelRatio);
    addTearDown(tester.view.resetPhysicalSize);
    await tester.pumpWidget(
      _chat(r'''
Inline $\frac{1}{2}$ here, and \(x^2\) here.

$$
\begin{pmatrix} 1 & 2 \\ 3 & 4 \end{pmatrix} + \int_0^1 x \, dx
$$

\[
\begin{cases} x=1 \\ y=2 \end{cases}
\]
'''),
    );
    final formulae = tester
        .widgetList<tex.Math>(find.byType(tex.Math))
        .toList();
    expect(formulae, hasLength(4));
    expect(formulae.every((math) => math.parseError == null), isTrue);
    final prose = tester.widgetList<Text>(find.byType(Text)).any((widget) {
      final span = widget.textSpan;
      return span is TextSpan &&
          span.toPlainText().contains('here, and') &&
          span.children?.whereType<WidgetSpan>().length == 2;
    });
    expect(prose, isTrue);
    expect(tester.takeException(), isNull);
  });

  testWidgets(
    'math plane reconstructs from Markdown and updates its coefficient',
    (tester) async {
      await tester.pumpWidget(
        _chat('''
```anychat-math
{"title":"Functions","functions":[{"label":"Parabola","formula":"a*x^2"}],"coefficients":[{"name":"a","min":-1,"max":3,"value":1}],"points":[{"label":"Origin","x":0,"y":0}]}
```
'''),
      );
      expect(find.byType(ChatMathPlaneCard), findsOneWidget);
      final slider = tester.widget<Slider>(find.byType(Slider));
      slider.onChanged!(2);
      await tester.pump();
      expect(tester.widget<Slider>(find.byType(Slider)).value, 2);
      expect(find.byTooltip('Zoom in'), findsNothing);
      expect(find.byTooltip('Reset view'), findsNothing);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets('long code can be expanded and collapsed', (tester) async {
    final source = List.generate(24, (i) => 'print($i)').join('\n');
    await tester.pumpWidget(_chat('```python\n$source\n```'));
    expect(find.textContaining('print(23)', findRichText: true), findsNothing);
    await tester.tap(find.text('Show full code'));
    await tester.pump();
    expect(
      find.textContaining('print(23)', findRichText: true),
      findsOneWidget,
    );
    await tester.ensureVisible(find.text('Collapse'));
    await tester.tap(find.text('Collapse'));
    await tester.pump();
    expect(find.textContaining('print(23)', findRichText: true), findsNothing);
  });
}
