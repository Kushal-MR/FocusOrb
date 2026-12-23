package com.kushal.focusorb.sync.db

import android.content.Context
import androidx.room.*
import com.kushal.focusorb.sync.core.Candidate
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "upload_batch", indices = [Index(value = ["state", "createdAt"])])
data class Batch(@PrimaryKey val id: String, val body: ByteArray?, val file: String?,
    val state: String, val createdAt: Long, val error: String? = null)

@Entity(tableName = "outbox_item", foreignKeys = [ForeignKey(entity = Batch::class,
    parentColumns = ["id"], childColumns = ["batchId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["batchId", "seq"])])
data class Item(@PrimaryKey(autoGenerate = true) val seq: Long = 0, val type: String,
    val lane: String, val payload: String?, val file: String?, val bytes: Int,
    val samples: Int, val batchId: String? = null)

@Entity(tableName = "hc_cursor")
data class Cursor(@PrimaryKey val type: String, val token: String, val phase: String,
    val start: String, val position: String, val end: String, val lastSuccess: String?)

@Entity(tableName = "focus_session", indices = [Index(value = ["startedAt"], unique = true)])
data class Session(@PrimaryKey val id: String, val startedAt: Long, val offset: Int, val minutes: Int,
    val endedAt: Long? = null, val outcome: String? = null, val hits: Int = 0,
    val apps: String = "{}", val pause: Long? = null, val startedBy: String = "watch")

@Entity(tableName = "sync_status")
data class Status(@PrimaryKey val name: String, val value: String)

data class Parked(val id: String, val error: String?)

@Dao
interface SyncDao {
    @Insert fun add(item: Item)
    @Insert fun add(batch: Batch)
    @Upsert fun save(cursor: Cursor)
    @Upsert fun save(session: Session)
    @Upsert fun save(status: Status)
    @Query("SELECT * FROM hc_cursor WHERE type=:type") fun cursor(type: String): Cursor?
    @Query("SELECT * FROM hc_cursor ORDER BY type") fun progress(): Flow<List<Cursor>>
    @Query("SELECT value FROM sync_status WHERE name=:name") fun status(name: String): String?
    @Query("SELECT * FROM sync_status") fun statuses(): Flow<List<Status>>
    @Query("SELECT * FROM focus_session WHERE startedAt=:start") fun session(start: Long): Session?
    @Query("SELECT * FROM focus_session WHERE endedAt IS NULL") fun openSessions(): List<Session>
    @Query("SELECT * FROM focus_session ORDER BY startedAt DESC LIMIT 400") fun history(): Flow<List<Session>>
    @Query("SELECT * FROM focus_session WHERE startedAt >= :start AND startedAt < :end ORDER BY startedAt")
    fun sessionsInRange(start: Long, end: Long): Flow<List<Session>>
    @Query("SELECT COUNT(*) FROM outbox_item") fun count(): Int
    @Query("SELECT COUNT(*) FROM outbox_item") fun pending(): Flow<Int>
    @Query("SELECT seq,lane,bytes,samples FROM outbox_item WHERE batchId IS NULL ORDER BY seq LIMIT 1000")
    fun candidates(): List<Candidate>
    @Query("SELECT * FROM outbox_item WHERE batchId IS NULL AND lane=:lane AND seq<=:last ORDER BY seq")
    fun selected(lane: String, last: Long): List<Item>
    @Query("SELECT EXISTS(SELECT 1 FROM outbox_item WHERE batchId=:id AND samples>10000)")
    fun exceedsSampleLimit(id: String): Boolean
    @Query("SELECT file FROM outbox_item WHERE file IS NOT NULL UNION SELECT file FROM upload_batch WHERE file IS NOT NULL")
    fun referencedFiles(): List<String>
    @Query("UPDATE outbox_item SET batchId=:id WHERE batchId IS NULL AND lane=:lane AND seq<=:last")
    fun assign(id: String, lane: String, last: Long)
    @Query("SELECT * FROM upload_batch WHERE state='ready' ORDER BY createdAt,id LIMIT 1") fun ready(): Batch?
    @Query("SELECT id,error FROM upload_batch WHERE state='parked' ORDER BY createdAt") fun parked(): Flow<List<Parked>>
    @Query("UPDATE upload_batch SET state='parked',error=:message WHERE id=:id") fun park(id: String, message: String)
    @Query("UPDATE upload_batch SET state='ready',error=NULL WHERE id=:id") fun retry(id: String)
    @Query("SELECT file FROM outbox_item WHERE batchId=:id AND file IS NOT NULL") fun files(id: String): List<String>
    @Query("DELETE FROM upload_batch WHERE id=:id") fun delete(id: String)
}

@Database(entities = [Batch::class, Item::class, Cursor::class, Session::class, Status::class],
    version = 1, exportSchema = true)
abstract class SyncDatabase : RoomDatabase() {
    abstract fun dao(): SyncDao
    companion object {
        @Volatile private var instance: SyncDatabase? = null
        fun get(context: Context): SyncDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, SyncDatabase::class.java, "sync.db")
                .build().also { instance = it }
        }
    }
}
