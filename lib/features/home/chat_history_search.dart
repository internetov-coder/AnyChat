import 'dart:async';

import 'package:flutter/material.dart';

import '../../core/widgets/expressive_loader.dart';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../app_providers.dart';
import '../../core/widgets/screen_notice.dart';
import '../../l10n/app_localizations.dart';
import '../chat/domain/models.dart';
import '../chat/state/current_chat.dart';

class ChatHistorySearch extends ConsumerStatefulWidget {
  const ChatHistorySearch({super.key, this.projectId});

  final int? projectId;

  @override
  ConsumerState<ChatHistorySearch> createState() => _ChatHistorySearchState();
}

class _ChatHistorySearchState extends ConsumerState<ChatHistorySearch> {
  final _field = TextEditingController();
  Timer? _delay;
  Future<List<ChatSearchHit>>? _results;
  bool _opening = false;

  void _schedule(String text) {
    _delay?.cancel();
    if (text.trim().isEmpty) {
      setState(() => _results = null);
      return;
    }
    _delay = Timer(const Duration(milliseconds: 180), () {
      setState(() {
        _results = ref
            .read(chatRepositoryProvider)
            .search(text, projectId: widget.projectId);
      });
    });
  }

  Future<void> _open(ChatSearchHit item) async {
    if (_opening) return;
    setState(() => _opening = true);
    try {
      final repository = ref.read(chatRepositoryProvider);
      if (await repository.getChat(item.chatId) == null) {
        throw StateError('Chat removed');
      }
      final branch = item.branchId;
      final message = item.messageId;
      if (branch != null) await repository.setActiveBranch(item.chatId, branch);
      if (!mounted) return;
      ref
          .read(currentChatProvider.notifier)
          .open(
            item.chatId,
            jump: branch == null || message == null
                ? null
                : (chatId: item.chatId, branchId: branch, messageId: message),
          );
      Navigator.of(context).pop();
    } catch (_) {
      if (!mounted) return;
      setState(() => _opening = false);
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(AppLocalizations.of(context).errNoChat)),
      );
    }
  }

  @override
  void dispose() {
    _delay?.cancel();
    _field.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final scheme = Theme.of(context).colorScheme;
    return Scaffold(
      appBar: AppBar(title: Text(l10n.chatSearchTitle)),
      body: SafeArea(
        child: Column(
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(16, 4, 16, 12),
              child: TextField(
                controller: _field,
                onChanged: _schedule,
                autofocus: true,
                textInputAction: TextInputAction.search,
                decoration: InputDecoration(
                  prefixIcon: const Icon(Icons.search_rounded),
                  hintText: l10n.chatSearchHint,
                  suffixIcon: IconButton(
                    tooltip: l10n.clearSearch,
                    onPressed: () {
                      _field.clear();
                      _schedule('');
                    },
                    icon: const Icon(Icons.close_rounded),
                  ),
                ),
              ),
            ),
            if (_opening) const LinearProgressIndicator(minHeight: 2),
            Expanded(
              child: FutureBuilder<List<ChatSearchHit>>(
                future: _results,
                builder: (context, snapshot) {
                  if (snapshot.hasError) {
                    return Center(
                      child: ScreenNotice(
                        icon: Icons.error_outline_rounded,
                        message: l10n.chatSearchFailed,
                        isError: true,
                        action: OutlinedButton(
                          onPressed: () => _schedule(_field.text),
                          child: Text(l10n.retry),
                        ),
                      ),
                    );
                  }
                  if (snapshot.connectionState == ConnectionState.waiting &&
                      !snapshot.hasData) {
                    return const Center(child: ExpressiveLoader());
                  }
                  final results = snapshot.data;
                  if (results == null || results.isEmpty) {
                    return Center(
                      child: Padding(
                        padding: const EdgeInsets.all(16),
                        child: Text(
                          results == null
                              ? l10n.chatSearchHint
                              : l10n.chatSearchEmpty,
                          textAlign: TextAlign.center,
                        ),
                      ),
                    );
                  }
                  return ListView.separated(
                    keyboardDismissBehavior:
                        ScrollViewKeyboardDismissBehavior.onDrag,
                    padding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
                    itemCount: results.length,
                    separatorBuilder: (_, _) => const SizedBox(height: 2),
                    itemBuilder: (context, index) {
                      final item = results[index];
                      return Material(
                        color: scheme.surfaceContainerLow,
                        borderRadius: BorderRadius.circular(14),
                        clipBehavior: Clip.antiAlias,
                        child: ListTile(
                          enabled: !_opening,
                          leading: Icon(
                            item.excerpt == null
                                ? Icons.forum_outlined
                                : Icons.notes_rounded,
                          ),
                          title: Text(
                            item.title,
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                          ),
                          subtitle: item.excerpt == null
                              ? null
                              : Text(
                                  item.excerpt!,
                                  maxLines: 3,
                                  overflow: TextOverflow.ellipsis,
                                ),
                          onTap: () => _open(item),
                        ),
                      );
                    },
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
