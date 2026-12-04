import 'dart:convert';

import 'package:dio/dio.dart';
import 'package:flutter/services.dart';

import '../../../core/storage/secure_storage.dart';
import '../domain/agent_models.dart';
import '../domain/agent_protocol.dart';
import '../domain/agent_result.dart';
import '../state/agent_state.dart';
import 'agent_platform.dart';
import 'web_search.dart';

class AgentTools {
  const AgentTools({
    required this.platform,
    required this.search,
    required this.keys,
    required this.workspace,
    required this.distro,
    required this.approve,
  });

  final AgentPlatform platform;
  final WebSearch search;
  final SecureKeyStore keys;
  final Workspace? workspace;
  final AgentDistro distro;
  final ApproveAgentCall approve;

  Future<AgentResult> run(AgentCall call, CancelToken token) async {
    if (token.isCancelled) return AgentResult(call, AgentOutcome.declined);
    try {
      return switch (call.tool) {
        AgentTool.webSearch => await _search(call, token),
        AgentTool.installPackage => await _install(call, token),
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
    final key = (await keys.readKey(agentSearchKey))?.trim();
    if (key == null || key.isEmpty) {
      return AgentResult(actual, AgentOutcome.needsSearchKey);
    }
    return AgentResult(
      actual,
      AgentOutcome.success,
      hits: await search.search(query, key, cancelToken: token),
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
      final probe = await platform.environment('probe');
      if (!probe.ok || token.isCancelled) {
        return AgentResult(call, AgentOutcome.needsEnvironment);
      }
      final status = await platform.environment('status', distro: distro);
      if (!status.ok || token.isCancelled) {
        return AgentResult(call, AgentOutcome.needsEnvironment);
      }
      final result = await platform.environment(
        'package',
        distro: distro,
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
        error.code.startsWith('termux_') || error.code == 'probe_required'
            ? AgentOutcome.needsEnvironment
            : AgentOutcome.failed,
      );
    }
  }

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
