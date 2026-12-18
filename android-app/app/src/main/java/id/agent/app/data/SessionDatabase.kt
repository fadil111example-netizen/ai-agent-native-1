package id.agent.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// ---------------------------------------------------------------------------
// Entity
// ---------------------------------------------------------------------------

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val providerId: String = "",
    val model: String = "",
    val totalTokens: Int = 0
)

/**
 * Satu baris percakapan. `kind`:
 * user | assistant | thinking | tool | tool_result | error | info | summary
 * `data` menyimpan JSON tambahan (nama tool, input, status, diff, durasi, dll.).
 */
@Entity(
    tableName = "messages",
    indices = [Index("sessionId")]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val kind: String,
    val text: String,
    val data: String = "{}",
    val createdAt: Long = System.currentTimeMillis()
)

// ---------------------------------------------------------------------------
// DAO
// ---------------------------------------------------------------------------

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions ORDER BY updatedAt DESC")
    fun observeSessions(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun session(id: String): SessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: SessionEntity)

    @Update
    suspend fun updateSession(session: SessionEntity)

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun deleteSession(id: String)

    @Query("DELETE FROM messages WHERE sessionId = :id")
    suspend fun deleteMessages(id: String)

    @Query("SELECT * FROM messages WHERE sessionId = :sid ORDER BY id ASC")
    fun observeMessages(sid: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE sessionId = :sid ORDER BY id ASC")
    suspend fun messages(sid: String): List<MessageEntity>

    @Insert
    suspend fun insertMessage(message: MessageEntity): Long

    @Update
    suspend fun updateMessage(message: MessageEntity)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteMessage(id: Long)

    @Query("DELETE FROM messages WHERE sessionId = :sid AND id > :afterId AND kind IN ('tool','tool_result','thinking','assistant')")
    suspend fun deleteTrailing(sid: String, afterId: Long)

    @Query("UPDATE sessions SET title = :title, updatedAt = :now WHERE id = :id")
    suspend fun renameSession(id: String, title: String, now: Long)

    @Query("UPDATE sessions SET totalTokens = totalTokens + :delta, updatedAt = :now WHERE id = :id")
    suspend fun addTokens(id: String, delta: Int, now: Long)
}

// ---------------------------------------------------------------------------
// Database
// ---------------------------------------------------------------------------

@Database(entities = [SessionEntity::class, MessageEntity::class], version = 1, exportSchema = false)
abstract class SessionDatabase : RoomDatabase() {
    abstract fun dao(): SessionDao

    companion object {
        @Volatile private var instance: SessionDatabase? = null

        fun get(ctx: Context): SessionDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(ctx.applicationContext, SessionDatabase::class.java, "agent_sessions.db")
                    .fallbackToDestructiveMigration()
                    .build().also { instance = it }
            }
    }
}

// ---------------------------------------------------------------------------
// Repository
// ---------------------------------------------------------------------------

class SessionRepository(private val db: SessionDatabase) {
    private val dao = db.dao()

    fun observeSessions(): Flow<List<SessionEntity>> = dao.observeSessions()
    fun observeMessages(sessionId: String): Flow<List<MessageEntity>> = dao.observeMessages(sessionId)

    suspend fun session(id: String) = dao.session(id)
    suspend fun messages(id: String) = dao.messages(id)

    suspend fun createSession(title: String = "Sesi baru", providerId: String = "", model: String = ""): SessionEntity =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val s = SessionEntity(id = "s_" + now.toString(36) + "_" + (100..999).random(), title = title, createdAt = now, updatedAt = now, providerId = providerId, model = model)
            dao.upsertSession(s)
            s
        }

    suspend fun touch(id: String, title: String? = null) = withContext(Dispatchers.IO) {
        val s = dao.session(id) ?: return@withContext
        dao.updateSession(s.copy(updatedAt = System.currentTimeMillis(), title = title ?: s.title))
    }

    suspend fun rename(id: String, title: String) = withContext(Dispatchers.IO) { dao.renameSession(id, title, System.currentTimeMillis()) }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        dao.deleteMessages(id)
        dao.deleteSession(id)
    }

    suspend fun addMessage(sessionId: String, kind: String, text: String, data: JSONObject = JSONObject()): Long =
        withContext(Dispatchers.IO) {
            val row = MessageEntity(sessionId = sessionId, kind = kind, text = text, data = data.toString())
            val id = dao.insertMessage(row)
            dao.renameSession(sessionId, dao.session(sessionId)?.title ?: "Sesi baru", System.currentTimeMillis())
            id
        }

    suspend fun updateMessage(message: MessageEntity) = withContext(Dispatchers.IO) { dao.updateMessage(message) }
    suspend fun deleteMessage(id: Long) = withContext(Dispatchers.IO) { dao.deleteMessage(id) }
    suspend fun deleteTrailing(sessionId: String, afterId: Long) = withContext(Dispatchers.IO) { dao.deleteTrailing(sessionId, afterId) }
    suspend fun addTokens(sessionId: String, delta: Int) = withContext(Dispatchers.IO) { dao.addTokens(sessionId, delta, System.currentTimeMillis()) }
}
