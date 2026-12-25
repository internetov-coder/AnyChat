package com.anychat.app.nativeui.assistant

import android.app.assist.AssistStructure
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap

internal object AssistantScreenContext {
    @Volatile private var packageName: String? = null
    @Volatile private var screenText: String? = null
    @Volatile private var screenshot: Bitmap? = null

    fun clear() {
        packageName = null
        screenText = null
        screenshot = null
    }

    fun captureAccessibility() {
        val service = PhoneAccessibilityService.currentService() ?: return
        service.currentPackageName()?.let { packageName = it }
        service.currentScreenText()?.let { screenText = it }
    }

    fun recordStructure(structure: AssistStructure?) {
        if (structure == null) return
        structure.activityComponent?.packageName?.let { packageName = it }
        val lines = linkedSetOf<String>()
        for (index in 0 until structure.windowNodeCount) {
            collect(structure.getWindowNodeAt(index).rootViewNode, lines, 0)
        }
        if (lines.isNotEmpty()) screenText = lines.joinToString("\n").take(6000)
    }

    fun recordScreenshot(bitmap: Bitmap?) {
        if (bitmap != null) screenshot = bitmap
    }

    fun screenshotJpeg(): ByteArray? {
        val bitmap = screenshot ?: return null
        return runCatching {
            val out = java.io.ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
            out.toByteArray().takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    fun openedOverNote(context: Context): String? {
        val pkg = packageName ?: return null
        val label = runCatching {
            val info = context.packageManager.getApplicationInfo(pkg, 0)
            context.packageManager.getApplicationLabel(info).toString()
        }.getOrNull()
        val app = if (label.isNullOrBlank()) pkg else "$label ($pkg)"
        val text = screenText?.takeIf { it.isNotBlank() } ?: return null
        return buildString {
            append("The user opened you over the app $app, so that app is on the screen right now.")
            append("\nText on the screen at that moment:\n")
            append(text.take(3000))
        }
    }

    private fun collect(node: AssistStructure.ViewNode, lines: MutableSet<String>, depth: Int) {
        if (depth > 16) return
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(lines::add)
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(lines::add)
        for (index in 0 until node.childCount) collect(node.getChildAt(index), lines, depth + 1)
    }
}
