import 'package:flutter/material.dart';

/// Data hues keep the same ordering across components. Only their contrast
/// variant changes with the brightness of the canvas.
class VisualizationPalette {
  const VisualizationPalette(this.brightness);

  final Brightness brightness;
  bool get _dark => brightness == Brightness.dark;

  static const _lightColors = [
    0xff1261bd,
    0xffb84608,
    0xff00785e,
    0xff903c9c,
    0xffa02450,
    0xff236e84,
    0xff76570a,
    0xff4f50a5,
    0xffa52631,
    0xff496412,
    0xff6c4b34,
    0xff45257b,
  ];
  static const _darkColors = [
    0xff74b5ff,
    0xffffa06b,
    0xff48d9ac,
    0xffe393f1,
    0xffff8ab0,
    0xff6ed3ef,
    0xffefc85e,
    0xffa9aaff,
    0xffff9192,
    0xffb5d56d,
    0xffdea489,
    0xffc6a3ff,
  ];

  Color series(int index) {
    final colors = _dark ? _darkColors : _lightColors;
    return Color(colors[index % colors.length]);
  }

  List<Color> resolve(List<int?> explicit) {
    final defaults = _dark ? _darkColors : _lightColors;
    final used = {...explicit.nonNulls};
    return List.generate(explicit.length, (index) {
      if (explicit[index] case final color?) return Color(color);
      for (var offset = 0; offset < defaults.length; offset++) {
        final candidate = defaults[(index + offset) % defaults.length];
        if (used.add(candidate)) return Color(candidate);
      }
      return series(index);
    }, growable: false);
  }

  List<Color> heatColors(List<int?> explicit) {
    const defaults = [0xff25469c, 0xff228c8d, 0xfff3d44d];
    return [
      for (
        var i = 0;
        i < (explicit.length >= 2 ? explicit.length : defaults.length);
        i++
      )
        Color(explicit.elementAtOrNull(i) ?? defaults[i % defaults.length]),
    ];
  }

  List<String> hexColors(List<int?> explicit) =>
      resolve([for (var i = 0; i < 12; i++) explicit.elementAtOrNull(i)])
          .map(visualizationHex)
          .toList();
}

Color heatValue(List<Color> stops, double fraction) {
  final position = fraction.clamp(0.0, 1.0) * (stops.length - 1);
  final left = position.floor();
  if (left == stops.length - 1) return stops.last;
  return Color.lerp(stops[left], stops[left + 1], position - left)!;
}

String visualizationHex(Color color) =>
    '#${(color.toARGB32() & 0xffffff).toRadixString(16).padLeft(6, '0')}';

Color? visualizationOutline(Color data, Color background) {
  final a = data.computeLuminance();
  final b = background.computeLuminance();
  final ratio = a > b ? (a + .05) / (b + .05) : (b + .05) / (a + .05);
  if (ratio >= 2.3) return null;
  return b > .4 ? const Color(0xff202124) : const Color(0xfffafafa);
}
