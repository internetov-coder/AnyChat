import 'dart:convert';

import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';

import '../../../../core/widgets/expressive_loader.dart';

import '../../../../l10n/app_localizations.dart';
import '../../data/chat_media.dart';

Future<void> showPdfPreview(
  BuildContext context, {
  required String name,
  required Future<String?> Function() load,
  int initialPage = 1,
}) => showDialog<void>(
  context: context,
  builder: (context) =>
      _PdfPreview(name: name, load: load, initialPage: initialPage),
);

class _PdfPreview extends StatefulWidget {
  const _PdfPreview({
    required this.name,
    required this.load,
    required this.initialPage,
  });

  final String name;
  final Future<String?> Function() load;
  final int initialPage;

  @override
  State<_PdfPreview> createState() => _PdfPreviewState();
}

class _PdfPreviewState extends State<_PdfPreview> {
  late int _page;
  late final Future<Uint8List> _bytes;
  late Future<({Uint8List image, int count})> _rendered;

  @override
  void initState() {
    super.initState();
    _page = widget.initialPage;
    _bytes = widget.load().then((payload) {
      if (payload == null || payload.isEmpty) {
        throw const FormatException('Missing PDF');
      }
      return compute(base64Decode, payload);
    });
    _rendered = _render(_page);
  }

  Future<({Uint8List image, int count})> _render(int page) async =>
      ChatMedia.renderPdf(await _bytes, page);

  void _move(int page) => setState(() {
    _page = page;
    _rendered = _render(page);
  });

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    return Dialog(
      clipBehavior: Clip.antiAlias,
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 720, maxHeight: 840),
        child: Column(
          children: [
            ListTile(
              title: Text(
                widget.name,
                maxLines: 2,
                overflow: TextOverflow.ellipsis,
              ),
              trailing: IconButton(
                tooltip: l10n.cancel,
                onPressed: Navigator.of(context).pop,
                icon: const Icon(Icons.close_rounded),
              ),
            ),
            Expanded(
              child: FutureBuilder(
                future: _rendered,
                builder: (context, snapshot) {
                  final data = snapshot.data;
                  if (snapshot.connectionState != ConnectionState.done) {
                    return Center(
                      child: ExpressiveLoader(semanticsLabel: l10n.loading),
                    );
                  }
                  if (data == null) {
                    return Center(
                      child: Padding(
                        padding: const EdgeInsets.all(16),
                        child: Text(
                          l10n.pdfReadFailed,
                          textAlign: TextAlign.center,
                        ),
                      ),
                    );
                  }
                  return Column(
                    children: [
                      Expanded(
                        child: InteractiveViewer(
                          maxScale: 4,
                          child: Center(
                            child: Image.memory(
                              data.image,
                              fit: BoxFit.contain,
                            ),
                          ),
                        ),
                      ),
                      Row(
                        mainAxisAlignment: MainAxisAlignment.center,
                        children: [
                          IconButton(
                            tooltip: l10n.pdfPreviousPage,
                            onPressed: _page > 1
                                ? () => _move(_page - 1)
                                : null,
                            icon: const Icon(Icons.chevron_left_rounded),
                          ),
                          Text('$_page / ${data.count}'),
                          IconButton(
                            tooltip: l10n.pdfNextPage,
                            onPressed: _page < data.count
                                ? () => _move(_page + 1)
                                : null,
                            icon: const Icon(Icons.chevron_right_rounded),
                          ),
                        ],
                      ),
                    ],
                  );
                },
              ),
            ),
          ],
        ),
      ),
    );
  }
}
