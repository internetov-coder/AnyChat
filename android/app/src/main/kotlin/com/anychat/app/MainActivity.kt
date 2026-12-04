package com.anychat.app

import android.content.Intent
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {
    private var workspace: AgentWorkspace? = null
    private var environment: TermuxEnvironment? = null
    private var channels: List<MethodChannel> = emptyList()

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val messenger = flutterEngine.dartExecutor.binaryMessenger
        val workspace = AgentWorkspace(this).also { this.workspace = it }
        val environment = TermuxEnvironment(this).also { this.environment = it }
        channels = listOf(
            MethodChannel(messenger, "anychat/workspace").also {
                it.setMethodCallHandler(workspace::handle)
            },
            MethodChannel(messenger, "anychat/environment").also {
                it.setMethodCallHandler(environment::handle)
            },
        )
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (workspace?.picked(requestCode, resultCode, data) == true) return
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        if (environment?.permissionResult(requestCode, grantResults) == true) return
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        channels.forEach { it.setMethodCallHandler(null) }
        workspace?.close()
        environment?.close()
        super.cleanUpFlutterEngine(flutterEngine)
    }
}
