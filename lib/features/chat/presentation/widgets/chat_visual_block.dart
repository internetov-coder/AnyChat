import 'dart:convert';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_svg/flutter_svg.dart';

import '../../../../core/widgets/expressive_loader.dart';
import '../../../../l10n/app_localizations.dart';
import '../../domain/chat_mermaid.dart';
import '../../domain/chat_svg.dart';
import 'visualization_palette.dart';

Future<void> exportChatBlock(
  BuildContext context,
  String filename,
  Uint8List bytes, {
  String? mime,
}) async {
  final l = AppLocalizations.of(context);
  final messenger = ScaffoldMessenger.of(context);
  try {
    final path = await FilePicker.saveFile(
      dialogTitle: l.genExport,
      fileName: filename,
      bytes: bytes,
      mimeType: mime ?? 'application/octet-stream',
    );
    if (path != null && messenger.mounted) {
      messenger.showSnackBar(SnackBar(content: Text(l.chatExported)));
    }
  } catch (_) {
    if (messenger.mounted) {
      messenger.showSnackBar(SnackBar(content: Text(l.chatExportFailed)));
    }
  }
}

class ChatDiagram extends StatefulWidget {
  const ChatDiagram({super.key, required this.diagram, required this.fallback});
  final ChatMermaid diagram;
  final Widget fallback;

  @override
  State<ChatDiagram> createState() => _ChatDiagramState();
}

class _ChatDiagramState extends State<ChatDiagram> {
  static const _channel = MethodChannel('anychat/mermaid');
  static final _renders = <(String, Brightness, String), Future<Uint8List?>>{};
  late Future<Uint8List?> _future;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _load();
  }

  @override
  void didUpdateWidget(covariant ChatDiagram oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.diagram != widget.diagram) _load();
  }

  void _load() {
    final brightness = Theme.of(context).brightness;
    final colors = VisualizationPalette(brightness)
        .hexColors(widget.diagram.colors);
    final input = (widget.diagram.source, brightness, colors.join(','));
    _future = _renders.putIfAbsent(
      input,
      () => _render(widget.diagram.source, brightness, colors),
    );
    if (_renders.length > 9) _renders.remove(_renders.keys.first);
  }

  static Future<Uint8List?> _render(
    String source,
    Brightness brightness,
    List<String> colors,
  ) async {
    try {
      return await _channel.invokeMethod<Uint8List>('render', {
        'source': source,
        'dark': brightness == Brightness.dark,
        'colors': colors,
      });
    } on PlatformException {
      return null;
    } on MissingPluginException {
      return null;
    }
  }

  @override
  Widget build(BuildContext context) => FutureBuilder<Uint8List?>(
    future: _future,
    builder: (context, snapshot) {
      if (snapshot.connectionState != ConnectionState.done) {
        return const GenerativePending();
      }
      final png = snapshot.data;
      if (png == null) return widget.fallback;
      return _VisualCard(
        label: 'Mermaid',
        icon: Icons.account_tree_outlined,
        filename: 'anychat-diagram.png',
        mime: 'image/png',
        bytes: png,
        visual: Image.memory(
          png,
          fit: BoxFit.contain,
          semanticLabel: 'Mermaid',
        ),
      );
    },
  );
}

class ChatSvg extends StatelessWidget {
  const ChatSvg({super.key, required this.source});
  final String source;
  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final palette = VisualizationPalette(theme.brightness);
    final svg = paletteChatSvg(
      source,
      palette.hexColors(const []),
      visualizationHex(theme.colorScheme.onSurface),
    );
    return _VisualCard(
      label: 'SVG',
      icon: Icons.polyline_outlined,
      filename: 'anychat-vector.svg',
      mime: 'image/svg+xml',
      bytes: utf8.encode(svg),
      visual: SvgPicture.string(
        svg,
        fit: BoxFit.contain,
        semanticsLabel: 'SVG',
        errorBuilder: (context, error, stack) =>
            Center(child: Text(AppLocalizations.of(context).genInvalid)),
      ),
    );
  }
}

class _VisualCard extends StatelessWidget {
  const _VisualCard({
    required this.label,
    required this.icon,
    required this.filename,
    required this.mime,
    required this.bytes,
    required this.visual,
  });
  final String label, filename, mime;
  final IconData icon;
  final Uint8List bytes;
  final Widget visual;

  Widget _viewer() => ClipRect(
    child: InteractiveViewer(
      minScale: 1,
      maxScale: 8,
      child: Center(child: visual),
    ),
  );

  @override
  Widget build(BuildContext context) {
    final l = AppLocalizations.of(context);
    final theme = Theme.of(context);
    return Card(
      margin: EdgeInsets.zero,
      clipBehavior: Clip.antiAlias,
      child: Column(
        children: [
          Row(
            children: [
              const SizedBox(width: 12),
              Icon(icon, color: theme.colorScheme.primary, size: 19),
              const SizedBox(width: 8),
              Expanded(child: Text(label, style: theme.textTheme.labelLarge)),
              IconButton(
                tooltip: l.genFullscreen,
                onPressed: () => Navigator.of(context).push(
                  MaterialPageRoute<void>(
                    builder: (context) => Scaffold(
                      appBar: AppBar(
                        title: Text(label),
                        actions: [
                          IconButton(
                            tooltip: l.genExport,
                            onPressed: () => exportChatBlock(
                              context,
                              filename,
                              bytes,
                              mime: mime,
                            ),
                            icon: const Icon(Icons.download_rounded),
                          ),
                        ],
                      ),
                      body: _viewer(),
                    ),
                  ),
                ),
                icon: const Icon(Icons.fullscreen_rounded),
              ),
              IconButton(
                tooltip: l.genExport,
                onPressed: () =>
                    exportChatBlock(context, filename, bytes, mime: mime),
                icon: const Icon(Icons.download_rounded),
              ),
            ],
          ),
          Padding(
            padding: const EdgeInsets.all(10),
            child: SizedBox(height: 210, child: _viewer()),
          ),
        ],
      ),
    );
  }
}

class GenerativePending extends StatelessWidget {
  const GenerativePending({super.key});
  @override
  Widget build(BuildContext context) => Card(
    margin: EdgeInsets.zero,
    child: ListTile(
      leading: const ExpressiveLoader(size: 20),
      title: Text(AppLocalizations.of(context).genPreparing),
    ),
  );
}
