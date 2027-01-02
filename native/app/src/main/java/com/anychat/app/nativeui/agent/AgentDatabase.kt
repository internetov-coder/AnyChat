package com.anychat.app.nativeui.agent

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Entity(tableName = "agent_preferences")
data class AgentPreferences(
    @PrimaryKey val id: Int = 1,
    val searchEnabled: Boolean = false,
    val searchProvider: String = "brave",
    val braveKey: String? = null,
    val exaKey: String? = null,
    val workspaceUri: String? = null,
    @ColumnInfo(defaultValue = "'alpine'") val linuxDistro: String = "alpine",
    @ColumnInfo(defaultValue = "'proot'") val linuxBackend: String = "proot",
    @ColumnInfo(defaultValue = "0") val shellEnabled: Boolean = false,
    @ColumnInfo(defaultValue = "0") val rootShellEnabled: Boolean = false,
    @ColumnInfo(defaultValue = "1") val confirmShell: Boolean = true,
    @ColumnInfo(defaultValue = "1") val confirmRoot: Boolean = true,
    @ColumnInfo(defaultValue = "0") val phoneControlEnabled: Boolean = false,
    @ColumnInfo(defaultValue = "1") val confirmPhoneActions: Boolean = true,
    @ColumnInfo(defaultValue = "0") val autoApproveOpenApp: Boolean = false,
)

@Entity(tableName = "skills")
data class Skill(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String,
    val markdown: String,
    val enabled: Boolean = true,
)

@Entity(tableName = "mcp_servers")
data class McpServer(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val url: String,
    val encryptedKey: String? = null,
    val enabled: Boolean = true,
    val transport: String = "streamable-http",
    @ColumnInfo(defaultValue = "''") val command: String = "",
    @ColumnInfo(defaultValue = "'[]'") val argumentsJson: String = "[]",
)

@Entity(tableName = "file_revisions", indices = [Index("path"), Index("createdAt")])
data class FileRevision(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val path: String,
    val before: String?,
    val after: String?,
    val createdAt: Long = System.currentTimeMillis(),
    val conversationId: String? = null,
    val turnId: Long? = null,
)

@Entity(tableName = "agent_steps", primaryKeys = ["turnId", "variantIndex", "step"], indices = [Index("conversationId")])
data class AgentStep(
    val conversationId: String,
    val turnId: Long,
    val variantIndex: Int,
    val step: Int,
    val reasoning: String,
    val text: String,
    val callsJson: String,
    val resultsJson: String,
    val replayJson: String? = null,
    val replaySource: String? = null,
)

data class AgentStepCost(val turnId: Long, val variantIndex: Int, val bytes: Long)

@Dao
interface AgentDao {
    @Query("SELECT * FROM agent_preferences WHERE id = 1") fun observePreferences(): Flow<AgentPreferences?>
    @Query("SELECT * FROM agent_preferences WHERE id = 1") suspend fun preferences(): AgentPreferences?
    @Upsert suspend fun savePreferences(value: AgentPreferences)
    @Query("SELECT * FROM skills ORDER BY name COLLATE NOCASE") fun observeSkills(): Flow<List<Skill>>
    @Query("SELECT * FROM skills WHERE enabled = 1 ORDER BY name COLLATE NOCASE") suspend fun activeSkills(): List<Skill>
    @Upsert suspend fun saveSkill(value: Skill)
    @Query("DELETE FROM skills WHERE id = :id") suspend fun deleteSkill(id: String)
    @Query("SELECT * FROM mcp_servers ORDER BY name COLLATE NOCASE") fun observeServers(): Flow<List<McpServer>>
    @Query("SELECT * FROM mcp_servers WHERE enabled = 1 ORDER BY name COLLATE NOCASE") suspend fun activeServers(): List<McpServer>
    @Query("SELECT * FROM mcp_servers WHERE id = :id") suspend fun server(id: String): McpServer?
    @Upsert suspend fun saveServer(value: McpServer)
    @Query("DELETE FROM mcp_servers WHERE id = :id") suspend fun deleteServer(id: String)
    @Query("SELECT * FROM agent_steps WHERE resultsJson = '[]'") suspend fun interruptedSteps(): List<AgentStep>
    @Query("SELECT * FROM skills ORDER BY name COLLATE NOCASE") suspend fun allSkills(): List<Skill>
    @Query("SELECT * FROM agent_steps WHERE conversationId = :id AND turnId >= :from ORDER BY turnId, variantIndex, step")
    fun observeVisibleSteps(id: String, from: Long): Flow<List<AgentStep>>
    @Query("SELECT * FROM agent_steps WHERE conversationId = :id ORDER BY turnId, variantIndex, step") suspend fun steps(id: String): List<AgentStep>
    @Query("""SELECT turnId, variantIndex, SUM(length(CAST(reasoning AS BLOB)) + length(CAST(text AS BLOB)) +
        length(CAST(callsJson AS BLOB)) + length(CAST(resultsJson AS BLOB)) + COALESCE(length(CAST(replayJson AS BLOB)), 0) + 64) AS bytes
        FROM agent_steps WHERE conversationId = :id AND turnId < :before GROUP BY turnId, variantIndex""")
    suspend fun historyCosts(id: String, before: Long): List<AgentStepCost>
    @Query("SELECT * FROM agent_steps WHERE conversationId = :id AND turnId >= :from AND turnId < :before ORDER BY turnId, variantIndex, step")
    suspend fun historySteps(id: String, from: Long, before: Long): List<AgentStep>
    @Upsert suspend fun saveStep(value: AgentStep)
    @Query("DELETE FROM agent_steps WHERE conversationId = :id") suspend fun deleteConversationSteps(id: String)
    @Query("DELETE FROM agent_steps WHERE conversationId = :id AND turnId IN (:turnIds)") suspend fun deleteTurnSteps(id: String, turnIds: List<Long>)
    @Query("SELECT * FROM file_revisions ORDER BY createdAt DESC, id DESC") fun observeRevisions(): Flow<List<FileRevision>>
    @Query("SELECT * FROM file_revisions WHERE id = :id") suspend fun revision(id: String): FileRevision?
    @Upsert suspend fun saveRevision(value: FileRevision)
}

@Database(entities = [AgentPreferences::class, Skill::class, McpServer::class, AgentStep::class, FileRevision::class], version = 7, exportSchema = true)
abstract class AgentDatabase : RoomDatabase() {
    abstract fun dao(): AgentDao
    companion object {
        private val migration1To2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agent_preferences ADD COLUMN linuxDistro TEXT NOT NULL DEFAULT 'alpine'")
                db.execSQL("ALTER TABLE agent_preferences ADD COLUMN linuxBackend TEXT NOT NULL DEFAULT 'proot'")
                db.execSQL("ALTER TABLE agent_preferences ADD COLUMN shellEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE agent_preferences ADD COLUMN rootShellEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE mcp_servers ADD COLUMN command TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE mcp_servers ADD COLUMN argumentsJson TEXT NOT NULL DEFAULT '[]'")
            }
        }
        private val migration2To3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agent_steps ADD COLUMN replayJson TEXT")
                db.execSQL("ALTER TABLE agent_steps ADD COLUMN replaySource TEXT")
            }
        }
        private val migration3To4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS file_revisions (id TEXT NOT NULL PRIMARY KEY, path TEXT NOT NULL, before TEXT, after TEXT, createdAt INTEGER NOT NULL, conversationId TEXT, turnId INTEGER)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_file_revisions_path ON file_revisions(path)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_file_revisions_createdAt ON file_revisions(createdAt)")
            }
        }
        private val migration4To5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agent_preferences ADD COLUMN confirmShell INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE agent_preferences ADD COLUMN confirmRoot INTEGER NOT NULL DEFAULT 1")
            }
        }
        private val migration5To6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agent_preferences ADD COLUMN phoneControlEnabled INTEGER NOT NULL DEFAULT 0")
            }
        }
        private val migration6To7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agent_preferences ADD COLUMN confirmPhoneActions INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE agent_preferences ADD COLUMN autoApproveOpenApp INTEGER NOT NULL DEFAULT 0")
            }
        }
        fun open(context: Context): AgentDatabase = Room.databaseBuilder(context, AgentDatabase::class.java, "anychat-agents.db")
            .addMigrations(migration1To2, migration2To3, migration3To4, migration4To5, migration5To6, migration6To7).build()
    }
}
