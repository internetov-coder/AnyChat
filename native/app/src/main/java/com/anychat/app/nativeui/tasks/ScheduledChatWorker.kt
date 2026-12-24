package com.anychat.app.nativeui.tasks

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.anychat.app.nativeui.MainActivity
import com.anychat.app.nativeui.R
import com.anychat.app.nativeui.data.ConversationDatabase
import com.anychat.app.nativeui.data.ProviderKeyVault
import com.anychat.app.nativeui.data.ProviderConfig
import com.anychat.app.nativeui.data.UsageRecord
import com.anychat.app.nativeui.network.PromptMessage
import com.anychat.app.nativeui.network.ProviderApi
import com.anychat.app.nativeui.network.ProviderFailure
import com.anychat.app.nativeui.network.TokenUsage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

class ScheduledChatWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val taskId = inputData.getString("taskId") ?: return Result.failure()
        val dao = TaskDatabase.open(applicationContext).dao()
        val task = dao.task(taskId) ?: return Result.success()
        val token = id.toString()
        val now = System.currentTimeMillis()
        if (dao.claim(taskId, token, now, now - 30 * 60_000) == 0) return Result.success()
        if (task.isReminder) {
            dao.finish(taskId, token, "complete", "", "", System.currentTimeMillis())
            notifyTask(taskId, reminder = task)
            return Result.success()
        }
        val output = StringBuilder()
        val conversations = ConversationDatabase.open(applicationContext)
        var usage = TokenUsage()
        var usedProvider: ProviderConfig? = null
        try {
            if (task.notify) notifyTask(taskId, token, now)
            val provider = conversations.dao().provider(task.providerId) ?: error("Provider was removed")
            val config = if (provider.model == task.model) provider else provider.copy(model = task.model, reasoningEffort = "",
                reasoningSupported = null, toolCallsSupported = null, reasoningLevels = "", inputModalities = null, contextLimit = null, chatSupported = null)
            usedProvider = config
            val key = withContext(Dispatchers.IO) { ProviderKeyVault().decrypt(config.encryptedKey) }
            val calls = ProviderApi().chat(config, key, listOf(PromptMessage("user", task.prompt))) { update ->
                usage = usage.merge(update.usage)
                require(output.length + update.text.length <= 256 * 1024)
                output.append(update.text)
            }
            if (calls.isNotEmpty()) error("Background tool confirmation requires the app")
            require(output.isNotBlank())
            dao.finish(taskId, token, "complete", output.toString(), "", System.currentTimeMillis())
            if (task.notify) notifyTask(taskId)
            return Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val status = (failure as? ProviderFailure)?.status
            if (output.isEmpty() && status in listOf(429, 503, 529) && runAttemptCount < 2) {
                dao.finish(taskId, token, "scheduled", "", "", System.currentTimeMillis())
                return Result.retry()
            }
            dao.finish(taskId, token, "failed", output.toString(),
                if (status != null) "HTTP $status" else "Request failed", System.currentTimeMillis())
            if (task.notify) notifyTask(taskId)
            return Result.success()
        } finally {
            withContext(NonCancellable) {
                applicationContext.getSystemService(NotificationManager::class.java).cancel(runningNotificationTag(token, now), 0)
                try { runCatching { usedProvider?.let { provider -> UsageRecord.from(provider, provider.model, usage)?.let { conversations.dao().insertUsage(it) } } } }
                finally { conversations.close() }
            }
        }
    }

    private fun notifyTask(taskId: String, runningToken: String? = null, startedAt: Long = 0, reminder: ScheduledTask? = null) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        val channelId = "anychat_tasks"
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(NotificationChannel(channelId,
            applicationContext.getString(R.string.tasks), NotificationManager.IMPORTANCE_DEFAULT))
        val intent = PendingIntent.getActivity(applicationContext, taskId.hashCode(),
            Intent(applicationContext, MainActivity::class.java).putExtra("open_tasks", true), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        runCatching {
            val alert = NotificationCompat.Builder(applicationContext, channelId)
                .setSmallIcon(R.drawable.ic_notification)
                 .setContentTitle(reminder?.title ?: applicationContext.getString(if (runningToken == null) R.string.task_notification_title else R.string.task_status_running))
                 .setContentText(reminder?.prompt?.takeIf { it.isNotBlank() } ?: applicationContext.getString(if (runningToken == null) R.string.task_notification_body else R.string.tasks))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(intent)
            if (runningToken == null) manager.notify(taskId.hashCode(), alert.setAutoCancel(true).build())
            else manager.notify(runningNotificationTag(runningToken, startedAt), 0, alert.setOngoing(true).setOnlyAlertOnce(true)
                .addAction(R.drawable.ic_notification, applicationContext.getString(R.string.task_cancel),
                    StopScheduledTaskReceiver.action(applicationContext, taskId, runningToken, startedAt)).build())
        }
    }
}
