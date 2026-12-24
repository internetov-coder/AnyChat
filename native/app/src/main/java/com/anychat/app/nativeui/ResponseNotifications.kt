package com.anychat.app.nativeui

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.anychat.app.nativeui.data.AppLanguages

internal object ResponseNotifications {
    private const val CHANNEL = "anychat_responses"
    private const val ACTIVE_CHANNEL = "anychat_active_responses"
    private const val ACTION_STOP = "com.anychat.app.nativeui.STOP_RESPONSE"
    private const val EXTRA_RUN = "response_run"
    private const val ACTIVE_ID = 1
    private const val ACTIVE_TAG = "active-response"
    private const val SERVICE_ID = 7201
    private var active: Run? = null
    private var service: ActiveResponseService? = null
    private var waitingForQuestion = false
    private var serviceAllowed = false

    internal data class Run(val token: String, val chatId: String, val stop: () -> Unit)

    fun start(chatId: String, stop: () -> Unit): Run = Run(java.util.UUID.randomUUID().toString(), chatId, stop).also {
        active = it
        waitingForQuestion = false
        serviceAllowed = false
    }

    fun keepRunning(context: Context, run: Run) {
        if (active !== run || !allowed(context) || serviceAllowed) return
        serviceAllowed = true
        runCatching { ContextCompat.startForegroundService(context, Intent(context, ActiveResponseService::class.java).putExtra(EXTRA_RUN, run.token)) }
            .onFailure { serviceAllowed = false }
    }

    fun attachService(candidate: ActiveResponseService, intent: Intent?): Boolean {
        val run = active?.takeIf { serviceAllowed && it.token == intent?.getStringExtra(EXTRA_RUN) && allowed(candidate) } ?: return false
        ServiceCompat.startForeground(candidate, SERVICE_ID, activeNotification(candidate, run, waitingForQuestion),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        service = candidate
        hideActive(candidate, run)
        return true
    }

    fun detachService(candidate: ActiveResponseService) {
        if (service === candidate) { service = null; serviceAllowed = false }
    }

    fun stopKeepingRunning() {
        serviceAllowed = false
        val running = service ?: return
        service = null
        running.stopForeground(Service.STOP_FOREGROUND_REMOVE)
        running.stopSelf()
    }

    fun showActive(context: Context, run: Run, question: Boolean) {
        if (active !== run || !allowed(context)) return
        waitingForQuestion = question
        val notification = activeNotification(context, run, question)
        val manager = context.getSystemService(NotificationManager::class.java)
        runCatching {
            if (service == null) manager.notify(ACTIVE_TAG, ACTIVE_ID, notification)
            else manager.notify(SERVICE_ID, notification)
        }
    }

    fun updateQuestionState(context: Context, run: Run, question: Boolean, background: Boolean) {
        if (active !== run) return
        waitingForQuestion = question
        if (background || service != null) showActive(context, run, question)
    }

    private fun activeNotification(context: Context, run: Run, question: Boolean): Notification {
        val localized = AppLanguages.wrap(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(NotificationChannel(ACTIVE_CHANNEL,
            localized.getString(R.string.response_active_channel), NotificationManager.IMPORTANCE_LOW))
        val stop = Intent(context, StopResponseReceiver::class.java).setAction(ACTION_STOP)
            .setData(Uri.parse("anychat://response/${run.token}")).putExtra(EXTRA_RUN, run.token)
        val stopIntent = PendingIntent.getBroadcast(context, 0, stop, PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(context, ACTIVE_CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(localized.getString(if (question) R.string.response_waiting_question else R.string.response_active_title))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(openChat(context, run.chatId))
                .setOnlyAlertOnce(true).setOngoing(true)
                .addAction(0, localized.getString(R.string.stop), stopIntent).build()
    }

    fun hideActive(context: Context, run: Run) {
        if (active === run) context.getSystemService(NotificationManager::class.java).cancel(ACTIVE_TAG, ACTIVE_ID)
    }

    fun clearStaleActive(context: Context) {
        if (active == null) context.getSystemService(NotificationManager::class.java).apply { cancel(ACTIVE_TAG, ACTIVE_ID); cancel(SERVICE_ID) }
    }


    fun finish(context: Context, run: Run) {
        if (active !== run) return
        hideActive(context, run)
        active = null
        stopKeepingRunning()
    }

    fun stopFromNotification(intent: Intent) {
        if (intent.action != ACTION_STOP) return
        val token = intent.getStringExtra(EXTRA_RUN) ?: return
        active?.takeIf { it.token == token }?.stop?.invoke()
    }

    fun post(context: Context, conversationId: String, successful: Boolean) {
        if (!allowed(context)) return
        val localized = AppLanguages.wrap(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(NotificationChannel(CHANNEL,
            localized.getString(R.string.response_notifications), NotificationManager.IMPORTANCE_DEFAULT))
        val title = if (successful) R.string.response_notification_ready else R.string.response_notification_failed
        runCatching {
            manager.notify("response", conversationId.hashCode(), NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(localized.getString(title))
                .setContentText(localized.getString(R.string.response_notification_body))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(openChat(context, conversationId)).setAutoCancel(true).build())
        }
    }

    private fun openChat(context: Context, id: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .setData(Uri.parse("anychat://chat/$id")).putExtra("open_chat", id)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun allowed(context: Context): Boolean = (Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        NotificationManagerCompat.from(context).areNotificationsEnabled()
}

class ActiveResponseService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!runCatching { ResponseNotifications.attachService(this, intent) }.getOrDefault(false)) stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        ResponseNotifications.detachService(this)
        super.onDestroy()
    }
}

class StopResponseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = ResponseNotifications.stopFromNotification(intent)
}
