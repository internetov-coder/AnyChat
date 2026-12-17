import 'package:xml/xml.dart';

/// SVG input is restricted to local vector data. No CSS, external resources,
/// XML entities, embedded HTML or executable attributes are accepted.
String? validatedChatSvg(String source) {
  if (source.length > 48000) return null;
  final content = source.trim().replaceFirst(_xmlDeclaration, '');
  if (content.contains('<?') || _xmlDocumentType.hasMatch(content)) {
    return null;
  }
  try {
    final document = XmlDocument.parse(content);
    final root = document.rootElement;
    if (root.name.qualified != 'svg') return null;
    final definitions = <String, String>{};
    final references = <(String, String)>[];
    var count = 0;
    for (final element in [root].followedBy(root.descendantElements)) {
      if (++count > 360 || !_elements.contains(element.name.qualified)) {
        return null;
      }
      final id = element.getAttribute('id');
      if (id != null) {
        if (definitions.containsKey(id)) return null;
        definitions[id] = element.name.qualified;
      }
      for (final attribute in element.attributes) {
        final key = attribute.name.qualified;
        final value = attribute.value.trim();
        if (!_attributes.contains(key) || value.length > 18000) return null;
        if (key == 'xmlns' && value != 'http://www.w3.org/2000/svg') {
          return null;
        }
        if (key == 'xmlns:xlink' && value != 'http://www.w3.org/1999/xlink') {
          return null;
        }
        if (const {
          'fill',
          'stroke',
          'clip-path',
          'mask',
          'marker-start',
          'marker-mid',
          'marker-end',
        }.contains(key)) {
          if (value.toLowerCase().contains('url')) {
            final target = _paintReference.firstMatch(value)?.group(1);
            if (target == null ||
                element.ancestors.whereType<XmlElement>().any(
                  (parent) => _definitionTags.contains(parent.name.qualified),
                ) ||
                _definitionTags.contains(element.name.qualified)) {
              return null;
            }
            references.add((key, target));
          }
        } else if (key != 'xmlns' &&
            key != 'xmlns:xlink' &&
            (value.contains('://') || value.toLowerCase().contains('url('))) {
          return null;
        }
      }
    }
    for (final (attribute, id) in references) {
      final tag = definitions[id];
      if (!(switch (attribute) {
        'fill' ||
        'stroke' => tag == 'linearGradient' || tag == 'radialGradient',
        'clip-path' => tag == 'clipPath',
        'mask' => tag == 'mask',
        _ => tag == 'marker',
      })) {
        return null;
      }
    }
    final viewBox = root.getAttribute('viewBox');
    if (viewBox != null) {
      final parts = viewBox
          .trim()
          .split(RegExp(r'[\s,]+'))
          .map(double.tryParse)
          .toList();
      if (parts.length != 4 ||
          parts.any((n) => n == null || !n.isFinite || n.abs() > 1e6) ||
          parts[2]! <= 0 ||
          parts[3]! <= 0) {
        return null;
      }
    }
    return root.toXmlString();
  } on XmlException {
    return null;
  } on StateError {
    return null;
  }
}

final _paintReference = RegExp(r'^url\(#([a-zA-Z_][\w.-]{0,90})\)$');
final _xmlDeclaration = RegExp(r'^<\?xml\s+[^?]{1,140}\?>');
final _xmlDocumentType = RegExp(
  r'<!\s*(?:DOCTYPE|ENTITY)',
  caseSensitive: false,
);
const _definitionTags = {
  'defs',
  'clipPath',
  'mask',
  'marker',
  'linearGradient',
  'radialGradient',
};
const _elements = {
  'svg',
  'g',
  'defs',
  'path',
  'rect',
  'circle',
  'ellipse',
  'line',
  'polygon',
  'polyline',
  'text',
  'tspan',
  'title',
  'desc',
  'linearGradient',
  'radialGradient',
  'stop',
  'clipPath',
  'mask',
  'marker',
};
const _attributes = {
  'xmlns',
  'xmlns:xlink',
  'viewBox',
  'width',
  'height',
  'id',
  'preserveAspectRatio',
  'x',
  'y',
  'x1',
  'x2',
  'y1',
  'y2',
  'rx',
  'ry',
  'cx',
  'cy',
  'r',
  'fx',
  'fy',
  'fr',
  'dx',
  'dy',
  'd',
  'points',
  'transform',
  'opacity',
  'fill',
  'fill-opacity',
  'fill-rule',
  'stroke',
  'stroke-width',
  'stroke-opacity',
  'stroke-linecap',
  'stroke-linejoin',
  'stroke-miterlimit',
  'stroke-dasharray',
  'stroke-dashoffset',
  'clip-path',
  'clip-rule',
  'mask',
  'maskUnits',
  'maskContentUnits',
  'clipPathUnits',
  'gradientUnits',
  'gradientTransform',
  'spreadMethod',
  'offset',
  'stop-color',
  'stop-opacity',
  'marker-start',
  'marker-mid',
  'marker-end',
  'markerWidth',
  'markerHeight',
  'markerUnits',
  'refX',
  'refY',
  'orient',
  'font-size',
  'font-family',
  'font-weight',
  'font-style',
  'text-anchor',
  'dominant-baseline',
  'xml:space',
  'color',
};

/// Adds paint only where an SVG leaves it implicit. Explicit and inherited
/// fills, strokes and gradient references keep their original values.
String paletteChatSvg(String source, List<String> palette, String ink) {
  final root = XmlDocument.parse(source).rootElement;
  var index = 0;
  for (final element in root.descendantElements) {
    final tag = element.name.local;
    if (!_drawable.contains(tag) && tag != 'text') continue;
    final chain = [element]
        .followedBy(element.ancestors.whereType<XmlElement>());
    if (chain.any((node) => _definitionTags.contains(node.name.local))) {
      continue;
    }
    if (chain.any(
      (node) =>
          node.getAttribute('fill') != null ||
          node.getAttribute('stroke') != null,
    )) {
      continue;
    }
    if (tag == 'text') {
      element.setAttribute('fill', ink);
    } else {
      final color = palette[index++ % palette.length];
      if (tag == 'line' || tag == 'polyline') {
        element.setAttribute('stroke', color);
        element.setAttribute('fill', 'none');
      } else {
        element.setAttribute('fill', color);
      }
    }
  }
  return root.toXmlString();
}

const _drawable = {
  'path',
  'rect',
  'circle',
  'ellipse',
  'line',
  'polygon',
  'polyline',
};
