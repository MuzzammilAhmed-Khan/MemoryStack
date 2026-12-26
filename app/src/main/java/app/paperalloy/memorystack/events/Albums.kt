package app.paperalloy.memorystack.events

import app.paperalloy.memorystack.data.Album
import app.paperalloy.memorystack.data.EventRow
import app.paperalloy.memorystack.data.PhotoAlbum
import app.paperalloy.memorystack.data.PhotoDao

/**
 * Albums fixed by hand. Any fix keeps the album as the user left it: its photos get an album id
 * and automatic grouping leaves them alone from then on. Regroup after a change that moves photos.
 */
object Albums {

    /** Keeps [e] as it is now, named [name]. Returns its album id. */
    suspend fun keep(dao: PhotoDao, e: EventRow, name: String? = null): Long {
        // Read it again: an earlier step may already have kept it.
        val cur = dao.event(e.id) ?: e
        val newName = name ?: cur.name
        val id = cur.albumId ?: dao.insertAlbum(Album(name = newName, made = System.currentTimeMillis()))
        if (cur.albumId != null && newName != cur.name) dao.renameAlbum(id, newName)
        dao.setAlbum(dao.photoIdsOf(e.id), id)
        dao.markEvent(e.id, id, newName)
        return id
    }

    /** Names [e]; an empty name goes back to the date. Returns its album id. */
    suspend fun rename(dao: PhotoDao, e: EventRow, name: String): Long {
        val id = keep(dao, e)
        val n = name.trim().ifEmpty { null }
        dao.renameAlbum(id, n)
        dao.markEvent(e.id, id, n)
        return id
    }

    /** Moves photos out of [from] into [to], or into a new album when [to] is null. Returns the album id of [from]. */
    suspend fun move(dao: PhotoDao, ids: List<Long>, from: EventRow, to: EventRow?, newName: String? = null): Long {
        val source = keep(dao, from)
        val target = if (to != null) keep(dao, to) else dao.insertAlbum(Album(name = newName?.trim()?.ifEmpty { null }, made = System.currentTimeMillis()))
        dao.setAlbum(ids, target)
        return source
    }

    /** Takes photos out of [from]; the app groups them again by itself. Returns the album id of [from]. */
    suspend fun takeOut(dao: PhotoDao, ids: List<Long>, from: EventRow): Long {
        val source = keep(dao, from)
        dao.setAlbum(ids, null)
        return source
    }

    /** What a merge changed, to put it back. */
    class Undo(val photos: List<PhotoAlbum>, val albums: List<Album>)

    /** Puts [b]'s photos into [a]. */
    suspend fun merge(dao: PhotoDao, a: EventRow, b: EventRow): Undo {
        val undo = Undo(dao.albumsOfEvents(listOf(a.id, b.id)), dao.albums(listOfNotNull(a.albumId, b.albumId)))
        val id = keep(dao, a, a.name ?: b.name)
        dao.setAlbum(dao.photoIdsOf(b.id), id)
        return undo
    }

    suspend fun undo(dao: PhotoDao, u: Undo) {
        dao.putAlbums(u.albums)
        u.photos.groupBy { it.albumId }.forEach { (album, ps) -> dao.setAlbum(ps.map { it.id }, album) }
    }

    /** Lets the app group these photos by itself again. */
    suspend fun release(dao: PhotoDao, e: EventRow) {
        val id = (dao.event(e.id) ?: e).albumId ?: return
        dao.emptyAlbum(id)
    }
}
