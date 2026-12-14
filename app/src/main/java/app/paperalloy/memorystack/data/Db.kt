package app.paperalloy.memorystack.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** One gallery photo and what was read from it. Nothing here leaves the phone. */
@Entity(tableName = "photos")
data class Photo(
    /** MediaStore id. */
    @PrimaryKey val id: Long,
    val uri: String,
    val name: String,
    val folder: String,
    val mime: String,
    val modified: Long,
    /** When the file arrived on this phone: photos sent together arrive together. */
    @ColumnInfo(defaultValue = "0") val added: Long = 0,
    val analysed: Boolean = false,
    /** Why the photo isn't used for events (screenshot, sticker, too small...), or null. */
    val skipped: String? = null,
    val time: Long? = null,
    /** [app.paperalloy.memorystack.events.TimeKind] name. */
    val timeKind: String = "NONE",
    val lat: Double? = null,
    val lon: Double? = null,
    val faces: Int = 0,
    /** "Label:confidence,..." from ML Kit. */
    val labels: String = "",
    val scene: ByteArray? = null,
    /** One 52-byte colour fingerprint per person's clothes, back to back. */
    val outfits: ByteArray? = null,
    val error: String? = null,
    val eventId: Long? = null,
)

@Entity(tableName = "events")
data class EventRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val start: Long?,
    val end: Long?,
    val size: Int,
    val coverId: Long,
    val coverUri: String,
    /** The most common labels, for a title. */
    val labels: String,
    val people: Int,
    /** How many of its photos carry a location. */
    val located: Int = 0,
    /** Distance of its located photos from home, when both are known. */
    val homeKm: Double? = null,
)

data class Counts(val total: Int, val analysed: Int, val skipped: Int, val withTime: Int, val withPlace: Int, val withFaces: Int, val inEvents: Int)

@Dao
interface PhotoDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNew(photos: List<Photo>)

    @Query("UPDATE photos SET added = :added WHERE id = :id AND added != :added")
    suspend fun setAdded(id: Long, added: Long)

    @Transaction
    suspend fun setAdded(photos: List<Photo>) = photos.forEach { setAdded(it.id, it.added) }

    @Query("SELECT id FROM photos")
    suspend fun ids(): List<Long>

    @Query("DELETE FROM photos WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("SELECT * FROM photos WHERE analysed = 0 LIMIT :n")
    suspend fun pending(n: Int): List<Photo>

    @Update
    suspend fun update(photo: Photo)

    @Query("SELECT * FROM photos WHERE analysed = 1 AND skipped IS NULL AND error IS NULL")
    suspend fun usable(): List<Photo>

    @Query(
        "SELECT COUNT(*) AS total, SUM(analysed) AS analysed, SUM(skipped IS NOT NULL) AS skipped, " +
            "SUM(analysed = 1 AND skipped IS NULL AND timeKind != 'NONE') AS withTime, SUM(lat IS NOT NULL) AS withPlace, " +
            "SUM(faces > 0) AS withFaces, SUM(eventId IS NOT NULL) AS inEvents FROM photos",
    )
    fun counts(): Flow<Counts>

    @Query("SELECT * FROM events ORDER BY COALESCE(`end`, 0) DESC, size DESC")
    fun events(): Flow<List<EventRow>>

    @Query("SELECT * FROM photos WHERE eventId = :eventId ORDER BY COALESCE(time, 0), name")
    fun photosOf(eventId: Long): Flow<List<Photo>>

    @Query("UPDATE photos SET eventId = NULL")
    suspend fun clearEventIds()

    @Query("DELETE FROM events")
    suspend fun clearEvents()

    @Insert
    suspend fun insertEvent(e: EventRow): Long

    @Query("UPDATE photos SET eventId = :eventId WHERE id IN (:ids)")
    suspend fun setEvent(ids: List<Long>, eventId: Long)

    @Transaction
    suspend fun replaceEvents(events: List<Pair<EventRow, List<Long>>>) {
        clearEventIds()
        clearEvents()
        for ((row, ids) in events) {
            val id = insertEvent(row)
            ids.chunked(500).forEach { setEvent(it, id) }
        }
    }
}

@Database(entities = [Photo::class, EventRow::class], version = 3)
abstract class AppDb : RoomDatabase() {
    abstract fun photos(): PhotoDao

    companion object {
        // Events are rebuilt from photos at any time, so their table can simply be recreated.
        private val V1_V2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE photos SET eventId = NULL")
                db.execSQL("DROP TABLE events")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `kind` TEXT NOT NULL, " +
                        "`start` INTEGER, `end` INTEGER, `size` INTEGER NOT NULL, `coverId` INTEGER NOT NULL, `coverUri` TEXT NOT NULL, " +
                        "`labels` TEXT NOT NULL, `people` INTEGER NOT NULL, `located` INTEGER NOT NULL, `homeKm` REAL)",
                )
            }
        }

        private val V2_V3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE photos ADD COLUMN added INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun open(ctx: Context): AppDb = Room.databaseBuilder(ctx, AppDb::class.java, "memorystack.db").addMigrations(V1_V2, V2_V3).build()
    }
}
