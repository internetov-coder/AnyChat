import 'dart:convert';

import 'chat_math.dart';
import 'visualization_color.dart';

enum ChatUiKind {
  text,
  card,
  column,
  list,
  tabs,
  button,
  slider,
  toggle,
  input,
  form,
  table,
  progress,
  calculator,
  quiz,
  simulation,
  gallery,
  map,
}

sealed class ChatUiNode {
  const ChatUiNode(this.kind);
  final ChatUiKind kind;
}

class UiText extends ChatUiNode {
  const UiText(this.text) : super(ChatUiKind.text);
  final String text;
}

class UiGroup extends ChatUiNode {
  const UiGroup(super.kind, this.title, this.children);
  final String? title;
  final List<ChatUiNode> children;
}

class UiTabs extends ChatUiNode {
  const UiTabs(this.tabs) : super(ChatUiKind.tabs);
  final List<({String label, ChatUiNode child})> tabs;
}

class UiControl extends ChatUiNode {
  const UiControl(
    super.kind,
    this.id,
    this.label,
    this.value, {
    this.min,
    this.max,
    this.divisions,
    this.numeric = false,
  });
  final String id, label;
  final Object value;
  final double? min, max;
  final int? divisions;
  final bool numeric;
}

enum ChatUiAction { reset, set, copy }

class UiButton extends ChatUiNode {
  const UiButton(this.label, this.action, {this.target, this.value})
    : super(ChatUiKind.button);
  final String label;
  final ChatUiAction action;
  final String? target;
  final Object? value;
}

class UiTable extends ChatUiNode {
  const UiTable(this.columns, this.rows) : super(ChatUiKind.table);
  final List<String> columns;
  final List<List<String>> rows;
}

class UiProgress extends ChatUiNode {
  const UiProgress(this.label, this.value, this.binding)
    : super(ChatUiKind.progress);
  final String label;
  final double value;
  final String? binding;
}

class UiCalculation extends ChatUiNode {
  const UiCalculation(super.kind, this.title, this.formula, this.inputs);
  final String title, formula;
  final List<UiControl> inputs;
}

class UiQuiz extends ChatUiNode {
  const UiQuiz(this.question, this.options, this.answer, this.explanation)
    : super(ChatUiKind.quiz);
  final String question, explanation;
  final List<String> options;
  final int answer;
}

class UiGallery extends ChatUiNode {
  const UiGallery(this.title, this.images) : super(ChatUiKind.gallery);
  final String title;
  final List<({Uri url, String label})> images;
}

typedef UiMapMarker = ({
  double lat,
  double lon,
  String label,
  int? color,
  String? description,
});

class UiMap extends ChatUiNode {
  const UiMap(this.title, this.markers) : super(ChatUiKind.map);
  final String title;
  final List<UiMapMarker> markers;
}

class ChatUiDocument {
  const ChatUiDocument(this.root, this.controls, this.formulas);
  final ChatUiNode root;
  final Map<String, UiControl> controls;
  final Map<UiCalculation, MathFormula> formulas;

  static ChatUiDocument? parse(String source) {
    if (source.length > 28000) return null;
    try {
      final json = _Schema.object(jsonDecode(source), ['version', 'root']);
      if (json['version'] != 1) return null;
      final schema = _Schema();
      final root = schema.node(json['root'], 0);
      return schema.finish(root);
    } on FormatException {
      return null;
    }
  }
}

class _Schema {
  final _controls = <String, UiControl>{};
  final _calculations = <UiCalculation>[];
  final _buttons = <UiButton>[];
  final _progress = <UiProgress>[];
  int _count = 0;

  static Never invalid() => throw const FormatException('Invalid AnyChat UI');
  static Map<String, dynamic> object(Object? data, List<String> fields) {
    if (data is! Map<String, dynamic> ||
        data.keys.any((key) => !fields.contains(key))) {
      invalid();
    }
    return data;
  }

  static String string(Object? data, [int max = 180]) {
    if (data is! String || data.trim().isEmpty || data.length > max) invalid();
    return data;
  }

  static String? optional(Object? data) => data == null ? null : string(data);
  static String id(Object? data) {
    final value = string(data, 24);
    if (!RegExp(r'^[a-zA-Z][a-zA-Z0-9_]*$').hasMatch(value)) invalid();
    return value;
  }

  static List list(Object? data, int min, int max) {
    if (data is! List || data.length < min || data.length > max) invalid();
    return data;
  }

  static double number(Object? data, [double min = -1e9, double max = 1e9]) {
    if (data is! num || !data.isFinite || data < min || data > max) invalid();
    return data.toDouble();
  }

  static bool flag(Object? data) {
    if (data is! bool) invalid();
    return data;
  }

  ChatUiNode node(Object? raw, int depth) {
    if (depth > 8 || ++_count > 96 || raw is! Map<String, dynamic>) invalid();
    final name = raw['type'];
    final kind = ChatUiKind.values.where((e) => e.name == name).firstOrNull;
    if (kind == null) invalid();
    Map<String, dynamic> fields(List<String> keys) =>
        object(raw, ['type', ...keys]);
    ChatUiNode child(Object? value) => node(value, depth + 1);

    switch (kind) {
      case ChatUiKind.text:
        return UiText(string(fields(['text'])['text'], 3000));
      case ChatUiKind.card:
      case ChatUiKind.column:
      case ChatUiKind.list:
      case ChatUiKind.form:
        final data = fields(['title', 'children']);
        return UiGroup(
          kind,
          optional(data['title']),
          list(data['children'], 1, 24).map(child).toList(),
        );
      case ChatUiKind.tabs:
        return UiTabs(
          list(fields(['tabs'])['tabs'], 2, 6).map((item) {
            final tab = object(item, ['label', 'child']);
            return (
              label: string(tab['label'], 40),
              child: child(tab['child']),
            );
          }).toList(),
        );
      case ChatUiKind.slider:
      case ChatUiKind.toggle:
      case ChatUiKind.input:
        final data = fields(switch (kind) {
          ChatUiKind.slider => ['id', 'label', 'value', 'min', 'max', 'step'],
          ChatUiKind.input => ['id', 'label', 'value', 'numeric'],
          _ => ['id', 'label', 'value'],
        });
        final key = id(data['id']);
        if (_controls.containsKey(key)) invalid();
        final label = string(data['label']);
        final UiControl control;
        if (kind == ChatUiKind.slider) {
          final min = number(data['min']), max = number(data['max']);
          if (min >= max) invalid();
          final step = data['step'];
          int? divisions;
          if (step != null) {
            final amount = number(step, 1e-9, max - min);
            final steps = (max - min) / amount;
            if (steps > 500 || (steps.round() - steps).abs() > 1e-7) invalid();
            divisions = steps.round();
          }
          control = UiControl(
            kind,
            key,
            label,
            number(data['value'], min, max),
            min: min,
            max: max,
            divisions: divisions,
          );
        } else if (kind == ChatUiKind.toggle) {
          control = UiControl(kind, key, label, flag(data['value'] ?? false));
        } else {
          final numeric = flag(data['numeric'] ?? false);
          final value = data['value'] ?? (numeric ? 0 : '');
          if (!numeric && (value is! String || value.length > 300)) invalid();
          control = UiControl(
            kind,
            key,
            label,
            numeric ? number(value).toString() : value,
            numeric: numeric,
          );
        }
        _controls[key] = control;
        return control;
      case ChatUiKind.button:
        final data = fields(['label', 'action']);
        final label = string(data['label']);
        final action = object(data['action'], ['type', 'target', 'value']);
        final button = switch (action['type']) {
          'reset' when action.length == 1 => UiButton(
            label,
            ChatUiAction.reset,
          ),
          'copy' when action.length == 2 => UiButton(
            label,
            ChatUiAction.copy,
            value: string(action['value'], 4000),
          ),
          'set' when action.length == 3 => UiButton(
            label,
            ChatUiAction.set,
            target: id(action['target']),
            value: action['value'],
          ),
          _ => invalid(),
        };
        _buttons.add(button);
        return button;
      case ChatUiKind.table:
        final data = fields(['columns', 'rows']);
        final columns = list(
          data['columns'],
          1,
          8,
        ).map((value) => string(value, 80)).toList();
        return UiTable(
          columns,
          list(data['rows'], 1, 40)
              .map(
                (line) => list(line, columns.length, columns.length)
                    .map(
                      (value) => value is num
                          ? number(value).toString()
                          : string(value, 250),
                    )
                    .toList(),
              )
              .toList(),
        );
      case ChatUiKind.progress:
        final data = fields(['label', 'value', 'binding']);
        if (data.containsKey('binding') == data.containsKey('value')) invalid();
        final progress = UiProgress(
          string(data['label']),
          number(data['value'] ?? 0, 0, 1),
          data['binding'] == null ? null : id(data['binding']),
        );
        _progress.add(progress);
        return progress;
      case ChatUiKind.calculator:
      case ChatUiKind.simulation:
        final data = fields(['title', 'formula', 'inputs']);
        final controls =
            (data['inputs'] == null ? const [] : list(data['inputs'], 1, 8))
                .map(child)
                .toList();
        if (controls.any((control) => control is! UiControl) ||
            (kind == ChatUiKind.simulation && controls.isEmpty)) {
          invalid();
        }
        final result = UiCalculation(
          kind,
          string(data['title']),
          string(data['formula'], 360),
          controls.cast<UiControl>(),
        );
        _calculations.add(result);
        return result;
      case ChatUiKind.quiz:
        final data = fields(['question', 'options', 'answer', 'explanation']);
        final options = list(
          data['options'],
          2,
          8,
        ).map((value) => string(value, 250)).toList();
        final answer = data['answer'];
        if (answer is! int || answer < 0 || answer >= options.length) invalid();
        return UiQuiz(
          string(data['question'], 450),
          options,
          answer,
          string(data['explanation'], 1000),
        );
      case ChatUiKind.gallery:
        final data = fields(['title', 'images']);
        return UiGallery(
          string(data['title']),
          list(data['images'], 1, 8).map((raw) {
            final image = object(raw, ['url', 'label']);
            final url = Uri.tryParse(string(image['url'], 2000));
            if (url == null ||
                url.scheme != 'https' ||
                url.userInfo.isNotEmpty ||
                url.port != 443 ||
                !RegExp(
                  r'^(?:[a-z0-9-]+\.)+[a-z]{2,63}$',
                  caseSensitive: false,
                ).hasMatch(url.host) ||
                url.host.endsWith('.local') ||
                url.host.endsWith('.localhost')) {
              invalid();
            }
            return (url: url, label: string(image['label']));
          }).toList(),
        );
      case ChatUiKind.map:
        final data = fields(['title', 'markers']);
        return UiMap(
          string(data['title']),
          list(data['markers'], 1, 32).map((raw) {
            final point = object(raw, [
              'lat',
              'lon',
              'label',
              'color',
              'description',
            ]);
            return (
              lat: number(point['lat'], -90, 90),
              lon: number(point['lon'], -180, 180),
              label: string(point['label']),
              color: visualizationColor(point['color']),
              description: point['description'] == null
                  ? null
                  : string(point['description'], 360),
            );
          }).toList(),
        );
    }
  }

  ChatUiDocument finish(ChatUiNode root) {
    for (final button in _buttons.where(
      (button) => button.action == ChatUiAction.set,
    )) {
      final field = _controls[button.target];
      if (field == null) invalid();
      switch (field.kind) {
        case ChatUiKind.slider:
          number(button.value, field.min!, field.max!);
        case ChatUiKind.toggle:
          flag(button.value);
        case ChatUiKind.input:
          if (field.numeric) {
            number(button.value);
          } else if (button.value is! String ||
              (button.value as String).length > 300) {
            invalid();
          }
        default:
          invalid();
      }
    }
    for (final progress in _progress) {
      if (progress.binding == null) continue;
      final field = _controls[progress.binding];
      if (field == null ||
          (field.kind != ChatUiKind.slider && !field.numeric)) {
        invalid();
      }
    }
    final variables = {
      for (final field in _controls.values)
        if (field.kind == ChatUiKind.slider || field.numeric) field.id,
    };
    final formulas = <UiCalculation, MathFormula>{};
    for (final calculation in _calculations) {
      final formula = MathFormula.parse(
        calculation.formula,
        variables: variables,
      );
      if (formula == null) invalid();
      formulas[calculation] = formula;
    }
    return ChatUiDocument(
      root,
      Map.unmodifiable(_controls),
      Map.unmodifiable(formulas),
    );
  }
}
