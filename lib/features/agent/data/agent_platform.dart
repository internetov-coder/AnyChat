import 'dart:convert';

import 'package:flutter/services.dart';

import '../domain/agent_models.dart';

typedef Workspace = ({String id, String name});
typedef EnvironmentResult = ({bool ok, String output});
typedef LinuxCheckResult = ({
  int exitCode,
  String stdout,
  String stderr,
  bool timedOut,
  bool truncated,
});

class AgentPlatform {
  const AgentPlatform();

  static const _workspace = MethodChannel('anychat/workspace');
  static const _environment = MethodChannel('anychat/environment');

  Future<Workspace?> workspace({bool choose = false}) async {
    final data = await _workspace.invokeMapMethod<String, String>(
      choose ? 'choose' : 'current',
    );
    if (data case {'id': final String id, 'name': final String name}) {
      return (id: id, name: name);
    }
    return null;
  }

  Future<List<Object?>> list(Workspace workspace, List<String> path) async =>
      await _workspace.invokeListMethod<Object?>('list', {
        'tree': workspace.id,
        'path': path,
      }) ??
      const [];

  Future<Uint8List?> read(Workspace workspace, List<String> path) => _workspace
      .invokeMethod<Uint8List>('read', {'tree': workspace.id, 'path': path});

  Future<void> write(
    Workspace workspace,
    List<String> path,
    String content,
    Uint8List? expected,
  ) => _workspace.invokeMethod<void>('write', {
    'tree': workspace.id,
    'path': path,
    'bytes': utf8.encode(content),
    'expected': expected,
  });

  Future<String?> fingerprint(Workspace workspace, List<String> path) =>
      _workspace.invokeMethod<String>('fingerprint', {
        'tree': workspace.id,
        'path': path,
      });

  Future<void> delete(
    Workspace workspace,
    List<String> path,
    String expected,
  ) => _workspace.invokeMethod<void>('delete', {
    'tree': workspace.id,
    'path': path,
    'expected': expected,
  });

  Future<EnvironmentResult> environment(
    String action, {
    AgentDistro? distro,
    LinuxBackend? backend,
    String? package,
  }) async {
    final value = await _environment.invokeMapMethod<String, Object?>(action, {
      'distro': distro?.name,
      'backend': backend?.name,
      'package': package,
    });
    return (
      ok: value?['ok'] == true,
      output: value?['output'] as String? ?? '',
    );
  }

  Future<({bool installed, int? sizeBytes})> environmentInfo(
    AgentDistro distro,
  ) async {
    final data = await _environment.invokeMapMethod<String, Object?>('info', {
      'distro': distro.name,
    });
    return (
      installed: data?['ok'] == true,
      sizeBytes: data?['sizeBytes'] as int?,
    );
  }

  Future<LinuxCheckResult> runShell(
    AgentDistro distro,
    String command,
    LinuxBackend backend,
  ) => _run('runShell', {
    'distro': distro.name,
    'backend': backend.name,
    'package': command,
  });

  Future<LinuxCheckResult> runRootShell(String command) => _run(
    'runRootShell',
    {'package': command},
  );

  /// Stops the shell command currently running in the Linux environment.
  Future<void> cancelShell() =>
      _environment.invokeMethod<void>('cancelShell');

  Future<LinuxCheckResult> _run(
    String method,
    Map<String, Object?> arguments,
  ) async {
    final data = await _environment.invokeMapMethod<String, Object?>(
      method,
      arguments,
    );
    return (
      exitCode: data?['exitCode'] as int? ?? -1,
      stdout: data?['stdout'] as String? ?? '',
      stderr: data?['stderr'] as String? ?? '',
      timedOut: data?['timedOut'] == true,
      truncated: data?['truncated'] == true,
    );
  }
}
