package app.paperalloy.memorystack.events

import app.paperalloy.memorystack.data.EventRow
import app.paperalloy.memorystack.data.Photo
import app.paperalloy.memorystack.data.PhotoDao

/** Rebuilds all events from what has been read so far. Returns how many events there are. */
object Events {

    suspend fun regroup(dao: PhotoDao, grouper: Grouper = Grouper()): Int {
        val photos = dao.usable().filterNot { isPaper(it) }
        val byId = photos.associateBy { it.id }
        val signals = photos.map { it.signals() }
        val bySignal = signals.associateBy { it.id }
        val home = Grouper.home(signals)
        val events = grouper.group(signals)
        dao.replaceEvents(
            events.map { e ->
                val members = e.photoIds.mapNotNull { byId[it] }
                val cover = members.maxBy { it.faces * 10 + if (it.timeKind == TimeKind.EXACT.name) 1 else 0 }
                val labels = HashMap<String, Float>()
                members.forEach { m -> Fingerprints.parseLabels(m.labels).forEach { (k, v) -> labels.merge(k, v, Float::plus) } }
                EventRow(
                    kind = e.kind.name,
                    start = e.start,
                    end = e.end,
                    size = members.size,
                    coverId = cover.id,
                    coverUri = cover.uri,
                    labels = labels.entries.filter { it.key !in DULL }.sortedByDescending { it.value }.take(3).joinToString(", ") { it.key },
                    people = members.maxOf { it.faces },
                    located = members.count { it.lat != null },
                    homeKm = Grouper.centre(e.photoIds.mapNotNull { bySignal[it] })?.let { c -> home?.let { Grouper.km(c, it) } },
                ) to e.photoIds
            },
        )
        return events.size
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
