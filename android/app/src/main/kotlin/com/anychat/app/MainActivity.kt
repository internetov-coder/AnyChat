package com.anychat.app

import android.content.Intent
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.io.File

class MainActivity : FlutterActivity() {
    private var workspace: AgentWorkspace? = null
    private var environment: LinuxEnvironment? = null
    private var media: ChatMedia? = null
    private var mermaid: MermaidRenderer? = null
    private var channels: List<MethodChannel> = emptyList()

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val messenger = flutterEngine.dartExecutor.binaryMessenger
        val workspace = AgentWorkspace(this).also { this.workspace = it }
        val environment = LinuxEnvironment(this).also { this.environment = it }
        val media = ChatMedia(this).also { this.media = it }
        val mermaid = MermaidRenderer(this).also { this.mermaid = it }
        channels = listOf(
            MethodChannel(messenger, "anychat/skills").also { channel ->
                channel.setMethodCallHandler { call, result ->
                    if (call.method == "directory") result.success(File(filesDir, "skills").path)
                    else result.notImplemented()
                }
            },
            MethodChannel(messenger, "anychat/workspace").also {
                it.setMethodCallHandler(workspace::handle)
            },
            MethodChannel(messenger, "anychat/environment").also {
                it.setMethodCallHandler(environment::handle)
            },
            MethodChannel(messenger, "anychat/mermaid").also {
                it.setMethodCallHandler(mermaid::handle)
            },
            MethodChannel(messenger, "anychat/chat-media").also {
                it.setMethodCallHandler(media::handle)
            },
        )
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (workspace?.picked(requestCode, resultCode, data) == true) return
        if (media?.picked(requestCode, resultCode, data) == true) return
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        channels.forEach { it.setMethodCallHandler(null) }
        workspace?.close()
        environment?.close()
        media?.close()
        mermaid?.close()
        super.cleanUpFlutterEngine(flutterEngine)
    }
}
