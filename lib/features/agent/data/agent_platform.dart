import 'dart:convert';

import 'package:flutter/services.dart';

import '../domain/agent_models.dart';

typedef Workspace = ({String id, String name});
typedef EnvironmentResult = ({bool ok, String output});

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
    String? package,
  }) async {
    if (action == 'probe' &&
        await _environment.invokeMethod<bool>('permission') != true) {
      throw PlatformException(code: 'termux_permission');
    }
    final value = await _environment.invokeMapMethod<String, Object?>(action, {
      'distro': distro?.name,
      'package': package,
    });
    return (
      ok: value?['ok'] == true,
      output: value?['output'] as String? ?? '',
    );
  }
}
