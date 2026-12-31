package com.anychat.app.nativeui.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.util.UUID

enum class ProviderFormat { OPENAI, RESPONSES, ANTHROPIC, GEMINI;
    val supportsImageGeneration: Boolean get() = this != ANTHROPIC
    val supportsVideoGeneration: Boolean get() = this == OPENAI || this == RESPONSES
}

@Entity(tableName = "providers")
data class ProviderConfig(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val baseUrl: String,
    val encryptedKey: String? = null,
    val format: String = ProviderFormat.OPENAI.name,
    val model: String,
    val userAgent: String = "",
    val apiKeyHeader: Boolean = false,
    val reasoningEffort: String = "",
    val reasoningSupported: Boolean? = null,
    val toolCallsSupported: Boolean? = null,
    @ColumnInfo(defaultValue = "''") val imageModel: String = "",
    @ColumnInfo(defaultValue = "''") val videoModel: String = "",
    val contextLimit: Long? = null,
    @ColumnInfo(defaultValue = "''") val reasoningLevels: String = "",
    val inputModalities: String? = null,
    val chatSupported: Boolean? = null,
) {
    @get:Ignore val wireFormat: ProviderFormat get() = ProviderFormat.valueOf(format)
    @get:Ignore val declaredInputs: Set<String>? get() = inputModalities?.split(',')?.filter(String::isNotBlank)?.toSet()
}

@Entity(tableName = "conversations")
data class Conversation(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String,
    val updatedAt: Long = System.currentTimeMillis(),
    val providerId: String?,
    val model: String?,
    val projectId: String? = null,
    val profileId: String? = null,
    val parentId: String? = null,
    val forkedFromTurnId: Long? = null,
    @ColumnInfo(defaultValue = "''") val draft: String = "",
    val legacyMetadata: String? = null,
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
    val trashedAt: Long? = null,
    val badge: String? = null,
    val folderId: String? = null,
)

@Entity(tableName = "chat_folders")
data class ChatFolder(@PrimaryKey val id: String = UUID.randomUUID().toString(), val name: String)

@Entity(tableName = "queued_messages", foreignKeys = [ForeignKey(entity = Conversation::class,
    parentColumns = ["id"], childColumns = ["chatId"], onDelete = ForeignKey.CASCADE)], indices = [Index("chatId")])
data class SavedQueuedMessage(@PrimaryKey val id: String, val chatId: String, val text: String, val position: Long)

@Entity(tableName = "pending_runs", foreignKeys = [ForeignKey(entity = Conversation::class,
    parentColumns = ["id"], childColumns = ["chatId"], onDelete = ForeignKey.CASCADE)], indices = [Index("chatId")])
data class PendingRun(
    @PrimaryKey val chatId: String, val turnId: Long, val prompt: String,
    val imageRequest: Boolean = false, val imageSize: String = "", val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "0") val videoRequest: Boolean = false,
    @ColumnInfo(defaultValue = "'16:9'") val videoAspect: String = "16:9",
    @ColumnInfo(defaultValue = "'480p'") val videoResolution: String = "480p",
    @ColumnInfo(defaultValue = "8") val videoSeconds: Int = 8,
)

data class HistoryPreview(val conversationId: String, val preview: String?, val matchId: Long?)

@Entity(tableName = "chat_projects")
data class ChatProject(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val instructions: String = "",
    val preferredProviderId: String? = null,
    val preferredModel: String? = null,
)

@Entity(tableName = "assistant_profiles")
data class AssistantProfile(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val instructions: String = "",
    val memory: String = "",
    val memoryEnabled: Boolean = false,
    val preferredProviderId: String? = null,
    @ColumnInfo(defaultValue = "''") val preferredModel: String = "",
    @ColumnInfo(defaultValue = "127") val toolMask: Int = 127,
    val temperature: Double? = null,
    val maxOutputTokens: Int? = null,
    val badgeShape: String? = null,
    val badgeTone: String? = null,
    val speechVoice: String? = null,
) {
    fun allows(tool: ProfileTool): Boolean = toolMask and tool.bit != 0
}

enum class ProfileTool(val bit: Int) { SKILLS(1), WEB(2), FILES(4), SHELL(8), ROOT(16), MCP(32), MEMORY(64) }

@Entity(tableName = "profile_memory", foreignKeys = [ForeignKey(entity = AssistantProfile::class,
    parentColumns = ["id"], childColumns = ["profileId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("profileId"), Index(value = ["profileId", "normalizedTitle"], unique = true)])
data class ProfileMemoryEntry(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val profileId: String,
    val title: String,
    val normalizedTitle: String,
    val content: String,
    val updatedAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "0") val pinned: Boolean = false,
)

@Entity(
    tableName = "turns",
    foreignKeys = [ForeignKey(
        entity = Conversation::class,
        parentColumns = ["id"],
        childColumns = ["conversationId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("conversationId")],
)
data class Turn(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: String,
    val role: String,
    val content: String = "",
    val reasoning: String = "",
    val status: String = "complete",
    val model: String? = null,
    val imagePath: String? = null,
    val imageRequest: Boolean = false,
    val imageSize: String = "",
    val videoPath: String? = null,
    @ColumnInfo(defaultValue = "0") val videoRequest: Boolean = false,
    @ColumnInfo(defaultValue = "'16:9'") val videoAspect: String = "16:9",
    @ColumnInfo(defaultValue = "'480p'") val videoResolution: String = "480p",
    @ColumnInfo(defaultValue = "8") val videoSeconds: Int = 8,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val reasoningTokens: Long = 0,
    val cachedTokens: Long = 0,
    val error: String? = null,
    @ColumnInfo(defaultValue = "1") val variantCount: Int = 1,
    @ColumnInfo(defaultValue = "0") val variantIndex: Int = 0,
    val createdAt: Long? = System.currentTimeMillis(),
    val contextTokens: Long? = null,
    val contextSource: String? = null,
    val replayJson: String? = null,
    val contextTrimmed: Boolean? = null,
)

@Entity(
    tableName = "answer_variants",
    primaryKeys = ["turnId", "variantIndex"],
    foreignKeys = [ForeignKey(entity = Turn::class, parentColumns = ["id"], childColumns = ["turnId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("turnId")],
)
data class AnswerVariant(
    val turnId: Long,
    val variantIndex: Int,
    val content: String,
    val reasoning: String,
    val status: String,
    val model: String?,
    val imagePath: String?,
    val inputTokens: Long,
    val outputTokens: Long,
    val reasoningTokens: Long,
    val cachedTokens: Long,
    val error: String?,
    val contextTokens: Long? = null,
    val contextSource: String? = null,
    val replayJson: String? = null,
    val contextTrimmed: Boolean? = null,
    val videoPath: String? = null,
    @ColumnInfo(defaultValue = "0") val videoRequest: Boolean = false,
    @ColumnInfo(defaultValue = "'16:9'") val videoAspect: String = "16:9",
    @ColumnInfo(defaultValue = "'480p'") val videoResolution: String = "480p",
    @ColumnInfo(defaultValue = "8") val videoSeconds: Int = 8,
) {
    fun applyTo(turn: Turn) = turn.copy(
        variantIndex = variantIndex, content = content, reasoning = reasoning, status = status,
        model = model, imagePath = imagePath, inputTokens = inputTokens, outputTokens = outputTokens,
        reasoningTokens = reasoningTokens, cachedTokens = cachedTokens, error = error,
        contextTokens = contextTokens, contextSource = contextSource, replayJson = replayJson, contextTrimmed = contextTrimmed,
        videoPath = videoPath, videoRequest = videoRequest, videoAspect = videoAspect, videoResolution = videoResolution, videoSeconds = videoSeconds,
    )

    companion object {
        fun from(turn: Turn) = AnswerVariant(turn.id, turn.variantIndex, turn.content, turn.reasoning, turn.status,
            turn.model, turn.imagePath, turn.inputTokens, turn.outputTokens, turn.reasoningTokens, turn.cachedTokens, turn.error,
            turn.contextTokens, turn.contextSource, turn.replayJson, turn.contextTrimmed,
            turn.videoPath, turn.videoRequest, turn.videoAspect, turn.videoResolution, turn.videoSeconds)
    }
}

@Entity(
    tableName = "attachments",
    foreignKeys = [ForeignKey(entity = Turn::class, parentColumns = ["id"], childColumns = ["turnId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("turnId"), Index("draftKey"), Index("projectId"), Index("path")],
)
data class StoredAttachment(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val mime: String,
    val size: Long,
    val path: String,
    val kind: String,
    val turnId: Long? = null,
    val draftKey: String? = null,
    val projectId: String? = null,
)

@Entity(tableName = "legacy_imports")
data class LegacyImportRecord(@PrimaryKey val digest: String, val importedAt: Long, val conversations: Int)

data class HistoryTurnCost(val id: Long, val role: String, val variantIndex: Int, val bytes: Long)

@Dao
interface ConversationDao {
    @Query("SELECT * FROM legacy_imports WHERE digest = :digest")
    suspend fun importedArchive(digest: String): LegacyImportRecord?
    @Insert suspend fun recordImport(record: LegacyImportRecord)

    @Query("SELECT * FROM providers ORDER BY name COLLATE NOCASE")
    fun observeProviders(): Flow<List<ProviderConfig>>
    @Query("SELECT * FROM providers WHERE id = :id")
    suspend fun provider(id: String): ProviderConfig?
    @Upsert suspend fun saveProvider(provider: ProviderConfig)
    @Query("DELETE FROM providers WHERE id = :id") suspend fun deleteProvider(id: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertUsage(record: UsageRecord)
    @Query("SELECT * FROM usage_records ORDER BY recordedAt, id") suspend fun backupUsage(): List<UsageRecord>
    @Query("DELETE FROM usage_records") suspend fun clearUsage()
    @Query("""SELECT providerId, providerName, model, COUNT(*) AS responses, COALESCE(SUM(inputTokens), 0) AS input,
        COALESCE(SUM(outputTokens), 0) AS output, COALESCE(SUM(reasoningTokens), 0) AS reasoning, COALESCE(SUM(cachedTokens), 0) AS cached,
        COUNT(inputTokens) AS inputKnown, COUNT(outputTokens) AS outputKnown, COUNT(reasoningTokens) AS reasoningKnown, COUNT(cachedTokens) AS cachedKnown
        FROM usage_records WHERE recordedAt >= :since GROUP BY providerId, providerName, model ORDER BY input + output DESC""")
    fun observeModelUsage(since: Long): Flow<List<ModelUsage>>
    @Query("""SELECT COALESCE(strftime('%Y-%m-%d', recordedAt / 1000, 'unixepoch', 'localtime'), '') AS day,
        COALESCE(SUM(inputTokens), 0) AS input, COALESCE(SUM(outputTokens), 0) AS output
        FROM usage_records WHERE recordedAt >= :since GROUP BY day ORDER BY day DESC LIMIT 31""")
    fun observeDayUsage(since: Long): Flow<List<DayUsage>>

    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    suspend fun backupConversations(): List<Conversation>
    @Query("SELECT * FROM chat_projects ORDER BY name COLLATE NOCASE")
    suspend fun backupProjects(): List<ChatProject>
    @Query("SELECT * FROM assistant_profiles ORDER BY name COLLATE NOCASE")
    suspend fun backupProfiles(): List<AssistantProfile>
    @Query("SELECT * FROM turns WHERE conversationId = :id AND id > :after ORDER BY id LIMIT 128")
    suspend fun backupTurns(id: String, after: Long): List<Turn>
    @Query("SELECT * FROM attachments ORDER BY id")
    suspend fun backupAttachments(): List<StoredAttachment>
    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    fun observeConversations(): Flow<List<Conversation>>
    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun conversation(id: String): Conversation?
    @Upsert suspend fun saveConversation(conversation: Conversation)
    @Query("DELETE FROM conversations WHERE id = :id") suspend fun deleteConversation(id: String)
    @Query("UPDATE conversations SET archived = :archived WHERE id IN (:ids) AND trashedAt IS NULL")
    suspend fun archiveConversations(ids: List<String>, archived: Boolean)
    @Query("UPDATE conversations SET trashedAt = :now WHERE id IN (:ids) AND trashedAt IS NULL")
    suspend fun trashConversations(ids: List<String>, now: Long)
    @Query("UPDATE conversations SET trashedAt = NULL WHERE id IN (:ids) AND trashedAt IS NOT NULL")
    suspend fun restoreConversations(ids: List<String>)
    @Query("SELECT id FROM conversations WHERE id IN (:ids) AND trashedAt IS NULL AND archived != :archived")
    suspend fun chatsWithOppositeArchiveState(ids: List<String>, archived: Boolean): List<String>
    @Query("SELECT id FROM conversations WHERE id IN (:ids) AND trashedAt IS NULL")
    suspend fun activeHistoryIds(ids: List<String>): List<String>
    @Query("UPDATE conversations SET trashedAt = NULL WHERE id IN (:ids) AND trashedAt = :timestamp")
    suspend fun undoTrash(ids: List<String>, timestamp: Long)
    @Query("SELECT id FROM conversations WHERE trashedAt <= :cutoff ORDER BY trashedAt, id LIMIT 100")
    suspend fun expiredTrash(cutoff: Long): List<String>
    @Query("UPDATE conversations SET parentId = NULL, forkedFromTurnId = NULL WHERE parentId = :id")
    suspend fun detachConversationBranches(id: String)
    @Query("UPDATE conversations SET draft = :draft WHERE id = :id")
    suspend fun saveDraft(id: String, draft: String)
    @Query("UPDATE conversations SET title = :title WHERE id = :id")
    suspend fun renameConversation(id: String, title: String)
    @Query("UPDATE conversations SET badge = :badge WHERE id = :id AND trashedAt IS NULL")
    suspend fun updateConversationBadge(id: String, badge: String?)
    @Query("SELECT * FROM chat_folders ORDER BY name COLLATE NOCASE, id")
    fun observeFolders(): Flow<List<ChatFolder>>
    @Query("SELECT * FROM chat_folders ORDER BY name COLLATE NOCASE, id")
    suspend fun backupFolders(): List<ChatFolder>
    @Query("SELECT EXISTS(SELECT 1 FROM chat_folders WHERE id = :id)")
    suspend fun hasFolder(id: String): Boolean
    @Upsert suspend fun saveFolder(folder: ChatFolder)
    @Query("UPDATE conversations SET folderId = :folderId WHERE id IN (:ids) AND trashedAt IS NULL")
    suspend fun moveToFolder(ids: List<String>, folderId: String?)
    @Query("UPDATE conversations SET folderId = NULL WHERE folderId = :id")
    suspend fun detachFolder(id: String)
    @Query("DELETE FROM chat_folders WHERE id = :id")
    suspend fun deleteFolder(id: String)
    @Query("UPDATE conversations SET projectId = :project WHERE id = :id")
    suspend fun assignProject(id: String, project: String?)
    @Query("UPDATE conversations SET providerId = :providerId, model = :model WHERE id = :id")
    suspend fun assignConversationModel(id: String, providerId: String, model: String)
    @Query("UPDATE conversations SET profileId = :profile WHERE id = :id")
    suspend fun assignProfile(id: String, profile: String?)
    @Query("""
        SELECT c.id AS conversationId, COALESCE(
            (SELECT substr(t.content, max(1, instr(lower(t.content), lower(:term)) - 32), 240)
             FROM turns t WHERE t.conversationId = c.id AND t.role IN ('user', 'assistant')
             AND t.content LIKE :pattern ESCAPE '!' ORDER BY t.id DESC LIMIT 1),
            (SELECT substr(t.content, 1, 240) FROM turns t WHERE t.conversationId = c.id
             AND t.role IN ('user', 'assistant') AND t.content != '' ORDER BY t.id DESC LIMIT 1)
         ) AS preview,
         (SELECT t.id FROM turns t WHERE t.conversationId = c.id AND t.role IN ('user', 'assistant')
          AND t.content LIKE :pattern ESCAPE '!' ORDER BY t.id DESC LIMIT 1) AS matchId
         FROM conversations c
        WHERE :pattern IS NULL OR c.title LIKE :pattern ESCAPE '!' OR EXISTS (
            SELECT 1 FROM turns t WHERE t.conversationId = c.id AND t.role IN ('user', 'assistant')
            AND t.content LIKE :pattern ESCAPE '!'
        )
    """)
    fun observeHistoryPreviews(term: String, pattern: String?): Flow<List<HistoryPreview>>

    @Query("""
        SELECT c.id AS conversationId,
         (SELECT substr(t.content, 1, 240) FROM turns t WHERE t.conversationId = c.id
          AND t.role IN ('user', 'assistant') AND t.content != '' ORDER BY t.id DESC LIMIT 1) AS preview,
         NULL AS matchId
         FROM conversations c
    """)
    fun observeHistoryPreviewSnippets(): Flow<List<HistoryPreview>>

    @Query("SELECT COUNT(*) FROM turns WHERE conversationId = :chatId AND id > :turnId")
    suspend fun turnsAfter(chatId: String, turnId: Long): Int
    @Query("SELECT id FROM turns WHERE conversationId = :chatId AND id > :turnId")
    suspend fun turnIdsAfter(chatId: String, turnId: Long): List<Long>
    @Query("SELECT imagePath FROM turns WHERE conversationId = :chatId AND id > :turnId AND imagePath IS NOT NULL UNION SELECT imagePath FROM answer_variants WHERE imagePath IS NOT NULL AND turnId IN (SELECT id FROM turns WHERE conversationId = :chatId AND id > :turnId)")
    suspend fun imagesAfter(chatId: String, turnId: Long): List<String>
    @Query("SELECT videoPath FROM turns WHERE conversationId = :chatId AND id > :turnId AND videoPath IS NOT NULL UNION SELECT videoPath FROM answer_variants WHERE videoPath IS NOT NULL AND turnId IN (SELECT id FROM turns WHERE conversationId = :chatId AND id > :turnId)")
    suspend fun videosAfter(chatId: String, turnId: Long): List<String>
    @Query("SELECT path FROM attachments WHERE turnId IN (SELECT id FROM turns WHERE conversationId = :chatId AND id > :turnId)")
    suspend fun attachmentPathsAfter(chatId: String, turnId: Long): List<String>
    @Query("UPDATE conversations SET forkedFromTurnId = NULL WHERE parentId = :chatId AND forkedFromTurnId IN (SELECT id FROM turns WHERE conversationId = :chatId AND id > :turnId)")
    suspend fun unlinkForkAnchorsAfter(chatId: String, turnId: Long)
    @Query("DELETE FROM turns WHERE conversationId = :chatId AND id > :turnId")
    suspend fun deleteTurnsAfter(chatId: String, turnId: Long)

    @Query("SELECT * FROM queued_messages WHERE chatId = :chatId ORDER BY position, id")
    fun observeQueuedMessages(chatId: String): Flow<List<SavedQueuedMessage>>
    @Query("SELECT * FROM queued_messages WHERE chatId = :chatId ORDER BY position, id LIMIT 1")
    suspend fun firstQueuedMessage(chatId: String): SavedQueuedMessage?
    @Query("SELECT COUNT(*) FROM queued_messages WHERE chatId = :chatId")
    suspend fun queuedCount(chatId: String): Int
    @Query("SELECT COALESCE(MAX(position), 0) + 1 FROM queued_messages WHERE chatId = :chatId")
    suspend fun nextQueuePosition(chatId: String): Long
    @Insert suspend fun insertQueuedMessage(message: SavedQueuedMessage)
    @Query("UPDATE queued_messages SET text = :text WHERE id = :id AND chatId = :chatId")
    suspend fun updateQueuedMessage(id: String, chatId: String, text: String): Int
    @Query("DELETE FROM queued_messages WHERE id = :id AND chatId = :chatId")
    suspend fun deleteQueuedMessage(id: String, chatId: String): Int

    @Query("SELECT * FROM chat_projects ORDER BY name COLLATE NOCASE")
    fun observeProjects(): Flow<List<ChatProject>>
    @Query("SELECT * FROM chat_projects WHERE id = :id")
    suspend fun project(id: String): ChatProject?
    @Upsert suspend fun saveProject(project: ChatProject)
    @Query("UPDATE conversations SET projectId = NULL WHERE projectId = :id")
    suspend fun detachProject(id: String)
    @Query("DELETE FROM chat_projects WHERE id = :id")
    suspend fun deleteProject(id: String)
    @Query("UPDATE chat_projects SET preferredProviderId = NULL WHERE preferredProviderId = :providerId")
    suspend fun detachProjectProvider(providerId: String)

    @Query("SELECT * FROM assistant_profiles ORDER BY name COLLATE NOCASE")
    fun observeProfiles(): Flow<List<AssistantProfile>>
    @Query("SELECT * FROM assistant_profiles WHERE id = :id")
    suspend fun profile(id: String): AssistantProfile?
    @Upsert suspend fun saveProfile(profile: AssistantProfile)
    @Query("UPDATE conversations SET profileId = NULL WHERE profileId = :id")
    suspend fun detachProfile(id: String)
    @Query("DELETE FROM assistant_profiles WHERE id = :id")
    suspend fun deleteProfile(id: String)
    @Query("UPDATE assistant_profiles SET preferredProviderId = NULL, preferredModel = '' WHERE preferredProviderId = :providerId")
    suspend fun detachProfileProvider(providerId: String)
    @Query("SELECT * FROM profile_memory WHERE profileId = :profileId ORDER BY updatedAt DESC")
    fun observeMemories(profileId: String): Flow<List<ProfileMemoryEntry>>
    @Query("SELECT * FROM profile_memory WHERE profileId = :profileId ORDER BY updatedAt DESC LIMIT 256")
    suspend fun memories(profileId: String): List<ProfileMemoryEntry>
    @Query("SELECT * FROM profile_memory WHERE profileId = :profileId AND normalizedTitle = :title")
    suspend fun memoryByTitle(profileId: String, title: String): ProfileMemoryEntry?
    @Query("SELECT * FROM profile_memory WHERE profileId = :profileId AND id = :id")
    suspend fun memory(profileId: String, id: String): ProfileMemoryEntry?
    @Query("SELECT COUNT(*) FROM profile_memory WHERE profileId = :profileId")
    suspend fun memoryCount(profileId: String): Int
    @Query("SELECT COUNT(*) FROM profile_memory WHERE profileId = :profileId AND pinned = 1")
    suspend fun pinnedMemoryCount(profileId: String): Int
    @Upsert suspend fun saveMemory(entry: ProfileMemoryEntry)
    @Query("DELETE FROM profile_memory WHERE profileId = :profileId AND id = :id")
    suspend fun deleteMemory(profileId: String, id: String)

    @Query("SELECT COALESCE(SUM(length(CAST(content AS BLOB))), 0) FROM turns WHERE conversationId = :conversationId AND imageRequest = 0")
    fun observeContextBytes(conversationId: String): Flow<Long>
    @Query("SELECT * FROM turns WHERE conversationId = :conversationId ORDER BY id DESC LIMIT :limit")
    fun observeTurns(conversationId: String, limit: Int): Flow<List<Turn>>
    @Query("""SELECT id, role, variantIndex, length(CAST(content AS BLOB)) + length(CAST(reasoning AS BLOB)) +
        COALESCE(length(CAST(replayJson AS BLOB)), 0) + 64 AS bytes FROM turns
        WHERE conversationId = :conversationId AND id < :before AND imageRequest = 0 ORDER BY id""")
    suspend fun historyCosts(conversationId: String, before: Long): List<HistoryTurnCost>
    @Query("SELECT * FROM turns WHERE conversationId = :conversationId AND id >= :from AND id < :before AND imageRequest = 0 ORDER BY id")
    suspend fun historyTurns(conversationId: String, from: Long, before: Long): List<Turn>
    @Query("SELECT * FROM turns WHERE conversationId = :conversationId AND id < :before AND role = 'user' ORDER BY id DESC LIMIT 1")
    suspend fun lastUserBefore(conversationId: String, before: Long): Turn?
    @Query("SELECT imagePath FROM turns WHERE conversationId = :conversationId AND role = 'assistant' AND status = 'complete' AND imagePath IS NOT NULL AND id < :before ORDER BY id DESC LIMIT 1")
    suspend fun lastGeneratedImageBefore(conversationId: String, before: Long): String?
    @Query("SELECT * FROM turns WHERE conversationId = :conversationId ORDER BY id")
    suspend fun turns(conversationId: String): List<Turn>
    @Insert suspend fun insertTurn(turn: Turn): Long
    @Update suspend fun updateTurn(turn: Turn)
    @Query("UPDATE turns SET status = 'stopped' WHERE status = 'streaming'")
    suspend fun recoverInterruptedTurns()
    @Query("UPDATE turns SET status = 'stopped' WHERE status = 'streaming' AND id NOT IN (:keep)")
    suspend fun recoverInterruptedTurnsExcept(keep: List<Long>)
    @Query("SELECT * FROM pending_runs ORDER BY createdAt")
    suspend fun pendingRuns(): List<PendingRun>
    @Upsert suspend fun savePendingRun(run: PendingRun)
    @Query("DELETE FROM pending_runs WHERE chatId = :chatId")
    suspend fun deletePendingRun(chatId: String)

    @Query("SELECT * FROM turns WHERE id = :id") suspend fun turn(id: Long): Turn?
    @Query("SELECT * FROM turns WHERE conversationId = :id ORDER BY id DESC LIMIT 1")
    suspend fun latestTurn(id: String): Turn?
    @Upsert suspend fun saveVariant(variant: AnswerVariant)
    @Query("SELECT * FROM answer_variants WHERE turnId = :turnId AND variantIndex = :index")
    suspend fun variant(turnId: Long, index: Int): AnswerVariant?
    @Query("SELECT * FROM answer_variants WHERE turnId = :turnId ORDER BY variantIndex")
    suspend fun variants(turnId: Long): List<AnswerVariant>
    @Query("SELECT imagePath FROM turns WHERE conversationId = :id AND imagePath IS NOT NULL")
    suspend fun turnImages(id: String): List<String>
    @Query("SELECT imagePath FROM answer_variants WHERE imagePath IS NOT NULL AND turnId IN (SELECT id FROM turns WHERE conversationId = :id)")
    suspend fun variantImages(id: String): List<String>
    @Query("SELECT videoPath FROM turns WHERE conversationId = :id AND videoPath IS NOT NULL")
    suspend fun turnVideos(id: String): List<String>
    @Query("SELECT videoPath FROM answer_variants WHERE videoPath IS NOT NULL AND turnId IN (SELECT id FROM turns WHERE conversationId = :id)")
    suspend fun variantVideos(id: String): List<String>
    @Query("SELECT * FROM attachments WHERE draftKey = :key ORDER BY name COLLATE NOCASE")
    fun observeDraftAttachments(key: String): Flow<List<StoredAttachment>>
    @Query("SELECT * FROM attachments WHERE draftKey = :key")
    suspend fun draftAttachments(key: String): List<StoredAttachment>
    @Query("SELECT * FROM attachments WHERE projectId = :id ORDER BY name COLLATE NOCASE")
    fun observeProjectDocuments(id: String): Flow<List<StoredAttachment>>
    @Query("SELECT * FROM attachments WHERE projectId = :id")
    suspend fun projectDocuments(id: String): List<StoredAttachment>
    @Query("SELECT * FROM attachments WHERE turnId IN (SELECT id FROM turns WHERE conversationId = :chatId AND id >= :from)")
    fun observeVisibleChatAttachments(chatId: String, from: Long): Flow<List<StoredAttachment>>
    @Query("SELECT * FROM attachments WHERE turnId IN (SELECT id FROM turns WHERE conversationId = :chatId)")
    suspend fun chatAttachments(chatId: String): List<StoredAttachment>
    @Query("""
        SELECT a.* FROM attachments a
        LEFT JOIN turns t ON t.id = a.turnId
        LEFT JOIN conversations c ON c.id = t.conversationId
        WHERE (a.projectId IS NOT NULL OR (c.id IS NOT NULL AND c.trashedAt IS NULL))
        ORDER BY a.name COLLATE NOCASE, a.id
    """)
    fun observeFileLibrary(): Flow<List<StoredAttachment>>
    @Query("SELECT DISTINCT t.imagePath FROM turns t INNER JOIN conversations c ON c.id = t.conversationId WHERE t.imagePath IS NOT NULL AND c.trashedAt IS NULL ORDER BY t.id DESC")
    fun observeGeneratedImages(): Flow<List<String>>
    @Query("SELECT EXISTS(SELECT 1 FROM turns t INNER JOIN conversations c ON c.id = t.conversationId WHERE t.imagePath = :path AND c.trashedAt IS NULL)")
    suspend fun hasLibraryImage(path: String): Boolean
    @Query("SELECT * FROM attachments WHERE turnId IN (SELECT id FROM turns WHERE conversationId = :chatId AND id >= :from AND id < :before AND imageRequest = 0)")
    suspend fun historyAttachments(chatId: String, from: Long, before: Long): List<StoredAttachment>
    @Query("SELECT * FROM attachments WHERE id = :id")
    suspend fun attachment(id: String): StoredAttachment?
    @Insert suspend fun insertAttachment(attachment: StoredAttachment)
    @Query("UPDATE attachments SET turnId = :turnId, draftKey = NULL WHERE draftKey = :key")
    suspend fun attachDraft(key: String, turnId: Long)
    @Query("DELETE FROM attachments WHERE id = :id")
    suspend fun deleteAttachment(id: String)
    @Query("DELETE FROM attachments WHERE draftKey = :key")
    suspend fun deleteDraftAttachments(key: String)
    @Query("DELETE FROM attachments WHERE projectId = :id")
    suspend fun deleteProjectDocuments(id: String)
    @Query("SELECT DISTINCT path FROM attachments WHERE path LIKE '%/legacy-%'")
    suspend fun legacyAttachmentPaths(): List<String>
    @Query("SELECT COUNT(*) FROM attachments WHERE path = :path")
    suspend fun attachmentReferences(path: String): Int

    @Query("SELECT (SELECT COUNT(*) FROM turns WHERE imagePath = :path) + (SELECT COUNT(*) FROM answer_variants WHERE imagePath = :path)")
    suspend fun imageReferences(path: String): Int
    @Query("SELECT (SELECT COUNT(*) FROM turns WHERE videoPath = :path) + (SELECT COUNT(*) FROM answer_variants WHERE videoPath = :path)")
    suspend fun videoReferences(path: String): Int
}

@Database(entities = [ProviderConfig::class, Conversation::class, Turn::class, AnswerVariant::class, ChatProject::class, AssistantProfile::class, StoredAttachment::class, LegacyImportRecord::class, ProfileMemoryEntry::class, UsageRecord::class, ChatFolder::class, SavedQueuedMessage::class, PendingRun::class], version = 20, exportSchema = true)
abstract class ConversationDatabase : RoomDatabase() {
    abstract fun dao(): ConversationDao

    companion object {
        private val migration1To2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE providers ADD COLUMN reasoningSupported INTEGER")
                db.execSQL("ALTER TABLE turns ADD COLUMN variantCount INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE turns ADD COLUMN variantIndex INTEGER NOT NULL DEFAULT 0")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS answer_variants (
                        turnId INTEGER NOT NULL, variantIndex INTEGER NOT NULL, content TEXT NOT NULL,
                        reasoning TEXT NOT NULL, status TEXT NOT NULL, model TEXT, imagePath TEXT,
                        inputTokens INTEGER NOT NULL, outputTokens INTEGER NOT NULL, reasoningTokens INTEGER NOT NULL,
                        cachedTokens INTEGER NOT NULL, error TEXT, PRIMARY KEY(turnId, variantIndex),
                        FOREIGN KEY(turnId) REFERENCES turns(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_answer_variants_turnId ON answer_variants(turnId)")
            }
        }
        private val migration2To3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE providers ADD COLUMN imageModel TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE conversations ADD COLUMN projectId TEXT")
                db.execSQL("ALTER TABLE conversations ADD COLUMN profileId TEXT")
                db.execSQL("ALTER TABLE conversations ADD COLUMN parentId TEXT")
                db.execSQL("ALTER TABLE conversations ADD COLUMN forkedFromTurnId INTEGER")
                db.execSQL("ALTER TABLE conversations ADD COLUMN draft TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE TABLE IF NOT EXISTS chat_projects (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, instructions TEXT NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS assistant_profiles (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, instructions TEXT NOT NULL, memory TEXT NOT NULL, memoryEnabled INTEGER NOT NULL)")
            }
        }
        private val migration3To4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS attachments (
                        id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, mime TEXT NOT NULL, size INTEGER NOT NULL,
                        path TEXT NOT NULL, kind TEXT NOT NULL, turnId INTEGER, draftKey TEXT, projectId TEXT,
                        FOREIGN KEY(turnId) REFERENCES turns(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
                listOf("turnId", "draftKey", "projectId", "path").forEach { column ->
                    db.execSQL("CREATE INDEX IF NOT EXISTS index_attachments_$column ON attachments($column)")
                }
            }
        }
        private val migration4To5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE providers ADD COLUMN toolCallsSupported INTEGER")
            }
        }
        private val migration5To6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversations ADD COLUMN legacyMetadata TEXT")
                db.execSQL("ALTER TABLE turns ADD COLUMN createdAt INTEGER")
                db.execSQL("ALTER TABLE providers ADD COLUMN contextLimit INTEGER")
                db.execSQL("ALTER TABLE turns ADD COLUMN contextTokens INTEGER")
                db.execSQL("ALTER TABLE turns ADD COLUMN contextSource TEXT")
                db.execSQL("ALTER TABLE answer_variants ADD COLUMN contextTokens INTEGER")
                db.execSQL("ALTER TABLE answer_variants ADD COLUMN contextSource TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS legacy_imports (digest TEXT NOT NULL PRIMARY KEY, importedAt INTEGER NOT NULL, conversations INTEGER NOT NULL)")
            }
        }
        private val migration6To7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE assistant_profiles ADD COLUMN preferredProviderId TEXT")
                db.execSQL("ALTER TABLE assistant_profiles ADD COLUMN preferredModel TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE assistant_profiles ADD COLUMN toolMask INTEGER NOT NULL DEFAULT 127")
                db.execSQL("ALTER TABLE assistant_profiles ADD COLUMN temperature REAL")
                db.execSQL("ALTER TABLE assistant_profiles ADD COLUMN maxOutputTokens INTEGER")
                db.execSQL("CREATE TABLE IF NOT EXISTS profile_memory (id TEXT NOT NULL PRIMARY KEY, profileId TEXT NOT NULL, title TEXT NOT NULL, normalizedTitle TEXT NOT NULL, content TEXT NOT NULL, updatedAt INTEGER NOT NULL, FOREIGN KEY(profileId) REFERENCES assistant_profiles(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_profile_memory_profileId ON profile_memory(profileId)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_profile_memory_profileId_normalizedTitle ON profile_memory(profileId, normalizedTitle)")
            }
        }
        private val migration7To8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE providers ADD COLUMN reasoningLevels TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE providers ADD COLUMN inputModalities TEXT")
                db.execSQL("ALTER TABLE providers ADD COLUMN chatSupported INTEGER")
            }
        }
        private val migration8To9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE turns ADD COLUMN replayJson TEXT")
                db.execSQL("ALTER TABLE answer_variants ADD COLUMN replayJson TEXT")
            }
        }
        private val migration9To10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_projects ADD COLUMN preferredProviderId TEXT")
                db.execSQL("ALTER TABLE chat_projects ADD COLUMN preferredModel TEXT")
                db.execSQL("ALTER TABLE turns ADD COLUMN contextTrimmed INTEGER")
                db.execSQL("ALTER TABLE answer_variants ADD COLUMN contextTrimmed INTEGER")
            }
        }
        private val migration10To11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS usage_records (id TEXT NOT NULL PRIMARY KEY, recordedAt INTEGER NOT NULL, providerId TEXT NOT NULL, providerName TEXT NOT NULL, model TEXT NOT NULL, inputTokens INTEGER, outputTokens INTEGER, reasoningTokens INTEGER, cachedTokens INTEGER)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_usage_records_recordedAt ON usage_records(recordedAt)")
            }
        }
        private val migration11To12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversations ADD COLUMN archived INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE conversations ADD COLUMN trashedAt INTEGER")
            }
        }
        private val migration12To13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE assistant_profiles ADD COLUMN badgeShape TEXT")
                db.execSQL("ALTER TABLE assistant_profiles ADD COLUMN badgeTone TEXT")
            }
        }
        private val migration13To14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversations ADD COLUMN badge TEXT")
            }
        }
        private val migration14To15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS chat_folders (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL)")
                db.execSQL("ALTER TABLE conversations ADD COLUMN folderId TEXT")
            }
        }
        private val migration15To16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE profile_memory ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
            }
        }
        private val migration16To17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS queued_messages (id TEXT NOT NULL PRIMARY KEY, chatId TEXT NOT NULL, text TEXT NOT NULL, position INTEGER NOT NULL, FOREIGN KEY(chatId) REFERENCES conversations(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_queued_messages_chatId ON queued_messages(chatId)")
            }
        }
        private val migration17To18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE assistant_profiles ADD COLUMN speechVoice TEXT")
            }
        }
        private val migration18To19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS pending_runs (chatId TEXT NOT NULL PRIMARY KEY, turnId INTEGER NOT NULL, prompt TEXT NOT NULL, imageRequest INTEGER NOT NULL, imageSize TEXT NOT NULL, createdAt INTEGER NOT NULL, FOREIGN KEY(chatId) REFERENCES conversations(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_pending_runs_chatId ON pending_runs(chatId)")
            }
        }
        private val migration19To20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE providers ADD COLUMN videoModel TEXT NOT NULL DEFAULT ''")
                listOf("turns", "answer_variants").forEach { table ->
                    db.execSQL("ALTER TABLE $table ADD COLUMN videoPath TEXT")
                    db.execSQL("ALTER TABLE $table ADD COLUMN videoRequest INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE $table ADD COLUMN videoAspect TEXT NOT NULL DEFAULT '16:9'")
                    db.execSQL("ALTER TABLE $table ADD COLUMN videoResolution TEXT NOT NULL DEFAULT '480p'")
                    db.execSQL("ALTER TABLE $table ADD COLUMN videoSeconds INTEGER NOT NULL DEFAULT 8")
                }
                db.execSQL("ALTER TABLE pending_runs ADD COLUMN videoRequest INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE pending_runs ADD COLUMN videoAspect TEXT NOT NULL DEFAULT '16:9'")
                db.execSQL("ALTER TABLE pending_runs ADD COLUMN videoResolution TEXT NOT NULL DEFAULT '480p'")
                db.execSQL("ALTER TABLE pending_runs ADD COLUMN videoSeconds INTEGER NOT NULL DEFAULT 8")
            }
        }
        fun open(context: Context): ConversationDatabase =
            Room.databaseBuilder(context, ConversationDatabase::class.java, "anychat-conversations.db")
                .addMigrations(migration1To2, migration2To3, migration3To4, migration4To5, migration5To6, migration6To7, migration7To8, migration8To9, migration9To10, migration10To11, migration11To12, migration12To13, migration13To14, migration14To15, migration15To16, migration16To17, migration17To18, migration18To19, migration19To20).build()
    }
}
