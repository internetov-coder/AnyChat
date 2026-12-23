package com.anychat.app.nativeui.tasks

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.TimeUnit

internal fun runningNotificationTag(token: String, startedAt: Long) = "anychat-running-task-$token-$startedAt"

class StopScheduledTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getStringExtra("task") ?: return
        val segments = intent.data?.pathSegments ?: return
        val token = segments.getOrNull(0) ?: return
        val startedAt = segments.getOrNull(1)?.toLongOrNull() ?: return
        val workId = runCatching { UUID.fromString(token) }.getOrNull() ?: return
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (TaskDatabase.open(app).dao().cancelRun(taskId, token, startedAt) != 0) {
                    val manager = WorkManager.getInstance(app)
                    manager.cancelWorkById(workId).result.get(5, TimeUnit.SECONDS)
                }
            } catch (_: Exception) {
                // A failed cancellation leaves the task available in the Tasks screen.
            } finally {
                app.getSystemService(NotificationManager::class.java).cancel(runningNotificationTag(token, startedAt), 0)
                pending.finish()
            }
        }
    }

    companion object {
        internal fun action(context: Context, taskId: String, token: String, startedAt: Long): PendingIntent = PendingIntent.getBroadcast(
            context, 0, Intent(context, StopScheduledTaskReceiver::class.java)
                .setData(Uri.Builder().scheme("anychat-task").authority("stop").appendPath(token).appendPath(startedAt.toString()).build())
                .putExtra("task", taskId), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
