package com.anychat.app.nativeui.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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
    val reasoningSupported: Boolean? = null,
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
    @ColumnInfo(defaultValue = "1") val variantCount: Int = 1,
    @ColumnInfo(defaultValue = "0") val variantIndex: Int = 0,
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
) {
    fun applyTo(turn: Turn) = turn.copy(
        variantIndex = variantIndex, content = content, reasoning = reasoning, status = status,
        model = model, imagePath = imagePath, inputTokens = inputTokens, outputTokens = outputTokens,
        reasoningTokens = reasoningTokens, cachedTokens = cachedTokens, error = error,
    )

    companion object {
        fun from(turn: Turn) = AnswerVariant(turn.id, turn.variantIndex, turn.content, turn.reasoning, turn.status,
            turn.model, turn.imagePath, turn.inputTokens, turn.outputTokens, turn.reasoningTokens, turn.cachedTokens, turn.error)
    }
}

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
    @Query("SELECT * FROM turns WHERE conversationId = :id ORDER BY id DESC LIMIT 1")
    suspend fun latestTurn(id: String): Turn?
    @Upsert suspend fun saveVariant(variant: AnswerVariant)
    @Query("SELECT * FROM answer_variants WHERE turnId = :turnId AND variantIndex = :index")
    suspend fun variant(turnId: Long, index: Int): AnswerVariant?
    @Query("SELECT imagePath FROM answer_variants WHERE imagePath IS NOT NULL AND turnId IN (SELECT id FROM turns WHERE conversationId = :id)")
    suspend fun variantImages(id: String): List<String>
}

@Database(entities = [ProviderConfig::class, Conversation::class, Turn::class, AnswerVariant::class], version = 2, exportSchema = true)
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
        fun open(context: Context): ConversationDatabase =
            Room.databaseBuilder(context, ConversationDatabase::class.java, "anychat-conversations.db")
                .addMigrations(migration1To2).build()
    }
}
