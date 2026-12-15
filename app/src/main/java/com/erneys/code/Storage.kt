package com.erneys.code

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
internal fun id() = UUID.randomUUID().toString()
private val Context.settings by preferencesDataStore("settings")

@Serializable
@Entity(tableName = "conversations")
data class Conversation(
    @PrimaryKey val id: String = id(),
    val title: String,
    val project: String? = null,
    val archived: Boolean = false,
    val created: Long = System.currentTimeMillis(),
    val summary: String = "",
    @ColumnInfo(defaultValue = "0") val pinned: Boolean = false
)

@Serializable
@Entity(tableName = "messages", indices = [Index("conversationId")], foreignKeys = [
    ForeignKey(Conversation::class, ["id"], ["conversationId"], onDelete = ForeignKey.CASCADE)
])
data class Message(
    val conversationId: String,
    val role: String,
    val body: String,
    val created: Long = System.currentTimeMillis(),
    @PrimaryKey(autoGenerate = true) val sequence: Long = 0,
    @ColumnInfo(defaultValue = "''") val attachments: String = "",
    @ColumnInfo(defaultValue = "''") val execution: String = "",
    @ColumnInfo(defaultValue = "0") val bookmarked: Boolean = false
)

@Entity(tableName = "usage")
data class Usage(
    val conversation: String?,
    val provider: String,
    val model: String,
    val input: Long,
    val output: Long,
    val cached: Long,
    val usd: Double?,
    val timestamp: Long = System.currentTimeMillis(),
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: String? = null,
    @ColumnInfo(defaultValue = "0") val reasoning: Long = 0,
    val projectName: String? = null,
    @ColumnInfo(defaultValue = "''") val outcome: String = "",
    @ColumnInfo(defaultValue = "0") val measured: Boolean = false
)

@Dao
interface IdeDao {
    @Query("SELECT * FROM conversations ORDER BY pinned DESC, created DESC") fun conversations(): Flow<List<Conversation>>
    @Query("SELECT * FROM messages WHERE conversationId = :id ORDER BY sequence") fun messages(id: String): Flow<List<Message>>
    @Query("SELECT * FROM messages WHERE conversationId = :id ORDER BY sequence DESC LIMIT 80") suspend fun tail(id: String): List<Message>
    @Query("SELECT * FROM messages WHERE conversationId = :id AND sequence = :sequence LIMIT 1") suspend fun messageAt(id: String, sequence: Long): Message?
    @Query("SELECT * FROM usage ORDER BY timestamp DESC") fun allUsage(): Flow<List<Usage>>
    @Query("SELECT COALESCE(SUM(usd), 0) FROM usage WHERE timestamp >= :since AND profileId = :profile") suspend fun spend(since: Long, profile: String): Double
    @Upsert suspend fun save(conversation: Conversation)
    @Insert suspend fun append(message: Message): Long
    @Update suspend fun update(message: Message)
    @Insert suspend fun record(usage: Usage)
    @Delete suspend fun remove(conversation: Conversation)
    @Query("DELETE FROM messages WHERE conversationId = :id AND sequence >= :sequence") suspend fun truncate(id: String, sequence: Long)
    @Query("DELETE FROM conversations") suspend fun removeConversations()
    @Query("DELETE FROM usage") suspend fun removeUsage()

    @Transaction
    suspend fun importConversation(conversation: Conversation, messages: List<Message>) {
        save(conversation)
        messages.forEach { append(it.copy(conversationId = conversation.id, sequence = 0)) }
    }
}

internal val usageMigration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE usage ADD COLUMN profileId TEXT")
        db.execSQL("ALTER TABLE usage ADD COLUMN reasoning INTEGER NOT NULL DEFAULT 0")
    }
}

internal val workspaceMigration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE conversations ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE messages ADD COLUMN attachments TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE messages ADD COLUMN execution TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE messages ADD COLUMN bookmarked INTEGER NOT NULL DEFAULT 0")
    }
}

internal val analyticsMigration = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE usage ADD COLUMN projectName TEXT")
        db.execSQL("ALTER TABLE usage ADD COLUMN outcome TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE usage ADD COLUMN measured INTEGER NOT NULL DEFAULT 0")
    }
}

@Database(entities = [Conversation::class, Message::class, Usage::class], version = 4, exportSchema = true)
abstract class IdeDatabase : RoomDatabase() {
    abstract fun dao(): IdeDao
}

class Preferences(private val context: Context) {
    suspend fun get(name: String) = context.settings.data.first()[stringPreferencesKey(name)].orEmpty()
    suspend fun save(name: String, value: String) {
        context.settings.edit { it[stringPreferencesKey(name)] = value }
    }
    suspend fun provider(): ProviderSettings = get("provider").takeIf(String::isNotEmpty)
        ?.let { json.decodeFromString<ProviderSettings>(it) } ?: ProviderSettings()
    suspend fun saveProvider(settings: ProviderSettings) = save("provider", json.encodeToString(settings))
    suspend fun clear() { context.settings.edit { it.clear() } }
}

class Vault(context: Context) {
    private val preferences = context.getSharedPreferences("vault", Context.MODE_PRIVATE)
    private val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private val alias = "erneys.credentials.v1"
    private fun key(): SecretKey = (store.getKey(alias, null) as? SecretKey)
        ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }

    @Synchronized
    fun put(name: String, secret: String) {
        if (secret.isBlank()) return
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(name.toByteArray())
        val data = cipher.iv + cipher.doFinal(secret.trim().toByteArray())
        check(preferences.edit().putString(name, android.util.Base64.encodeToString(data, 2)).commit())
    }

    @Synchronized
    fun get(name: String): String {
        val encoded = preferences.getString(name, null) ?: return ""
        val data = android.util.Base64.decode(encoded, 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
        cipher.updateAAD(name.toByteArray())
        return cipher.doFinal(data, 12, data.size - 12).decodeToString()
    }

    @Synchronized
    fun remove(name: String) { check(preferences.edit().remove(name).commit()) }

    @Synchronized
    fun clear() {
        check(preferences.edit().clear().commit())
        store.deleteEntry(alias)
    }
}
