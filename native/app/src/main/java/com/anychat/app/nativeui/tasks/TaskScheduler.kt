package com.anychat.app.nativeui.tasks

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

internal class TaskScheduler(context: Context) {
    private val manager = WorkManager.getInstance(context.applicationContext)
    private val reminders = ReminderAlarms(context.applicationContext)
    val dao = TaskDatabase.open(context).dao()
    private val constraint = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    suspend fun schedule(task: ScheduledTask) {
        require(task.title.isNotBlank() && task.prompt.length <= 32_000)
        require(if (task.isReminder) task.model.isEmpty() && task.notify else task.prompt.isNotBlank() && task.model.isNotBlank())
        require(task.repeatMinutes == 0 || task.repeatMinutes >= 15)
        dao.save(task)
        if (task.isReminder) {
            reminders.schedule(task)
            return
        }
        val delay = (task.scheduledAt - System.currentTimeMillis()).coerceAtLeast(0)
        try {
            if (task.repeatMinutes > 0) {
                val request = PeriodicWorkRequestBuilder<ScheduledChatWorker>(task.repeatMinutes.toLong(), TimeUnit.MINUTES)
                    .setInputData(workDataOf("taskId" to task.id)).setConstraints(if (task.isReminder) Constraints.NONE else constraint)
                    .setInitialDelay(delay, TimeUnit.MILLISECONDS).build()
                withContext(Dispatchers.IO) { manager.enqueueUniquePeriodicWork("anychat-task-${task.id}", ExistingPeriodicWorkPolicy.UPDATE, request).result.get() }
            } else enqueueOnce(task, delay, "anychat-task-${task.id}")
        } catch (failure: Exception) {
            dao.save(task.copy(status = "failed", error = "Could not schedule task"))
            throw failure
        }
    }

    suspend fun runNow(id: String) {
        val task = dao.task(id) ?: return
        if (task.status == "running") return
        dao.reset(id)
        enqueueOnce(task, 0, if (task.repeatMinutes == 0) "anychat-task-$id" else "anychat-task-now-$id")
    }

    private suspend fun enqueueOnce(task: ScheduledTask, delay: Long, name: String) {
        val request = OneTimeWorkRequestBuilder<ScheduledChatWorker>()
            .setInputData(workDataOf("taskId" to task.id))
            .setConstraints(if (task.isReminder) Constraints.NONE else constraint).setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        withContext(Dispatchers.IO) { manager.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, request).result.get() }
    }

    suspend fun cancel(id: String) {
        dao.cancel(id)
        reminders.cancel(id)
        manager.cancelUniqueWork("anychat-task-$id")
        manager.cancelUniqueWork("anychat-task-now-$id")
    }

    suspend fun delete(id: String) {
        cancel(id)
        dao.delete(id)
    }
}
