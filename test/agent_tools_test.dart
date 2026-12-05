import 'dart:convert';
import 'dart:typed_data';

import 'package:anychat/core/storage/secure_storage.dart';
import 'package:anychat/features/agent/data/agent_platform.dart';
import 'package:anychat/features/agent/data/agent_tools.dart';
import 'package:anychat/features/agent/data/web_search.dart';
import 'package:anychat/features/agent/domain/agent_models.dart';
import 'package:anychat/features/agent/domain/agent_protocol.dart';
import 'package:anychat/features/agent/domain/agent_result.dart';
import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';

const _folder = (id: 'tree', name: 'Project');

class _Platform extends AgentPlatform {
  final files = <String, String>{};
  final actions = <String>[];

  @override
  Future<Uint8List?> read(Workspace workspace, List<String> path) async {
    expect(workspace, _folder);
    final source = files[path.join('/')];
    return source == null ? null : utf8.encode(source);
  }

  @override
  Future<void> write(
    Workspace workspace,
    List<String> path,
    String content,
    Uint8List? expected,
  ) async {
    expect(workspace, _folder);
    final file = path.join('/');
    expect(expected == null ? null : utf8.decode(expected), files[file]);
    actions.add('write');
    files[file] = content;
  }

  @override
  Future<String?> fingerprint(Workspace workspace, List<String> path) async =>
      files[path.join('/')];

  @override
  Future<void> delete(
    Workspace workspace,
    List<String> path,
    String expected,
  ) async {
    expect(workspace, _folder);
    expect(files[path.join('/')], expected);
    actions.add('delete');
    files.remove(path.join('/'));
  }

  @override
  Future<List<String>?> describeLinuxCheck(
    AgentDistro distro,
    String name,
  ) async => linuxChecks.contains(name) ? ['/bin/mock', name] : null;

  @override
  Future<LinuxCheckResult> runLinuxCheck(
    AgentDistro distro,
    String command,
  ) async {
    actions.add(command);
    return (
      exitCode: 0,
      stdout: 'OS: Alpine Linux',
      stderr: '',
      timedOut: false,
      truncated: false,
    );
  }

  @override
  Future<EnvironmentResult> environment(
    String action, {
    AgentDistro? distro,
    String? package,
  }) async {
    actions.add([action, ?distro?.name, ?package].join(':'));
    return (ok: true, output: '');
  }
}

class _Search extends WebSearch {
  @override
  Future<List<SearchHit>> search(
    String query,
    String apiKey, {
    CancelToken? cancelToken,
  }) async {
    expect(query, 'Flutter documentation');
    expect(apiKey, 'search-test-key');
    return [
      SearchHit(
        title: 'Flutter docs',
        url: Uri.parse('https://docs.flutter.dev'),
      ),
    ];
  }
}

class _Keys extends Fake implements SecureKeyStore {
  @override
  Future<String?> readKey(String providerId) async => 'search-test-key';
}

void main() {
  test('only a complete supported tool envelope is executed', () {
    expect(
      parseAgentCall('Example: {"tool":"delete_file","path":"note"}'),
      isNull,
    );
    expect(parseAgentCall('{"tool":"execute","command":"anything"}'), isNull);
    final write = parseAgentCall(
      '{"tool":"write_file","path":"docs/note.md","content":"Hi"}',
    )!;
    expect(write.tool, AgentTool.writeFile);
    expect(write.content, 'Hi');
    for (final path in [
      '../outside',
      '/absolute',
      'a/../../outside',
      'x//y',
      'a\\b',
    ]) {
      expect(
        () => workspaceSegments(path),
        throwsFormatException,
        reason: path,
      );
    }
    expect(isPackageName('--option'), isFalse);
    expect(isPackageName('jq; other'), isFalse);
  });

  test('search records the actual query and sources, then writes and installs with approval', () async {
    final platform = _Platform();
    final approvals = <AgentApproval>[];
    final tools = AgentTools(
      platform: platform,
      search: _Search(),
      keys: _Keys(),
      workspace: _folder,
      distro: AgentDistro.debian,
      approve: (approval) async {
        approvals.add(approval);
        return approval.call.tool != AgentTool.deleteFile;
      },
    );
    final token = CancelToken();
    final search = await tools.run(
      const AgentCall(AgentTool.webSearch, ' Flutter documentation '),
      token,
    );
    final saved = AgentResult.decode(search.stored)!;
    expect(saved.call.argument, 'Flutter documentation');
    expect(saved.hits.single.url.host, 'docs.flutter.dev');

    final create = await tools.run(
      const AgentCall(AgentTool.writeFile, 'docs.md', content: 'Initial'),
      token,
    );
    final edit = await tools.run(
      const AgentCall(AgentTool.writeFile, 'docs.md', content: 'Updated'),
      token,
    );
    final remove = await tools.run(
      const AgentCall(AgentTool.deleteFile, 'docs.md'),
      token,
    );
    final install = await tools.run(
      const AgentCall(AgentTool.installPackage, 'jq'),
      token,
    );
    expect(create.outcome, AgentOutcome.success);
    expect(edit.outcome, AgentOutcome.success);
    expect(remove.outcome, AgentOutcome.declined);
    expect(install.outcome, AgentOutcome.success);
    expect(approvals[1].previousContent, 'Initial');
    expect(approvals.last.distro, AgentDistro.debian);
    expect(platform.files['docs.md'], 'Updated');
    expect(platform.actions, [
      'write',
      'write',
      'probe',
      'status:debian',
      'package:debian:jq',
    ]);
  });

  test(
    'Linux checks require explicit approval of the native command',
    () async {
      final platform = _Platform();
      final approvals = <AgentApproval>[];
      var accept = false;
      final tools = AgentTools(
        platform: platform,
        search: _Search(),
        keys: _Keys(),
        workspace: _folder,
        distro: AgentDistro.alpine,
        approve: (request) async {
          approvals.add(request);
          return accept;
        },
      );
      final token = CancelToken();
      for (final command in linuxChecks) {
        final result = await tools.run(
          AgentCall(AgentTool.runShell, command),
          token,
        );
        expect(result.outcome, AgentOutcome.declined);
        expect(approvals.last.command, ['/bin/mock', command]);
      }
      expect(platform.actions, isEmpty);

      accept = true;
      final fetch = await tools.run(
        const AgentCall(AgentTool.runShell, 'fastfetch'),
        token,
      );
      expect(fetch.outcome, AgentOutcome.success);
      expect(AgentResult.decode(fetch.stored)?.data, {
        'exitCode': 0,
        'stdout': 'OS: Alpine Linux',
        'stderr': '',
      });
      final invalid = await tools.run(
        const AgentCall(AgentTool.runShell, 'fastfetch --help'),
        token,
      );
      expect(invalid.outcome, AgentOutcome.failed);
      expect(approvals, hasLength(linuxChecks.length + 1));
      expect(platform.actions, ['status:alpine', 'fastfetch']);
    },
  );

  test(
    'a cancelled Linux request cannot launch after the dialog closes',
    () async {
      final platform = _Platform();
      final token = CancelToken();
      final tools = AgentTools(
        platform: platform,
        search: _Search(),
        keys: _Keys(),
        workspace: _folder,
        distro: AgentDistro.alpine,
        approve: (_) async {
          token.cancel();
          return true;
        },
      );
      final result = await tools.run(
        const AgentCall(AgentTool.runShell, 'uptime'),
        token,
      );
      expect(result.outcome, AgentOutcome.declined);
      expect(platform.actions, isEmpty);
    },
  );

  test('cancellation after confirmation leaves the file intact', () async {
    final platform = _Platform()..files['notes.txt'] = 'Original';
    final token = CancelToken();
    final tools = AgentTools(
      platform: platform,
      search: _Search(),
      keys: _Keys(),
      workspace: _folder,
      distro: AgentDistro.alpine,
      approve: (_) async {
        token.cancel();
        return true;
      },
    );
    final result = await tools.run(
      const AgentCall(AgentTool.deleteFile, 'notes.txt'),
      token,
    );
    expect(result.outcome, AgentOutcome.declined);
    expect(platform.files['notes.txt'], 'Original');
    expect(platform.actions, isEmpty);
  });
}
