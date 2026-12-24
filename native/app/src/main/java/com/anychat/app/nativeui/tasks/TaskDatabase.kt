package com.anychat.app.nativeui.tasks

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Entity(tableName = "scheduled_tasks")
data class ScheduledTask(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String,
    val prompt: String,
    val providerId: String,
    val model: String,
    val scheduledAt: Long,
    val repeatMinutes: Int = 0,
    val notify: Boolean = true,
    val status: String = "scheduled",
    val result: String = "",
    val error: String = "",
    val lastRun: Long? = null,
    val runToken: String? = null,
) {
    @get:Ignore val isReminder: Boolean get() = providerId.isEmpty()
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM scheduled_tasks ORDER BY scheduledAt DESC")
    fun observe(): Flow<List<ScheduledTask>>
    @Query("SELECT * FROM scheduled_tasks WHERE id = :id")
    suspend fun task(id: String): ScheduledTask?
    @Upsert suspend fun save(task: ScheduledTask)
    @Query("DELETE FROM scheduled_tasks WHERE id = :id")
    suspend fun delete(id: String)
    @Query("UPDATE scheduled_tasks SET status = 'running', runToken = :token, lastRun = :now, error = '' WHERE id = :id AND status != 'cancelled' AND (status != 'running' OR runToken = :token OR lastRun < :stale)")
    suspend fun claim(id: String, token: String, now: Long, stale: Long): Int
    @Query("UPDATE scheduled_tasks SET status = :status, result = :result, error = :error, lastRun = :now, runToken = NULL WHERE id = :id AND runToken = :token AND status != 'cancelled'")
    suspend fun finish(id: String, token: String, status: String, result: String, error: String, now: Long)
    @Query("UPDATE scheduled_tasks SET status = 'cancelled', runToken = NULL WHERE id = :id")
    suspend fun cancel(id: String)
    @Query("UPDATE scheduled_tasks SET status = 'cancelled', runToken = NULL WHERE id = :id AND runToken = :token AND lastRun = :startedAt AND status = 'running'")
    suspend fun cancelRun(id: String, token: String, startedAt: Long): Int
    @Query("UPDATE scheduled_tasks SET status = 'scheduled', runToken = NULL, error = '' WHERE id = :id AND status != 'running'")
    suspend fun reset(id: String)
}

@Database(entities = [ScheduledTask::class], version = 1, exportSchema = true)
abstract class TaskDatabase : RoomDatabase() {
    abstract fun dao(): TaskDao
    companion object {
        @Volatile private var instance: TaskDatabase? = null
        fun open(context: Context): TaskDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, TaskDatabase::class.java, "anychat-tasks.db").build()
                .also { instance = it }
        }
    }
}
