import 'package:anychat/core/network/api_format.dart';
import 'package:anychat/features/models/presentation/models_screen.dart';
import 'package:anychat/features/providers/domain/custom_provider.dart';
import 'package:anychat/features/providers/domain/model_info.dart';
import 'package:anychat/features/providers/state/providers_state.dart';
import 'package:anychat/features/settings/state/settings_controller.dart';
import 'package:anychat/l10n/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  testWidgets('catalog search stays usable while scrolled at large text size', (
    tester,
  ) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(320, 640);
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    SharedPreferences.setMockInitialValues({
      'selected_provider': 'catalog',
      'selected_model': 'model-0',
    });

    const provider = CustomProvider(
      id: 'catalog',
      name: 'Catalog',
      baseUrl: 'https://example.test/v1',
      format: ApiFormat.openai,
    );
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          customProvidersProvider.overrideWith(
            (ref) => Stream.value(const [provider]),
          ),
          hasApiKeyProvider(provider.id).overrideWith((ref) async => true),
          providerModelsProvider(provider.id).overrideWith(
            (ref) async => List.generate(
              30,
              (index) => ModelInfo(
                id: 'model-$index',
                name: 'Model $index',
                reasoningSupported: index == 23 ? true : null,
                toolCallsSupported: index == 23 ? false : true,
              ),
            ),
          ),
        ],
        child: MaterialApp(
          locale: const Locale('uk'),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          theme: ThemeData(brightness: Brightness.dark),
          builder: (context, child) => MediaQuery(
            data: MediaQuery.of(context)
                .copyWith(textScaler: const TextScaler.linear(2)),
            child: child!,
          ),
          home: const ModelsScreen(),
        ),
      ),
    );
    await tester.pumpAndSettle();
    final selection = find.widgetWithText(ListTile, 'Model 0');
    expect(tester.widget<ListTile>(selection).selected, isTrue);

    final search = find.byType(SearchBar);
    final scroll = tester
        .state<ScrollableState>(find.byType(Scrollable).first)
        .position;
    final initialTop = tester.getTopLeft(search).dy;
    scroll.jumpTo(700);
    await tester.pumpAndSettle();
    final pinnedTop = tester.getTopLeft(search).dy;
    expect(pinnedTop, lessThan(initialTop));
    scroll.jumpTo(1050);
    await tester.pumpAndSettle();
    expect(tester.getTopLeft(search).dy, pinnedTop);
    expect(search.hitTestable(), findsOneWidget);

    final field = find.descendant(of: search, matching: find.byType(TextField));
    await tester.enterText(field, 'model-23');
    await tester.pumpAndSettle();
    final model = find.widgetWithText(ListTile, 'Model 23');
    expect(model.hitTestable(), findsOneWidget);
    expect(
      find.descendant(
        of: model,
        matching: find.byIcon(Icons.psychology_outlined),
      ),
      findsOneWidget,
    );
    await tester.tap(model.hitTestable());
    await tester.pumpAndSettle();

    final modelsContext = tester.element(find.byType(ModelsScreen));
    final container = ProviderScope.containerOf(modelsContext);
    expect(
      container.read(settingsControllerProvider).asData?.value.selectedModelId,
      'model-23',
    );
    final prefs = await SharedPreferences.getInstance();
    expect(
      prefs.getString('settings_snapshot'),
      contains('"model_reasoning_supported":true'),
    );
    expect(
      prefs.getString('settings_snapshot'),
      contains('"model_tool_calls_supported":false'),
    );
    scroll.jumpTo(0);
    await tester.pumpAndSettle();
    expect(tester.widget<ListTile>(model).selected, isTrue);
    expect(tester.takeException(), isNull);
  });
}
