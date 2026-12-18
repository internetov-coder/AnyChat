import 'package:flutter/material.dart';

import '../../../core/widgets/expressive_loader.dart';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/errors/api_error.dart';
import '../../../core/storage/token_estimator.dart';
import '../../../core/theme/segmented_surface.dart';
import '../../../core/widgets/screen_notice.dart';
import '../../../l10n/app_localizations.dart';
import '../../providers/domain/model_info.dart';
import '../../providers/domain/custom_provider.dart';
import '../../providers/presentation/providers_screen.dart';
import '../../providers/state/providers_state.dart';
import '../../settings/state/settings_controller.dart';

class ModelsScreen extends ConsumerStatefulWidget {
  const ModelsScreen({super.key});

  @override
  ConsumerState<ModelsScreen> createState() => _ModelsScreenState();
}

class _ModelsScreenState extends ConsumerState<ModelsScreen> {
  final TextEditingController _customController = TextEditingController();
  final _searchController = TextEditingController();
  String _query = '';
  bool _savingCustomModel = false;

  @override
  void dispose() {
    _customController.dispose();
    _searchController.dispose();
    super.dispose();
  }

  Future<void> _applyCustomModel(String providerId) async {
    final draft = _customController.text;
    final modelId = draft.trim();
    if (modelId.isEmpty || _savingCustomModel) return;
    final l10n = AppLocalizations.of(context);
    setState(() => _savingCustomModel = true);
    try {
      final controller = ref.read(settingsControllerProvider.notifier);
      final catalogModel = ref
          .read(providerModelsProvider(providerId))
          .asData
          ?.value
          .where((model) => model.id == modelId)
          .firstOrNull;
      if (catalogModel == null) {
        await controller.selectModel(providerId: providerId, modelId: modelId);
      } else {
        await controller.selectCatalogModel(providerId, catalogModel);
      }
      if (!mounted) return;
      if (_customController.text == draft) _customController.clear();
      ScaffoldMessenger.of(context)
          .showSnackBar(SnackBar(content: Text(l10n.modelSelected)));
    } catch (error) {
      if (!mounted) return;
      ScaffoldMessenger.of(context)
          .showSnackBar(SnackBar(content: Text(l10n.errUnknown('$error'))));
    } finally {
      if (mounted) setState(() => _savingCustomModel = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final colors = Theme.of(context).colorScheme;
    final settingsAsync = ref.watch(settingsControllerProvider);
    final providersAsync = ref.watch(customProvidersProvider);
    final loadError = settingsAsync.error ?? providersAsync.error;
    if (loadError != null) {
      return Scaffold(
        appBar: AppBar(title: Text(l10n.modelsTitle)),
        body: Center(
          child: SingleChildScrollView(
            padding: const EdgeInsets.all(24),
            child: ScreenNotice(
              icon: Icons.cloud_off_outlined,
              message: l10n.errUnknown('$loadError'),
              isError: true,
              action: OutlinedButton.icon(
                onPressed: () {
                  ref.invalidate(settingsControllerProvider);
                  ref.invalidate(customProvidersProvider);
                },
                icon: const Icon(Icons.refresh_rounded),
                label: Text(l10n.retry),
              ),
            ),
          ),
        ),
      );
    }
    final settings = settingsAsync.asData?.value;
    if (settings == null || !providersAsync.hasValue) {
      return Scaffold(
        appBar: AppBar(title: Text(l10n.modelsTitle)),
        body: const Center(child: ExpressiveLoader()),
      );
    }
    final providers = providersAsync.asData?.value ?? const <CustomProvider>[];
    CustomProvider? provider;
    for (final candidate in providers) {
      if (candidate.id == settings.selectedProviderId) provider = candidate;
    }
    final selectedModelId = settings.selectedModelId;

    if (provider == null) {
      return Scaffold(
        appBar: AppBar(title: Text(l10n.modelsTitle)),
        body: Center(
          child: SingleChildScrollView(
            padding: const EdgeInsets.all(24),
            child: ScreenNotice(
              icon: Icons.dns_outlined,
              message: l10n.errNoProvider,
              action: FilledButton.icon(
                onPressed: () => Navigator.of(context).push(
                  MaterialPageRoute<void>(
                    builder: (_) => const ProvidersScreen(),
                  ),
                ),
                icon: const Icon(Icons.add_rounded),
                label: Text(l10n.addProvider),
              ),
            ),
          ),
        ),
      );
    }

    final providerId = provider.id;
    final hasKey = ref.watch(hasApiKeyProvider(providerId)).asData?.value;
    final catalog = providerModelsProvider(providerId);
    final modelsAsync = ref.watch(catalog);
    ref.listen(catalog, (_, next) async {
      final model = next.asData?.value
          .where((model) => model.id == selectedModelId)
          .firstOrNull;
      if (model == null) return;
      try {
        await ref
            .read(settingsControllerProvider.notifier)
            .refreshModelCapabilities(providerId, model);
      } catch (error) {
        if (context.mounted) {
          ScaffoldMessenger.of(context)
              .showSnackBar(SnackBar(content: Text(l10n.errUnknown('$error'))));
        }
      }
    });

    void reloadCatalog() {
      ref.invalidate(hasApiKeyProvider(providerId));
      ref.invalidate(providerModelsProvider(providerId));
    }

    return Scaffold(
      appBar: AppBar(
        title: Text(l10n.modelsTitle),
        actions: <Widget>[
          IconButton.filledTonal(
            tooltip: l10n.retry,
            onPressed: reloadCatalog,
            icon: const Icon(Icons.refresh),
          ),
        ],
      ),
      body: SafeArea(
        top: false,
        child: CustomScrollView(
          keyboardDismissBehavior: ScrollViewKeyboardDismissBehavior.onDrag,
          slivers: [
            SliverPadding(
              padding: const EdgeInsets.fromLTRB(8, 8, 8, 0),
              sliver: SliverList.list(
                children: <Widget>[
                  Material(
                    color: colors.primaryContainer,
                    borderRadius: BorderRadius.circular(24),
                    clipBehavior: Clip.antiAlias,
                    child: ListTile(
                      textColor: colors.onPrimaryContainer,
                      iconColor: colors.onPrimaryContainer,
                      leading: const Icon(Icons.dns_rounded),
                      title: Text(provider.name),
                      subtitle: Text(
                        '${l10n.formatLabel}: ${provider.format.displayName}',
                      ),
                      trailing: const Icon(Icons.chevron_right),
                      onTap: () => Navigator.of(context).push(
                        MaterialPageRoute<void>(
                          builder: (BuildContext routeContext) =>
                              const ProvidersScreen(),
                        ),
                      ),
                    ),
                  ),
                  ExpansionTile(
                    tilePadding: const EdgeInsets.symmetric(horizontal: 8),
                    childrenPadding: const EdgeInsets.fromLTRB(4, 0, 4, 8),
                    leading: const Icon(Icons.tune_rounded, size: 20),
                    title: Text(l10n.customModelLabel),
                    children: [
                      TextField(
                        controller: _customController,
                        onSubmitted: (_) => _applyCustomModel(providerId),
                        decoration: InputDecoration(
                          labelText: l10n.customModelLabel,
                        ),
                      ),
                      const SizedBox(height: 8),
                      Align(
                        alignment: AlignmentDirectional.centerEnd,
                        child: FilledButton(
                          onPressed: _savingCustomModel
                              ? null
                              : () => _applyCustomModel(providerId),
                          child: Text(l10n.customModelApply),
                        ),
                      ),
                    ],
                  ),
                ],
              ),
            ),
            if (hasKey != false)
              PinnedHeaderSliver(
                child: ColoredBox(
                  color: colors.surface,
                  child: Padding(
                    padding: const EdgeInsets.fromLTRB(8, 4, 8, 6),
                    child: InputDecorationTheme(
                      data: const InputDecorationThemeData(filled: false),
                      child: SearchBar(
                        controller: _searchController,
                        hintText: l10n.searchModels,
                        textInputAction: TextInputAction.search,
                        leading: const Icon(Icons.search_rounded),
                        trailing: [
                          if (_searchController.text.isNotEmpty)
                            IconButton(
                              tooltip: l10n.clearSearch,
                              onPressed: () {
                                _searchController.clear();
                                setState(() => _query = '');
                              },
                              icon: const Icon(Icons.close_rounded),
                            ),
                        ],
                        onChanged: (value) =>
                            setState(() => _query = value.trim().toLowerCase()),
                      ),
                    ),
                  ),
                ),
              ),
            SliverPadding(
              padding: const EdgeInsets.fromLTRB(8, 8, 8, 16),
              sliver: hasKey == false
                  ? SliverToBoxAdapter(
                      child: ScreenNotice(
                        icon: Icons.key_outlined,
                        message: l10n.keyMissing,
                      ),
                    )
                  : modelsAsync.when(
                      loading: () => const SliverToBoxAdapter(
                        child: Padding(
                          padding: EdgeInsets.all(24),
                          child: Center(child: ExpressiveLoader()),
                        ),
                      ),
                      error: (error, _) => SliverToBoxAdapter(
                        child: ScreenNotice(
                          icon: Icons.cloud_off_outlined,
                          isError: true,
                          message: switch (error) {
                            ApiError(type: ApiErrorType.authError) =>
                              l10n.errAuth,
                            ApiError(type: ApiErrorType.timeout) =>
                              l10n.errTimeout,
                            _ => l10n.modelListFailed,
                          },
                          action: OutlinedButton.icon(
                            onPressed: reloadCatalog,
                            icon: const Icon(Icons.refresh_rounded),
                            label: Text(l10n.retry),
                          ),
                        ),
                      ),
                      data: (models) {
                        final filtered = models
                            .where(
                              (model) =>
                                  model.id.toLowerCase().contains(_query) ||
                                  model.name.toLowerCase().contains(_query),
                            )
                            .toList();
                        if (filtered.isEmpty) {
                          return SliverToBoxAdapter(
                            child: ScreenNotice(
                              icon: _query.isEmpty
                                  ? Icons.auto_awesome_outlined
                                  : Icons.search_off_rounded,
                              message: l10n.modelsEmpty,
                            ),
                          );
                        }
                        return SliverList.builder(
                          itemCount: filtered.length,
                          itemBuilder: (context, index) {
                            final model = filtered[index];
                            final selected = model.id == selectedModelId;
                            return SegmentedSurface(
                              key: ValueKey<String>('$providerId/${model.id}'),
                              first: index == 0,
                              last: index == filtered.length - 1,
                              selected: selected,
                              child: _ModelTile(
                                model: model,
                                providerId: providerId,
                                selected: selected,
                              ),
                            );
                          },
                        );
                      },
                    ),
            ),
          ],
        ),
      ),
    );
  }
}

String _metaLine(ModelInfo model) {
  final parts = <String>[];
  final window = model.contextWindow;
  if (window != null) parts.add('${formatTokenCount(window)} ctx');
  final inputPrice = model.inputPricePerM;
  final outputPrice = model.outputPricePerM;
  if (inputPrice != null || outputPrice != null) {
    final inPart = inputPrice?.toStringAsFixed(2) ?? '-';
    final outPart = outputPrice?.toStringAsFixed(2) ?? '-';
    parts.add('\$$inPart/\$$outPart per 1M');
  }
  return parts.join(' · ');
}

IconData _modalityIcon(ModelModality modality) {
  switch (modality) {
    case ModelModality.image:
      return Icons.image;
    case ModelModality.video:
      return Icons.videocam;
    case ModelModality.audio:
      return Icons.mic_none;
  }
}

class _ModelTile extends ConsumerWidget {
  const _ModelTile({
    required this.model,
    required this.providerId,
    required this.selected,
  });

  final ModelInfo model;
  final String providerId;
  final bool selected;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = AppLocalizations.of(context);
    final scheme = Theme.of(context).colorScheme;
    final meta = _metaLine(model);
    final hasReasoning = model.supportsReasoning;
    final hasIcons = hasReasoning || model.modalities.isNotEmpty;

    return ListTile(
      shape: const RoundedRectangleBorder(),
      selected: selected,
      minTileHeight: 56,
      minVerticalPadding: 5,
      titleTextStyle: Theme.of(context).textTheme.titleMedium
          ?.copyWith(fontWeight: FontWeight.w600),
      selectedTileColor: Colors.transparent,
      selectedColor: scheme.onSecondaryContainer,
      contentPadding: const EdgeInsets.symmetric(horizontal: 14, vertical: 4),
      trailing: selected
          ? Icon(Icons.check_circle_rounded, color: scheme.primary, size: 22)
          : null,
      title: Text(model.name, maxLines: 3, overflow: TextOverflow.ellipsis),
      subtitle: model.id == model.name && meta.isEmpty && !hasIcons
          ? null
          : Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: <Widget>[
                if (model.id != model.name)
                  Text(
                    model.id,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: Theme.of(context).textTheme.bodySmall,
                  ),
                if (meta.isNotEmpty || hasIcons)
                  Padding(
                    padding: const EdgeInsets.only(top: 2),
                    child: Wrap(
                      spacing: 6,
                      runSpacing: 2,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: <Widget>[
                        if (meta.isNotEmpty)
                          Text(
                            meta,
                            style: Theme.of(context).textTheme.bodySmall
                                ?.copyWith(color: scheme.onSurfaceVariant),
                          ),
                        if (hasReasoning)
                          Tooltip(
                            message: l10n.reasoningMode,
                            child: const Icon(
                              Icons.psychology_outlined,
                              size: 16,
                            ),
                          ),
                        for (final modality in ModelModality.values)
                          if (model.modalities.contains(modality))
                            Icon(_modalityIcon(modality), size: 16),
                      ],
                    ),
                  ),
              ],
            ),
      onTap: () async {
        FocusScope.of(context).unfocus();
        await ref
            .read(settingsControllerProvider.notifier)
            .selectCatalogModel(providerId, model);
        if (!context.mounted) return;
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(l10n.modelSelected),
            duration: const Duration(seconds: 1),
          ),
        );
      },
    );
  }
}
