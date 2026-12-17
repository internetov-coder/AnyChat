import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:intl/intl.dart';

import '../../../../core/widgets/expressive_loader.dart';
import '../../../../l10n/app_localizations.dart';
import '../../domain/chat_ui.dart';
import 'visualization_palette.dart';

class ChatNativeUi extends StatefulWidget {
  const ChatNativeUi({super.key, required this.document});
  final ChatUiDocument document;

  @override
  State<ChatNativeUi> createState() => _ChatNativeUiState();
}

class _ChatNativeUiState extends State<ChatNativeUi>
    with AutomaticKeepAliveClientMixin {
  late final _values = {
    for (final entry in widget.document.controls.entries)
      entry.key: entry.value.value,
  };
  final _editing = <String, TextEditingController>{};
  final _index = <ChatUiNode, int>{};
  final _submitted = <UiGroup>{};
  bool _changed = false;

  @override
  bool get wantKeepAlive => _changed;

  void _update(VoidCallback update) {
    setState(() {
      _changed = true;
      update();
    });
    updateKeepAlive();
  }

  @override
  void dispose() {
    for (final controller in _editing.values) {
      controller.dispose();
    }
    super.dispose();
  }

  void _set(String id, Object value) {
    _values[id] = value;
    if (_editing[id] case final controller?) {
      controller.text = value.toString();
    }
  }

  Future<void> _act(UiButton button) async {
    final l10n = AppLocalizations.of(context);
    switch (button.action) {
      case ChatUiAction.reset:
        _update(() {
          for (final control in widget.document.controls.values) {
            _set(control.id, control.value);
          }
          _submitted.clear();
          _index.clear();
        });
      case ChatUiAction.set:
        _update(() => _set(button.target!, button.value!));
      case ChatUiAction.copy:
        await Clipboard.setData(ClipboardData(text: button.value as String));
        if (mounted) {
          ScaffoldMessenger.of(context)
              .showSnackBar(SnackBar(content: Text(l10n.copied)));
        }
    }
  }

  @override
  Widget build(BuildContext context) {
    super.build(context);
    return Card(
      margin: EdgeInsets.zero,
      clipBehavior: Clip.antiAlias,
      child: Padding(
        padding: const EdgeInsets.all(12),
        child: _node(widget.document.root),
      ),
    );
  }

  Widget _stack(List<Widget> children) => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    mainAxisSize: MainAxisSize.min,
    spacing: 9,
    children: children,
  );

  Widget _node(ChatUiNode node) {
    final theme = Theme.of(context);
    final l = AppLocalizations.of(context);
    final format = NumberFormat.decimalPatternDigits(
      locale: Localizations.localeOf(context).toLanguageTag(),
      decimalDigits: 5,
    )..minimumFractionDigits = 0;
    switch (node) {
      case UiText():
        return Text(node.text, style: theme.textTheme.bodyLarge);
      case UiGroup():
        final children = _stack([
          if (node.title case final title?)
            Text(title, style: theme.textTheme.titleMedium),
          for (final (i, child) in node.children.indexed)
            node.kind == ChatUiKind.list
                ? Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text('${i + 1}.  ', style: theme.textTheme.labelLarge),
                      Expanded(child: _node(child)),
                    ],
                  )
                : _node(child),
          if (node.kind == ChatUiKind.form)
            FilledButton.tonal(
              onPressed: () => _update(() => _submitted.add(node)),
              child: Text(l.genShowValues),
            ),
          if (_submitted.contains(node))
            ..._fields(node).map(
              (field) =>
                  Text('${field.label} · ${_valueLabel(_values[field.id], l)}'),
            ),
        ]);
        return node.kind == ChatUiKind.card
            ? Card.filled(
                margin: EdgeInsets.zero,
                child: Padding(
                  padding: const EdgeInsets.all(12),
                  child: children,
                ),
              )
            : children;
      case UiTabs():
        final selected = _index[node] ?? 0;
        return _stack([
          SingleChildScrollView(
            scrollDirection: Axis.horizontal,
            child: Row(
              spacing: 6,
              children: [
                for (final (index, tab) in node.tabs.indexed)
                  ChoiceChip(
                    label: Text(tab.label),
                    selected: index == selected,
                    onSelected: (_) => _update(() => _index[node] = index),
                  ),
              ],
            ),
          ),
          KeyedSubtree(
            key: ValueKey(selected),
            child: _node(node.tabs[selected].child),
          ),
        ]);
      case UiControl():
        final current = _values[node.id]!;
        switch (node.kind) {
          case ChatUiKind.slider:
            return _stack([
              Text(
                '${node.label} · ${format.format(current)}',
                style: theme.textTheme.labelLarge,
              ),
              Slider(
                value: (current as num).toDouble(),
                min: node.min!,
                max: node.max!,
                divisions: node.divisions,
                label: format.format(current),
                onChanged: (v) => _update(() => _values[node.id] = v),
              ),
            ]);
          case ChatUiKind.toggle:
            return SwitchListTile(
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(14),
              ),
              contentPadding: const EdgeInsets.symmetric(horizontal: 8),
              title: Text(node.label),
              value: current as bool,
              onChanged: (value) => _update(() => _values[node.id] = value),
            );
          default:
            return TextField(
              controller: _editing.putIfAbsent(
                node.id,
                () => TextEditingController(text: current.toString()),
              ),
              keyboardType: node.numeric
                  ? const TextInputType.numberWithOptions(
                      decimal: true,
                      signed: true,
                    )
                  : TextInputType.text,
              maxLength: 300,
              onChanged: (value) => _update(() => _values[node.id] = value),
              decoration: InputDecoration(
                labelText: node.label,
                counterText: '',
              ),
            );
        }
      case UiButton():
        return FilledButton.tonal(
          onPressed: () => _act(node),
          child: Text(node.label),
        );
      case UiTable():
        return SingleChildScrollView(
          scrollDirection: Axis.horizontal,
          child: DataTable(
            headingRowColor: WidgetStatePropertyAll(
              theme.colorScheme.surfaceContainerHighest,
            ),
            columns: [
              for (final name in node.columns) DataColumn(label: Text(name)),
            ],
            rows: [
              for (final row in node.rows)
                DataRow(
                  cells: [
                    for (final cell in row)
                      DataCell(
                        ConstrainedBox(
                          constraints: const BoxConstraints(maxWidth: 250),
                          child: Text(cell),
                        ),
                      ),
                  ],
                ),
            ],
          ),
        );
      case UiProgress():
        final value = node.binding == null
            ? node.value
            : _valueNumber(_values[node.binding]);
        final fraction = value.isFinite ? value.clamp(0.0, 1.0) : 0.0;
        return _stack([
          Text('${node.label} · ${(fraction * 100).round()}%'),
          LinearProgressIndicator(value: fraction, semanticsLabel: node.label),
        ]);
      case UiCalculation():
        final values = {
          for (final entry in _values.entries)
            entry.key: _valueNumber(entry.value),
        };
        final result = widget.document.formulas[node]!.evaluate(values);
        return _stack([
          Text(node.title, style: theme.textTheme.titleMedium),
          for (final control in node.inputs) _node(control),
          Text(node.formula, style: theme.textTheme.bodyMedium),
          Semantics(
            liveRegion: true,
            child: Text(
              result.isFinite ? format.format(result) : l.genInvalid,
              style: theme.textTheme.headlineSmall?.copyWith(
                color: theme.colorScheme.primary,
              ),
            ),
          ),
        ]);
      case UiQuiz():
        final selected = _index[node];
        return _stack([
          Text(node.question, style: theme.textTheme.titleMedium),
          Wrap(
            spacing: 7,
            runSpacing: 4,
            children: [
              for (final (i, option) in node.options.indexed)
                ChoiceChip(
                  label: Text(option),
                  selected: i == selected,
                  onSelected: (_) => _update(() => _index[node] = i),
                ),
            ],
          ),
          if (selected != null)
            Semantics(
              liveRegion: true,
              child: Text(
                '${selected == node.answer ? l.genCorrect : l.genIncorrect}\n${node.explanation}',
                style: theme.textTheme.bodyMedium?.copyWith(
                  color: selected == node.answer
                      ? theme.colorScheme.primary
                      : theme.colorScheme.error,
                ),
              ),
            ),
        ]);
      case UiGallery():
        return _Gallery(gallery: node);
      case UiMap():
        return _MapPanel(map: node);
    }
  }

  static Iterable<UiControl> _fields(ChatUiNode node) sync* {
    switch (node) {
      case UiControl():
        yield node;
      case UiGroup():
        for (final child in node.children) {
          yield* _fields(child);
        }
      case UiTabs():
        for (final tab in node.tabs) {
          yield* _fields(tab.child);
        }
      case UiCalculation():
        yield* node.inputs;
      default:
        break;
    }
  }

  static double _valueNumber(Object? value) => value is num
      ? value.toDouble()
      : double.tryParse(value.toString().replaceAll(',', '.')) ?? double.nan;

  static String _valueLabel(Object? value, AppLocalizations l) =>
      switch (value) {
        true => l.genOn,
        false => l.genOff,
        _ => value?.toString() ?? '',
      };
}

class _Gallery extends StatefulWidget {
  const _Gallery({required this.gallery});
  final UiGallery gallery;

  @override
  State<_Gallery> createState() => _GalleryState();
}

class _GalleryState extends State<_Gallery> {
  final _loaded = <Uri>{};
  int _index = 0;

  @override
  Widget build(BuildContext context) {
    final l = AppLocalizations.of(context);
    final gallery = widget.gallery;
    final item = gallery.images[_index];
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      spacing: 8,
      children: [
        Text(gallery.title, style: Theme.of(context).textTheme.titleMedium),
        ClipRRect(
          borderRadius: BorderRadius.circular(16),
          child: SizedBox(
            height: 194,
            child: _loaded.contains(item.url)
                ? InkWell(
                    onTap: () => Navigator.of(context).push(
                      MaterialPageRoute<void>(
                        builder: (context) => Scaffold(
                          appBar: AppBar(title: Text(item.label)),
                          body: Center(
                            child: InteractiveViewer(
                              maxScale: 6,
                              child: _image(item.url, item.label),
                            ),
                          ),
                        ),
                      ),
                    ),
                    child: _image(item.url, item.label),
                  )
                : Center(
                    child: FilledButton.tonalIcon(
                      onPressed: () => setState(() => _loaded.add(item.url)),
                      icon: const Icon(Icons.image_outlined),
                      label: Text(
                        '${l.genLoadImage}\n${item.url.host}',
                        textAlign: TextAlign.center,
                      ),
                    ),
                  ),
          ),
        ),
        Row(
          children: [
            IconButton(
              tooltip: l.genPrevious,
              onPressed: _index == 0 ? null : () => setState(() => _index--),
              icon: const Icon(Icons.chevron_left),
            ),
            Expanded(
              child: Text(
                '${item.label} · ${_index + 1}/${gallery.images.length}',
                textAlign: TextAlign.center,
              ),
            ),
            IconButton(
              tooltip: l.genNext,
              onPressed: _index + 1 == gallery.images.length
                  ? null
                  : () => setState(() => _index++),
              icon: const Icon(Icons.chevron_right),
            ),
          ],
        ),
      ],
    );
  }

  Widget _image(Uri url, String label) => Image.network(
    url.toString(),
    fit: BoxFit.contain,
    semanticLabel: label,
    cacheWidth: 1400,
    loadingBuilder: (context, child, progress) =>
        progress == null ? child : const Center(child: ExpressiveLoader()),
    errorBuilder: (context, error, _) =>
        Center(child: Text(AppLocalizations.of(context).genInvalid)),
  );
}

class _MapPanel extends StatefulWidget {
  const _MapPanel({required this.map});
  final UiMap map;
  @override
  State<_MapPanel> createState() => _MapPanelState();
}

class _MapPanelState extends State<_MapPanel> {
  static Future<Path>? _world;
  final _transform = TransformationController();
  final _viewport = GlobalKey();

  void _zoom(double factor) {
    final viewport = _viewport.currentContext?.findRenderObject() as RenderBox?;
    if (viewport == null) return;
    final center = viewport.size.center(Offset.zero);
    final scene = _transform.toScene(center);
    final scale = (_transform.value.getMaxScaleOnAxis() * factor).clamp(
      1.0,
      12.0,
    );
    final dx = (center.dx - scene.dx * scale).clamp(
      viewport.size.width * (1 - scale),
      0.0,
    );
    final dy = (center.dy - scene.dy * scale).clamp(
      viewport.size.height * (1 - scale),
      0.0,
    );
    _transform.value = Matrix4.identity()
      ..translateByDouble(dx, dy, 0, 1)
      ..scaleByDouble(scale, scale, 1, 1);
  }

  int? _active;

  static Future<Path> _loadLand() async {
    final data = jsonDecode(
      await rootBundle.loadString('assets/generative/world-land.json'),
    ) as List;
    final path = Path();
    for (final ring in data.cast<List>()) {
      for (var i = 0; i < ring.length; i += 2) {
        final point = _project(
          (ring[i] as num).toDouble(),
          (ring[i + 1] as num).toDouble(),
        );
        if (i == 0) {
          path.moveTo(point.dx, point.dy);
        } else {
          path.lineTo(point.dx, point.dy);
        }
      }
      path.close();
    }
    return path;
  }

  static Offset _project(double lon, double lat) =>
      Offset((lon + 180) / 360, (90 - lat) / 180);

  @override
  void dispose() {
    _transform.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final l = AppLocalizations.of(context);
    final map = widget.map;
    final dark = theme.brightness == Brightness.dark;
    final palette = VisualizationPalette(theme.brightness);
    final markerColors = palette.resolve([
      for (final marker in map.markers) marker.color,
    ]);
    final water = dark ? const Color(0xff192935) : const Color(0xffeaf5fb);
    final land = dark ? const Color(0xff3b5550) : const Color(0xffd6e4cd);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      spacing: 6,
      children: [
        Text(map.title, style: theme.textTheme.titleMedium),
        ClipRRect(
          borderRadius: BorderRadius.circular(16),
          child: AspectRatio(
            key: _viewport,
            aspectRatio: 2,
            child: LayoutBuilder(
              builder: (context, constraints) {
                final w = constraints.maxWidth, h = constraints.maxHeight;
                return InteractiveViewer(
                  transformationController: _transform,
                  maxScale: 12,
                  child: ColoredBox(
                    color: water,
                    child: FutureBuilder<Path>(
                      future: _world ??= _loadLand(),
                      builder: (context, snapshot) {
                        if (snapshot.hasError) {
                          return Center(child: Text(l.genInvalid));
                        }
                        if (!snapshot.hasData) {
                          return const Center(child: ExpressiveLoader());
                        }
                        return Stack(
                          fit: StackFit.expand,
                          children: [
                            CustomPaint(
                              painter: _LandPainter(snapshot.data!, land),
                            ),
                            for (final (index, marker) in map.markers.indexed)
                              Positioned(
                                left:
                                    (_project(marker.lon, marker.lat).dx * w -
                                            14)
                                        .clamp(0.0, (w - 28).clamp(0.0, w)),
                                top:
                                    (_project(marker.lon, marker.lat).dy * h -
                                            14)
                                        .clamp(0.0, (h - 28).clamp(0.0, h)),
                                child: Semantics(
                                  button: true,
                                  label: marker.label,
                                  selected: _active == index,
                                  child: InkResponse(
                                    onTap: () =>
                                        setState(() => _active = index),
                                    child: SizedBox.square(
                                      dimension: 28,
                                      child: Icon(
                                        Icons.place_rounded,
                                        size: _active == index ? 22 : 16,
                                        color: markerColors[index],
                                      ),
                                    ),
                                  ),
                                ),
                              ),
                          ],
                        );
                      },
                    ),
                  ),
                );
              },
            ),
          ),
        ),
        if (_active case final selected?)
          Text(map.markers[selected].label, style: theme.textTheme.titleSmall),
        Row(
          children: [
            Expanded(
              child: Text('Natural Earth', style: theme.textTheme.labelSmall),
            ),
            IconButton(
              tooltip: l.genZoomOut,
              onPressed: () => _zoom(1 / 1.5),
              icon: const Icon(Icons.remove_rounded),
            ),
            IconButton(
              tooltip: l.genZoomIn,
              onPressed: () => _zoom(1.5),
              icon: const Icon(Icons.add_rounded),
            ),
            IconButton(
              tooltip: l.genReset,
              onPressed: () => _transform.value = Matrix4.identity(),
              icon: const Icon(Icons.center_focus_strong_rounded),
            ),
          ],
        ),
      ],
    );
  }
}

class _LandPainter extends CustomPainter {
  const _LandPainter(this.land, this.color);
  final Path land;
  final Color color;
  @override
  void paint(Canvas canvas, Size size) {
    canvas.scale(size.width, size.height);
    canvas.drawPath(land, Paint()..color = color);
  }

  @override
  bool shouldRepaint(_LandPainter oldDelegate) =>
      oldDelegate.land != land || oldDelegate.color != color;
}
