final _hex = RegExp(r'^#?([a-fA-F0-9]{3}|[a-fA-F0-9]{6})$');

/// Opaque sRGB, independent of the app's theme.
int? visualizationColor(Object? value) {
  if (value is! String) return null;
  final hex = _hex.firstMatch(value.trim())?.group(1);
  if (hex == null) return null;
  final rgb = hex.length == 3
      ? hex.split('').map((digit) => '$digit$digit').join()
      : hex;
  return 0xff000000 | int.parse(rgb, radix: 16);
}

List<int?> visualizationColors(Object? raw, {int limit = 32}) {
  if (raw is! List || raw.length > limit) return const [];
  return List.unmodifiable(raw.map(visualizationColor));
}
