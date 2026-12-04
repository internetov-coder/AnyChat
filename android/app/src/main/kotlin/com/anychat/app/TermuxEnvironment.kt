package com.anychat.app

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.util.UUID

internal class TermuxEnvironment(private val activity: Activity) {
    private val handler = Handler(Looper.getMainLooper())
    private var permission: MethodChannel.Result? = null
    private var running: (() -> Unit)? = null
    private var verified = false

    fun handle(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "permission" -> {
                if (!termuxInstalled()) {
                    result.error("termux_missing", null, null)
                } else if (activity.checkSelfPermission(runPermission) == PackageManager.PERMISSION_GRANTED) {
                    result.success(true)
                } else if (permission == null) {
                    permission = result
                    activity.requestPermissions(arrayOf(runPermission), permissionRequest)
                } else {
                    result.error("busy", null, null)
                }
            }
            "probe" -> {
                verified = false
                run(result, listOf("proot", "-r", "/", "/system/bin/true"), 15) { verified = it }
            }
            else -> {
                if (!verified) {
                    result.error("probe_required", null, null)
                    return
                }
                val distro = call.argument<String>("distro")
                val image = when (distro) {
                    "alpine" -> "alpine:3.23"
                    "debian" -> "debian:trixie-slim"
                    else -> {
                        result.error("distro", null, null)
                        return
                    }
                }
                val alias = "anychat-$distro"
                val login = listOf("proot-distro", "login", "--isolated", alias, "--")
                when (call.method) {
                    "status" -> run(result, login + listOf("/bin/true"), 20)
                    "install" -> run(result, listOf("proot-distro", "install", "--name", alias, image), 900)
                    "remove" -> run(result, listOf("proot-distro", "remove", alias), 180)
                    "package" -> {
                        val name = call.argument<String>("package").orEmpty()
                        if (name.length > 100 || !packageName.matches(name)) {
                            result.error("package_name", null, null)
                            return
                        }
                        val command = if (distro == "alpine") {
                            login + listOf("/sbin/apk", "add", "--no-cache", name)
                        } else {
                            login + listOf(
                                "/bin/sh", "-c",
                                "apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends $name",
                            )
                        }
                        run(result, command, 600)
                    }
                    else -> result.notImplemented()
                }
            }
        }
    }

    private fun termuxInstalled(): Boolean {
        return try {
            @Suppress("DEPRECATION")
            activity.packageManager.getPackageInfo("com.termux", 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun permissionResult(request: Int, grants: IntArray): Boolean {
        if (request != permissionRequest) return false
        permission?.success(grants.firstOrNull() == PackageManager.PERMISSION_GRANTED)
        permission = null
        return true
    }

    private fun run(
        result: MethodChannel.Result,
        args: List<String>,
        timeout: Int,
        completed: (Boolean) -> Unit = {},
    ) {
        if (running != null) {
            result.error("busy", null, null)
            return
        }
        val action = "${activity.packageName}.TERMUX_RESULT.${UUID.randomUUID()}"
        val callback = Intent(action).setPackage(activity.packageName)
        val flags = PendingIntent.FLAG_ONE_SHOT or
            if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pending = PendingIntent.getBroadcast(activity, 0, callback, flags)
        lateinit var receiver: BroadcastReceiver
        lateinit var expiry: Runnable
        fun clear() {
            handler.removeCallbacks(expiry)
            runCatching { activity.unregisterReceiver(receiver) }
            pending.cancel()
            running = null
        }
        expiry = Runnable {
            clear()
            result.error("termux_timeout", null, null)
        }
        receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val bundle = intent.getBundleExtra("result")
                clear()
                if (bundle == null) {
                    result.error("termux_result", null, null)
                    return
                }
                val error = bundle.getInt("err", -1)
                val exit = bundle.getInt("exitCode", -1)
                val diagnostic = listOfNotNull(
                    bundle.getString("stdout"),
                    bundle.getString("stderr"),
                    bundle.getString("errmsg"),
                ).joinToString("\n").trim().takeLast(2000)
                val ok = error == -1 && exit == 0
                completed(ok)
                result.success(mapOf("ok" to ok, "output" to diagnostic))
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                activity.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                activity.registerReceiver(receiver, IntentFilter(action))
            }
            running = {
                clear()
                result.error("termux_closed", null, null)
            }
            handler.postDelayed(expiry, (timeout + 20L) * 1000L)
            val command = Intent("com.termux.RUN_COMMAND")
                .setClassName("com.termux", "com.termux.app.RunCommandService")
                .putExtra("com.termux.RUN_COMMAND_PATH", "$prefix/bin/timeout")
                .putExtra(
                    "com.termux.RUN_COMMAND_ARGUMENTS",
                    (listOf("${timeout}s", "$prefix/bin/${args.first()}") + args.drop(1)).toTypedArray(),
                )
                .putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
                .putExtra("com.termux.RUN_COMMAND_LABEL", "AnyChat")
                .putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pending)
            checkNotNull(activity.startService(command)) { "Termux RunCommandService is unavailable" }
        } catch (error: Exception) {
            clear()
            result.error("termux_start", error.message, null)
        }
    }

    fun close() {
        running?.invoke()
        permission?.success(false)
        permission = null
    }

    companion object {
        private const val permissionRequest = 4204
        private const val runPermission = "com.termux.permission.RUN_COMMAND"
        private const val prefix = "/data/data/com.termux/files/usr"
        private val packageName = Regex("^[a-z0-9][a-z0-9+._-]*$")
    }
}
