package com.anychat.app.nativeui.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.anychat.app.nativeui.R
import com.google.gson.JsonObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

class PhoneAccessibilityService : AccessibilityService() {
    private data class Element(
        val number: Int,
        val label: String,
        val role: String,
        val bounds: Rect,
        val clickable: Boolean,
        val editable: Boolean,
        val scrollable: Boolean,
        val checked: Boolean,
        val focused: Boolean,
        val viewId: String,
    )

    private var lastText: String = ""
    private var lastPackage: String = ""
    private var lastElements: List<Element> = emptyList()
    private val lastNodes = mutableMapOf<Int, AccessibilityNodeInfo>()
    private var lastFingerprint: String = ""
    private val screenLock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val refreshTask = Runnable { runCatching { refreshScreen() } }
    @Volatile private var stopRequested = false
    private var onStopCallback: (() -> Unit)? = null

    private var overlayPanel: View? = null
    private var overlayPanelParams: WindowManager.LayoutParams? = null
    private var overlayCaption: TextView? = null
    private var cursorView: View? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private var windowManagerRef: WindowManager? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        windowManagerRef = getSystemService(WindowManager::class.java)
        refreshScreen()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        runCatching { removeOverlay() }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        runCatching { shutdown() }
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        runCatching {
            if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                mainHandler.removeCallbacks(refreshTask)
                mainHandler.postDelayed(refreshTask, 160)
            }
        }
    }

    private fun shutdown() {
        mainHandler.removeCallbacks(refreshTask)
        removeOverlay()
        synchronized(screenLock) {
            lastNodes.clear()
            lastElements = emptyList()
        }
        if (instance === this) instance = null
    }

    private fun frontRoot(): AccessibilityNodeInfo? {
        val focused = rootInActiveWindow
        if (focused != null && focused.window?.type == AccessibilityWindowInfo.TYPE_APPLICATION) return focused
        var fallback: AccessibilityNodeInfo? = null
        for (window in windows) {
            if (window.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY || window.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
            val root = window.root ?: continue
            if (window.type == AccessibilityWindowInfo.TYPE_APPLICATION) return root
            if (fallback == null) fallback = root
        }
        return fallback ?: focused
    }

    private fun refreshScreen() {
        runCatching {
            synchronized(screenLock) {
                val root = frontRoot() ?: return
                val elements = mutableListOf<Element>()
                val nodes = mutableMapOf<Int, AccessibilityNodeInfo>()
                collect(root, elements, nodes, 0)
                lastNodes.clear()
                lastElements = elements
                lastNodes.putAll(nodes)
                lastPackage = root.packageName?.toString().orEmpty()
                lastText = elements.joinToString("\n") { line(it) }.take(8000)
                lastFingerprint = buildString {
                    append(lastPackage).append('|')
                    elements.forEach { append(it.label).append('@').append(it.bounds.flattenToString()).append(';') }
                }.hashCode().toString()
            }
        }
    }

    private fun collect(node: AccessibilityNodeInfo, out: MutableList<Element>, nodes: MutableMap<Int, AccessibilityNodeInfo>, depth: Int) {
        if (depth > 18 || out.size >= 160) return
        val bounds = Rect().also(node::getBoundsInScreen)
        val label = buildList {
            node.text?.toString()?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
            node.contentDescription?.toString()?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
            if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString()?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
        }.distinct().joinToString(" · ").replace(Regex("\\s+"), " ").take(200)
        val clickable = node.isClickable || node.isLongClickable
        val editable = node.isEditable
        val scrollable = node.isScrollable
        val checkable = node.isCheckable
        if (!bounds.isEmpty && bounds.width() > 0 && bounds.height() > 0 && (label.isNotEmpty() || clickable || editable || scrollable)) {
            val number = out.size + 1
            val element = Element(number, label, roleOf(node), bounds, clickable, editable, scrollable,
                checkable && node.isChecked, node.isFocused, node.viewIdResourceName?.substringAfterLast('/').orEmpty())
            out.add(element)
            nodes[number] = node
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            collect(child, out, nodes, depth + 1)
        }
    }

    private fun roleOf(node: AccessibilityNodeInfo): String {
        val cls = node.className?.toString().orEmpty()
        return when {
            node.isEditable || cls.contains("EditText", true) -> "Input"
            cls.contains("Button", true) || node.isClickable && node.isCheckable.not() && !node.isEditable -> if (cls.contains("Image", true)) "Image" else "Button"
            cls.contains("Switch", true) || cls.contains("CheckBox", true) || cls.contains("Radio", true) || node.isCheckable -> if (cls.contains("Switch", true)) "Switch" else "Checkbox"
            node.isScrollable || cls.contains("ScrollView", true) || cls.contains("RecyclerView", true) || cls.contains("ListView", true) -> "List"
            cls.contains("ImageView", true) -> "Image"
            node.isClickable || node.isLongClickable -> "Item"
            else -> "Text"
        }
    }

    private fun line(element: Element): String {
        val flags = buildList {
            if (element.clickable) add("clickable")
            if (element.editable) add("editable")
            if (element.scrollable) add("scrollable")
            if (element.checked) add("checked")
            if (element.focused) add("focused")
        }.joinToString(",")
        val center = "x${element.bounds.centerX()} y${element.bounds.centerY()}"
        val bounds = "${element.bounds.left},${element.bounds.top},${element.bounds.right},${element.bounds.bottom}"
        val id = element.viewId.takeIf { it.isNotBlank() }?.let { " #$it" }.orEmpty()
        return "[${element.number}] ${element.role} \"${element.label}\" $center ($bounds)$id" +
            if (flags.isNotEmpty()) " $flags" else ""
    }

    fun readScreen(): String {
        refreshScreen()
        val state = buildList {
            if (getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true) add("the phone is locked")
            if (windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }) add("the keyboard is open")
        }.joinToString(", ")
        val snapshot = synchronized(screenLock) { lastPackage to lastElements }
        val content = if (snapshot.second.isEmpty()) "(no readable elements on screen)" else snapshot.second.joinToString("\n") { line(it) }
        return buildString {
            append("App: ").append(snapshot.first.ifBlank { "unknown" }).append('\n')
            if (state.isNotBlank()) append("State: ").append(state).append('\n')
            append("Screen ").append(resources.displayMetrics.widthPixels).append('x').append(resources.displayMetrics.heightPixels).append('\n')
            append(content)
        }.take(12000)
    }

    fun snapshot(): String = if (lastElements.isEmpty()) readScreen() else readScreen()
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
                            } finally { copy.recycle() }
                        }
                    } catch (_: Exception) { null }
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

    // ---- phone use overlay ----

    fun beginPhoneUse(caption: String, onStop: (() -> Unit)? = null) {
        onMain {
            stopRequested = false
            onStopCallback = onStop
            ensureOverlay()
            updateCaption(caption)
        }
    }

    fun updateCaption(caption: String) {
        onMain { overlayCaption?.text = caption.take(140) }
    }

    fun endPhoneUse() {
        onMain {
            stopRequested = false
            onStopCallback = null
            removeOverlay()
        }
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runCatching(block)
            return
        }
        val done = java.util.concurrent.CountDownLatch(1)
        mainHandler.post {
            runCatching(block)
            done.countDown()
        }
        runCatching { done.await(2, java.util.concurrent.TimeUnit.SECONDS) }
    }

    fun stopRequested(): Boolean = stopRequested

    fun consumeStopRequest(): Boolean = stopRequested

    private fun requestStop() {
        stopRequested = true
        updateCaption(getString(R.string.phone_action_stopping))
        onStopCallback?.invoke()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun ensureOverlay() {
        if (overlayPanel != null) return
        val manager = windowManagerRef ?: getSystemService(WindowManager::class.java)?.also { windowManagerRef = it } ?: return
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(0xEE1D2024.toInt())
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), 0x44FFFFFF)
            }
            elevation = dp(10).toFloat()
        }
        val caption = TextView(this).apply {
            text = "AnyChat"
            setTextColor(Color.WHITE); textSize = 13f
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, dp(10), 0)
        }
        val stop = Button(this).apply {
            text = getString(R.string.stop)
            textSize = 13f
            setTextColor(0xFFFFDAD6.toInt())
            background = GradientDrawable().apply { setColor(0xFF8C1D18.toInt()); cornerRadius = dp(18).toFloat() }
            setPadding(dp(12), 0, dp(12), 0)
            minWidth = 0; minimumWidth = 0
            setOnClickListener { requestStop() }
        }
        panel.addView(caption, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        panel.addView(stop, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)))
        val params = WindowManager.LayoutParams(
            dp(280), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(72)
        }
        runCatching { manager.addView(panel, params) }
        overlayPanel = panel
        overlayPanelParams = params
        overlayCaption = caption

        val cursor = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xCCB4C5FF.toInt())
                setStroke(dp(2), Color.WHITE)
            }
        }
        val cParams = WindowManager.LayoutParams(
            dp(22), dp(22),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; x = -100; y = -100 }
        runCatching { manager.addView(cursor, cParams) }
        cursorView = cursor
        cursorParams = cParams
    }

    private fun removeOverlay() {
        val manager = windowManagerRef
        overlayPanel?.let { runCatching { manager?.removeView(it) } }
        cursorView?.let { runCatching { manager?.removeView(it) } }
        overlayPanel = null; overlayPanelParams = null; overlayCaption = null
        cursorView = null; cursorParams = null
        windowManagerRef = manager
    }

    private fun showCursor(x: Float, y: Float) {
        onMain {
            val view = cursorView ?: return@onMain
            val params = cursorParams ?: return@onMain
            mathRound(x, y).let { params.x = it.first - dp(11); params.y = it.second - dp(11) }
            runCatching { windowManagerRef?.updateViewLayout(view, params) }
        }
    }

    private fun mathRound(x: Float, y: Float): Pair<Int, Int> = x.toInt() to y.toInt()

    // ---- actions ----

    suspend fun tap(x: Float, y: Float): Boolean {
        showCursor(x, y)
        val path = Path().apply { moveTo(x, y) }
        return gesture(path, 60)
    }

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long): Boolean {
        showCursor(x2, y2)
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
            // scroll takes where the user wants to look; content follows the finger in the opposite direction
            "down" -> swipe(cx, cy + dy, cx, cy - dy, 320)
            "up" -> swipe(cx, cy - dy, cx, cy + dy, 320)
            "right" -> swipe(cx - dx, cy, cx + dx, cy, 320)
            "left" -> swipe(cx + dx, cy, cx - dx, cy, 320)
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

    private fun clickableAncestor(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var current = node
        repeat(8) {
            val item = current ?: return null
            if (item.isClickable || item.isLongClickable) return item
            current = item.parent
        }
        return null
    }

    private suspend fun tapElement(number: Int): String {
        val element = synchronized(screenLock) { lastElements.firstOrNull { it.number == number } }
            ?: return "No element [$number] on the last screen, read the screen again"
        val node = synchronized(screenLock) { lastNodes[number] }
        val clicked = runCatching { clickableAncestor(node)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
        if (clicked == true) {
            showCursor(element.bounds.exactCenterX(), element.bounds.exactCenterY())
            return "Tapped [${element.number}] ${element.label.ifBlank { element.role }}"
        }
        val tapped = tap(element.bounds.exactCenterX(), element.bounds.exactCenterY())
        if (tapped) return "Tapped [${element.number}] ${element.label.ifBlank { element.role }}"
        return "Tap failed on [${element.number}]"
    }

    private fun nodeCopy(number: Int?): AccessibilityNodeInfo? =
        number?.let { synchronized(screenLock) { lastNodes[it] } }

    private fun elementCopy(number: Int?): Element? =
        number?.let { synchronized(screenLock) { lastElements.firstOrNull { element -> element.number == it } } }

    private fun typeText(text: String, element: Int?): Boolean {
        val node = nodeCopy(element)
        var focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: node?.takeIf { it.isEditable } ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (element != null) {
            val candidate = node
            val target = candidate?.takeIf { it.isEditable } ?: clickableAncestor(candidate)
            target?.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: candidate?.takeIf { it.isEditable } ?: focused
        }
        val editable = focused ?: return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun submitText(): Boolean {
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        if (Build.VERSION.SDK_INT >= 30) {
            return focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return false
    }

    fun globalAction(action: String): Boolean = performGlobalAction(when (action.lowercase()) {
        "back" -> GLOBAL_ACTION_BACK
        "home" -> GLOBAL_ACTION_HOME
        "recents" -> GLOBAL_ACTION_RECENTS
        "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
        else -> return false
    })

    suspend fun perform(action: String, args: JsonObject): String {
        if (stopRequested) error("Stopped by user")
        return when (action) {
            "read_screen", "phone_screen" -> readScreen()
            "tap" -> {
                val element = args.number("element")?.toInt()
                if (element != null) tapElement(element)
                else {
                    val x = args.number("x") ?: error("Missing x or element")
                    val y = args.number("y") ?: error("Missing y or element")
                    if (tap(x.toFloat(), y.toFloat())) "Tapped at $x, $y" else "Tap failed"
                }
            }
            "long_press" -> {
                val element = args.number("element")?.toInt()
                val node = nodeCopy(element)
                val clicked = runCatching { clickableAncestor(node)?.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) }.getOrDefault(false)
                if (clicked == true) "Long-pressed [${element}]"
                else {
                    val target = elementCopy(element)
                    val x = args.number("x") ?: target?.bounds?.exactCenterX()?.toDouble() ?: error("Missing target")
                    val y = args.number("y") ?: target?.bounds?.exactCenterY()?.toDouble() ?: error("Missing target")
                    showCursor(x.toFloat(), y.toFloat())
                    val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
                    if (gesture(path, 600)) "Long-pressed at $x, $y" else "Long press failed"
                }
            }
            "double_tap" -> {
                val element = args.number("element")?.toInt()
                val target = elementCopy(element)
                val x = args.number("x") ?: target?.bounds?.exactCenterX()?.toDouble() ?: error("Missing target")
                val y = args.number("y") ?: target?.bounds?.exactCenterY()?.toDouble() ?: error("Missing target")
                val ok = tap(x.toFloat(), y.toFloat()) && tap(x.toFloat(), y.toFloat())
                if (ok) "Double-tapped at $x, $y" else "Double tap failed"
            }
            "tap_at" -> {
                val x = args.number("x") ?: error("Missing x"); val y = args.number("y") ?: error("Missing y")
                if (tap(x.toFloat(), y.toFloat())) "Tapped at $x, $y" else "Tap failed"
            }
            "swipe" -> {
                val x1 = args.number("x1") ?: error("Missing x1"); val y1 = args.number("y1") ?: error("Missing y1")
                val x2 = args.number("x2") ?: error("Missing x2"); val y2 = args.number("y2") ?: error("Missing y2")
                val duration = args.number("duration")?.toLong() ?: 300L
                if (swipe(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), duration)) "Swiped" else "Swipe failed"
            }
            "scroll" -> {
                val element = args.number("element")?.toInt()
                val node = nodeCopy(element)
                if (node?.isScrollable == true) {
                    val direction = args.string("direction") ?: "down"
                    val forwards = direction in setOf("down", "right", "forward")
                    val ok = node.performAction(if (forwards) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                    if (ok) "Scrolled $direction in [${element}]" else "Scroll failed"
                } else {
                    val direction = args.string("direction") ?: "down"
                    if (scroll(direction)) "Scrolled $direction" else "Scroll failed"
                }
            }
            "type", "text" -> {
                val text = args.string("text") ?: error("Missing text")
                val element = args.number("element")?.toInt()
                if (!typeText(text, element)) error("Could not find a focused text field")
                if (args.bool("submit") == true) {
                    if (submitText()) "Text entered and submitted" else "Text entered"
                } else "Text entered"
            }
            "press" -> {
                val key = args.string("key") ?: args.string("action") ?: "back"
                if (globalAction(key)) "Performed $key" else "Action failed"
            }
            "back", "home", "recents", "notifications" -> if (globalAction(action)) "Performed $action" else "Action failed"
            "open_app" -> {
                val app = args.string("app")?.trim().orEmpty()
                if (app.isEmpty()) error("Missing app")
                val intent = resolveApp(app) ?: error("App not found: $app")
                startActivity(intent)
                "Opened $app. The app should now be in the foreground. Stop unless the user asked for more phone actions."
            }
            "wait" -> {
                val ms = (args.number("ms") ?: 1000.0).toLong().coerceIn(100, 10_000)
                waitWithStop(ms)
                "Waited ${ms}ms"
            }
            "wait_for" -> waitFor(args)
            else -> error("Unsupported phone action: $action")
        }
    }

    private suspend fun waitWithStop(ms: Long) {
        val deadline = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < deadline) {
            if (stopRequested) error("Stopped by user")
            delay(minOf(150L, deadline - System.currentTimeMillis()).coerceAtLeast(1L))
        }
    }

    private suspend fun waitFor(args: JsonObject): String {
        val condition = args.string("condition") ?: "idle"
        val timeout = (args.number("timeout_ms") ?: 10_000.0).toLong().coerceIn(500, 120_000)
        val text = args.string("text").orEmpty()
        val app = args.string("app").orEmpty()
        val resolver = packageManager
        fun appPackage(query: String): String {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val matches = resolver.queryIntentActivities(intent, 0)
            val match = matches.firstOrNull { info ->
                val label = info.loadLabel(resolver).toString()
                label.equals(query, true) || info.activityInfo.packageName.equals(query, true) ||
                    label.contains(query, true) || info.activityInfo.packageName.contains(query, true)
            }
            return match?.activityInfo?.packageName.orEmpty()
        }
        val targetPackage = if (condition == "app") appPackage(app) else ""
        val before = synchronized(screenLock) { lastFingerprint }
        val deadline = System.currentTimeMillis() + timeout
        var stableSince = 0L
        var lastFp = before
        while (System.currentTimeMillis() < deadline) {
            if (stopRequested) error("Stopped by user")
            refreshScreen()
            val met = when (condition) {
                "text_visible" -> synchronized(screenLock) { lastElements.any { it.label.contains(text, true) } }
                "text_gone" -> synchronized(screenLock) { lastElements.none { it.label.contains(text, true) } }
                "app" -> synchronized(screenLock) { lastPackage.equals(targetPackage, true) || (targetPackage.isEmpty() && lastPackage.equals(app, true)) }
                "screen_changed" -> synchronized(screenLock) { lastFingerprint != before }
                "idle" -> {
                    val fingerprint = synchronized(screenLock) { lastFingerprint }
                    if (fingerprint != lastFp) { lastFp = fingerprint; stableSince = System.currentTimeMillis(); false }
                    else { if (stableSince == 0L) stableSince = System.currentTimeMillis(); System.currentTimeMillis() - stableSince >= 700L }
                }
                else -> false
            }
            if (met) return "Condition met: $condition"
            delay(200)
        }
        return "Timed out waiting for $condition"
    }

    private fun resolveApp(query: String): Intent? {
        val resolver = packageManager
        val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val matches = resolver.queryIntentActivities(launch, 0)
        val match = matches.firstOrNull { info ->
            val label = info.loadLabel(resolver).toString()
            label.equals(query, true) || info.activityInfo.packageName.equals(query, true) ||
                label.contains(query, true)
        } ?: matches.firstOrNull { info ->
            info.activityInfo.packageName.contains(query, true)
        } ?: return null
        return Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(match.activityInfo.packageName, match.activityInfo.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    }

    private fun JsonObject.number(key: String): Double? = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
    private fun JsonObject.string(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    private fun JsonObject.bool(key: String): Boolean? = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

    companion object {
        @Volatile private var instance: PhoneAccessibilityService? = null

        fun currentScreen(): String? = instance?.let { runCatching { it.snapshot() }.getOrNull() }

        fun currentService(): PhoneAccessibilityService? = instance

        fun isConnected(): Boolean = instance != null

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            val component = ComponentName(context, PhoneAccessibilityService::class.java)
            val manager = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            val listed = manager?.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                ?.any { info ->
                    val service = info.resolveInfo?.serviceInfo ?: return@any false
                    service.packageName == component.packageName && service.name == component.className
                } == true
            if (listed) return true
            val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            if (enabled.split(':').any { ComponentName.unflattenFromString(it) == component }) return true
            val access = Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
            return access == 1 && instance != null
        }

        fun unavailableMessage(context: Context): String =
            if (isEnabled(context) && instance == null) {
                "AnyChat accessibility is switched on but the service is not connected. Open Android accessibility settings, turn AnyChat off and on, then try again."
            } else {
                "Phone control is not enabled in Android accessibility settings"
            }
    }
}
