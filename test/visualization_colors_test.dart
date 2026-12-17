import 'dart:convert';
import 'dart:typed_data';
import 'dart:ui' as ui;

import 'package:anychat/features/chat/domain/chat_chart.dart';
import 'package:anychat/features/chat/domain/chat_mermaid.dart';
import 'package:anychat/features/chat/domain/chat_svg.dart';
import 'package:anychat/features/chat/domain/visualization_color.dart';
import 'package:anychat/features/chat/presentation/widgets/chat_chart_card.dart';
import 'package:anychat/features/chat/presentation/widgets/chat_markdown.dart';
import 'package:anychat/features/chat/presentation/widgets/chat_math_plane.dart';
import 'package:anychat/features/chat/presentation/widgets/visualization_palette.dart';
import 'package:anychat/l10n/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';

const _frame = ValueKey('visual snapshot');
const _explicit1 = Color(0xffdf197c);
const _explicit2 = Color(0xff08a851);
const _mappedPoint = Color(0xfffb720e);
const _outsidePoint = Color(0xff11ea05);

const _scatter = '''
{"type":"scatter","title":"Scatter","x":[0,1,2,3],"labels":["A","B","C","D"],
"series":[{"name":"One","values":[1,4,2,1],"color":"#DF197C"},{"name":"Two","values":[4,2,3,5]}]}
''';
const _math = '''
{"title":"y = x - 4","bounds":[2,6,-4,4],
"functions":[{"label":"y = x - 4","formula":"x-4","color":"#df197c"},{"label":"Descending","formula":"4-x","color":"08A851"},{"label":"Third","formula":"1.5"}],
"points":[{"x":3,"y":3,"color":"#fb720e"},{"x":0,"y":0,"label":"Outside","color":"#11ea05"}],
"shapes":[{"type":"segment","vertices":[[2.3,-3.1],[3.5,-3.1]],"color":"#CB30E8"}]}
''';

Widget _view(String message, ColorScheme colors) => MaterialApp(
  theme: ThemeData(useMaterial3: true, colorScheme: colors),
  localizationsDelegates: AppLocalizations.localizationsDelegates,
  supportedLocales: AppLocalizations.supportedLocales,
  home: Scaffold(
    body: RepaintBoundary(
      key: _frame,
      child: SingleChildScrollView(
        padding: const EdgeInsets.all(12),
        child: ChatMarkdown(content: message),
      ),
    ),
  ),
);

String _block(String language, String input) => '```$language\n$input\n```';

CustomPaint _canvasFor(WidgetTester tester, Type parent) {
  final card = find.byType(parent);
  if (parent == ChatMathPlaneCard) {
    return tester.widget<CustomPaint>(
      find.descendant(
        of: card,
        matching: find.byKey(const ValueKey('math-plot')),
      ),
    );
  }
  return tester
      .widgetList<CustomPaint>(
        find.descendant(of: card, matching: find.byType(CustomPaint)),
      )
      .firstWhere((widget) => widget.painter != null);
}

Finder _canvasFinder(WidgetTester tester, Type parent) =>
    find.byWidget(_canvasFor(tester, parent));

Future<Set<int>> _paintedColors(WidgetTester tester, Finder plot) async {
  final boundary = tester.renderObject<RenderRepaintBoundary>(
    find.byKey(_frame),
  );
  final rect = tester
      .getRect(plot)
      .shift(-tester.getTopLeft(find.byKey(_frame)));
  final values = await tester.runAsync(() async {
    final image = await boundary.toImage();
    try {
      final data = (await image.toByteData(
        format: ui.ImageByteFormat.rawRgba,
      ))!;
      return _uniqueColors(data, image.width, image.height, rect);
    } finally {
      image.dispose();
    }
  });
  return values!;
}

Set<int> _uniqueColors(ByteData data, int width, int height, Rect rect) {
  final colors = <int>{};
  for (
    var y = rect.top.ceil().clamp(0, height);
    y < rect.bottom.floor().clamp(0, height);
    y++
  ) {
    for (
      var x = rect.left.ceil().clamp(0, width);
      x < rect.right.floor().clamp(0, width);
      x++
    ) {
      final rgba = data.getUint32(4 * (y * width + x));
      if ((rgba & 0xff) == 255) colors.add(0xff000000 | rgba >> 8);
    }
  }
  return colors;
}

void main() {
  test(
    'visual schemas keep explicit colors and ignore invalid paint strings',
    () {
      expect(visualizationColor('#Fa0'), 0xffffaa00);
      expect(visualizationColor('234567'), 0xff234567);
      const palette = VisualizationPalette(Brightness.light);
      expect(
        palette.resolve([palette.series(1).toARGB32(), null]).toSet(),
        hasLength(2),
      );
      for (final rejected in [
        'transparent',
        '#AABBCC00',
        'url(#a)',
        0xffaabbcc,
      ]) {
        expect(visualizationColor(rejected), isNull);
      }

      const histogram = '''
{"type":"histogram","title":"Range","series":[{"name":"Counts","values":[1,2,2,3],"color":"#ff0055"}]}
''';
      expect(ChatChart.tryParse(histogram)!.series.single.color, 0xffff0055);
      expect(ChatMermaid.parse('graph LR\nA-->B')!.source, 'graph LR\nA-->B');

      final svg = validatedChatSvg('''
<svg viewBox="0 0 200 100">
<g fill="#fb720e"><rect width="10" height="10"/></g>
<circle cx="85" cy="30" r="20" />
</svg>''')!;
      final styled = paletteChatSvg(svg, ['#df197c'], '#1e1e1e');
      expect(styled, contains('fill="#fb720e"'));
      expect(styled, contains('r="20" fill="#df197c"'));
    },
  );

  final cases = {
    'monochrome': ColorScheme.fromSeed(
      seedColor: Colors.black,
      dynamicSchemeVariant: DynamicSchemeVariant.monochrome,
    ),
    'light': ColorScheme.fromSeed(seedColor: Colors.teal),
    'dark': ColorScheme.fromSeed(
      seedColor: Colors.blueGrey,
      brightness: Brightness.dark,
    ),
    'dynamic':
        ColorScheme.fromSeed(
          seedColor: const Color(0xfff96b28),
          dynamicSchemeVariant: DynamicSchemeVariant.tonalSpot,
        ).copyWith(
          primary: const Color(0xff785900),
          tertiary: const Color(0xff97564a),
        ),
  };

  for (final entry in cases.entries) {
    testWidgets(
      'JSON data colors reach the canvases in the ${entry.key} Material 3 theme',
      (tester) async {
        tester.view.devicePixelRatio = 1;
        tester.view.physicalSize = const Size(430, 1000);
        addTearDown(tester.view.resetDevicePixelRatio);
        addTearDown(tester.view.resetPhysicalSize);
        final scheme = entry.value;
        final palette = VisualizationPalette(scheme.brightness);
        await tester.pumpWidget(
          _view(
            '${_block('anychat-chart', _scatter)}\n\n${_block('anychat-math', _math)}',
            scheme,
          ),
        );
        final scatter = await _paintedColors(
          tester,
          _canvasFinder(tester, ChatChartCard),
        );
        expect(
          scatter,
          containsAll([_explicit1.toARGB32(), palette.series(1).toARGB32()]),
        );
        final math = await _paintedColors(
          tester,
          _canvasFinder(tester, ChatMathPlaneCard),
        );
        expect(
          math,
          containsAll([
            _explicit1.toARGB32(),
            _explicit2.toARGB32(),
            palette.series(2).toARGB32(),
            _mappedPoint.toARGB32(),
            const Color(0xffcb30e8).toARGB32(),
          ]),
        );
        expect(math, isNot(contains(_outsidePoint.toARGB32())));
        expect(find.text('y = x - 4'), findsOneWidget);
        final circles = tester.widgetList<Icon>(
          find.descendant(
            of: find.byType(ChatMathPlaneCard),
            matching: find.byIcon(Icons.circle),
          ),
        );
        expect(circles.map((icon) => icon.color), [
          _explicit1,
          _explicit2,
          palette.series(2),
        ]);
        expect(tester.takeException(), isNull);
      },
    );
  }

  testWidgets('explicit colors paint pie slices and heatmap endpoints', (
    tester,
  ) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(430, 900);
    addTearDown(tester.view.resetDevicePixelRatio);
    addTearDown(tester.view.resetPhysicalSize);
    const pie =
        '{"type":"pie","title":"Pie","labels":["A","B"],'
        '"colors":["#DF197C","#08A851"],"series":[{"name":"Data","values":[1,1]}]}';
    const heat =
        '{"type":"heatmap","title":"Heat","labels":["A","B"],'
        '"colors":["#DF197C","#08A851"],"series":[{"name":"Data","values":[1,10]}]}';
    await tester.pumpWidget(
      _view(
        '${_block('anychat-chart', pie)}\n\n${_block('anychat-chart', heat)}',
        cases['light']!,
      ),
    );
    for (final card in find.byType(ChatChartCard).evaluate()) {
      expect(
        await _paintedColors(tester, find.byWidget(card.widget)),
        containsAll([_explicit1.toARGB32(), _explicit2.toARGB32()]),
      );
    }
    final heatCard = find.byType(ChatChartCard).last;
    expect(
      find.descendant(of: heatCard, matching: find.text('A')),
      findsOneWidget,
    );
    expect(
      find.descendant(of: heatCard, matching: find.text('B')),
      findsOneWidget,
    );
    expect(
      find.descendant(of: heatCard, matching: find.text('10')),
      findsNWidgets(2),
    );
  });

  testWidgets(
    'model bounds remain fixed while swiping the graph scrolls the chat',
    (tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(800, 820);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetPhysicalSize);
      await tester.pumpWidget(
        _view(_block('anychat-math', _math), cases['light']!),
      );
      final first = _canvasFinder(tester, ChatMathPlaneCard);
      expect(
        await _paintedColors(tester, first),
        isNot(contains(_outsidePoint.toARGB32())),
      );
      final bounds = tester.getRect(first);
      await tester.drag(first, const Offset(300, 0));
      await tester.pumpAndSettle();
      expect(
        await _paintedColors(tester, _canvasFinder(tester, ChatMathPlaneCard)),
        isNot(contains(_outsidePoint.toARGB32())),
      );
      final left = await tester.startGesture(
        bounds.center - const Offset(100, 0),
      );
      final right = await tester.startGesture(
        bounds.center + const Offset(100, 0),
      );
      await left.moveBy(const Offset(70, 0));
      await right.moveBy(const Offset(-70, 0));
      await left.up();
      await right.up();
      await tester.pump();
      expect(
        await _paintedColors(tester, _canvasFinder(tester, ChatMathPlaneCard)),
        isNot(contains(_outsidePoint.toARGB32())),
      );
      expect(find.byTooltip('Zoom in'), findsNothing);
      expect(find.byTooltip('Reset view'), findsNothing);

      await tester.pumpWidget(
        _view(
          '${_block('anychat-math', _math)}\n\n${List.filled(35, 'More text.').join('\n\n')}',
          cases['light']!,
        ),
      );
      await tester.pumpAndSettle();
      final scroll = tester
          .state<ScrollableState>(find.byType(Scrollable).first)
          .position;
      await tester.drag(
        _canvasFinder(tester, ChatMathPlaneCard),
        const Offset(0, -160),
      );
      await tester.pumpAndSettle();
      expect(scroll.pixels, greaterThan(0));
    },
  );

  testWidgets('geographic marker keeps its data color when selected', (
    tester,
  ) async {
    await tester.pumpWidget(
      _view(
        _block('anychat-ui', '''
{"version":1,"root":{"type":"map","title":"Map","markers":[
{"lat":50.45,"lon":30.52,"label":"Kyiv","color":"#df197c"},
{"lat":60,"lon":-100,"label":"Other"}]}}
'''),
        cases['monochrome']!,
      ),
    );
    final pin = find.byIcon(Icons.place_rounded);
    for (var i = 0; i < 10 && pin.evaluate().isEmpty; i++) {
      await tester.runAsync(
        () => Future<void>.delayed(const Duration(milliseconds: 15)),
      );
      await tester.pump();
    }
    expect(pin, findsNWidgets(2));
    expect(tester.widgetList<Icon>(pin).map((icon) => icon.color), [
      _explicit1,
      const VisualizationPalette(Brightness.light).series(1),
    ]);
    await tester.tap(pin.first);
    await tester.pump();
    expect(find.text('Kyiv'), findsOneWidget);
    expect(tester.widget<Icon>(pin.first).color, _explicit1);
    await tester.tap(find.byTooltip('Zoom in'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 250));
    expect(pin.evaluate().length, lessThan(2));
    await tester.tap(find.byTooltip('Reset view'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 250));
    expect(pin, findsNWidgets(2));
  });

  testWidgets('legend and source mode survive removing the message from view', (
    tester,
  ) async {
    final controller = ScrollController();
    addTearDown(controller.dispose);
    await tester.pumpWidget(
      MaterialApp(
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        home: Scaffold(
          body: ListView.builder(
            controller: controller,
            scrollCacheExtent: const ScrollCacheExtent.pixels(0),
            itemCount: 20,
            itemBuilder: (context, index) => index == 0
                ? ChatMarkdown(content: _block('anychat-math', _math))
                : const SizedBox(height: 450),
          ),
        ),
      ),
    );
    final legend = find.widgetWithText(FilterChip, 'Descending');
    await tester.ensureVisible(legend);
    await tester.tap(legend);
    await tester.pump();
    expect(tester.widget<FilterChip>(legend).selected, isFalse);
    controller.jumpTo(0);
    await tester.pump();
    await tester.tap(find.text('Code'));
    await tester.pumpAndSettle();
    expect(find.text('json'), findsOneWidget);
    controller.jumpTo(7100);
    await tester.pump();
    expect(find.byType(ChatMathPlaneCard), findsNothing);
    controller.jumpTo(0);
    await tester.pumpAndSettle();
    expect(find.text('json'), findsOneWidget);
    await tester.tap(find.text('Visualization'));
    await tester.pumpAndSettle();
    expect(tester.widget<FilterChip>(legend).selected, isFalse);
    await tester.ensureVisible(legend);
    await tester.tap(legend);
    await tester.pump();
    expect(tester.widget<FilterChip>(legend).selected, isTrue);
  });

  testWidgets('wide heatmap scrolls columns while keeping row labels visible', (
    tester,
  ) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(330, 720);
    addTearDown(tester.view.resetDevicePixelRatio);
    addTearDown(tester.view.resetPhysicalSize);
    final heat = jsonEncode({
      'type': 'heatmap',
      'title': 'Heatmap',
      'labels': [for (var i = 0; i < 24; i++) 'C-$i'],
      'colors': ['#ffff00', '#773399', '#131313'],
      'series': [
        {
          'name': 'Row label',
          'values': [for (var i = 0; i < 24; i++) i * 10],
        },
      ],
    });
    await tester.pumpWidget(
      _view(_block('anychat-chart', heat), cases['dynamic']!),
    );
    final grid = find.byType(ListView);
    expect(grid, findsOneWidget);
    expect(find.text('C-0').hitTestable(), findsOneWidget);
    expect(find.text('C-23').hitTestable(), findsNothing);
    final rowPosition = tester.getTopLeft(find.text('Row label'));
    final scroll = tester
        .state<ScrollableState>(
          find.descendant(of: grid, matching: find.byType(Scrollable)),
        )
        .position;
    scroll.jumpTo(scroll.maxScrollExtent);
    await tester.pumpAndSettle();
    expect(find.text('C-23').hitTestable(), findsOneWidget);
    expect(tester.getTopLeft(find.text('Row label')), rowPosition);
    expect(find.text('230'), findsNWidgets(2));
    expect(tester.takeException(), isNull);
  });

  testWidgets(
    'map fits across the date line and opens places in an overlapping cluster',
    (tester) async {
      await tester.pumpWidget(
        _view(
          _block('anychat-ui', '''
{"version":1,"root":{"type":"map","title":"Pacific","markers":[
{"lat":-18,"lon":179.99,"label":"First location","description":"Offline place details"},
{"lat":-18,"lon":-179.99,"label":"Second location"}]}}
'''),
          cases['dark']!,
        ),
      );
      expect(
        find.byWidgetPredicate(
          (widget) =>
              widget is Semantics && widget.properties.label == 'Places: 2',
        ),
        findsOneWidget,
      );
      await tester.tap(find.text('2'));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      await tester.tap(find.text('First location'));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      expect(find.text('Offline place details'), findsOneWidget);
    },
  );
}
