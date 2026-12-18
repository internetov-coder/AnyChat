import 'dart:async';

import 'package:riverpod_annotation/riverpod_annotation.dart';

import '../../../app_providers.dart';
import '../data/provider_adapter.dart';
import '../domain/custom_provider.dart';
import '../domain/model_info.dart';

part 'providers_state.g.dart';

@riverpod
Stream<List<CustomProvider>> customProviders(Ref ref) =>
    ref.watch(providerConfigRepositoryProvider).watchAll();

@riverpod
Future<bool> hasApiKey(Ref ref, String providerId) async {
  final keyStore = ref.watch(keyStoreProvider);
  final key = await keyStore
      .readKey(providerId)
      .timeout(const Duration(seconds: 5));
  return key != null && key.trim().isNotEmpty;
}

Duration? _manualCatalogRetry(int retryCount, Object error) => null;

@Riverpod(retry: _manualCatalogRetry)
Future<List<ModelInfo>> providerModels(Ref ref, String providerId) async {
  // Reuse recent catalogs for agent requests and project-pinned models.
  // Manual refresh and provider changes still invalidate this cache.
  final cache = ref.keepAlive();
  final expiry = Timer(const Duration(minutes: 2), cache.close);
  ref.onDispose(expiry.cancel);
  final repo = ref.watch(providerConfigRepositoryProvider);
  final keyStore = ref.watch(keyStoreProvider);
  final provider = await repo
      .getProvider(providerId)
      .timeout(const Duration(seconds: 5));
  if (provider == null) return const <ModelInfo>[];
  final key = await keyStore
      .readKey(providerId)
      .timeout(const Duration(seconds: 5));
  if (key == null || key.trim().isEmpty) return const <ModelInfo>[];
  return adapterFor(
    provider.format,
    usesApiKeyHeader: provider.usesApiKeyHeader,
    usesResponsesApi: provider.usesResponsesApi,
  ).fetchModels(
    apiKey: key.trim(),
    baseUrl: provider.baseUrl,
    userAgent: provider.userAgent,
  );
}
