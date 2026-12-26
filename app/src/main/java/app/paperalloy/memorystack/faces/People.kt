package app.paperalloy.memorystack.faces

import app.paperalloy.memorystack.data.PeopleDao
import app.paperalloy.memorystack.data.Person

/**
 * Puts faces together into people.
 *
 * Faces already given to someone stay with them (so names never move). A new face joins the
 * person it is closest to when close enough; the rest are grouped among themselves, and a group
 * seen in at least [Params.minPhotos] photos becomes a new person. Two faces in one photo are
 * never the same person.
 */
object People {

    data class Params(
        /** How close (cosine) a face must be to a person's average face to join them. */
        val join: Float = 0.45f,
        /** Two new groups this close are one person. */
        val merge: Float = 0.55f,
        val minPhotos: Int = 3,
        /**
         * A new face about as close to two people as to one (look-alikes) is not guessed: it goes
         * to their "not sure" group if they have one, and otherwise waits.
         */
        val tie: Float = 0.05f,
    )

    class Item(val id: Long, val photoId: Long, val print: FloatArray)

    class Group(val existing: Long?) {
        val items = ArrayList<Item>()
        val photos = HashSet<Long>()
        var sum = FloatArray(0)
        fun centre(): FloatArray = Prints.normalise(sum)
        fun add(i: Item) {
            if (sum.isEmpty()) sum = FloatArray(i.print.size)
            for (k in sum.indices) sum[k] += i.print[k]
            items += i
            photos += i.photoId
        }
    }

    /** Returns, for each group that should be saved, its existing person id (or null for a new person) and its new faces. */
    fun group(known: Map<Long, List<Item>>, loose: List<Item>, p: Params = Params(), mixed: Set<Long> = emptySet()): List<Pair<Long?, List<Item>>> {
        val people = known.map { (id, items) -> Group(id).also { g -> items.forEach(g::add) } }
        val centres = people.map { it.centre() }.toMutableList()
        val fresh = ArrayList<Group>()
        val freshCentres = ArrayList<FloatArray>()
        val added = HashMap<Group, MutableList<Item>>()

        fun best(i: Item, gs: List<Group>, cs: List<FloatArray>): Int {
            var bi = -1
            var bs = p.join
            for (k in gs.indices) {
                if (i.photoId in gs[k].photos) continue
                val s = Prints.dot(i.print, cs[k])
                if (s >= bs) { bs = s; bi = k }
            }
            return bi
        }

        /** Index of the person to give [i] to, -1 for none, or -2 for "too close to call, leave it". */
        fun pick(i: Item): Int {
            val scored = people.indices.filter { i.photoId !in people[it].photos }
                .map { it to Prints.dot(i.print, centres[it]) }
                .filter { it.second >= p.join }
                .sortedByDescending { it.second }
            if (scored.isEmpty()) return -1
            val close = scored.takeWhile { scored[0].second - it.second < p.tie }
            if (close.size == 1) return close[0].first
            return close.firstOrNull { people[it.first].existing in mixed }?.first ?: -2
        }

        for (i in loose) {
            val k = pick(i)
            if (k == -2) continue
            if (k >= 0) {
                people[k].add(i)
                centres[k] = people[k].centre()
                added.getOrPut(people[k]) { ArrayList() } += i
                continue
            }
            val j = best(i, fresh, freshCentres)
            if (j >= 0) {
                fresh[j].add(i)
                freshCentres[j] = fresh[j].centre()
            } else {
                fresh += Group(null).also { it.add(i) }
                freshCentres += fresh.last().centre()
            }
        }

        // One person split over several new groups: join groups that are close and never share a photo.
        repeat(2) {
            val big = fresh.indices.filter { fresh[it].items.size >= 2 }
            for (x in big) for (y in big) {
                if (y <= x || fresh[x].items.isEmpty() || fresh[y].items.isEmpty()) continue
                if (fresh[x].photos.any { it in fresh[y].photos }) continue
                if (Prints.dot(freshCentres[x], freshCentres[y]) >= p.merge) {
                    fresh[y].items.toList().forEach(fresh[x]::add)
                    fresh[y].items.clear(); fresh[y].photos.clear()
                    freshCentres[x] = fresh[x].centre()
                }
            }
        }

        return added.map { (g, items) -> g.existing to items as List<Item> } +
            fresh.filter { it.photos.size >= p.minPhotos }.map { null to it.items }
    }

    suspend fun update(dao: PeopleDao) {
        mergeSameNames(dao)
        dropDoubles(dao)
        val all = dao.allFaces()
        val known = all.filter { it.personId != null }.groupBy({ it.personId!! }) { Item(it.id, it.photoId, Prints.fromBytes(it.print)) }
        val loose = all.filter { it.personId == null }
            .sortedByDescending { (it.right - it.left) * (it.bottom - it.top) }
            .map { Item(it.id, it.photoId, Prints.fromBytes(it.print)) }
        val mixed = dao.people().filter { Split.isMixed(it.name) }.map { it.id }.toSet()
        for ((person, items) in group(known, loose, mixed = mixed)) {
            val id = person ?: dao.insertPerson(Person())
            items.map { it.id }.chunked(500).forEach { dao.assign(it, id) }
        }
        tidy(dao)
    }

    /** Two people with the same name look the same in the app, so they are one person: the bigger one keeps it. */
    private suspend fun mergeSameNames(dao: PeopleDao) {
        val named = dao.people().filter { !it.name.isNullOrBlank() }.groupBy { it.name!!.trim().lowercase() }
        for ((_, same) in named) {
            if (same.size < 2) continue
            val keep = same.maxBy { it.size }
            for (o in same) if (o.id != keep.id) { dao.reassign(o.id, keep.id); dao.rename(o.id, null) }
        }
    }

    /**
     * One person twice in a photo (from sorting look-alikes): keep the face most like them; the
     * other goes back to be placed again, and can then no longer go to them.
     */
    private suspend fun dropDoubles(dao: PeopleDao) {
        val faces = dao.allFaces().filter { it.personId != null }
        val out = ArrayList<Long>()
        for ((_, mine) in faces.groupBy { it.personId!! }) {
            val doubles = mine.groupBy { it.photoId }.values.filter { it.size > 1 }
            if (doubles.isEmpty()) continue
            val prints = mine.map { Prints.fromBytes(it.print) }
            val centre = Prints.normalise(FloatArray(prints[0].size) { i -> prints.sumOf { it[i].toDouble() }.toFloat() })
            for (d in doubles) out += d.sortedByDescending { Prints.dot(Prints.fromBytes(it.print), centre) }.drop(1).map { it.id }
        }
        out.chunked(500).forEach { dao.unassign(it) }
    }

    /** Moves faces the person picked to someone else (or to a new person with [newName]). Returns who they went to. */
    suspend fun move(dao: PeopleDao, faceIds: List<Long>, to: Long?, newName: String? = null): Long {
        val id = to ?: dao.insertPerson(Person(name = newName?.trim()?.ifEmpty { null }))
        if (faceIds.isEmpty()) return id
        faceIds.chunked(500).forEach { dao.assign(it, id) }
        return id
    }

    /** After moves: photo counts, and covers that are no longer the person's own face, for just these people. */
    suspend fun tidy(dao: PeopleDao, who: Collection<Long>) {
        val ids = who.toList()
        if (ids.isEmpty()) return
        dao.recount(ids)
        val areas = dao.areas(ids).groupBy { it.personId }
        for (person in dao.peopleById(ids)) {
            val mine = areas[person.id] ?: continue
            if (mine.any { it.id == person.coverFaceId }) continue
            dao.setCover(person.id, mine.maxBy { it.area }.id)
        }
    }

    /** Photo counts, and a cover for everyone whose cover face is no longer theirs: their largest face. */
    private suspend fun tidy(dao: PeopleDao) = tidy(dao, dao.people().map { it.id })
}
