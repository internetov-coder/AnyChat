package com.anychat.app.nativeui.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import java.util.UUID

enum class ProviderFormat { OPENAI, RESPONSES, ANTHROPIC, GEMINI }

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
) {
    @get:Ignore val wireFormat: ProviderFormat get() = ProviderFormat.valueOf(format)
}

@Entity(tableName = "conversations")
data class Conversation(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String,
    val updatedAt: Long = System.currentTimeMillis(),
    val providerId: String?,
    val model: String?,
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
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val reasoningTokens: Long = 0,
    val cachedTokens: Long = 0,
    val error: String? = null,
)

@Dao
interface ConversationDao {
    @Query("SELECT * FROM providers ORDER BY name COLLATE NOCASE")
    fun observeProviders(): Flow<List<ProviderConfig>>
    @Query("SELECT * FROM providers WHERE id = :id")
    suspend fun provider(id: String): ProviderConfig?
    @Upsert suspend fun saveProvider(provider: ProviderConfig)
    @Query("DELETE FROM providers WHERE id = :id") suspend fun deleteProvider(id: String)

    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    fun observeConversations(): Flow<List<Conversation>>
    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun conversation(id: String): Conversation?
    @Upsert suspend fun saveConversation(conversation: Conversation)
    @Query("DELETE FROM conversations WHERE id = :id") suspend fun deleteConversation(id: String)

    @Query("SELECT * FROM turns WHERE conversationId = :conversationId ORDER BY id DESC LIMIT :limit")
    fun observeTurns(conversationId: String, limit: Int): Flow<List<Turn>>
    @Query("SELECT * FROM turns WHERE conversationId = :conversationId ORDER BY id")
    suspend fun turns(conversationId: String): List<Turn>
    @Insert suspend fun insertTurn(turn: Turn): Long
    @Update suspend fun updateTurn(turn: Turn)
    @Query("UPDATE turns SET status = 'stopped' WHERE status = 'streaming'")
    suspend fun recoverInterruptedTurns()

    @Query("SELECT * FROM turns WHERE id = :id") suspend fun turn(id: Long): Turn?
}

@Database(entities = [ProviderConfig::class, Conversation::class, Turn::class], version = 1, exportSchema = true)
abstract class ConversationDatabase : RoomDatabase() {
    abstract fun dao(): ConversationDao

    companion object {
        fun open(context: Context): ConversationDatabase =
            Room.databaseBuilder(context, ConversationDatabase::class.java, "anychat-conversations.db").build()
    }
}
