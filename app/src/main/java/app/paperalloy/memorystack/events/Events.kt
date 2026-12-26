package app.paperalloy.memorystack.events

import app.paperalloy.memorystack.data.EventRow
import app.paperalloy.memorystack.data.Photo
import app.paperalloy.memorystack.data.PeopleDao
import app.paperalloy.memorystack.data.PhotoDao

/** Rebuilds all events from what has been read so far. Returns how many events there are. */
object Events {

    suspend fun regroup(dao: PhotoDao, people: PeopleDao? = null, places: Places? = null, grouper: Grouper = Grouper()): Int {
        val names = people?.whoIsWhere().orEmpty().filter { !it.name.isNullOrBlank() }.groupBy { it.photoId }
        dao.dropEmptyAlbums()
        val albums = dao.albums().associateBy { it.id }
        // Photos in albums the user fixed stay there, even a photo of a paper they chose to keep.
        val photos = withoutCopies(dao.usable().filter { (it.albumId?.let(albums::containsKey) == true) || !isPaper(it) })
        val byId = photos.associateBy { it.id }
        val signals = photos.map { it.signals() }
        val bySignal = signals.associateBy { it.id }
        val home = Grouper.home(signals)
        val homeCc = home?.let { places?.at(it.first, it.second)?.cc }
        // Town of each located photo, once per rounded spot (photos of one outing share a few spots).
        val spots = HashMap<Pair<Int, Int>, Places.Place?>()
        fun townOf(p: Photo) = if (places == null || p.lat == null || p.lon == null) null
            else spots.getOrPut((p.lat * 200).toInt() to (p.lon * 200).toInt()) { places.at(p.lat, p.lon) }
        val (kept, free) = photos.partition { (it.albumId?.let(albums::containsKey) == true) }
        val freeIds = free.mapTo(HashSet()) { it.id }
        val events = sharedByDay(grouper.group(signals.filter { it.id in freeIds })).map { it to null } + keptEvents(kept)
        dao.replaceEvents(
            events.map { (e, albumId) ->
                val members = e.photoIds.mapNotNull { byId[it] }
                // A photo makes a better cover than a frame from a video.
                val cover = members.maxBy { it.faces * 10 + (if (it.timeKind == TimeKind.EXACT.name) 1 else 0) - (if (it.duration != null) 1000 else 0) }
                val labels = HashMap<String, Float>()
                members.forEach { m -> Fingerprints.parseLabels(m.labels).forEach { (k, v) -> labels.merge(k, v, Float::plus) } }
                EventRow(
                    kind = e.kind.name,
                    start = e.start,
                    end = e.end,
                    size = members.size,
                    videos = members.count { it.duration != null },
                    coverId = cover.id,
                    coverUri = cover.uri,
                    labels = labels.entries.filter { it.key !in DULL }.sortedByDescending { it.value }.take(3).joinToString(", ") { it.key },
                    people = members.maxOf { it.faces },
                    located = members.count { it.lat != null },
                    homeKm = Grouper.centre(e.photoIds.mapNotNull { bySignal[it] })?.let { c -> home?.let { Grouper.km(c, it) } },
                    who = who(e.photoIds.flatMap { names[it].orEmpty().map { w -> w.personId to w.name!! }.distinct() }),
                    albumId = albumId,
                    name = albumId?.let { albums[it]?.name },
                    place = Places.label(members.mapNotNull(::townOf), homeCc),
                ) to e.photoIds
            },
        )
        return events.size
    }

    /** One event per album fixed by hand, with its album id. */
    fun keptEvents(kept: List<Photo>): List<Pair<Event, Long>> = kept.groupBy { it.albumId!! }.map { (album, ps) ->
        val times = ps.mapNotNull { it.time }
        val sorted = ps.sortedWith(compareBy({ it.time ?: Long.MAX_VALUE }, { it.name }))
        Event(if (times.isEmpty()) EventKind.UNDATED else EventKind.DATED, sorted.map { it.id }, times.minOrNull(), times.maxOrNull()) to album
    }

    /** "Ammi, Abbu, Uzma +2": named people, in the most photos first. */
    fun who(seen: List<Pair<Long, String>>): String {
        val ranked = seen.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key.second }
        if (ranked.isEmpty()) return ""
        return ranked.take(4).joinToString(", ") + if (ranked.size > 4) " +${ranked.size - 4}" else ""
    }

    /**
     * The same picture saved twice (a WhatsApp photo copied into another folder, a folder copied
     * into Download, a file shared again as "name (1).jpg"): identical colour fingerprint and the
     * same name or the same moment. Only one copy goes into events, preferring the original folder.
     */
    fun withoutCopies(photos: List<Photo>): List<Photo> {
        val keep = ArrayList<Photo>(photos.size)
        val seen = HashMap<String, Photo>()
        // A copy the user put in an album wins over the others.
        for (p in photos.sortedWith(compareBy<Photo>({ if (it.albumId != null) 0 else 1 }, { copyRank(it.folder) }, { it.added }, { it.id }))) {
            val look = p.scene?.contentHashCode()
            if (look == null) { keep += p; continue }
            val byName = "n$look/" + baseName(p.name)
            val byTime = p.time?.takeIf { p.timeKind == TimeKind.EXACT.name }?.let { "t$look/$it" }
            if (seen.containsKey(byName) || (byTime != null && seen.containsKey(byTime))) continue
            seen[byName] = p
            if (byTime != null) seen[byTime] = p
            keep += p
        }
        return keep
    }

    private fun baseName(name: String) = name.lowercase()
        .replace(Regex("\\s*\\(\\d+\\)(?=\\.[^.]+$)"), "")
        .replace(Regex("(-\\d+|_\\d)(?=\\.[^.]+$)"), "")

    /** Folders that usually hold copies rank after the originals. */
    private fun copyRank(folder: String) = when {
        folder.startsWith("download/") || folder.startsWith("mediasorter/") || folder.startsWith("documents/") -> 1
        else -> 0
    }

    /** Photos shared on one day that matched no event make one album for that day, not several with the same name. */
    fun sharedByDay(events: List<Event>, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): List<Event> {
        fun day(e: Event) = e.start?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val (shared, rest) = events.partition { it.kind == EventKind.SHARED && it.start != null }
        val merged = shared.groupBy(::day).values.map { same ->
            if (same.size == 1) same.single()
            else Event(EventKind.SHARED, same.flatMap { it.photoIds }, same.minOf { it.start!! }, same.mapNotNull { it.end }.maxOrNull())
        }
        return rest + merged
    }

    /**
     * A photo of a document, poster, menu or screen rather than of an occasion: the labeller sees
     * paper or a screen, and at most one face (the photo on an ID, a profile picture on a phone).
     * Left out of events.
     */
    fun isPaper(p: Photo): Boolean {
        if (p.faces > 1) return false
        val labels = Fingerprints.parseLabels(p.labels)
        val top = labels.maxByOrNull { it.value }?.key
        return top in PAPER || top in SCREEN || labels.filterKeys { it in PAPER || it in SCREEN }.values.sum() >= 0.7f
    }

    private val SCREEN = setOf("Mobile phone", "Monitor", "Television", "Screenshot", "Computer", "Laptop", "Display device")
    private val PAPER = setOf("Paper", "Poster", "Menu", "Receipt", "Handwriting", "Text", "Document", "Newspaper", "Comics", "Envelope", "Paper towel")

    /** Labels that say nothing about the occasion (and "Jeans" is often an abaya). */
    private val DULL = setOf(
        "Jeans", "Jacket", "Pattern", "Smile", "Fun", "Selfie", "Sitting", "Leisure", "Chair", "Room", "Hand", "Product",
        "Event", "Skin", "Hair", "Eyelash", "Cool", "Flesh", "Sleeve", "Shoe", "Bag", "Glasses", "Hat", "Standing", "Musical instrument",
    )

    fun Photo.signals() = PhotoSignals(
        id = id,
        folder = folder,
        name = name,
        time = PhotoTime(time, runCatching { TimeKind.valueOf(timeKind) }.getOrDefault(TimeKind.NONE)),
        lat = lat,
        lon = lon,
        scene = scene?.let { Fingerprints.fromBytes(it) },
        labels = Fingerprints.parseLabels(labels),
        outfits = Fingerprints.listFromBytes(outfits),
        arrived = added,
    )
}
