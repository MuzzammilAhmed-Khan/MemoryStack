package app.paperalloy.memorystack.events

import app.paperalloy.memorystack.data.EventRow
import app.paperalloy.memorystack.data.Photo
import app.paperalloy.memorystack.data.PhotoDao

/** Rebuilds all events from what has been read so far. Returns how many events there are. */
object Events {

    suspend fun regroup(dao: PhotoDao, grouper: Grouper = Grouper()): Int {
        val photos = dao.usable()
        val byId = photos.associateBy { it.id }
        val events = grouper.group(photos.map { it.signals() })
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
                    labels = labels.entries.sortedByDescending { it.value }.take(3).joinToString(", ") { it.key },
                    people = members.maxOf { it.faces },
                ) to e.photoIds
            },
        )
        return events.size
    }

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
    )
}
