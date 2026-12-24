package com.anychat.app.nativeui

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.anychat.app.nativeui.data.AppLanguages

internal object FloatingAssistant {
    private const val PREFS = "floating_assistant"
    private const val KEY_PROMPT = "pending_prompt"
    private const val CHANNEL = "anychat_floating"
    private const val NOTIFICATION_ID = 7210
    const val EXTRA_CONTEXT = "floating_context"
    const val EXTRA_OPEN = "open_floating_prompt"

    fun allowed(context: Context): Boolean = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(context)

    fun show(context: Context, selected: String? = null) {
        val text = selected?.trim().orEmpty().ifBlank {
            runCatching {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
            }.getOrDefault("").trim()
        }.take(4000)
        val intent = Intent(context, FloatingAssistantService::class.java).setAction(FloatingAssistantService.ACTION_SHOW)
            .putExtra(EXTRA_CONTEXT, text)
        runCatching { if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent) }
    }

    fun hide(context: Context) {
        runCatching { context.stopService(Intent(context, FloatingAssistantService::class.java)) }
    }

    internal fun storePrompt(context: Context, text: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_PROMPT, text.take(32_000)).apply()
    }

    internal fun consumePrompt(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val value = prefs.getString(KEY_PROMPT, null)?.takeIf { it.isNotBlank() }
        if (value != null) prefs.edit().remove(KEY_PROMPT).apply()
        return value
    }

    internal fun permissionIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
}

class FloatingAssistantService : Service() {
    companion object {
        const val ACTION_SHOW = "com.anychat.app.nativeui.FLOATING_SHOW"
    }
    private var window: WindowManager? = null
    private var panel: View? = null
    private var contextText = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SHOW) {
            if (!FloatingAssistant.allowed(this)) { stopSelf(); return START_NOT_STICKY }
            contextText = intent.getStringExtra(FloatingAssistant.EXTRA_CONTEXT).orEmpty()
            startInForeground()
            showPanel()
        }
        return START_NOT_STICKY
    }

    private fun startInForeground() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel("anychat_floating", AppLanguages.wrap(this).getString(R.string.settings_overlay), NotificationManager.IMPORTANCE_LOW))
        }
        val notification = NotificationCompat.Builder(this, "anychat_floating")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(AppLanguages.wrap(this).getString(R.string.settings_overlay))
            .setOngoing(true).setOnlyAlertOnce(true).build()
        ServiceCompat.startForeground(this, 7210, notification,
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }

    private fun showPanel() {
        panel?.let { runCatching { window?.removeView(it) } }
        window = getSystemService(WindowManager::class.java)
        val colors = AppLanguages.wrap(this)
        val panelBg = 0xFF1D2024.toInt()
        val textColor = 0xFFE3E6EE.toInt()
        val mutedColor = 0xFF9AA1B2.toInt()
        val primary = 0xFFB4C5FF.toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(panelBg, 28)
            elevation = dp(14).toFloat()
            setPadding(dp(16), dp(12), dp(16), dp(14))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            this.text = "AnyChat"
            setTextColor(textColor); textSize = 16f; setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val close = TextView(this).apply {
            text = "✕"; setTextColor(mutedColor); textSize = 20f
            setPadding(dp(12), dp(2), dp(4), dp(6))
            setOnClickListener { stopSelf() }
        }
        header.addView(close)
        root.addView(header)
        if (contextText.isNotBlank()) {
            root.addView(TextView(this).apply {
                text = contextText.take(600)
                setTextColor(mutedColor); textSize = 13f; maxLines = 3
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, dp(8))
            })
        }
        val input = EditText(this)
        input.hint = colors.getString(R.string.floating_hint)
        input.setHintTextColor(mutedColor)
        input.setTextColor(textColor)
        input.textSize = 16f
        input.background = rounded(0xFF2A2F3A.toInt(), 22)
        input.setPadding(dp(14), dp(10), dp(14), dp(10))
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.maxLines = 4
        input.imeOptions = EditorInfo.IME_ACTION_SEND
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) { submit(input.text.toString()); true } else false
        }
        root.addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val send = TextView(this).apply {
            this.text = colors.getString(R.string.floating_ask)
            gravity = Gravity.CENTER
            setTextColor(0xFF10173A.toInt()); textSize = 15f; setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = rounded(primary, 22)
            setPadding(dp(18), dp(11), dp(18), dp(11))
            setOnClickListener { submit(input.text.toString()) }
        }
        val sendRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        sendRow.addView(send)
        root.addView(sendRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

        val params = WindowManager.LayoutParams(
            minOf(dp(320), resources.displayMetrics.widthPixels - dp(24)),
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(12); y = dp(96)
        }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        header.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = event.rawX; downY = event.rawY; startX = params.x; startY = params.y; true }
                MotionEvent.ACTION_MOVE -> {
                    params.x = (startX - (event.rawX - downX).toInt()).coerceIn(0, maxOf(0, resources.displayMetrics.widthPixels - root.width))
                    params.y = (startY + (event.rawY - downY).toInt()).coerceAtLeast(0)
                    runCatching { window?.updateViewLayout(root, params) }
                    true
                }
                else -> false
            }
        }
        root.setOnTouchListener { _, _ -> true }
        panel = root
        runCatching { window?.addView(root, params) }
    }

    private fun submit(followUp: String) {
        val combined = listOf(contextText.trim(), followUp.trim()).filter { it.isNotBlank() }.joinToString("\n\n")
        if (combined.isBlank()) return
        FloatingAssistant.storePrompt(this, combined)
        val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(FloatingAssistant.EXTRA_OPEN, true)
        runCatching { startActivity(open) }
        stopSelf()
    }

    override fun onDestroy() {
        panel?.let { runCatching { window?.removeView(it) } }
        panel = null
        window = null
        super.onDestroy()
    }
}
