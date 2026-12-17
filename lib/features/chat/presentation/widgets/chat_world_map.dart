import 'dart:convert';
import 'dart:io' show gzip;
import 'dart:math' as math;

import 'package:flutter/foundation.dart' show compute;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:intl/intl.dart' show NumberFormat;

import '../../../../core/widgets/expressive_loader.dart';
import '../../../../l10n/app_localizations.dart';
import '../../domain/chat_ui.dart';
import 'visualization_card.dart';
import 'visualization_palette.dart';

const _detailZoom = 2.7;
const _maxZoom = 22.0;

typedef _Camera = ({Offset center, double zoom});

Offset _project(double lon, double lat) =>
    Offset((lon + 180) / 360, (90 - lat) / 180);

double _wrap(double x) => x - x.floorToDouble();
double _shortest(double x) => x - x.roundToDouble();

_Camera _bounded(Offset center, double zoom) => (
  center: Offset(_wrap(center.dx), center.dy.clamp(.5 / zoom, 1 - .5 / zoom)),
  zoom: zoom,
);

_Camera _fit(List<Offset> locations, Size size) {
  final xs = locations.map((point) => _wrap(point.dx)).toList()..sort();
  var start = xs.first;
  var gap = xs.first + 1 - xs.last;
  for (var i = 1; i < xs.length; i++) {
    if (xs[i] - xs[i - 1] > gap) {
      gap = xs[i] - xs[i - 1];
      start = xs[i];
    }
  }
  final ys = locations.map((point) => point.dy);
  final top = ys.reduce(math.min), bottom = ys.reduce(math.max);
  final width = math.max(1 - gap, .065);
  final height = math.max(bottom - top, .09);
  final xScale = (1 - 68 / size.width).clamp(.52, .9) / width;
  final yScale = (1 - 62 / size.height).clamp(.52, .9) / height;
  final scale = math.min(xScale, yScale).clamp(1.0, 9.0);
  return _bounded(Offset(start + (1 - gap) / 2, (top + bottom) / 2), scale);
}

Offset _screen(Offset point, _Camera camera, Size size) => Offset(
  size.width * (.5 + _shortest(point.dx - camera.center.dx) * camera.zoom),
  size.height * (.5 + (point.dy - camera.center.dy) * camera.zoom),
);

Offset _fraction(Offset p, Size size) =>
    Offset(p.dx / size.width - .5, p.dy / size.height - .5);

class ChatWorldMap extends StatefulWidget {
  const ChatWorldMap({super.key, required this.map});
  final UiMap map;

  @override
  State<ChatWorldMap> createState() => _ChatWorldMapState();
}

class _ChatWorldMapState extends State<ChatWorldMap>
    with
        SingleTickerProviderStateMixin,
        AutomaticKeepAliveClientMixin<ChatWorldMap>,
        KeepInteractedVisualization<ChatWorldMap> {
  static Future<_WorldLayer>? _overview, _detail;
  late final _animation = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 205),
  )..addListener(_animateFrame);
  late final _locations = [
    for (final item in widget.map.markers) _project(item.lon, item.lat),
  ];
  late final Future<_WorldLayer> _base = _overview ??= _loadLayer('overview');
  Future<_WorldLayer>? _localDetail;
  _Camera? _camera;
  late (_Camera, _Camera) _travel;
  late (_Camera, Offset) _gesture;
  int? _active;

  void _animateFrame() {
    final (start, target) = _travel;
    final t = Curves.easeOutCubic.transform(_animation.value);
    final dx = _shortest(target.center.dx - start.center.dx);
    final center = Offset(
      start.center.dx + dx * t,
      start.center.dy + (target.center.dy - start.center.dy) * t,
    );
    setState(
      () => _camera = _bounded(
        center,
        start.zoom + (target.zoom - start.zoom) * t,
      ),
    );
  }

  void _animateTo(_Camera start, _Camera target) {
    keepVisualization();
    if (MediaQuery.disableAnimationsOf(context)) {
      setState(() => _camera = target);
    } else {
      _travel = (start, target);
      _animation.forward(from: 0);
    }
  }

  void _select(int index) {
    keepVisualization();
    setState(() => _active = index);
  }

  void _openCluster(_MapCluster cluster, _Camera camera, Size size) {
    final points = [for (final index in cluster.indices) _locations[index]];
    final fit = _fit(points, size);
    if (fit.zoom > camera.zoom * 1.25 && points.toSet().length > 1) {
      _animateTo(camera, fit);
      return;
    }
    showModalBottomSheet<void>(
      context: context,
      showDragHandle: true,
      builder: (context) => SafeArea(
        child: ListView(
          shrinkWrap: true,
          children: [
            for (final index in cluster.indices)
              ListTile(
                title: Text(widget.map.markers[index].label),
                onTap: () {
                  _select(index);
                  Navigator.pop(context);
                },
              ),
          ],
        ),
      ),
    );
  }

  @override
  void dispose() {
    _animation.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    super.build(context);
    final theme = Theme.of(context);
    final l = AppLocalizations.of(context);
    final markers = widget.map.markers;
    final colors = VisualizationPalette(theme.brightness)
        .resolve([for (final marker in markers) marker.color]);
    final locale = Localizations.localeOf(context);
    final labelStyle = theme.textTheme.labelSmall ?? const TextStyle();
    final textScaler = MediaQuery.textScalerOf(context);
    final coordinates = NumberFormat.decimalPatternDigits(
      locale: locale.toLanguageTag(),
      decimalDigits: 4,
    );
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      spacing: 7,
      children: [
        VisualizationHeader(
          title: widget.map.title,
          icon: Icons.public_rounded,
        ),
        LayoutBuilder(
          builder: (context, constraints) {
            final size = Size(
              constraints.maxWidth,
              constraints.maxWidth / 1.82,
            );
            final fit = _fit(_locations, size);
            final camera = _camera ?? fit;
            final clusters = _clusters(_locations, camera, size);
            if (camera.zoom >= _detailZoom) {
              _localDetail ??= _detail ??= _loadLayer('detail');
            }
            void zoom(double factor) => _animateTo(
              camera,
              _bounded(
                camera.center,
                (camera.zoom * factor).clamp(1.0, _maxZoom),
              ),
            );
            return Column(
              children: [
                SizedBox.fromSize(
                  size: size,
                  child: ClipRRect(
                    borderRadius: BorderRadius.circular(14),
                    child: RepaintBoundary(
                      child: VisualizationGestures(
                        panEnabled: camera.zoom > 1.001,
                        onStart: (event) {
                          _animation.stop();
                          _gesture = (
                            camera,
                            _fraction(event.localFocalPoint, size),
                          );
                        },
                        onUpdate: (event) {
                          final (start, position) = _gesture;
                          final next = (start.zoom * event.scale).clamp(
                            1.0,
                            _maxZoom,
                          );
                          final anchor = start.center + position / start.zoom;
                          keepVisualization();
                          setState(
                            () => _camera = _bounded(
                              anchor -
                                  _fraction(event.localFocalPoint, size) / next,
                              next,
                            ),
                          );
                        },
                        child: Stack(
                          fit: StackFit.expand,
                          children: [
                            FutureBuilder<_WorldLayer>(
                              future: _base,
                              builder: (context, overview) =>
                                  FutureBuilder<_WorldLayer>(
                                    future: _localDetail,
                                    builder: (context, detailed) {
                                      final layer = camera.zoom >= _detailZoom
                                          ? detailed.data ?? overview.data
                                          : overview.data;
                                      if (overview.hasError) {
                                        return Center(
                                          child: Text(l.genInvalid),
                                        );
                                      }
                                      if (layer == null) {
                                        return const Center(
                                          child: ExpressiveLoader(size: 22),
                                        );
                                      }
                                      return CustomPaint(
                                        painter: _WorldPainter(
                                          layer,
                                          camera,
                                          clusters,
                                          theme.brightness,
                                          locale.languageCode,
                                          labelStyle,
                                          textScaler,
                                        ),
                                      );
                                    },
                                  ),
                            ),
                            for (final cluster in clusters)
                              Positioned(
                                left: cluster.origin.dx - 19,
                                top: cluster.origin.dy - 19,
                                width: 38,
                                height: 38,
                                child: _pin(cluster, camera, size, colors),
                              ),
                          ],
                        ),
                      ),
                    ),
                  ),
                ),
                Row(
                  children: [
                    Expanded(
                      child: Text(
                        'Natural Earth',
                        style: theme.textTheme.labelSmall?.copyWith(
                          color: theme.colorScheme.onSurfaceVariant,
                        ),
                      ),
                    ),
                    _zoomButton(
                      l.genZoomOut,
                      Icons.remove_rounded,
                      camera.zoom > 1 ? () => zoom(1 / 1.5) : null,
                    ),
                    _zoomButton(
                      l.genZoomIn,
                      Icons.add_rounded,
                      camera.zoom < _maxZoom ? () => zoom(1.5) : null,
                    ),
                    _zoomButton(
                      l.genReset,
                      Icons.center_focus_strong_rounded,
                      () => _animateTo(camera, fit),
                    ),
                  ],
                ),
              ],
            );
          },
        ),
        if (_active case final index?)
          Semantics(
            liveRegion: true,
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 3, vertical: 2),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                spacing: 2,
                children: [
                  Text(markers[index].label, style: theme.textTheme.titleSmall),
                  if (markers[index].description case final description?)
                    Text(description),
                  Text(
                    '${coordinates.format(markers[index].lat)}°, ${coordinates.format(markers[index].lon)}°',
                    style: theme.textTheme.labelSmall,
                  ),
                ],
              ),
            ),
          ),
      ],
    );
  }

  Widget _zoomButton(String label, IconData icon, VoidCallback? action) =>
      IconButton(
        tooltip: label,
        onPressed: action,
        visualDensity: VisualDensity.compact,
        icon: Icon(icon, size: 19),
      );

  Widget _pin(
    _MapCluster cluster,
    _Camera camera,
    Size size,
    List<Color> colors,
  ) {
    final first = cluster.indices.first;
    final single = cluster.indices.length == 1;
    final active = cluster.indices.contains(_active);
    final color = colors[first];
    final ink = color.computeLuminance() > .179 ? Colors.black : Colors.white;
    final scheme = Theme.of(context).colorScheme;
    return Semantics(
      button: true,
      selected: active,
      label: single
          ? widget.map.markers[first].label
          : AppLocalizations.of(context).genMapPlaces(cluster.indices.length),
      child: Material(
        color: Colors.transparent,
        child: InkResponse(
          radius: 19,
          onTap: () =>
              single ? _select(first) : _openCluster(cluster, camera, size),
          child: Center(
            child: single
                ? Icon(
                    Icons.place_rounded,
                    size: active ? 28 : 23,
                    color: color,
                    shadows: [Shadow(color: scheme.surface, blurRadius: 3)],
                  )
                : Container(
                    padding: const EdgeInsets.all(6),
                    decoration: BoxDecoration(
                      color: color,
                      shape: BoxShape.circle,
                      border: Border.all(color: scheme.surface, width: 1.5),
                    ),
                    child: ExcludeSemantics(
                      child: Text(
                        '${cluster.indices.length}',
                        style: Theme.of(context).textTheme.labelSmall
                            ?.copyWith(color: ink, fontWeight: FontWeight.bold),
                      ),
                    ),
                  ),
          ),
        ),
      ),
    );
  }
}

class _MapCluster {
  _MapCluster(this.origin, int index) : indices = [index];
  final Offset origin;
  final List<int> indices;
}

List<_MapCluster> _clusters(List<Offset> locations, _Camera camera, Size size) {
  final result = <_MapCluster>[];
  final visible = (Offset.zero & size).deflate(17);
  for (final (index, point) in locations.indexed) {
    final p = _screen(point, camera, size);
    if (!(Offset.zero & size).inflate(2).contains(p)) continue;
    final origin = Offset(
      p.dx.clamp(visible.left, visible.right),
      p.dy.clamp(visible.top, visible.bottom),
    );
    final match = result
        .where(
          (candidate) => (candidate.origin - origin).distanceSquared < 38 * 38,
        )
        .firstOrNull;
    if (match == null) {
      result.add(_MapCluster(origin, index));
    } else {
      match.indices.add(index);
    }
  }
  return result;
}

class _WorldLayer {
  const _WorldLayer(this.parts, this.countries, this.cities);
  final List<({Path shape, Rect bounds})> parts;
  final List<_Place> countries, cities;
}

class _Place {
  _Place(List<dynamic> entry)
    : point = Offset((entry[0] as int) / 60000, (entry[1] as int) / 60000),
      rank = entry[2] as int,
      names = entry.skip(3).cast<String>().toList(growable: false);
  final Offset point;
  final int rank;
  final List<String> names;
  String label(String language) => names.length == 1
      ? names.first
      : names[switch (language) {
          'ru' => 1,
          'uk' => 2,
          _ => 0,
        }];
}

Map<String, dynamic> _decodeWorld(Uint8List bytes) =>
    jsonDecode(utf8.decode(gzip.decode(bytes))) as Map<String, dynamic>;

Future<_WorldLayer> _loadLayer(String name) async {
  final data = await rootBundle.load('assets/generative/world-$name.json.gz');
  final world = await compute(
    _decodeWorld,
    data.buffer.asUint8List(data.offsetInBytes, data.lengthInBytes),
  );
  return _WorldLayer(
    [
      for (final polygon in (world['polygons'] as List).cast<List>())
        _mapShape(polygon),
    ],
    (world['countries'] as List).cast<List<dynamic>>().map(_Place.new).toList(),
    (world['cities'] as List).cast<List<dynamic>>().map(_Place.new).toList(),
  );
}

({Path shape, Rect bounds}) _mapShape(List<dynamic> polygon) {
  final shape = Path()..fillType = PathFillType.evenOdd;
  for (final ring in polygon.cast<List>()) {
    var x = 0, y = 0;
    for (var i = 0; i < ring.length; i += 2) {
      x += ring[i] as int;
      y += ring[i + 1] as int;
      if (i == 0) {
        shape.moveTo(x / 60000, y / 60000);
      } else {
        shape.lineTo(x / 60000, y / 60000);
      }
    }
    shape.close();
  }
  return (shape: shape, bounds: shape.getBounds());
}

class _WorldPainter extends CustomPainter {
  const _WorldPainter(
    this.layer,
    this.camera,
    this.clusters,
    this.brightness,
    this.language,
    this.labelStyle,
    this.textScaler,
  );
  final _WorldLayer layer;
  final _Camera camera;
  final List<_MapCluster> clusters;
  final Brightness brightness;
  final String language;
  final TextStyle labelStyle;
  final TextScaler textScaler;

  @override
  void paint(Canvas canvas, Size size) {
    final dark = brightness == Brightness.dark;
    final water = dark ? const Color(0xff172b36) : const Color(0xffe6f1f7);
    final land = dark ? const Color(0xff304743) : const Color(0xffdbe8d1);
    final border = dark ? const Color(0xff687e72) : const Color(0xff9aa990);
    final ink = dark ? const Color(0xffe2eeea) : const Color(0xff263b34);
    final view = Offset.zero & size;
    canvas.drawRect(view, Paint()..color = water);
    canvas.save();
    canvas.clipRect(view);
    final width = size.width * camera.zoom, height = size.height * camera.zoom;
    final world = Rect.fromCenter(
      center: camera.center,
      width: 1 / camera.zoom,
      height: 1 / camera.zoom,
    );
    final fill = Paint()..color = land;
    final stroke = Paint()
      ..color = border
      ..style = PaintingStyle.stroke
      ..strokeWidth = .75 / width;
    for (final shift in [-1.0, 0.0, 1.0]) {
      final visible = world.shift(Offset(-shift, 0));
      if (visible.left > 1 || visible.right < 0) continue;
      canvas.save();
      canvas.translate(
        size.width / 2 + (shift - camera.center.dx) * width,
        size.height / 2 - camera.center.dy * height,
      );
      canvas.scale(width, height);
      for (final part in layer.parts) {
        if (!part.bounds.overlaps(visible)) continue;
        canvas.drawPath(part.shape, fill);
        canvas.drawPath(part.shape, stroke);
      }
      canvas.restore();
    }

    final occupied = [
      for (final cluster in clusters)
        Rect.fromCircle(center: cluster.origin, radius: 19),
    ];
    var count = 0;
    void caption(_Place place, bool country) {
      final point = _screen(place.point, camera, size);
      if (!view.deflate(4).contains(point) || count >= 32) return;
      final text = TextPainter(
        text: TextSpan(
          text: place.label(language),
          style: labelStyle.copyWith(
            color: ink,
            fontSize: country ? 10 : 9.5,
            fontWeight: country ? FontWeight.w700 : FontWeight.w500,
            shadows: [
              Shadow(color: land, blurRadius: 2),
              Shadow(color: land, blurRadius: 3),
            ],
          ),
        ),
        textDirection: TextDirection.ltr,
        textScaler: textScaler,
        locale: Locale(language),
        maxLines: 1,
        ellipsis: '…',
      )..layout(maxWidth: 110);
      final center = Offset(
        point.dx - text.width / 2,
        point.dy - text.height / 2,
      );
      final alternatives = [
        if (country) center else Offset(point.dx + 4, center.dy),
        Offset(center.dx, point.dy - text.height - 5),
        Offset(center.dx, point.dy + 5),
      ];
      for (final offset in alternatives) {
        final bounds = (offset & text.size).inflate(3);
        if (!view.contains(bounds.topLeft) ||
            !view.contains(bounds.bottomRight) ||
            occupied.any(bounds.overlaps)) {
          continue;
        }
        if (!country && !occupied.any((item) => item.contains(point))) {
          canvas.drawCircle(
            point,
            1.45,
            Paint()..color = ink.withValues(alpha: .88),
          );
        }
        text.paint(canvas, offset);
        occupied.add(bounds);
        count++;
        break;
      }
      text.dispose();
    }

    final countryRank = camera.zoom < 1.7 ? 2 : (camera.zoom < 5 ? 4 : 8);
    for (final place in layer.countries) {
      if (place.rank <= countryRank) caption(place, true);
    }
    if (camera.zoom >= _detailZoom) {
      final cityRank = camera.zoom < 5 ? 3 : (camera.zoom < 10 ? 6 : 12);
      for (final place in layer.cities) {
        if (place.rank <= cityRank) caption(place, false);
        if (count >= 32) break;
      }
    }
    canvas.restore();
  }

  @override
  bool shouldRepaint(_WorldPainter old) =>
      old.layer != layer ||
      old.camera != camera ||
      old.clusters != clusters ||
      old.brightness != brightness ||
      old.language != language ||
      old.labelStyle != labelStyle ||
      old.textScaler != textScaler;
}
