package com.anychat.app.nativeui.tasks

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.anychat.app.nativeui.MainActivity
import com.anychat.app.nativeui.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Date

internal class ReminderAlarms(private val context: Context) {
    private val manager = context.getSystemService(AlarmManager::class.java)

    fun schedule(task: ScheduledTask) {
        val intent = Intent(context, ReminderReceiver::class.java)
            .setAction(ACTION_REMIND)
            .putExtra(EXTRA_ID, task.id)
        val pending = PendingIntent.getBroadcast(context, requestCode(task.id), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val triggerAt = task.scheduledAt.coerceAtLeast(System.currentTimeMillis())
        val alarm = manager ?: return
        if (Build.VERSION.SDK_INT >= 31 && alarm.canScheduleExactAlarms()) {
            alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        } else if (Build.VERSION.SDK_INT >= 23) {
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        } else {
            alarm.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        }
    }

    fun cancel(id: String) {
        val intent = Intent(context, ReminderReceiver::class.java).setAction(ACTION_REMIND)
        val pending = PendingIntent.getBroadcast(context, requestCode(id), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager?.cancel(pending)
    }

    private fun requestCode(id: String) = id.hashCode() and 0x7fffffff

    companion object {
        const val ACTION_REMIND = "com.anychat.app.nativeui.REMINDER_ALARM"
        const val EXTRA_ID = "task_id"
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ReminderAlarms.ACTION_REMIND) return
        val id = intent.getStringExtra(ReminderAlarms.EXTRA_ID) ?: return
        val pending = goAsync()
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = TaskDatabase.open(context).dao()
                val task = dao.task(id) ?: return@launch
                if (task.status == "cancelled") return@launch
                showNotification(context, task)
                dao.save(task.copy(status = "complete", lastRun = System.currentTimeMillis(), error = ""))
                if (task.repeatMinutes > 0) {
                    val next = task.copy(scheduledAt = System.currentTimeMillis() + task.repeatMinutes * 60_000L, status = "scheduled")
                    dao.save(next)
                    ReminderAlarms(context).schedule(next)
                }
            } finally {
                pending.finish()
            }
        }
    }

    private fun showNotification(context: Context, task: ScheduledTask) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL,
                context.getString(R.string.reminder_label), NotificationManager.IMPORTANCE_HIGH))
        }
        val open = PendingIntent.getActivity(context, task.id.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("open_tasks", true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(task.title)
            .setContentText(task.prompt.ifBlank { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(Date(task.scheduledAt)) })
            .setStyle(NotificationCompat.BigTextStyle().bigText(task.prompt))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        manager.notify(task.id.hashCode(), notification)
    }

    private companion object { const val CHANNEL = "anychat_reminders" }
}
