package com.anychat.app.nativeui.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import com.google.gson.JsonObject
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

class PhoneAccessibilityService : AccessibilityService() {
    private var lastText: String = ""
    private var lastPackage: String = ""

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        refreshScreen()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val type = event?.eventType ?: return
        if (type in setOf(
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
                AccessibilityEvent.TYPE_VIEW_FOCUSED,
                AccessibilityEvent.TYPE_VIEW_SCROLLED,
            )) refreshScreen()
    }

    private fun refreshScreen() {
        val root = rootInActiveWindow ?: return
        val builder = StringBuilder()
        collect(root, builder, 0)
        lastText = builder.toString().take(6000)
        lastPackage = root.packageName?.toString().orEmpty()
    }

    private fun collect(node: AccessibilityNodeInfo, out: StringBuilder, depth: Int) {
        if (depth > 14 || out.length > 6000) return
        val label = buildList {
            node.text?.toString()?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
            node.contentDescription?.toString()?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
            if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString()?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
        }.distinct().joinToString(" · ")
        if (label.isNotEmpty()) out.append("  ".repeat(depth)).append(label).append('\n')
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            collect(child, out, depth + 1)
        }
    }

    fun readScreen(): String {
        refreshScreen()
        return if (lastText.isBlank()) "The current screen is empty or unavailable (${lastPackage.ifBlank { "unknown package" }})."
        else "Current app: $lastPackage\n$lastText"
    }

    fun snapshot(): String = if (lastText.isBlank()) readScreen() else "Current app: $lastPackage\n$lastText"

    fun currentPackageName(): String? = lastPackage.takeIf { it.isNotBlank() }

    fun currentScreenText(): String? = lastText.takeIf { it.isNotBlank() }

    suspend fun captureJpeg(quality: Int = 85): ByteArray? {
        if (Build.VERSION.SDK_INT < 30) return null
        return suspendCancellableCoroutine { continuation ->
            val callback = object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val bytes: ByteArray? = try {
                        val wrapped = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                        val copy = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                        wrapped?.recycle()
                        screenshot.hardwareBuffer.close()
                        if (copy == null) null else {
                            val out = ByteArrayOutputStream()
                            try {
                                copy.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(40, 95), out)
                                out.toByteArray()
                            } finally {
                                copy.recycle()
                            }
                        }
                    } catch (_: Exception) {
                        null
                    }
                    if (continuation.isActive) continuation.resume(bytes)
                }

                override fun onFailure(errorCode: Int) {
                    if (continuation.isActive) continuation.resume(null)
                }
            }
            runCatching { takeScreenshot(Display.DEFAULT_DISPLAY, ContextCompat.getMainExecutor(this), callback) }
                .onFailure { if (continuation.isActive) continuation.resume(null) }
        }
    }

    suspend fun tap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        return gesture(path, 60)
    }

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long): Boolean {
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        return gesture(path, duration)
    }

    suspend fun scroll(direction: String): Boolean {
        val metrics = resources.displayMetrics
        val cx = metrics.widthPixels / 2f
        val cy = metrics.heightPixels / 2f
        val dx = metrics.widthPixels * .28f
        val dy = metrics.heightPixels * .28f
        return when (direction.lowercase()) {
            "up" -> swipe(cx, cy + dy, cx, cy - dy, 320)
            "down" -> swipe(cx, cy - dy, cx, cy + dy, 320)
            "left" -> swipe(cx + dx, cy, cx - dx, cy, 320)
            "right" -> swipe(cx - dx, cy, cx + dx, cy, 320)
            else -> false
        }
    }

    private suspend fun gesture(path: Path, duration: Long): Boolean = suspendCancellableCoroutine { continuation ->
        val stroke = GestureDescription.StrokeDescription(path, 0, duration.coerceIn(20, 3000))
        val description = GestureDescription.Builder().addStroke(stroke).build()
        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (continuation.isActive) continuation.resume(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (continuation.isActive) continuation.resume(false)
            }
        }
        if (!dispatchGesture(description, callback, null)) {
            if (continuation.isActive) continuation.resume(false)
        }
    }

    fun typeText(text: String): Boolean {
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val editable = focused ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (editable == null) return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun globalAction(action: String): Boolean = performGlobalAction(when (action.lowercase()) {
        "back" -> GLOBAL_ACTION_BACK
        "home" -> GLOBAL_ACTION_HOME
        "recents" -> GLOBAL_ACTION_RECENTS
        "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
        else -> return false
    })

    suspend fun perform(action: String, args: JsonObject): String {
        return when (action) {
            "read_screen", "phone_screen" -> readScreen()
            "tap" -> {
                val x = args.number("x") ?: error("Missing x")
                val y = args.number("y") ?: error("Missing y")
                if (tap(x.toFloat(), y.toFloat())) "Tapped at $x, $y" else "Tap failed"
            }
            "swipe" -> {
                val x1 = args.number("x1") ?: error("Missing x1")
                val y1 = args.number("y1") ?: error("Missing y1")
                val x2 = args.number("x2") ?: error("Missing x2")
                val y2 = args.number("y2") ?: error("Missing y2")
                val duration = args.number("duration")?.toLong() ?: 300L
                if (swipe(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), duration)) "Swiped" else "Swipe failed"
            }
            "scroll" -> {
                val direction = args.string("direction") ?: "down"
                if (scroll(direction)) "Scrolled $direction" else "Scroll failed"
            }
            "text", "type" -> {
                val text = args.string("text") ?: error("Missing text")
                if (typeText(text)) "Text entered" else "Could not find a focused text field"
            }
            "back", "home", "recents", "notifications" -> if (globalAction(action)) "Performed $action" else "Action failed"
            else -> error("Unsupported phone action: $action")
        }
    }

    private fun JsonObject.number(key: String): Double? = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
    private fun JsonObject.string(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    companion object {
        @Volatile private var instance: PhoneAccessibilityService? = null

        fun currentScreen(): String? = instance?.snapshot()

        fun currentService(): PhoneAccessibilityService? = instance

        fun isEnabled(context: Context): Boolean {
            val component = ComponentName(context, PhoneAccessibilityService::class.java)
            val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            if (enabled.split(':').any { ComponentName.unflattenFromString(it) == component }) return true
            val access = Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
            return access == 1 && instance != null
        }
    }
}
