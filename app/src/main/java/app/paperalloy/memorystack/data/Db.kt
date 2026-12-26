package app.paperalloy.memorystack.data

import android.content.Context
import androidx.room.ColumnInfo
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
    /** 1 once its faces have face prints (or it has none worth printing). */
    @ColumnInfo(defaultValue = "0") val printed: Int = 0,
    /** Length in ms when this is a video, else null. */
    val duration: Long? = null,
    /** The album the user put it in (or kept it in); such photos are left out of automatic grouping. */
    val albumId: Long? = null,
)

/** An album the user fixed by hand: renamed, merged, split, photos moved in or out, or kept as it was. */
@Entity(tableName = "albums")
data class Album(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String? = null,
    val made: Long = 0,
)

data class PhotoAlbum(val id: Long, val albumId: Long?)

/** One face in one photo, with its AuraFace print (512 floats, length 1). */
@Entity(tableName = "faces", indices = [Index("photoId"), Index("personId")])
data class Face(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val photoId: Long,
    /** Box in the photo as fractions of its width and height. */
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val print: ByteArray,
    val personId: Long? = null,
    /** Colours of their clothes (see Fingerprints); empty when none show, null when not read yet. */
    val outfit: ByteArray? = null,
)

/** Someone who appears in several photos. Named by the user, or not yet. */
@Entity(tableName = "people")
data class Person(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String? = null,
    val size: Int = 0,
    val coverFaceId: Long = 0,
)

/** A person with the photo and box of their cover face, for the list. */
data class PersonCard(val id: Long, val name: String?, val size: Int, val uri: String?, val left: Float?, val top: Float?, val right: Float?, val bottom: Float?)

/** A face with the photo it is in, for showing it. */
data class FaceInPhoto(val id: Long, val photoId: Long, val uri: String, val left: Float, val top: Float, val right: Float, val bottom: Float)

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
    /** Names of the people in it, most photos first. */
    @ColumnInfo(defaultValue = "") val who: String = "",
    /** Set when the user fixed this album by hand: it then stays as they left it. */
    val albumId: Long? = null,
    /** How many of its items are videos. */
    @ColumnInfo(defaultValue = "0") val videos: Int = 0,
    /** Towns its photos were taken in (GeoNames), or empty. */
    @ColumnInfo(defaultValue = "") val place: String = "",
    /** The name the user gave it. */
    val name: String? = null,
)

data class Counts(val total: Int, val analysed: Int, val skipped: Int, val withTime: Int, val withPlace: Int, val withFaces: Int, val inEvents: Int, val printed: Int)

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

    @Query("UPDATE photos SET printed = 1 WHERE id = :id")
    suspend fun setPrinted(id: Long)

    @Query("SELECT * FROM photos WHERE analysed = 1 AND skipped IS NULL AND error IS NULL")
    suspend fun usable(): List<Photo>

    @Query(
        "SELECT COUNT(*) AS total, SUM(analysed) AS analysed, SUM(skipped IS NOT NULL) AS skipped, " +
            "SUM(analysed = 1 AND skipped IS NULL AND timeKind != 'NONE') AS withTime, SUM(lat IS NOT NULL) AS withPlace, " +
            "SUM(faces > 0) AS withFaces, SUM(eventId IS NOT NULL) AS inEvents, SUM(printed = 1 AND faces > 0) AS printed FROM photos",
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

    @Query("SELECT * FROM events WHERE id = :id")
    suspend fun event(id: Long): EventRow?

    @Query("SELECT id FROM photos WHERE eventId = :eventId")
    suspend fun photoIdsOf(eventId: Long): List<Long>

    @Query("SELECT id, albumId FROM photos WHERE eventId IN (:eventIds)")
    suspend fun albumsOfEvents(eventIds: List<Long>): List<PhotoAlbum>

    @Query("UPDATE photos SET albumId = :albumId WHERE id IN (:ids)")
    suspend fun setAlbumOf(ids: List<Long>, albumId: Long?)

    @Transaction
    suspend fun setAlbum(ids: List<Long>, albumId: Long?) = ids.chunked(500).forEach { setAlbumOf(it, albumId) }

    @Query("UPDATE photos SET albumId = NULL WHERE albumId = :albumId")
    suspend fun emptyAlbum(albumId: Long)

    @Query("SELECT * FROM albums")
    suspend fun albums(): List<Album>

    @Query("SELECT * FROM albums WHERE id IN (:ids)")
    suspend fun albums(ids: List<Long>): List<Album>

    @Insert
    suspend fun insertAlbum(a: Album): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAlbums(a: List<Album>)

    @Query("UPDATE albums SET name = :name WHERE id = :id")
    suspend fun renameAlbum(id: Long, name: String?)

    @Query("DELETE FROM albums WHERE id NOT IN (SELECT albumId FROM photos WHERE albumId IS NOT NULL)")
    suspend fun dropEmptyAlbums()

    /** Shows a fix on the album's card straight away, before the next regroup. */
    @Query("UPDATE events SET albumId = :albumId, name = :name WHERE id = :id")
    suspend fun markEvent(id: Long, albumId: Long, name: String?)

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

@Dao
interface PeopleDao {
    @Insert
    suspend fun insertFaces(faces: List<Face>)

    @Query("SELECT * FROM faces")
    suspend fun allFaces(): List<Face>

    @Query("SELECT * FROM faces WHERE personId IS NULL")
    suspend fun unassigned(): List<Face>

    @Query("UPDATE faces SET personId = :personId WHERE id IN (:ids)")
    suspend fun assign(ids: List<Long>, personId: Long)

    @Insert
    suspend fun insertPerson(p: Person): Long

    @Query("SELECT * FROM people")
    suspend fun people(): List<Person>

    @Query("UPDATE people SET size = (SELECT COUNT(DISTINCT photoId) FROM faces WHERE personId = people.id)")
    suspend fun recount()

    @Query("UPDATE people SET coverFaceId = :faceId WHERE id = :id")
    suspend fun setCover(id: Long, faceId: Long)

    @Query("UPDATE people SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String?)

    @Query(
        "SELECT p.id, p.name, p.size, ph.uri, f.left, f.top, f.right, f.bottom FROM people p " +
            "LEFT JOIN faces f ON f.id = p.coverFaceId LEFT JOIN photos ph ON ph.id = f.photoId " +
            "WHERE p.size >= :min ORDER BY p.name IS NULL, p.size DESC",
    )
    fun cards(min: Int): Flow<List<PersonCard>>

    @Query("SELECT f.id, f.photoId, ph.uri, f.left, f.top, f.right, f.bottom FROM faces f JOIN photos ph ON ph.id = f.photoId WHERE f.personId = :personId ORDER BY COALESCE(ph.time, 0) DESC")
    fun facesOf(personId: Long): Flow<List<FaceInPhoto>>

    @Query("SELECT f.photoId AS photoId, p.id AS personId, p.name AS name FROM faces f JOIN people p ON p.id = f.personId")
    suspend fun whoIsWhere(): List<WhoWhere>

    @Query(
        "SELECT f.id, f.photoId, f.personId, ph.uri, f.left, f.top, f.right, f.bottom, f.print, f.outfit, ph.time " +
            "FROM faces f JOIN photos ph ON ph.id = f.photoId WHERE f.personId IN (:people)",
    )
    suspend fun groupFaces(people: List<Long>): List<GroupFace>

    @Query("SELECT * FROM people WHERE trim(name) = trim(:name) COLLATE NOCASE ORDER BY size DESC LIMIT 1")
    suspend fun byName(name: String): Person?

    @Query("SELECT f.id, f.photoId, ph.uri, f.left, f.top, f.right, f.bottom FROM faces f JOIN photos ph ON ph.id = f.photoId WHERE f.outfit IS NULL ORDER BY f.photoId LIMIT :n")
    suspend fun undressed(n: Int): List<FaceToDress>

    @Query("UPDATE faces SET outfit = :outfit WHERE id = :id")
    suspend fun setOutfit(id: Long, outfit: ByteArray)

    @Query("SELECT f.id, f.personId, (f.`right` - f.`left`) * (f.`bottom` - f.`top`) AS area FROM faces f WHERE f.personId IN (:people)")
    suspend fun areas(people: List<Long>): List<FaceArea>

    @Query("UPDATE people SET size = (SELECT COUNT(DISTINCT photoId) FROM faces WHERE personId = people.id) WHERE id IN (:people)")
    suspend fun recount(people: List<Long>)

    @Query("UPDATE faces SET personId = NULL WHERE id IN (:ids)")
    suspend fun unassign(ids: List<Long>)

    @Query("UPDATE faces SET personId = :to WHERE personId = :from")
    suspend fun reassign(from: Long, to: Long)

    @Query("SELECT * FROM people WHERE id IN (:ids)")
    suspend fun peopleById(ids: List<Long>): List<Person>
}

/** A face of someone being sorted, with what is needed to show it and tell it apart. */
data class GroupFace(
    val id: Long, val photoId: Long, val personId: Long?, val uri: String,
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val print: ByteArray, val outfit: ByteArray?, val time: Long?,
)

data class FaceToDress(val id: Long, val photoId: Long, val uri: String, val left: Float, val top: Float, val right: Float, val bottom: Float)

data class FaceArea(val id: Long, val personId: Long, val area: Float)

data class WhoWhere(val photoId: Long, val personId: Long, val name: String?)

@Database(entities = [Photo::class, EventRow::class, Face::class, Person::class, Album::class], version = 9)
abstract class AppDb : RoomDatabase() {
    abstract fun photos(): PhotoDao
    abstract fun people(): PeopleDao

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

        private val V3_V4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE photos ADD COLUMN printed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE photos SET eventId = NULL")
                db.execSQL("DROP TABLE events")
                SCHEMA_V4.forEach(db::execSQL)
            }
        }

        // 0.4.0 lined faces up mirrored (left and right eye swapped), so its face prints are no good: read faces again.
        private val V4_V5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DELETE FROM faces")
                db.execSQL("DELETE FROM people")
                db.execSQL("UPDATE photos SET printed = 0")
                db.execSQL("UPDATE events SET who = ''")
            }
        }

        // Clothes of each face, for telling look-alikes apart; read again for faces printed before.
        private val V5_V6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE faces ADD COLUMN outfit BLOB")
            }
        }

        // Albums fixed by hand.
        private val V6_V7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE photos ADD COLUMN albumId INTEGER")
                db.execSQL("ALTER TABLE events ADD COLUMN albumId INTEGER")
                db.execSQL("ALTER TABLE events ADD COLUMN name TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS `albums` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT, `made` INTEGER NOT NULL)")
            }
        }

        // Town names for albums.
        private val V7_V8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE events ADD COLUMN place TEXT NOT NULL DEFAULT ''")
            }
        }

        // Videos.
        private val V8_V9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE photos ADD COLUMN duration INTEGER")
                db.execSQL("ALTER TABLE events ADD COLUMN videos INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun open(ctx: Context): AppDb = Room.databaseBuilder(ctx, AppDb::class.java, "memorystack.db").addMigrations(V1_V2, V2_V3, V3_V4, V4_V5, V5_V6, V6_V7, V7_V8, V8_V9).build()
    }
}

/** Tables new in version 4, exactly as Room creates them (from schemas/4.json). */
private val SCHEMA_V4 = listOf(
    "CREATE TABLE IF NOT EXISTS `events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `kind` TEXT NOT NULL, `start` INTEGER, `end` INTEGER, `size` INTEGER NOT NULL, `coverId` INTEGER NOT NULL, `coverUri` TEXT NOT NULL, `labels` TEXT NOT NULL, `people` INTEGER NOT NULL, `located` INTEGER NOT NULL, `homeKm` REAL, `who` TEXT NOT NULL DEFAULT '')",
    "CREATE TABLE IF NOT EXISTS `faces` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `photoId` INTEGER NOT NULL, `left` REAL NOT NULL, `top` REAL NOT NULL, `right` REAL NOT NULL, `bottom` REAL NOT NULL, `print` BLOB NOT NULL, `personId` INTEGER)",
    "CREATE INDEX IF NOT EXISTS `index_faces_photoId` ON `faces` (`photoId`)",
    "CREATE INDEX IF NOT EXISTS `index_faces_personId` ON `faces` (`personId`)",
    "CREATE TABLE IF NOT EXISTS `people` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT, `size` INTEGER NOT NULL, `coverFaceId` INTEGER NOT NULL)",
)
