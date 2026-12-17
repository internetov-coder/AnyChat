import 'dart:convert';
import 'dart:math' as math;

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_svg/flutter_svg.dart';

import '../../../../core/widgets/expressive_loader.dart';
import '../../../../l10n/app_localizations.dart';
import '../../domain/chat_mermaid.dart';
import '../../domain/chat_svg.dart';
import 'visualization_card.dart';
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
      messenger.showSnackBar(SnackBar(content: Text(l.genExportSaved)));
    }
  } catch (_) {
    if (messenger.mounted) {
      messenger.showSnackBar(SnackBar(content: Text(l.genExportFailed)));
    }
  }
}

class ChatDiagram extends StatefulWidget {
  const ChatDiagram({
    super.key,
    required this.diagram,
    required this.sourceView,
  });
  final ChatMermaid diagram;
  final Widget sourceView;

  @override
  State<ChatDiagram> createState() => _ChatDiagramState();
}

class _ChatDiagramState extends State<ChatDiagram>
    with
        AutomaticKeepAliveClientMixin<ChatDiagram>,
        KeepInteractedVisualization<ChatDiagram> {
  static const _channel = MethodChannel('anychat/mermaid');
  static final _renders = <(String, Brightness, String), Future<Uint8List?>>{};
  late Future<Uint8List?> _future;
  bool _showCode = false;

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

  void _load({bool retry = false}) {
    final brightness = Theme.of(context).brightness;
    final colors = VisualizationPalette(brightness)
        .hexColors(widget.diagram.colors);
    final input = (widget.diagram.source, brightness, colors.join(','));
    if (retry) _renders.remove(input);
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
  Widget build(BuildContext context) {
    super.build(context);
    return FutureBuilder<Uint8List?>(
      future: _future,
      builder: (context, snapshot) {
        final png = snapshot.data;
        final l = AppLocalizations.of(context);
        final size = png == null ? Size.zero : _pngSize(png);
        return VisualizationCard(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            spacing: 5,
            children: [
              VisualizationHeader(
                title: 'Mermaid',
                icon: Icons.account_tree_outlined,
                actions: [
                  if (png != null) ...[
                    IconButton(
                      tooltip: l.genFullscreen,
                      icon: const Icon(Icons.fullscreen_rounded),
                      onPressed: () => Navigator.of(context).push(
                        MaterialPageRoute<void>(
                          builder: (context) => Scaffold(
                            appBar: AppBar(
                              title: const Text('Mermaid'),
                              actions: [_exportButton(png)],
                            ),
                            body: SafeArea(
                              child: _DiagramViewport(
                                bytes: png,
                                imageSize: size,
                                fullscreen: true,
                              ),
                            ),
                          ),
                        ),
                      ),
                    ),
                    _exportButton(png),
                  ],
                ],
              ),
              VisualizationMode(
                code: _showCode,
                onChanged: (value) {
                  keepVisualization();
                  setState(() => _showCode = value);
                },
              ),
              VisualizationBody(
                code: _showCode,
                source: widget.sourceView,
                visual: png == null
                    ? (snapshot.connectionState == ConnectionState.done
                          ? Wrap(
                              alignment: WrapAlignment.spaceBetween,
                              crossAxisAlignment: WrapCrossAlignment.center,
                              children: [
                                Text(l.genInvalid),
                                TextButton.icon(
                                  onPressed: () =>
                                      setState(() => _load(retry: true)),
                                  icon: const Icon(Icons.refresh_rounded),
                                  label: Text(l.retry),
                                ),
                              ],
                            )
                          : const GenerativePending())
                    : LayoutBuilder(
                        builder: (context, bounds) {
                          final cap = (MediaQuery.sizeOf(context).height * .46)
                              .clamp(160.0, 345.0);
                          final height =
                              (bounds.maxWidth * size.height / size.width)
                                  .clamp(68.0, cap);
                          return SizedBox(
                            height: height,
                            child: _DiagramViewport(
                              bytes: png,
                              imageSize: size,
                              onInteract: keepVisualization,
                            ),
                          );
                        },
                      ),
              ),
            ],
          ),
        );
      },
    );
  }

  static Size _pngSize(Uint8List png) {
    if (png.length >= 24) {
      final bytes = ByteData.sublistView(png);
      final width = bytes.getUint32(16), height = bytes.getUint32(20);
      if (width > 0 && height > 0) {
        return Size(width.toDouble(), height.toDouble());
      }
    }
    return const Size(256, 128);
  }

  Widget _exportButton(Uint8List png) => Builder(
    builder: (context) => IconButton(
      tooltip: AppLocalizations.of(context).genExport,
      onPressed: () => exportChatBlock(
        context,
        'anychat-diagram.png',
        png,
        mime: 'image/png',
      ),
      icon: const Icon(Icons.download_rounded),
    ),
  );
}

class _DiagramViewport extends StatefulWidget {
  const _DiagramViewport({
    required this.bytes,
    required this.imageSize,
    this.fullscreen = false,
    this.onInteract,
  });
  final Uint8List bytes;
  final Size imageSize;
  final bool fullscreen;
  final VoidCallback? onInteract;

  @override
  State<_DiagramViewport> createState() => _DiagramViewportState();
}

class _DiagramViewportState extends State<_DiagramViewport> {
  double _scale = 1;
  Offset _offset = Offset.zero;
  late (double, Offset, Offset) _gesture;

  void _change(double zoom, Offset offset, Size base, Size viewport) {
    final x = math.max(0.0, (base.width * zoom - viewport.width) / 2);
    final y = math.max(0.0, (base.height * zoom - viewport.height) / 2);
    widget.onInteract?.call();
    setState(() {
      _scale = zoom;
      _offset = Offset(offset.dx.clamp(-x, x), offset.dy.clamp(-y, y));
    });
  }

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, constraints) {
      final viewport = constraints.biggest;
      final source = widget.imageSize;
      final fit = math.min(
        viewport.width / source.width,
        viewport.height / source.height,
      );
      final initial = widget.fullscreen
          ? fit
          : math.max(fit, math.min(74 / source.height, fit * 1.75));
      final base = Size(source.width * initial, source.height * initial);
      final center = viewport.center(Offset.zero);
      final l = AppLocalizations.of(context);
      return Stack(
        fit: StackFit.expand,
        children: [
          ClipRRect(
            borderRadius: BorderRadius.circular(widget.fullscreen ? 0 : 12),
            child: Semantics(
              onIncrease: _scale < 9
                  ? () => _change(
                      (_scale * 1.5).clamp(1.0, 9.0),
                      _offset,
                      base,
                      viewport,
                    )
                  : null,
              onDecrease: _scale > 1
                  ? () => _change(
                      (_scale / 1.5).clamp(1.0, 9.0),
                      _offset,
                      base,
                      viewport,
                    )
                  : null,
              child: VisualizationGestures(
                panEnabled:
                    base.width * _scale > viewport.width + 1 ||
                    base.height * _scale > viewport.height + 1,
                onStart: (event) => _gesture = (
                  _scale,
                  _offset,
                  event.localFocalPoint - center,
                ),
                onUpdate: (event) {
                  final (scale, offset, anchor) = _gesture;
                  final next = (scale * event.scale).clamp(1.0, 9.0);
                  _change(
                    next,
                    event.localFocalPoint -
                        center -
                        (anchor - offset) * (next / scale),
                    base,
                    viewport,
                  );
                },
                child: Center(
                  child: Transform.translate(
                    offset: _offset,
                    child: Transform.scale(
                      scale: _scale,
                      child: OverflowBox(
                        minWidth: base.width,
                        maxWidth: base.width,
                        minHeight: base.height,
                        maxHeight: base.height,
                        child: Image.memory(
                          widget.bytes,
                          fit: BoxFit.fill,
                          gaplessPlayback: true,
                          filterQuality: FilterQuality.medium,
                          semanticLabel: 'Mermaid',
                        ),
                      ),
                    ),
                  ),
                ),
              ),
            ),
          ),
          if (widget.fullscreen || _scale > 1)
            PositionedDirectional(
              end: 3,
              bottom: 3,
              child: Tooltip(
                message: _scale > 1 ? l.genReset : l.genZoomIn,
                child: IconButton.filledTonal(
                  style: const ButtonStyle(
                    visualDensity: VisualDensity.compact,
                    minimumSize: WidgetStatePropertyAll(Size.square(34)),
                  ),
                  icon: Icon(
                    _scale > 1
                        ? Icons.center_focus_strong_rounded
                        : Icons.zoom_in_rounded,
                    size: 18,
                  ),
                  onPressed: () => _change(
                    _scale > 1 ? 1 : 1.7,
                    Offset.zero,
                    base,
                    viewport,
                  ),
                ),
              ),
            ),
        ],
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
    return VisualizationCard(
      child: Column(
        children: [
          VisualizationHeader(
            title: label,
            icon: icon,
            actions: [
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
          SizedBox(height: 210, child: _viewer()),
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
