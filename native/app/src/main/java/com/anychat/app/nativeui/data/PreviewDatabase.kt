package com.anychat.app.nativeui.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

@Entity
data class ImportedArchive(
    @PrimaryKey val archiveId: String,
    val importedAt: Long,
    val version: Int,
    val documentCount: Int,
    val attachmentCount: Int,
)

@Entity(primaryKeys = ["archiveId", "legacyId"])
data class PreviewChat(
    val archiveId: String,
    val legacyId: Long,
    val title: String,
    val projectName: String?,
    val activeBranchId: Long?,
    val lastUserAt: Long,
    val usageInput: Long,
    val usageOutput: Long,
    val usageThinking: Long,
    val usageCacheRead: Long?,
)

@Entity(primaryKeys = ["archiveId", "legacyId"], indices = [Index(value = ["archiveId", "chatId"])])
data class PreviewBranch(
    val archiveId: String,
    val legacyId: Long,
    val chatId: Long,
    val name: String,
    val forkedFromMessageId: Long?,
)

@Entity(primaryKeys = ["archiveId", "legacyId"], indices = [Index(value = ["archiveId", "branchId"])])
data class PreviewMessage(
    val archiveId: String,
    val legacyId: Long,
    val branchId: Long,
    val chatId: Long,
    val parentId: Long?,
    val role: String,
    val content: String,
    val reasoning: String?,
    val model: String?,
    val reasoningTokens: Long?,
    val attachmentNames: String,
    val truncated: Boolean,
)

@Dao
interface PreviewDao {
    @Query("SELECT * FROM PreviewChat ORDER BY lastUserAt DESC, title ASC")
    fun observeChats(): Flow<List<PreviewChat>>

    @Query("SELECT * FROM PreviewBranch WHERE archiveId = :archiveId AND chatId = :chatId ORDER BY legacyId")
    fun observeBranches(archiveId: String, chatId: Long): Flow<List<PreviewBranch>>

    @Query("SELECT * FROM PreviewMessage WHERE archiveId = :archiveId AND branchId = :branchId ORDER BY legacyId DESC LIMIT :limit")
    fun observeMessages(archiveId: String, branchId: Long, limit: Int): Flow<List<PreviewMessage>>

    @Query("SELECT EXISTS(SELECT 1 FROM ImportedArchive WHERE archiveId = :archiveId)")
    suspend fun containsArchive(archiveId: String): Boolean

    @Insert
    suspend fun insertArchive(archive: ImportedArchive)

    @Insert
    suspend fun insertChats(chats: List<PreviewChat>)

    @Insert
    suspend fun insertBranches(branches: List<PreviewBranch>)

    @Insert
    suspend fun insertMessages(messages: List<PreviewMessage>)
}

@Database(
    entities = [ImportedArchive::class, PreviewChat::class, PreviewBranch::class, PreviewMessage::class],
    version = 1,
    exportSchema = true,
)
abstract class PreviewDatabase : RoomDatabase() {
    abstract fun previewDao(): PreviewDao

    companion object {
        fun open(context: Context): PreviewDatabase =
            Room.databaseBuilder(context, PreviewDatabase::class.java, "anychat-native-preview.db").build()
    }
}

class PreviewRepository(private val database: PreviewDatabase) {
    val dao = database.previewDao()

    /** Atomic and idempotent for the same source archive. */
    suspend fun importSnapshot(snapshot: LegacySnapshot): Boolean = database.withTransaction {
        if (dao.containsArchive(snapshot.digest)) return@withTransaction false
        val id = snapshot.digest
        val projects = snapshot.projects.associateBy { it.id }
        dao.insertArchive(ImportedArchive(id, System.currentTimeMillis(), snapshot.version, snapshot.documentCount, snapshot.attachmentCount))
        dao.insertChats(snapshot.chats.map {
            PreviewChat(
                id, it.id, it.title, it.projectId?.let { projectId -> projects[projectId]?.name }, it.activeBranchId,
                it.lastUserAt, it.usageInput, it.usageOutput, it.usageThinking, it.usageCacheRead,
            )
        })
        dao.insertBranches(snapshot.branches.map {
            PreviewBranch(id, it.id, it.chatId, it.name, it.forkedFromMessageId)
        })
        for (batch in snapshot.messages.chunked(64)) {
            dao.insertMessages(batch.map {
                PreviewMessage(
                    id, it.id, it.branchId, it.chatId, it.parentId, it.role, it.content,
                    it.reasoning, it.model, it.reasoningTokens, it.attachmentNames.joinToString("\n"), it.truncated,
                )
            })
        }
        true
    }
}
