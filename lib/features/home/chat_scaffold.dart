import 'package:flutter/material.dart';

import 'chat_drawer.dart';

class ChatScaffold extends StatefulWidget {
  const ChatScaffold({super.key, required this.appBar, required this.body});

  final PreferredSizeWidget appBar;
  final Widget body;

  @override
  State<ChatScaffold> createState() => _ChatScaffoldState();
}

class _ChatScaffoldState extends State<ChatScaffold> {
  final _scaffold = GlobalKey<ScaffoldState>();
  bool _drawerOpen = false;

  @override
  Widget build(BuildContext context) => PopScope(
    canPop: !_drawerOpen,
    onPopInvokedWithResult: (didPop, _) {
      if (!didPop && _drawerOpen) _scaffold.currentState?.closeDrawer();
    },
    child: Scaffold(
      key: _scaffold,
      appBar: widget.appBar,
      body: widget.body,
      drawer: const ChatDrawer(),
      onDrawerChanged: (open) {
        if (_drawerOpen != open) setState(() => _drawerOpen = open);
      },
    ),
  );
}
