import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../../../app_providers.dart';
import '../data/agent_platform.dart';
import '../data/web_search.dart';
import '../domain/agent_models.dart';

const agentSearchKey = 'anychat_brave_search';
const _distroKey = 'agent_distribution';

final agentPlatformProvider = Provider((ref) => const AgentPlatform());
final webSearchProvider = Provider((ref) => const WebSearch());

final agentWorkspaceProvider = FutureProvider<Workspace?>(
  (ref) => ref.watch(agentPlatformProvider).workspace(),
);
final agentDistroProvider = FutureProvider<AgentDistro>((ref) async {
  final raw = (await SharedPreferences.getInstance()).getString(_distroKey);
  return raw == AgentDistro.debian.name
      ? AgentDistro.debian
      : AgentDistro.alpine;
});

Future<void> saveAgentDistro(AgentDistro distro) async {
  await (await SharedPreferences.getInstance()).setString(
    _distroKey,
    distro.name,
  );
}

final agentSearchConfiguredProvider = FutureProvider<bool>((ref) async {
  final key = await ref.watch(keyStoreProvider).readKey(agentSearchKey);
  return key?.trim().isNotEmpty ?? false;
});
