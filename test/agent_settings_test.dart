import 'package:anychat/features/agent/data/agent_platform.dart';
import 'package:anychat/features/agent/domain/agent_models.dart';
import 'package:anychat/features/agent/state/agent_state.dart';
import 'package:anychat/features/settings/presentation/settings_screen.dart';
import 'package:anychat/l10n/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

class _Environment extends AgentPlatform {
  final commands = <String>[];

  @override
  Future<Workspace?> workspace({bool choose = false}) async =>
      (id: 'fixture', name: 'Project');

  @override
  Future<({bool installed, int? sizeBytes})> environmentInfo(
    AgentDistro distro,
  ) async => (installed: false, sizeBytes: null);

  @override
  Future<EnvironmentResult> environment(
    String action, {
    AgentDistro? distro,
    LinuxBackend? backend,
    String? package,
  }) async {
    commands.add([action, ?distro?.name].join(':'));
    return (ok: action == 'probe', output: '');
  }
}

void main() {
  testWidgets('settings split into screens and gate install on a PRoot probe', (
    tester,
  ) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(320, 680);
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    SharedPreferences.setMockInitialValues({
      'max_tokens': 749,
      'agent_distribution': 'debian',
    });
    final environment = _Environment();
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          agentPlatformProvider.overrideWithValue(environment),
          agentSearchConfiguredProvider.overrideWith((ref) async => false),
        ],
        child: MaterialApp(
          locale: const Locale('en'),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          theme: ThemeData(useMaterial3: true, brightness: Brightness.dark),
          builder: (context, child) => MediaQuery(
            data: MediaQuery.of(context)
                .copyWith(textScaler: const TextScaler.linear(1.6)),
            child: child!,
          ),
          home: const SettingsScreen(),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text('Providers and models'), findsOneWidget);
    expect(find.text('Appearance'), findsOneWidget);
    await tester.tap(find.text('Chat'));
    await tester.pumpAndSettle();
    expect(find.widgetWithText(TextField, '749'), findsOneWidget);
    await tester.pageBack();
    await tester.pumpAndSettle();
    await tester.tap(find.text('Agent'));
    await tester.pumpAndSettle();
    expect(find.text('Project'), findsOneWidget);
    expect(find.text('Install environment'), findsNothing);
    final check = find
        .widgetWithText(OutlinedButton, 'Check PRoot')
        .hitTestable();
    await tester.scrollUntilVisible(
      check,
      160,
      scrollable: find.byType(Scrollable),
    );
    await tester.pumpAndSettle();
    expect(find.text('Alpine'), findsOneWidget);
    expect(check, findsOneWidget);
    await tester.tap(check);
    await tester.pumpAndSettle();
    expect(environment.commands, ['probe', 'status:alpine']);
    expect(find.text('Install environment'), findsOneWidget);
    final search = find.widgetWithText(ListTile, 'Web search').hitTestable();
    await tester.scrollUntilVisible(
      search,
      180,
      scrollable: find.byType(Scrollable),
    );
    await tester.pumpAndSettle();
    expect(search, findsOneWidget);
    await tester.tap(search);
    await tester.pumpAndSettle();
    expect(find.text('Brave Search API'), findsOneWidget);
    expect(find.text('API key missing'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
