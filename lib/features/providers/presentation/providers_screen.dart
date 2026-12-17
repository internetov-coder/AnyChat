import 'package:flutter/material.dart';

import '../../../core/widgets/expressive_loader.dart';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../app_providers.dart';
import '../../../core/errors/api_error.dart';
import '../../../core/errors/debug_log.dart';
import '../../../core/errors/error_localizer.dart';
import '../../../core/network/api_format.dart';
import '../../../core/storage/secure_storage.dart';
import '../../../core/theme/segmented_surface.dart';
import '../../../core/widgets/choice_sheet.dart';
import '../../../core/widgets/screen_notice.dart';
import '../../../l10n/app_localizations.dart';
import '../../settings/state/settings_controller.dart';
import '../data/provider_adapter.dart';
import '../domain/custom_provider.dart';
import '../state/providers_state.dart';

class ProvidersScreen extends ConsumerWidget {
  const ProvidersScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = AppLocalizations.of(context);
    final colors = Theme.of(context).colorScheme;
    final selectedId = ref
        .watch(settingsControllerProvider)
        .when(
          data: (value) => value.selectedProviderId,
          loading: () => '',
          error: (Object error, StackTrace stack) => '',
        );
    final providersAsync = ref.watch(customProvidersProvider);

    return Scaffold(
      appBar: AppBar(
        title: Text(l10n.providersTitle),
        actions: <Widget>[
          if (providersAsync.asData?.value.isNotEmpty != false)
            IconButton.filledTonal(
              tooltip: l10n.addProvider,
              icon: const Icon(Icons.add),
              onPressed: () => _showEditor(ref, context),
            ),
        ],
      ),
      body: providersAsync.when(
        loading: () => const Center(child: ExpressiveLoader()),
        error: (error, _) => Center(
          child: SingleChildScrollView(
            padding: const EdgeInsets.all(24),
            child: ScreenNotice(
              icon: Icons.cloud_off_outlined,
              message: l10n.errUnknown('$error'),
              isError: true,
              action: OutlinedButton.icon(
                onPressed: () => ref.invalidate(customProvidersProvider),
                icon: const Icon(Icons.refresh_rounded),
                label: Text(l10n.retry),
              ),
            ),
          ),
        ),
        data: (List<CustomProvider> providers) {
          if (providers.isEmpty) {
            return Center(
              child: SingleChildScrollView(
                padding: const EdgeInsets.all(24),
                child: ScreenNotice(
                  icon: Icons.dns_outlined,
                  message: l10n.noProvidersYet,
                  action: FilledButton.icon(
                    onPressed: () => _showEditor(ref, context),
                    icon: const Icon(Icons.add_rounded),
                    label: Text(l10n.addProvider),
                  ),
                ),
              ),
            );
          }
          return SafeArea(
            top: false,
            child: ListView.builder(
              padding: const EdgeInsets.fromLTRB(12, 8, 12, 16),
              itemCount: providers.length,
              itemBuilder: (BuildContext ctx, int index) {
                final provider = providers[index];
                final selected = provider.id == selectedId;
                final format = provider.usesResponsesApi
                    ? '${provider.format.displayName} · Responses API'
                    : provider.format.displayName;
                return SegmentedSurface(
                  first: index == 0,
                  last: index == providers.length - 1,
                  selected: selected,
                  child: ListTile(
                    shape: const RoundedRectangleBorder(),
                    selectedTileColor: Colors.transparent,
                    selectedColor: colors.onSecondaryContainer,
                    leading: Icon(
                      selected ? Icons.check_rounded : Icons.dns_outlined,
                      color: selected
                          ? colors.onSecondaryContainer
                          : colors.primary,
                    ),
                    title: Text(provider.name),
                    subtitle: Text(
                      '$format\n${provider.baseUrl}',
                      maxLines: 3,
                      overflow: TextOverflow.ellipsis,
                    ),
                    selected: selected,
                    onTap: () => ref
                        .read(settingsControllerProvider.notifier)
                        .selectProvider(provider.id),
                    trailing: PopupMenuButton<String>(
                      icon: const Icon(Icons.more_horiz_rounded),
                      onSelected: (String value) {
                        switch (value) {
                          case 'edit':
                            _showEditor(ref, context, existing: provider);
                          case 'check':
                            _checkProvider(ref, context, provider);
                          case 'delete':
                            _deleteProvider(ref, context, provider);
                        }
                      },
                      itemBuilder: (BuildContext menuContext) =>
                          <PopupMenuEntry<String>>[
                            PopupMenuItem<String>(
                              value: 'edit',
                              child: Text(l10n.editProvider),
                            ),
                            PopupMenuItem<String>(
                              value: 'check',
                              child: Text(l10n.checkKey),
                            ),
                            PopupMenuItem<String>(
                              value: 'delete',
                              child: Text(l10n.deleteProvider),
                            ),
                          ],
                    ),
                  ),
                );
              },
            ),
          );
        },
      ),
    );
  }

  void _snack(BuildContext context, String message) {
    if (!context.mounted) return;
    ScaffoldMessenger.of(context)
        .showSnackBar(SnackBar(content: Text(message)));
  }

  Future<void> _showEditor(
    WidgetRef ref,
    BuildContext context, {
    CustomProvider? existing,
  }) {
    return showDialog<void>(
      context: context,
      builder: (BuildContext dialogContext) =>
          _ProviderEditor(existing: existing),
    );
  }

  Future<void> _checkProvider(
    WidgetRef ref,
    BuildContext context,
    CustomProvider provider,
  ) async {
    final l10n = AppLocalizations.of(context);
    final key = await ref.read(keyStoreProvider).readKey(provider.id);
    final apiKey = (key ?? '').trim();
    if (apiKey.isEmpty) {
      if (!context.mounted) return;
      _snack(context, l10n.keyMissing);
      return;
    }

    final settings = await ref.read(settingsControllerProvider.future);
    String? model;
    if (settings.selectedProviderId == provider.id) {
      model = settings.selectedModelId;
    }
    Object? catalogError;
    if (model == null || model.trim().isEmpty) {
      try {
        final models =
            await adapterFor(
              provider.format,
              usesApiKeyHeader: provider.usesApiKeyHeader,
              usesResponsesApi: provider.usesResponsesApi,
            ).fetchModels(
              apiKey: apiKey,
              baseUrl: provider.baseUrl,
              userAgent: provider.userAgent,
            );
        model = models.isEmpty ? null : models.first.id;
      } catch (error) {
        catalogError = error;
        model = null;
      }
    }
    if (model == null || model.trim().isEmpty) {
      if (!context.mounted) return;
      if (catalogError is ApiError) {
        ref.read(debugLogProvider.notifier).add(catalogError);
        _snack(context, localizeApiError(l10n, catalogError));
      } else if (catalogError != null) {
        _snack(context, l10n.errUnknown('$catalogError'));
      } else {
        _snack(context, l10n.errNoModel);
      }
      return;
    }

    if (!context.mounted) return;
    final probe = ChatParams(
      apiKey: apiKey,
      baseUrl: provider.baseUrl,
      model: model,
      userAgent: provider.userAgent,
      turns: const <ChatTurn>[ChatTurn(role: 'user', content: 'ping')],
      maxTokens: provider.usesResponsesApi ? null : 32,
      timeout: const Duration(seconds: 60),
    );
    try {
      await for (final _ in adapterFor(
        provider.format,
        usesApiKeyHeader: provider.usesApiKeyHeader,
        usesResponsesApi: provider.usesResponsesApi,
      ).streamChat(probe)) {}
      if (!context.mounted) return;
      _snack(context, l10n.keyOk);
    } catch (e) {
      if (!context.mounted) return;
      if (e is ApiError) {
        ref.read(debugLogProvider.notifier).add(e);
        _snack(context, localizeApiError(l10n, e));
      } else {
        _snack(context, l10n.errUnknown('$e'));
      }
    }
  }

  Future<void> _deleteProvider(
    WidgetRef ref,
    BuildContext context,
    CustomProvider provider,
  ) async {
    final l10n = AppLocalizations.of(context);
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (BuildContext dialogContext) => AlertDialog(
        scrollable: true,
        title: Text(l10n.deleteProvider),
        content: Text(provider.name),
        actions: <Widget>[
          TextButton(
            onPressed: () => Navigator.of(dialogContext).pop(false),
            child: Text(l10n.cancel),
          ),
          FilledButton(
            onPressed: () => Navigator.of(dialogContext).pop(true),
            child: Text(l10n.delete),
          ),
        ],
      ),
    );
    if (confirmed != true || !context.mounted) return;
    final keys = ref.read(keyStoreProvider);
    final repo = ref.read(providerConfigRepositoryProvider);
    final settingsFuture = ref.read(settingsControllerProvider.future);
    final settingsController = ref.read(settingsControllerProvider.notifier);
    await keys.deleteKey(provider.id);
    await repo.deleteProvider(provider.id);
    if (context.mounted) {
      ref.invalidate(hasApiKeyProvider(provider.id));
      ref.invalidate(providerModelsProvider(provider.id));
    }
    final settings = await settingsFuture;
    if (settings.selectedProviderId == provider.id) {
      await settingsController.selectProvider('');
    }
  }
}

class _ProviderEditor extends ConsumerStatefulWidget {
  const _ProviderEditor({this.existing});

  final CustomProvider? existing;

  @override
  ConsumerState<_ProviderEditor> createState() => _ProviderEditorState();
}

class _ProviderEditorState extends ConsumerState<_ProviderEditor> {
  final GlobalKey<FormState> _formKey = GlobalKey<FormState>();
  late final TextEditingController _nameController;
  late final TextEditingController _urlController;
  late final TextEditingController _userAgentController;
  final TextEditingController _keyController = TextEditingController();
  ApiFormat _format = ApiFormat.openai;
  bool _hasKey = false;
  bool _saving = false;
  String? _keyMask;
  bool _usesApiKeyHeader = false;
  bool _usesResponsesApi = false;

  @override
  void initState() {
    super.initState();
    final existing = widget.existing;
    _nameController = TextEditingController(text: existing?.name ?? '');
    _urlController = TextEditingController(text: existing?.baseUrl ?? '');
    _userAgentController = TextEditingController(text: existing?.userAgent);
    if (existing != null) {
      _format = existing.format;
      _usesApiKeyHeader = existing.usesApiKeyHeader;
      _usesResponsesApi = existing.usesResponsesApi;
      _loadKeyState(existing.id);
    }
  }

  @override
  void dispose() {
    _nameController.dispose();
    _urlController.dispose();
    _userAgentController.dispose();
    _keyController.dispose();
    super.dispose();
  }

  Future<void> _loadKeyState(String providerId) async {
    final key = await ref.read(keyStoreProvider).readKey(providerId);
    if (!mounted) return;
    final trimmed = (key ?? '').trim();
    setState(() {
      _hasKey = trimmed.isNotEmpty;
      _keyMask = trimmed.isEmpty ? null : SecureKeyStore.maskKey(trimmed);
    });
  }

  String? _validateUrl(String? value) {
    final l10n = AppLocalizations.of(context);
    final raw = (value ?? '').trim();
    if (raw.isEmpty) return l10n.endpointLabel;
    final uri = Uri.tryParse(raw);
    if (uri == null ||
        !uri.hasScheme ||
        (uri.scheme != 'http' && uri.scheme != 'https') ||
        uri.host.isEmpty) {
      return l10n.endpointLabel;
    }
    return null;
  }

  Future<void> _save() async {
    if (_saving) return;
    final formState = _formKey.currentState;
    if (formState == null || !formState.validate()) return;
    final l10n = AppLocalizations.of(context);
    final existing = widget.existing;
    final name = _nameController.text.trim();
    final url = _urlController.text.trim();
    final key = _keyController.text.trim();
    final userAgent = _userAgentController.text.trim();
    final repo = ref.read(providerConfigRepositoryProvider);
    final keys = ref.read(keyStoreProvider);
    final settingsController = ref.read(settingsControllerProvider.notifier);
    setState(() => _saving = true);
    var closed = false;
    try {
      if (existing == null) {
        final created = await repo.create(
          name: name,
          baseUrl: url,
          format: _format,
          usesApiKeyHeader: _format == ApiFormat.openai && _usesApiKeyHeader,
          usesResponsesApi: _format == ApiFormat.openai && _usesResponsesApi,
          userAgent: userAgent,
        );
        if (key.isNotEmpty) {
          await keys.writeKey(created.id, key);
        }
        if (mounted) {
          ref.invalidate(hasApiKeyProvider(created.id));
          ref.invalidate(providerModelsProvider(created.id));
        }
        await settingsController.selectProvider(created.id);
      } else {
        await repo.updateProvider(
          existing.id,
          name: name,
          baseUrl: url,
          format: _format,
          usesApiKeyHeader: _format == ApiFormat.openai && _usesApiKeyHeader,
          usesResponsesApi: _format == ApiFormat.openai && _usesResponsesApi,
          userAgent: userAgent,
        );
        if (key.isNotEmpty) {
          await keys.writeKey(existing.id, key);
          if (mounted) ref.invalidate(hasApiKeyProvider(existing.id));
        }
        if (mounted) ref.invalidate(providerModelsProvider(existing.id));
      }
      if (!mounted) return;
      closed = true;
      Navigator.of(context).pop();
    } on Exception {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(l10n.agentOperationFailed)));
      }
    } finally {
      if (mounted && !closed) setState(() => _saving = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final isEdit = widget.existing != null;
    final mask = _keyMask;

    return AlertDialog(
      scrollable: true,
      title: Text(isEdit ? l10n.editProvider : l10n.addProvider),
      content: SizedBox(
        width: double.maxFinite,
        child: Form(
          key: _formKey,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              TextFormField(
                controller: _nameController,
                decoration: InputDecoration(
                  labelText: l10n.providerNameLabel,
                  isDense: true,
                ),
                validator: (String? value) =>
                    (value == null || value.trim().isEmpty)
                    ? l10n.providerNameLabel
                    : null,
              ),
              const SizedBox(height: 12),
              TextFormField(
                controller: _urlController,
                keyboardType: TextInputType.url,
                decoration: InputDecoration(
                  labelText: l10n.endpointLabel,
                  hintText: 'https://api.example.com/v1',
                  isDense: true,
                ),
                validator: _validateUrl,
              ),
              const SizedBox(height: 12),
              TextFormField(
                controller: _keyController,
                obscureText: true,
                enableSuggestions: false,
                autocorrect: false,
                decoration: InputDecoration(
                  labelText: l10n.apiKeyLabel,
                  prefixIcon: const Icon(Icons.key_outlined),
                  hintText: 'sk-...',
                  isDense: true,
                  helperText: (isEdit && _hasKey && mask != null)
                      ? l10n.keySavedMasked(mask)
                      : null,
                ),
              ),
              const SizedBox(height: 12),
              ListTile(
                contentPadding: const EdgeInsets.symmetric(horizontal: 8),
                leading: const Icon(Icons.api_rounded),
                title: Text(l10n.formatLabel),
                subtitle: Text(_format.displayName),
                trailing: const Icon(Icons.keyboard_arrow_down_rounded),
                onTap: () async {
                  final format = await showChoiceSheet<ApiFormat>(
                    context,
                    title: l10n.formatLabel,
                    selected: _format,
                    options: {
                      for (final value in ApiFormat.values)
                        value: value.displayName,
                    },
                  );
                  if (mounted && format != null) {
                    setState(() => _format = format);
                  }
                },
              ),
              const SizedBox(height: 12),
              if (_format == ApiFormat.openai)
                SwitchListTile(
                  contentPadding: const EdgeInsets.symmetric(horizontal: 8),
                  title: Text(l10n.useApiKeyHeader),
                  value: _usesApiKeyHeader,
                  onChanged: (value) =>
                      setState(() => _usesApiKeyHeader = value),
                ),
              if (_format == ApiFormat.openai)
                SwitchListTile(
                  contentPadding: const EdgeInsets.symmetric(horizontal: 8),
                  title: Text(l10n.useResponsesApi),
                  subtitle: const Text('/v1/responses'),
                  value: _usesResponsesApi,
                  onChanged: (value) =>
                      setState(() => _usesResponsesApi = value),
                ),
              const SizedBox(height: 8),
              TextFormField(
                controller: _userAgentController,
                autocorrect: false,
                decoration: InputDecoration(
                  labelText: l10n.userAgentLabel,
                  helperText: l10n.userAgentHint,
                ),
                validator: (value) =>
                    (value ?? '').codeUnits.any(
                      (unit) => unit < 32 || unit > 126,
                    )
                    ? l10n.userAgentInvalid
                    : null,
              ),
            ],
          ),
        ),
      ),
      actions: <Widget>[
        TextButton(
          onPressed: () => Navigator.of(context).pop(),
          child: Text(l10n.cancel),
        ),
        FilledButton(onPressed: _saving ? null : _save, child: Text(l10n.save)),
      ],
    );
  }
}
