import 'dart:async';

import 'package:anychat/core/widgets/choice_sheet.dart';
import 'package:anychat/core/widgets/expressive_loader.dart';
import 'package:anychat/features/agent/domain/agent_models.dart';
import 'package:anychat/features/agent/domain/agent_result.dart';
import 'package:anychat/features/agent/presentation/agent_approval.dart';
import 'package:anychat/core/widgets/text_entry_dialog.dart';
import 'package:anychat/features/chat/domain/models.dart';
import 'package:anychat/features/chat/presentation/widgets/chat_header.dart';
import 'package:anychat/features/chat/presentation/widgets/chat_composer.dart';
import 'package:anychat/features/providers/state/providers_state.dart';
import 'package:anychat/features/chat/presentation/widgets/context_circle.dart';
import 'package:anychat/features/settings/app_settings.dart';
import 'package:anychat/features/chat/presentation/widgets/input_bar.dart';
import 'package:anychat/features/chat/presentation/widgets/message_bubble.dart';
import 'package:anychat/l10n/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  test('invalid stored model context limit falls back to an estimate', () {
    final usage = computeContextUsage(
      const AppSettings(modelContextWindow: 0, modelContextApproximate: false),
      const [],
      '',
    );
    expect(usage.limit, 128000);
    expect(usage.approximate, isTrue);
  });

  testWidgets('Linux approval shows native arguments and explicit actions', (
    tester,
  ) async {
    final results = <bool>[];
    await tester.pumpWidget(
      MaterialApp(
        locale: const Locale('en'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: Builder(
            builder: (context) => TextButton(
              child: const Text('Open approval'),
              onPressed: () async => results.add(
                await showAgentApproval(
                  context,
                  const AgentApproval(
                    call: AgentCall(
                      AgentTool.runShell,
                      '/usr/bin/fastfetch --config none --pipe',
                    ),
                    distro: AgentDistro.alpine,
                    backend: LinuxBackend.proot,
                    command: '/usr/bin/fastfetch --config none --pipe',
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
    for (final (label, expected) in [('Cancel', false), ('Run', true)]) {
      await tester.tap(find.text('Open approval'));
      await tester.pumpAndSettle();
      expect(find.text('Alpine · PRoot'), findsOneWidget);
      expect(find.text('Up to 30 sec · 20 KiB total output'), findsOneWidget);
      expect(
        find.text('/usr/bin/fastfetch --config none --pipe'),
        findsOneWidget,
      );
      await tester.tap(find.text(label));
      await tester.pumpAndSettle();
      expect(results.last, expected);
    }
  });

  testWidgets('root shell approval marks Android root and shows the command', (
    tester,
  ) async {
    final results = <bool>[];
    await tester.pumpWidget(
      MaterialApp(
        locale: const Locale('en'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: Builder(
            builder: (context) => TextButton(
              child: const Text('Open root approval'),
              onPressed: () async => results.add(
                await showAgentApproval(
                  context,
                  const AgentApproval(
                    call: AgentCall(AgentTool.runRootShell, 'id; uname -a'),
                    command: 'id; uname -a',
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
    await tester.tap(find.text('Open root approval'));
    await tester.pumpAndSettle();
    expect(find.text('ROOT · Android'), findsOneWidget);
    expect(find.text('id; uname -a'), findsOneWidget);
    expect(find.text('Up to 20 sec · 15 KiB total output'), findsOneWidget);
    await tester.tap(find.text('Cancel'));
    await tester.pumpAndSettle();
    expect(results.last, isFalse);
  });

  test(
    'live agent context uses only the current request, with estimate fallback',
    () {
      const settings = AppSettings(contextLimit: 4096);
      final reported = computeContextUsage(
        settings,
        [],
        '',
        requestInputEstimate: 120,
        requestUsage: (input: 320, output: 40, thinking: 12, cached: 24),
      );
      expect(reported, (used: 360, limit: 4096, approximate: false));
      final estimated = computeContextUsage(
        settings,
        [],
        '',
        liveReply: 'test',
        requestInputEstimate: 200,
      );
      expect(estimated, (used: 201, limit: 4096, approximate: true));
    },
  );

  testWidgets('composer clears the accepted draft while the reply is pending', (
    tester,
  ) async {
    SharedPreferences.setMockInitialValues({});
    final pendingReply = Completer<bool>();
    VoidCallback? accept;
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          customProvidersProvider.overrideWith((ref) => Stream.value(const [])),
        ],
        child: MaterialApp(
          locale: const Locale('en'),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          home: Scaffold(
            body: ChatComposer(
              isBusy: false,
              keyboardVisible: false,
              onStop: () {},
              onSend: (text, attachments, onAccepted) {
                accept = onAccepted;
                return pendingReply.future;
              },
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.byTooltip('Attach file'), findsOneWidget);
    final field = find.byType(TextField);
    await tester.enterText(field, 'draft');
    await tester.pump();
    await tester.tap(find.byTooltip('Send'));
    await tester.pump();
    expect(tester.widget<TextField>(field).controller!.text, 'draft');
    accept!();
    await tester.pump();
    expect(tester.widget<TextField>(field).controller!.text, isEmpty);
    pendingReply.complete(true);
    await tester.pumpAndSettle();
  });

  testWidgets(
    'choice sheet shows selection and returns a new value at large text size',
    (tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(320, 480);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetPhysicalSize);
      String? selection;
      await tester.pumpWidget(
        MaterialApp(
          builder: (context, child) => MediaQuery(
            data: MediaQuery.of(context)
                .copyWith(textScaler: const TextScaler.linear(2)),
            child: child!,
          ),
          home: Scaffold(
            body: Builder(
              builder: (context) => TextButton(
                onPressed: () async {
                  selection = await showChoiceSheet<String>(
                    context,
                    title: 'Thinking',
                    selected: 'default',
                    options: const {
                      'default': 'Provider default',
                      'high': 'High',
                    },
                  );
                },
                child: const Text('Choose'),
              ),
            ),
          ),
        ),
      );
      await tester.tap(find.text('Choose'));
      await tester.pumpAndSettle();
      final current = find.widgetWithText(ListTile, 'Provider default');
      expect(tester.widget<ListTile>(current).selected, isTrue);
      final high = find.widgetWithText(ListTile, 'High').hitTestable();
      await tester.scrollUntilVisible(
        high,
        64,
        scrollable: find.descendant(
          of: find.byType(BottomSheet),
          matching: find.byType(Scrollable),
        ),
      );
      await tester.pumpAndSettle();
      expect(high, findsOneWidget);
      await tester.tap(high);
      await tester.pumpAndSettle();
      expect(selection, 'high');
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets('text entry remains valid during dialog exit', (tester) async {
    String? result;
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: Builder(
            builder: (context) => TextButton(
              onPressed: () async {
                result = await showTextEntryDialog(context, 'original', (
                  context,
                  controller,
                ) {
                  return AlertDialog(
                    content: TextField(controller: controller),
                    actions: [
                      TextButton(
                        onPressed: () =>
                            Navigator.of(context).pop(controller.text),
                        child: const Text('Save'),
                      ),
                    ],
                  );
                });
              },
              child: const Text('Open'),
            ),
          ),
        ),
      ),
    );
    await tester.tap(find.text('Open'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField), 'edited');
    await tester.tap(find.text('Save'));
    await tester.pump();
    expect(result, isNull);
    await tester.pumpAndSettle();
    expect(result, 'edited');
    expect(tester.takeException(), isNull);
  });

  testWidgets(
    'compact reply actions fit on a narrow screen and switch variants',
    (tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(320, 640);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetPhysicalSize);
      var current = 2;

      await tester.pumpWidget(
        MaterialApp(
          locale: const Locale('en'),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          home: Scaffold(
            body: StatefulBuilder(
              builder: (context, setState) => MessageBubble(
                message: Message(
                  id: current,
                  chatId: 1,
                  branchId: current,
                  role: 'assistant',
                  content: 'Reply $current',
                  createdAt: DateTime.utc(2026),
                ),
                streamingText: '',
                isStreaming: false,
                isLast: true,
                showRegenerate: true,
                onBranch: () {},
                onRegenerate: () {},
                branchPager: (
                  current: current,
                  total: 2,
                  onPrev: current == 2
                      ? () => setState(() => current = 1)
                      : null,
                  onNext: current == 1
                      ? () => setState(() => current = 2)
                      : null,
                ),
              ),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      final previous = find.byTooltip('Previous variant');
      final next = find.byTooltip('Next variant');
      expect(tester.getSize(previous), const Size.square(44));
      expect(
        tester.getCenter(previous).dy,
        tester.getCenter(find.byTooltip('Copy')).dy,
      );

      await tester.tap(previous);
      await tester.pumpAndSettle();
      expect(find.text('1/2'), findsOneWidget);
      await tester.tap(next);
      await tester.pumpAndSettle();
      expect(find.text('2/2'), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets('agent keeps its tool and reasoning under one reply header', (
    tester,
  ) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(320, 680);
    addTearDown(tester.view.resetDevicePixelRatio);
    addTearDown(tester.view.resetPhysicalSize);
    const call = AgentCall(
      AgentTool.runShell,
      'fastfetch',
      backend: LinuxBackend.chroot,
      distro: AgentDistro.alpine,
    );
    final terminal = List.filled(1500, 'OS: Alpine Linux').join('\n');
    await tester.pumpWidget(
      MaterialApp(
        locale: const Locale('en'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        theme: ThemeData(brightness: Brightness.dark),
        builder: (context, child) => MediaQuery(
          data: MediaQuery.of(context)
              .copyWith(textScaler: const TextScaler.linear(1.6)),
          child: child!,
        ),
        home: Scaffold(
          body: ListView(
            children: [
              MessageBubble(
                message: Message(
                  id: 1,
                  chatId: 1,
                  branchId: 1,
                  role: 'assistant',
                  content: 'Final answer',
                  reasoningText: 'Final reasoning',
                  createdAt: DateTime.utc(2026),
                ),
                streamingText: '',
                isStreaming: false,
                isLast: true,
                showRegenerate: true,
                agentSteps: [
                  Message(
                    id: 2,
                    chatId: 1,
                    branchId: 1,
                    role: 'tool',
                    createdAt: DateTime.utc(2026),
                    reasoningTokens: 16,
                    content: AgentResult(
                      call,
                      AgentOutcome.success,
                      data: {
                        'exitCode': 0,
                        'stdout': '\u001b[32m$terminal\u001b[0m',
                        'stderr': '',
                      },
                    ).stored,
                  ),
                ],
              ),
            ],
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    final header = find.text('AnyChat');
    final tool = find.text('Used: Linux check');
    final panels = find.byType(MessageReasoning);
    expect(header, findsOneWidget);
    expect(panels, findsNWidgets(2));
    expect(find.text('Alpine · Chroot (Root)'), findsOneWidget);
    expect(
      find.textContaining('The provider did not return reasoning text.'),
      findsOneWidget,
    );
    expect(
      tester.getTopLeft(header).dy,
      lessThan(tester.getTopLeft(panels.first).dy),
    );
    expect(
      tester.getTopLeft(panels.first).dy,
      lessThan(tester.getTopLeft(tool).dy),
    );
    expect(
      tester.getTopLeft(tool).dy,
      lessThan(tester.getTopLeft(panels.last).dy),
    );
    final output = find.text('Exit code 0\n$terminal');
    for (var cycle = 0; cycle < 2; cycle++) {
      await tester.tap(tool);
      await tester.pumpAndSettle();
      expect(output, findsOneWidget);
      final terminalViewport = find
          .ancestor(of: output, matching: find.byType(SingleChildScrollView))
          .first;
      expect(tester.getSize(terminalViewport).height, lessThanOrEqualTo(200));
      expect(tester.takeException(), isNull);
      await tester.tap(tool);
      await tester.pumpAndSettle();
      expect(output, findsNothing);
    }
  });

  testWidgets('agent shows a stable thinking status during reasoning deltas', (
    tester,
  ) async {
    final reasoning = ValueNotifier<String>('first delta');
    const call = AgentCall(AgentTool.runShell, 'fastfetch');
    AgentCall? pendingCall;
    addTearDown(reasoning.dispose);
    await tester.pumpWidget(
      MaterialApp(
        locale: const Locale('en'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: ValueListenableBuilder(
            valueListenable: reasoning,
            builder: (context, delta, _) => MessageBubble(
              message: Message(
                id: 1,
                chatId: 1,
                branchId: 1,
                role: 'assistant',
                createdAt: DateTime.utc(2026),
              ),
              isAgentReply: true,
              pendingAgentCalls: [?pendingCall],
              isStreaming: true,
              streamingReasoning: delta,
              streamingText: '',
              isLast: true,
              showRegenerate: false,
            ),
          ),
        ),
      ),
    );
    await tester.pump();
    final status = find.text('Thinking…');
    expect(status, findsOneWidget);
    expect(find.byType(MessageReasoning), findsOneWidget);
    expect(find.byType(ExpansionTile), findsOneWidget);
    expect(find.text('first delta'), findsNothing);
    await tester.tap(status);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(find.text('first delta'), findsOneWidget);
    reasoning.value = 'more reasoning from the provider';
    await tester.pump();
    expect(find.text('more reasoning from the provider'), findsOneWidget);
    pendingCall = call;
    reasoning.value = 'Reasoning that precedes the tool call';
    await tester.pump();
    expect(status, findsNothing);
    final phase = find.text('Model reasoning');
    final tool = find.text('Using: Linux check');
    expect(tester.getTopLeft(phase).dy, lessThan(tester.getTopLeft(tool).dy));
    reasoning.value = '';
    await tester.pump();
    expect(phase, findsNothing);
    expect(tool, findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('token-only reasoning fits with large text in dark theme', (
    tester,
  ) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(320, 480);
    addTearDown(tester.view.resetDevicePixelRatio);
    addTearDown(tester.view.resetPhysicalSize);
    await tester.pumpWidget(
      MaterialApp(
        locale: const Locale('uk'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        theme: ThemeData(brightness: Brightness.dark),
        builder: (context, child) => MediaQuery(
          data: MediaQuery.of(context)
              .copyWith(textScaler: const TextScaler.linear(2)),
          child: child!,
        ),
        home: Scaffold(
          body: ListView(
            children: [
              MessageBubble(
                message: Message(
                  id: 1,
                  chatId: 1,
                  branchId: 1,
                  role: 'assistant',
                  content: 'Готова відповідь',
                  reasoningTokens: 5420,
                  createdAt: DateTime.utc(2026),
                ),
                streamingText: '',
                isStreaming: false,
                isLast: true,
                showRegenerate: true,
              ),
            ],
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();

    final l10n = AppLocalizations.of(
      tester.element(find.byType(MessageBubble)),
    );
    expect(find.text(l10n.reasoningDetails).hitTestable(), findsOneWidget);
    expect(find.textContaining(l10n.reasoningTokenCount(5420)), findsOneWidget);
    expect(find.textContaining(l10n.reasoningTextUnavailable), findsOneWidget);
    expect(find.byType(ExpansionTile), findsNothing);
    expect(tester.takeException(), isNull);
  });

  for (final language in ['en', 'ru', 'uk']) {
    testWidgets('welcome suggestions stay actionable ($language)', (
      tester,
    ) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(320, 480);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetPhysicalSize);
      String? prompt;

      await tester.pumpWidget(
        MaterialApp(
          locale: Locale(language),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          builder: (context, child) => MediaQuery(
            data: MediaQuery.of(context)
                .copyWith(textScaler: const TextScaler.linear(2)),
            child: child!,
          ),
          home: Scaffold(body: ChatWelcome(onPrompt: (text) => prompt = text)),
        ),
      );
      await tester.pumpAndSettle();

      final l10n = AppLocalizations.of(
        tester.element(find.byType(ChatWelcome)),
      );
      final starter = find.text(l10n.starterCode);
      await tester.ensureVisible(starter);
      await tester.pumpAndSettle();
      await tester.tap(starter);
      expect(prompt, l10n.promptCode);
      expect(tester.takeException(), isNull);
    });

    for (final brightness in Brightness.values) {
      testWidgets(
        'chat composer fits at large text size ($language, ${brightness.name})',
        (tester) async {
          tester.view.devicePixelRatio = 1;
          tester.view.physicalSize = const Size(320, 640);
          tester.view.viewInsets = const FakeViewPadding(bottom: 320);
          addTearDown(tester.view.resetDevicePixelRatio);
          addTearDown(tester.view.resetPhysicalSize);
          addTearDown(tester.view.resetViewInsets);

          final controller = TextEditingController(
            text: 'One\nTwo\nThree\nFour',
          );
          final focusNode = FocusNode();
          addTearDown(controller.dispose);
          addTearDown(focusNode.dispose);
          var stopped = false;
          var openedContext = false;

          await tester.pumpWidget(
            MaterialApp(
              locale: Locale(language),
              supportedLocales: AppLocalizations.supportedLocales,
              localizationsDelegates: AppLocalizations.localizationsDelegates,
              theme: ThemeData(brightness: brightness),
              builder: (context, child) => MediaQuery(
                data: MediaQuery.of(context)
                    .copyWith(textScaler: const TextScaler.linear(2)),
                child: child!,
              ),
              home: Scaffold(
                appBar: AppBar(title: const Text('AnyChat')),
                body: Column(
                  children: [
                    const Expanded(child: ChatWelcome()),
                    InputBar(
                      controller: controller,
                      focusNode: focusNode,
                      isBusy: true,
                      canStop: true,
                      keyboardVisible: tester.view.viewInsets.bottom > 0,
                      onSend: () {},
                      onStop: () => stopped = true,
                      reasoningEfforts: const ['low', 'high'],
                      contextUsed: 1000,
                      contextLimit: 1000,
                      onContextTap: () => openedContext = true,
                    ),
                  ],
                ),
              ),
            ),
          );
          await tester.pumpAndSettle();

          final field = find.byType(TextField);
          expect(tester.widget<TextField>(field).maxLines, 2);
          final l10n = AppLocalizations.of(tester.element(field));
          final contextRing = find.descendant(
            of: find.byType(ContextCircle),
            matching: find.byType(CircularProgressIndicator),
          );
          expect(tester.getSize(contextRing), const Size.square(42));
          expect(find.text('100%'), findsOneWidget);
          await tester.tap(find.byTooltip(l10n.contextDetails));
          expect(openedContext, isTrue);
          await tester.tap(find.byTooltip(l10n.stop));
          expect(stopped, isTrue);
          final composer = find.byType(InputBar);
          final multilineHeight = tester.getSize(composer).height;
          controller.text = 'One';
          await tester.pumpAndSettle();
          expect(tester.getSize(composer).height, lessThan(multilineHeight));
          expect(tester.getSize(composer).height, lessThanOrEqualTo(80));
          expect(tester.takeException(), isNull);

          await tester.pumpWidget(const SizedBox.shrink());
        },
      );
    }
  }

  testWidgets('an empty reply shows generating instead of no reply text', (
    tester,
  ) async {
    Widget bubble({required bool awaitingReply}) => MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: MessageBubble(
          message: Message(
            id: 1,
            chatId: 1,
            branchId: 1,
            role: 'assistant',
            content: '',
            createdAt: DateTime.utc(2026),
          ),
          streamingText: '',
          isStreaming: false,
          isLast: true,
          showRegenerate: false,
          awaitingReply: awaitingReply,
        ),
      ),
    );

    await tester.pumpWidget(bubble(awaitingReply: true));
    await tester.pump(const Duration(milliseconds: 200));
    final l10n = AppLocalizations.of(
      tester.element(find.byType(MessageBubble)),
    );
    expect(find.text(l10n.generating), findsOneWidget);
    expect(find.text(l10n.emptyReply), findsNothing);
    expect(find.byType(ExpressiveLoader), findsOneWidget);

    await tester.pumpWidget(bubble(awaitingReply: false));
    await tester.pumpAndSettle();
    expect(find.text(l10n.emptyReply), findsOneWidget);
    expect(find.text(l10n.generating), findsNothing);
    expect(find.byType(ExpressiveLoader), findsNothing);
  });
}
