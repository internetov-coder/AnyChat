import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../../../app_providers.dart';
import '../data/agent_platform.dart';
import '../data/web_search.dart';
import '../domain/agent_models.dart';

const agentSearchKey = 'anychat_brave_search';
const _exaKey = 'anychat_exa_search';
const _searchProviderKey = 'agent_search_provider';
final agentPlatformProvider = Provider((ref) => const AgentPlatform());
final webSearchProvider = Provider((ref) => const WebSearch());

final agentWorkspaceProvider = FutureProvider<Workspace?>(
  (ref) => ref.watch(agentPlatformProvider).workspace(),
);
final agentDistroProvider = FutureProvider<AgentDistro>(
  (ref) async => AgentDistro.alpine,
);

final agentEnvironmentInfoProvider =
    FutureProvider<({bool installed, int? sizeBytes})>((ref) async {
      final platform = ref.watch(agentPlatformProvider);
      final distro = await ref.watch(agentDistroProvider.future);
      return platform.environmentInfo(distro);
    });

const _linuxApprovalKey = 'agent_skip_linux_check_approval';

final skipLinuxCommandApprovalProvider = FutureProvider<bool>((ref) async {
  final prefs = await SharedPreferences.getInstance();
  return prefs.getBool(_linuxApprovalKey) ?? false;
});

Future<void> saveSkipLinuxCommandApproval(bool value) async {
  final prefs = await SharedPreferences.getInstance();
  await prefs.setBool(_linuxApprovalKey, value);
}

String searchKeyFor(SearchProvider provider) => switch (provider) {
  SearchProvider.brave => agentSearchKey,
  SearchProvider.exa => _exaKey,
};

final agentSearchProvider = FutureProvider<SearchProvider>((ref) async {
  final raw = (await SharedPreferences.getInstance()).getString(
    _searchProviderKey,
  );
  return SearchProvider.values.asNameMap()[raw] ?? SearchProvider.brave;
});

Future<void> saveSearchProvider(SearchProvider provider) async {
  await (await SharedPreferences.getInstance()).setString(
    _searchProviderKey,
    provider.name,
  );
}

final agentSearchConfiguredProvider = FutureProvider<bool>((ref) async {
  final keys = ref.watch(keyStoreProvider);
  final provider = await ref.watch(agentSearchProvider.future);
  final key = await keys.readKey(searchKeyFor(provider));
  return key?.trim().isNotEmpty ?? false;
});
