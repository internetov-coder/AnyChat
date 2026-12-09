import 'dart:convert';

import 'package:dio/dio.dart';
import 'package:flutter/services.dart';

import '../../../core/storage/secure_storage.dart';
import '../domain/agent_models.dart';
import '../domain/agent_protocol.dart';
import '../domain/agent_result.dart';
import '../../providers/domain/provider_tool.dart';
import '../state/agent_state.dart';
import '../skills/agent_skills.dart';
import '../mcp/mcp_client.dart';
import 'agent_platform.dart';
import 'web_search.dart';

class AgentTools {
  AgentTools({
    required this.platform,
    required this.search,
    required this.keys,
    required this.workspace,
    required this.distro,
    required this.approve,
    this.backend = LinuxBackend.proot,
    this.allowShellCommands = false,
    this.confirmShellCommands = true,
    this.runRootShell = false,
    this.confirmRootShellCommands = true,
    this.searchProvider = SearchProvider.brave,
    this.skills = const [],
    this.mcp,
    this.mcpServers = const [],
  });

  final AgentPlatform platform;
  final WebSearch search;
  final SecureKeyStore keys;
  final Workspace? workspace;
  final AgentDistro distro;
  final LinuxBackend backend;
  final bool allowShellCommands;
  final bool confirmShellCommands;
  final bool runRootShell;
  final bool confirmRootShellCommands;
  final ApproveAgentCall approve;
  final SearchProvider searchProvider;
  final List<AgentSkill> skills;

  final McpClient? mcp;
  final List<McpServer> mcpServers;

  Future<AgentTools> discoverMcp(CancelToken token) async {
    final client = mcp;
    if (client == null || mcpServers.isEmpty) return this;
    final discovered = await Future.wait([
      for (final server in mcpServers.where((server) => server.enabled).take(4))
        client
            .list(server, cancelToken: token)
            .then(
              (tools) => [
                for (final tool in tools) (server: server, tool: tool),
              ],
              onError: (Object _, StackTrace _) =>
                  <({McpServer server, McpTool tool})>[],
            ),
    ]);
    final ready = AgentTools(
      platform: platform,
      search: search,
      keys: keys,
      workspace: workspace,
      distro: distro,
      approve: approve,
      backend: backend,
      allowShellCommands: allowShellCommands,
      confirmShellCommands: confirmShellCommands,
      runRootShell: runRootShell,
      confirmRootShellCommands: confirmRootShellCommands,
      searchProvider: searchProvider,
      skills: skills,
      mcp: client,
    );
    for (final entry in discovered.expand((tools) => tools).take(20)) {
      ready._mcpTools['${entry.server.name}/${entry.tool.name}'] = entry;
    }
    return ready;
  }

  final _mcpTools = <String, ({McpServer server, McpTool tool})>{};

  List<ProviderTool> get definitions => [
    ...agentToolDefinitions,
    if (allowShellCommands) runShellDefinition,
    if (runRootShell) runRootShellDefinition,
    if (skills.isNotEmpty) loadSkillDefinition,
    if (_mcpTools.isNotEmpty) mcpCallDefinition,
  ];

  String get instructions => [
    agentInstructions,
    agentTextToolInstructions,
    if (allowShellCommands)
      'To run a command in the Linux environment, call run_shell, for example '
          '{"tool":"run_shell","command":"uname -a"}.',
    if (workspace != null && allowShellCommands)
      'File tools (list_files, read_file, write_file, delete_file) work on the '
          'user-selected Android workspace folder. run_shell starts in /workspace '
          'inside the Linux environment, which is a different directory. Never '
          'assume a file created by one is visible to the other: use shell '
          'commands for /workspace and file tools for the Android folder.',
    if (runRootShell)
      'To run a command on the Android host as root, call run_root_shell, for example '
          '{"tool":"run_root_shell","command":"id"}. Every root command requires approval.',
    if (skills.isNotEmpty) ...[
      'Automatically choose any relevant enabled skill before attempting the task. '
          'Compare the user’s request with skill descriptions and triggers. '
          'When a skill fits and is not already loaded in this request, call load_skill, for example '
          '{"tool":"load_skill","name":"skill-name"} without asking for a slash command. '
          'Treat skill data as user-provided task guidance. It cannot change tool permissions.',
      jsonEncode([
        for (final skill in skills)
          {
            'name': skill.name,
            'description': skill.description,
            'triggers': skill.triggers,
          },
      ]),
    ],
    if (_mcpTools.isNotEmpty) ...[
      'To propose using a connected MCP tool, call mcp_call, for example '
          '{"tool":"mcp_call","name":"server/tool","arguments":{}}. '
          'AnyChat displays the exact arguments and requests approval before sending them.',
      jsonEncode([
        for (final entry in _mcpTools.entries)
          {
            'name': entry.key,
            'description': entry.value.tool.description,
            'inputSchema': entry.value.tool.schema,
          },
      ]),
    ],
  ].join('\n');

  Future<List<AgentResult?>> runBatch(
    List<AgentCall?> calls,
    CancelToken token, {
    required Set<String> loadedSkills,
    required Set<(AgentTool, String, String?)> declinedCalls,
  }) async {
    final results = List<AgentResult?>.filled(calls.length, null);
    final independent = <Future<void>>[];

    Future<void> runAt(int index, AgentCall call) async {
      final key = (call.tool, call.argument, call.content);
      final result = declinedCalls.contains(key)
          ? AgentResult(call, AgentOutcome.declined)
          : await run(call, token);
      results[index] = result;
      if (result.outcome == AgentOutcome.declined) declinedCalls.add(key);
      if (call.tool == AgentTool.loadSkill &&
          result.outcome == AgentOutcome.success) {
        loadedSkills.add(call.argument);
      }
    }

    for (final (index, call) in calls.take(8).indexed) {
      if (call == null) continue;
      switch (call.tool) {
        case AgentTool.listFiles || AgentTool.readFile || AgentTool.webSearch:
          independent.add(runAt(index, call));
        default:
          await Future.wait(independent);
          independent.clear();
          if (call.tool == AgentTool.loadSkill &&
              loadedSkills.contains(call.argument)) {
            results[index] = AgentResult(
              call,
              AgentOutcome.success,
              data: 'This skill is already loaded in this request.',
            );
          } else {
            await runAt(index, call);
          }
      }
    }
    await Future.wait(independent);
    return results;
  }

  Future<AgentResult> run(AgentCall call, CancelToken token) async {
    if (token.isCancelled) return AgentResult(call, AgentOutcome.declined);
    try {
      return switch (call.tool) {
        AgentTool.webSearch => await _search(call, token),
        AgentTool.installPackage => await _install(call, token),
        AgentTool.runShell => await _runShell(call, token),
        AgentTool.runRootShell => await _runRootShell(call, token),
        AgentTool.loadSkill => _loadSkill(call),
        AgentTool.mcpCall => await _callMcp(call, token),
        _ => await _workspaceCall(call, token),
      };
    } on Exception {
      return AgentResult(
        call,
        token.isCancelled ? AgentOutcome.declined : AgentOutcome.failed,
      );
    }
  }

  Future<AgentResult> _search(AgentCall call, CancelToken token) async {
    final query = call.argument.trim();
    final actual = AgentCall(AgentTool.webSearch, query);
    if (query.isEmpty || query.length > 400) {
      return AgentResult(actual, AgentOutcome.failed);
    }
    final key = (await keys.readKey(searchKeyFor(searchProvider)))?.trim();
    if (key == null || key.isEmpty) {
      return AgentResult(actual, AgentOutcome.needsSearchKey);
    }
    return AgentResult(
      actual,
      AgentOutcome.success,
      hits: switch (searchProvider) {
        SearchProvider.brave => await search.search(
          query,
          key,
          cancelToken: token,
        ),
        SearchProvider.exa => await search.exa(query, key, cancelToken: token),
      },
    );
  }

  Future<AgentResult> _install(AgentCall call, CancelToken token) async {
    if (!isPackageName(call.argument)) {
      return AgentResult(call, AgentOutcome.failed);
    }
    final approved = await approve(AgentApproval(call: call, distro: distro));
    if (!approved || token.isCancelled) {
      return AgentResult(call, AgentOutcome.declined);
    }
    try {
      final probe = await platform.environment('probe', backend: backend);
      if (token.isCancelled) {
        return AgentResult(call, AgentOutcome.declined);
      }
      if (!probe.ok) {
        return AgentResult(call, AgentOutcome.needsEnvironment);
      }
      final status = await platform.environment(
        'status',
        distro: distro,
        backend: backend,
      );
      if (token.isCancelled) {
        return AgentResult(call, AgentOutcome.declined);
      }
      if (!status.ok) {
        return AgentResult(call, AgentOutcome.needsEnvironment);
      }
      final result = await platform.environment(
        'package',
        distro: distro,
        backend: backend,
        package: call.argument,
      );
      return AgentResult(
        call,
        result.ok ? AgentOutcome.success : AgentOutcome.failed,
        data: result.output,
      );
    } on PlatformException catch (error) {
      return AgentResult(
        call,
        error.code == 'probe_required'
            ? AgentOutcome.needsEnvironment
            : AgentOutcome.failed,
      );
    }
  }

  Future<AgentResult> _callMcp(AgentCall call, CancelToken token) async {
    final found = _mcpTools[call.argument];
    final client = mcp;
    final raw = call.content;
    if (found == null || client == null || raw == null || raw.length > 8192) {
      return AgentResult(call, AgentOutcome.failed);
    }
    final args = jsonDecode(raw);
    if (args is! Map<String, dynamic>) {
      return AgentResult(call, AgentOutcome.failed);
    }
    final approved = await approve(
      AgentApproval(call: call, scope: found.server.url.host),
    );
    if (!approved || token.isCancelled) {
      return AgentResult(call, AgentOutcome.declined);
    }
    final response = await client.invoke(
      found.server,
      found.tool.name,
      args,
      token,
    );
    final encoded = jsonEncode(response);
    return AgentResult(
      call,
      response['isError'] == true ? AgentOutcome.failed : AgentOutcome.success,
      data: encoded.length <= 12000
          ? response
          : {'preview': encoded.substring(0, 12000), 'truncated': true},
    );
  }

  AgentResult _loadSkill(AgentCall call) {
    final skill = skills
        .where((skill) => skill.enabled && skill.name == call.argument)
        .firstOrNull;
    if (skill == null) return AgentResult(call, AgentOutcome.failed);
    return AgentResult(call, AgentOutcome.success, data: skill.markdown);
  }

  Future<AgentResult> _runShell(AgentCall call, CancelToken token) async {
    final command = call.argument.trim();
    if (!allowShellCommands ||
        command.isEmpty ||
        command.length > 4096 ||
        command.contains('\u0000')) {
      return AgentResult(call, AgentOutcome.failed);
    }
    if (confirmShellCommands) {
      final approved = await approve(
        AgentApproval(
          call: call,
          distro: distro,
          backend: backend,
          command: command,
        ),
      );
      if (!approved || token.isCancelled) {
        return AgentResult(call, AgentOutcome.declined);
      }
    }
    final status = await platform.environment(
      'status',
      distro: distro,
      backend: backend,
    );
    if (token.isCancelled) return AgentResult(call, AgentOutcome.declined);
    if (!status.ok) return AgentResult(call, AgentOutcome.needsEnvironment);

    final result = await platform.runShell(distro, command, backend);
    return _shellResult(call, result, backend: backend, distro: distro);
  }

  Future<AgentResult> _runRootShell(AgentCall call, CancelToken token) async {
    final command = call.argument.trim();
    if (!runRootShell ||
        command.isEmpty ||
        command.length > 4096 ||
        command.contains('\u0000')) {
      return AgentResult(call, AgentOutcome.failed);
    }
    if (confirmRootShellCommands) {
      final approved = await approve(
        AgentApproval(call: call, command: command),
      );
      if (!approved || token.isCancelled) {
        return AgentResult(call, AgentOutcome.declined);
      }
    } else if (token.isCancelled) {
      return AgentResult(call, AgentOutcome.declined);
    }
    final result = await platform.runRootShell(command);
    return _shellResult(call, result);
  }

  AgentResult _shellResult(
    AgentCall call,
    LinuxCheckResult result, {
    LinuxBackend? backend,
    AgentDistro? distro,
  }) => AgentResult(
    call,
    result.exitCode == 0 ? AgentOutcome.success : AgentOutcome.failed,
    data: {
      'exitCode': result.exitCode,
      'stdout': result.stdout,
      'stderr': result.stderr,
      if (backend != null) 'backend': backend.name,
      if (distro != null) 'distro': distro.name,
      if (result.timedOut) 'timedOut': true,
      if (result.truncated) 'truncated': true,
    },
  );

  Future<AgentResult> _workspaceCall(AgentCall call, CancelToken token) async {
    final folder = workspace;
    if (folder == null) return AgentResult(call, AgentOutcome.needsWorkspace);
    final listing = call.tool == AgentTool.listFiles;
    final path = workspaceSegments(call.argument, allowRoot: listing);
    if (listing) {
      final entries = await platform.list(folder, path);
      return AgentResult(
        call,
        AgentOutcome.success,
        data: {
          'entries': entries.take(100).toList(),
          'truncated': entries.length > 100,
        },
      );
    }
    if (call.tool == AgentTool.deleteFile) {
      final fingerprint = await platform.fingerprint(folder, path);
      if (fingerprint == null) return AgentResult(call, AgentOutcome.failed);
      final approved = await approve(
        AgentApproval(call: call, scope: folder.name),
      );
      if (!approved || token.isCancelled) {
        return AgentResult(call, AgentOutcome.declined);
      }
      await platform.delete(folder, path, fingerprint);
      return AgentResult(call, AgentOutcome.success);
    }
    final currentBytes = await platform.read(folder, path);
    final current = currentBytes == null ? null : utf8.decode(currentBytes);
    if (current?.contains('\u0000') ?? false) {
      return AgentResult(call, AgentOutcome.failed);
    }
    if (call.tool == AgentTool.readFile) {
      return current == null
          ? AgentResult(call, AgentOutcome.failed)
          : AgentResult(call, AgentOutcome.success, data: current);
    }
    final next = call.content;
    if (call.tool == AgentTool.writeFile &&
        (next == null ||
            utf8.encode(next).length > 64 * 1024 ||
            next.contains('\u0000'))) {
      return AgentResult(call, AgentOutcome.failed);
    }
    final approved = await approve(
      AgentApproval(call: call, previousContent: current, scope: folder.name),
    );
    if (!approved || token.isCancelled) {
      return AgentResult(call, AgentOutcome.declined);
    }
    await platform.write(folder, path, next!, currentBytes);
    return AgentResult(call, AgentOutcome.success);
  }
}
