enum AgentDistro {
  alpine('Alpine', 'apk'),
  debian('Debian', 'apt');

  const AgentDistro(this.label, this.manager);

  final String label;
  final String manager;
}

enum SearchProvider {
  brave('Brave Search API'),
  exa('Exa Search API');

  const SearchProvider(this.label);

  final String label;
}

enum LinuxBackend {
  proot('PRoot'),
  chroot('Chroot (Root)');

  const LinuxBackend(this.label);

  final String label;
}

enum AgentTool {
  listFiles,
  readFile,
  writeFile,
  deleteFile,
  installPackage,
  webSearch,
  runShell,
  runRootShell,
  loadSkill,
  mcpCall,
}

class AgentCall {
  const AgentCall(
    this.tool,
    this.argument, {
    this.content,
    this.backend,
    this.distro,
  });

  final AgentTool tool;
  final String argument;
  final String? content;
  final LinuxBackend? backend;
  final AgentDistro? distro;
}

class SearchHit {
  const SearchHit({required this.title, required this.url, this.snippet = ''});

  final String title;
  final Uri url;
  final String snippet;

  Map<String, String> toJson() => {
    'title': title,
    'url': url.toString(),
    'snippet': snippet,
  };

  static SearchHit? parse(Object? raw) {
    if (raw case {'title': final String title, 'url': final String url}) {
      final uri = Uri.tryParse(url);
      if (uri != null &&
          (uri.scheme == 'https' || uri.scheme == 'http') &&
          uri.host.isNotEmpty &&
          uri.userInfo.isEmpty) {
        return SearchHit(
          title: title.trim().isEmpty ? uri.host : title.trim(),
          url: uri,
          snippet: switch (raw) {
            {'snippet': final String snippet} => snippet,
            _ => '',
          },
        );
      }
    }
    return null;
  }
}

class AgentApproval {
  const AgentApproval({
    required this.call,
    this.previousContent,
    this.distro,
    this.backend,
    this.scope,
    this.command,
  });

  final AgentCall call;
  final String? previousContent;
  final AgentDistro? distro;
  final LinuxBackend? backend;
  final String? scope;
  final String? command;
}

typedef ApproveAgentCall = Future<bool> Function(AgentApproval request);
