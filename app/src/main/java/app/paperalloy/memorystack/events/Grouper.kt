package app.paperalloy.memorystack.events

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** What the grouper knows about one photo. */
class PhotoSignals(
    val id: Long,
    /** Folder plus file name, for keeping shared batches together. */
    val folder: String,
    val name: String,
    val time: PhotoTime,
    val lat: Double?,
    val lon: Double?,
    /** Colour fingerprint of the whole picture; null when it couldn't be read. */
    val scene: FloatArray?,
    val labels: Map<String, Float>,
    /** One colour fingerprint per person's clothes. */
    val outfits: List<FloatArray>,
    /** When the file arrived on the phone (0 if unknown). */
    val arrived: Long = 0,
)

enum class EventKind {
    /** From photos with a date. */
    DATED,
    /** Built from a batch of shared photos (WhatsApp) received on one day. */
    SHARED,
    /** Photos with no date, grouped by what they show. */
    UNDATED,
    /** Several days away from home: one event, shown day by day. */
    TRIP,
}

class Event(val kind: EventKind, val photoIds: List<Long>, val start: Long?, val end: Long?)

/**
 * Groups photos into events.
 *
 * 1. Photos with a date are cut into runs wherever more than a few hours pass without a photo.
 * 2. Runs on neighbouring days join when they continue each other: a trip away from home (same
 *    area, not home), or the same people in the same clothes.
 * 3. Photos without a date (or only the day WhatsApp received them) join the event they look like:
 *    same clothes on the people, same venue colours and objects. WhatsApp photos only join events
 *    from the three weeks before they arrived.
 * 4. What's left is grouped among itself: one WhatsApp batch, or one folder of undated photos,
 *    split by what the photos show.
 */
class Grouper(private val p: Params = Params()) {

    data class Params(
        val gapMs: Long = 3 * HOUR,
        val joinGapMs: Long = 30 * HOUR,
        val nearKm: Double = 2.0,
        val tripKm: Double = 200.0,
        /** Farther than this from home counts as away (an outing across town is not a trip). */
        val awayKm: Double = 30.0,
        /** Days away may have a night (or a day) without photos in between. */
        val tripGapMs: Long = 48 * HOUR,
        val sameOutfits: Float = 0.80f,
        val attach: Float = 0.72f,
        val attachSceneOnly: Float = 0.84f,
        val margin: Float = 0.03f,
        val cluster: Float = 0.76f,
        val clusterSceneOnly: Float = 0.86f,
        val sharedWindowMs: Long = 21 * DAY,
        val minEvent: Int = 3,
        /** Photos arriving within this of each other came in one transfer. */
        val batchGapMs: Long = 30 * 60_000L,
        val minBatch: Int = 15,
        val maxBatchSpanMs: Long = 30 * DAY,
        /** Inside one transfer a quiet day (or a little more) between photos does not end the trip. */
        val batchDayGapMs: Long = 72 * HOUR,
    )

    private class Profile(
        val scene: FloatArray?,
        val labels: Map<String, Float>,
        val outfits: List<FloatArray>,
    )

    fun group(photos: List<PhotoSignals>): List<Event> {
        val home = home(photos)
        // 0: several days of someone's photos sent in one go: one occasion.
        val batches = transferBatches(photos, home)
        val inBatch = batches.flatMap { b -> b.map { it.id } }.toHashSet()
        val dated = photos.filter { (it.time.kind == TimeKind.EXACT || it.time.kind == TimeKind.DAY) && it.id !in inBatch }.sortedBy { it.time.millis }

        // 1 + 2: runs, joined across nights when they continue each other.
        val runs = ArrayList<MutableList<PhotoSignals>>()
        for (ph in dated) {
            val last = runs.lastOrNull()
            if (last != null && ph.time.millis!! - last.last().time.millis!! <= p.gapMs) last += ph else runs += mutableListOf(ph)
        }
        val joined = ArrayList<MutableList<PhotoSignals>>()
        for (run in runs) {
            val prev = joined.lastOrNull()
            if (prev != null && continues(prev, run, home)) prev += run else joined += run
        }
        val events = (batches + joined.filter { it.size >= p.minEvent }).map { it.toMutableList() }
        val trips = events.map { isTrip(it, home) }
        val profiles = events.map { profile(it) }
        val loose = ArrayList<PhotoSignals>()
        joined.filter { it.size < p.minEvent }.forEach { loose += it }

        // 3: undated and WhatsApp photos join the event they look like.
        val left = ArrayList<PhotoSignals>()
        for (ph in photos) {
            if (ph.time.kind != TimeKind.RECEIVED && ph.time.kind != TimeKind.NONE) continue
            val candidates = events.indices.filter { i ->
                ph.time.kind == TimeKind.NONE || run {
                    val end = events[i].last { it.time.kind == TimeKind.EXACT || it.time.kind == TimeKind.DAY }.time.millis!!
                    end <= ph.time.millis!! + DAY && end >= ph.time.millis - p.sharedWindowMs
                }
            }
            // Cheap scene check first, the closer look only for the most alike events.
            val shortlist = candidates.sortedByDescending { sceneSim(ph.scene, ph.labels, profiles[it]) }.take(SHORTLIST)
            val scored = shortlist.map { it to score(single(ph), profiles[it]) }.sortedByDescending { it.second.first }
            val best = scored.firstOrNull()
            val second = scored.getOrNull(1)?.second?.first ?: 0f
            if (best != null && best.second.first >= best.second.second && best.second.first - second >= p.margin) {
                events[best.first] += ph
            } else {
                left += ph
            }
        }

        // 4: the rest, grouped among itself.
        val out = ArrayList<Event>()
        for (e in events) {
            // Only the event's own dated photos set its time; joined WhatsApp copies arrived later.
            val times = e.filter { it.time.kind == TimeKind.EXACT || it.time.kind == TimeKind.DAY }.mapNotNull { it.time.millis }
            out += Event(if (trips[out.size]) EventKind.TRIP else EventKind.DATED, e.map { it.id }, times.minOrNull(), times.maxOrNull())
        }
        val buckets = left.groupBy { ph ->
            if (ph.time.kind == TimeKind.RECEIVED) "${ph.folder}|${ph.time.millis}" else "${ph.folder}|undated"
        }
        for ((_, bucket) in buckets) {
            val clusters = ArrayList<MutableList<PhotoSignals>>()
            val clusterProfiles = ArrayList<Profile>()
            for (ph in bucket.sortedBy { it.name }) {
                val me = single(ph)
                // Shared batches arrive in order: only the most recent clusters are worth comparing.
                val from = maxOf(0, clusters.size - RECENT_CLUSTERS)
                var bestAt = -1
                var bestScore = 0f
                for (i in from until clusters.size) {
                    val (s, needed) = score(me, clusterProfiles[i], p.cluster, p.clusterSceneOnly)
                    if (s >= needed && s > bestScore) { bestScore = s; bestAt = i }
                }
                if (bestAt >= 0) {
                    clusters[bestAt] += ph
                    clusterProfiles[bestAt] = profile(clusters[bestAt])
                } else {
                    clusters += mutableListOf(ph)
                    clusterProfiles += me
                }
            }
            for (c in clusters.filter { it.size >= p.minEvent }) {
                val kind = if (c.first().time.kind == TimeKind.RECEIVED) EventKind.SHARED else EventKind.UNDATED
                out += Event(kind, c.map { it.id }, c.first().time.millis, c.first().time.millis)
            }
        }
        return out
    }

    /** Does [next] carry on the event in [prev]? */
    private fun continues(prev: List<PhotoSignals>, next: List<PhotoSignals>, home: Pair<Double, Double>?): Boolean {
        val gap = next.first().time.millis!! - prev.last().time.millis!!
        val a = centre(prev.asReversed().filter { it.lat != null }.take(SAMPLE))
        val b = centre(next.filter { it.lat != null }.take(SAMPLE))
        if (home != null && a != null && km(a, home) > p.awayKm && gap <= p.tripGapMs) {
            // Away from home: the trip goes on until photos show up back home or far elsewhere.
            if (b == null) return gap <= p.joinGapMs
            if (km(b, home) > p.awayKm && km(a, b) <= p.tripKm) return true
        }
        if (gap > p.joinGapMs) return false
        if (a != null && b != null && km(a, b) > p.tripKm) return false
        val pa = profile(prev.takeLast(SAMPLE))
        val pb = profile(next.take(SAMPLE))
        val o = outfitSim(pb.outfits, pa.outfits) ?: return false
        return o >= p.sameOutfits
    }

    /**
     * Photos that arrived in one transfer (Nearby Share, Quick Share, a copied folder) and were
     * taken over consecutive days: someone's trip or occasion, sent as a whole. Transfers covering
     * the same days (several relatives sending theirs) are merged. Not for the phone's own camera,
     * nor when most located photos are at home.
     */
    private fun transferBatches(photos: List<PhotoSignals>, home: Pair<Double, Double>?): List<MutableList<PhotoSignals>> {
        val found = ArrayList<MutableList<PhotoSignals>>()
        val candidates = photos.filter {
            it.arrived > 0 && (it.time.kind == TimeKind.EXACT || it.time.kind == TimeKind.DAY) && !isOwnCamera(it.folder)
        }
        for ((_, inFolder) in candidates.groupBy { it.folder }) {
            val byArrival = inFolder.sortedBy { it.arrived }
            val batch = ArrayList<PhotoSignals>()
            fun flush() {
                if (batch.size >= p.minBatch) found += chains(batch, home)
                batch.clear()
            }
            for (ph in byArrival) {
                if (batch.isNotEmpty() && ph.arrived - batch.last().arrived > p.batchGapMs) flush()
                batch += ph
            }
            flush()
        }
        // Merge transfers that cover the same days.
        val merged = ArrayList<MutableList<PhotoSignals>>()
        for (b in found.sortedBy { it.first().time.millis }) {
            val last = merged.lastOrNull()
            if (last != null && b.first().time.millis!! <= last.maxOf { it.time.millis!! } + p.batchDayGapMs) last += b else merged += b.toMutableList()
        }
        return merged.map { m -> m.distinctBy { it.id }.sortedBy { it.time.millis }.toMutableList() }
    }

    /** One transfer cut where two days pass without a photo; the parts spanning several days. */
    private fun chains(batch: List<PhotoSignals>, home: Pair<Double, Double>?): List<MutableList<PhotoSignals>> {
        val byTime = batch.sortedBy { it.time.millis }
        val parts = ArrayList<MutableList<PhotoSignals>>()
        for (ph in byTime) {
            val last = parts.lastOrNull()
            if (last != null && ph.time.millis!! - last.last().time.millis!! <= p.batchDayGapMs) last += ph else parts += mutableListOf(ph)
        }
        return parts.filter { part ->
            val span = part.last().time.millis!! - part.first().time.millis!!
            val located = part.filter { it.lat != null }
            val atHome = if (home == null) 0 else located.count { km(it.lat!! to it.lon!!, home) <= p.awayKm }
            part.size >= p.minBatch && span >= 20 * HOUR && span <= p.maxBatchSpanMs && atHome * 2 <= located.size
        }
    }

    /** Spans more than one day, away from home. */
    private fun isTrip(e: List<PhotoSignals>, home: Pair<Double, Double>?): Boolean {
        if (home == null) return false
        val c = centre(e) ?: return false
        val times = e.mapNotNull { it.time.millis }
        if (times.isEmpty() || times.max() - times.min() < 20 * HOUR) return false
        return km(c, home) > p.awayKm
    }

    private fun single(ph: PhotoSignals) = Profile(ph.scene, ph.labels, ph.outfits)

    private fun profile(list: List<PhotoSignals>): Profile {
        val scenes = list.mapNotNull { it.scene }
        val scene = if (scenes.isEmpty()) null else FloatArray(Fingerprints.BINS) { i -> scenes.sumOf { it[i].toDouble() }.toFloat() / scenes.size }
        val labels = HashMap<String, Float>()
        list.forEach { ph -> ph.labels.forEach { (k, v) -> labels.merge(k, v / list.size, Float::plus) } }
        // Spread the sample over the whole event.
        val all = list.flatMap { it.outfits }
        val step = maxOf(1, all.size / MAX_OUTFITS)
        val outfits = all.filterIndexed { i, _ -> i % step == 0 }.take(MAX_OUTFITS)
        return Profile(scene, labels, outfits)
    }

    /** (score, score needed) for a photo against an event. */
    private fun score(me: Profile, other: Profile, withOutfits: Float = p.attach, sceneOnly: Float = p.attachSceneOnly): Pair<Float, Float> {
        val scene = sceneSim(me.scene, me.labels, other)
        val o = outfitSim(me.outfits, other.outfits)
        return if (o != null) (0.6f * o + 0.4f * scene) to withOutfits else scene to sceneOnly
    }

    private fun sceneSim(scene: FloatArray?, labels: Map<String, Float>, other: Profile): Float {
        val colours = if (scene != null && other.scene != null) Fingerprints.similarity(scene, other.scene) else 0f
        return 0.5f * colours + 0.5f * Fingerprints.labelSimilarity(labels, other.labels)
    }

    companion object {
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
        private const val SAMPLE = 30
        private const val SHORTLIST = 10
        private const val MAX_OUTFITS = 24
        private const val RECENT_CLUSTERS = 40

        /**
         * How alike the clothes are: for each outfit in [mine], the closest in [theirs]; the mean
         * of the three best. Null when either side shows nobody.
         */
        fun outfitSim(mine: List<FloatArray>, theirs: List<FloatArray>): Float? {
            if (mine.isEmpty() || theirs.isEmpty()) return null
            val best = mine.map { a -> theirs.maxOf { b -> Fingerprints.similarity(a, b) } }.sortedDescending().take(3)
            return best.average().toFloat()
        }

        /**
         * Home: the 1 km square with photos on the most different days (needs at least 20 located
         * photos). Counting days, not photos, so a week in a hotel with hundreds of photos isn't home.
         */
        fun home(photos: List<PhotoSignals>): Pair<Double, Double>? {
            val located = photos.filter { it.lat != null && it.lon != null }
            if (located.size < 20) return null
            val cell = located.groupBy { (it.lat!! * 100).toInt() to (it.lon!! * 100).toInt() }
                .maxBy { (_, list) -> list.mapNotNull { it.time.millis?.div(DAY) }.toSet().size }.value
            return cell.map { it.lat!! }.average() to cell.map { it.lon!! }.average()
        }

        /** The phone's own camera: files arrive one by one as they are taken. */
        fun isOwnCamera(folder: String): Boolean = folder.trimEnd('/').let { it == "dcim/camera" || it == "dcim" || it == "dcim/100andro" }

        fun centre(list: List<PhotoSignals>): Pair<Double, Double>? {
            val located = list.filter { it.lat != null && it.lon != null }
            if (located.isEmpty()) return null
            return located.map { it.lat!! }.average() to located.map { it.lon!! }.average()
        }

        fun km(a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
            val r = Math.toRadians(1.0)
            val dLat = (b.first - a.first) * r
            val dLon = (b.second - a.second) * r
            val h = sin(dLat / 2).pow(2) + cos(a.first * r) * cos(b.first * r) * sin(dLon / 2).pow(2)
            return 2 * 6371.0 * asin(sqrt(h))
        }
    }
}
