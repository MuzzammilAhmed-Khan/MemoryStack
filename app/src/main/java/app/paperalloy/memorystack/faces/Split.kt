package app.paperalloy.memorystack.faces

import app.paperalloy.memorystack.events.Fingerprints
import kotlin.math.abs
import kotlin.math.exp

/**
 * Sorting a group of look-alikes (siblings, small children) into the people in it.
 *
 * The face model alone can't tell them apart, so:
 * 1. Pieces: faces from the same few hours wearing the same clothes (and roughly the same face)
 *    are one person. Two faces in one photo never are.
 * 2. The person shows which piece is who for a few pieces. Each name's faces are compared to
 *    the group's own average face, which brings out what differs inside the family.
 * 3. Pieces that clearly match one name are sorted; the rest stay "not sure".
 */
object Split {

    data class Params(
        /** Pieces: at most this long between photos. */
        val hours: Long = 4,
        /** Pieces: clothes at least this alike (histogram intersection, 0..1). */
        val outfit: Float = 0.72f,
        /** Pieces: faces at least this alike. */
        val face: Float = 0.3f,
        /** Sorted only when the best name beats the next by this much. */
        val margin: Float = 0.15f,
        /** How much being seen at the same time as a name's photos counts (children change quickly). */
        val timeWeight: Float = 0.1f,
        val timeDays: Float = 120f,
        /** Faces each name needs before the rest can be sorted. */
        val minLabels: Int = 3,
    )

    class F(val id: Long, val photoId: Long, val time: Long?, val print: FloatArray, val outfit: FloatArray?)

    class Piece(val faces: List<F>) {
        val ids: List<Long> get() = faces.map { it.id }
        val size: Int get() = faces.size
        val time: Long? get() = faces.mapNotNull { it.time }.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
    }

    private val SEPARATORS = Regex("\\s*(?:,|&|/|\\+|\\band\\b)\\s*", RegexOption.IGNORE_CASE)

    /** "Ali, Sara & Zoya" → [Ali, Sara, Zoya]. */
    fun names(s: String?): List<String> =
        s.orEmpty().split(SEPARATORS).map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    /** A group the person named with several names: several people the model couldn't tell apart. */
    fun isMixed(name: String?): Boolean = names(name).size > 1

    fun pieces(faces: List<F>, p: Params = Params()): List<Piece> {
        class Open(first: F) {
            val members = arrayListOf(first)
            val photos = hashSetOf(first.photoId)
            val outfit = first.outfit!!.copyOf()
            val print = first.print.copyOf()
            var last = first.time!!
            fun add(f: F) {
                members += f; photos += f.photoId; last = maxOf(last, f.time!!)
                for (i in outfit.indices) outfit[i] += f.outfit!![i]
                for (i in print.indices) print[i] += f.print[i]
            }
            fun outfitSim(f: F): Float = Fingerprints.similarity(f.outfit!!, Fingerprints.normalise(outfit.copyOf()))
            fun faceSim(f: F): Float = Prints.dot(f.print, Prints.normalise(print.copyOf()))
        }
        val out = ArrayList<Piece>()
        val open = ArrayList<Open>()
        val gap = p.hours * 3_600_000L
        for (f in faces.sortedBy { it.time ?: Long.MAX_VALUE }) {
            if (f.time == null || f.outfit == null) { out += Piece(listOf(f)); continue }
            open.removeAll { o -> (f.time - o.last > gap).also { if (it) out += Piece(o.members) } }
            val best = open.filter { f.photoId !in it.photos }
                .map { it to it.outfitSim(f) }
                .filter { (o, s) -> s >= p.outfit && o.faceSim(f) >= p.face }
                .maxByOrNull { it.second }?.first
            if (best != null) best.add(f) else open += Open(f)
        }
        open.forEach { out += Piece(it.members) }
        return out
    }

    /**
     * What is known so far: [labels] gives some faces' name (index into the names). [group] is every
     * face of the family, labelled or not, for its average face.
     */
    class Model(group: List<F>, labels: Map<Long, Int>, private val n: Int, private val p: Params = Params()) {
        private val mean: FloatArray = average(group.map { it.print })
        private val centres: List<FloatArray?>
        private val times: List<LongArray>
        /** Photos each name is already in: nobody is in a photo twice. */
        private val photos: List<Set<Long>>
        val counts: IntArray = IntArray(n)

        init {
            val byName = group.filter { it.id in labels }.groupBy { labels.getValue(it.id) }
            centres = (0 until n).map { k -> byName[k]?.let { fs -> Prints.normalise(average(fs.map(::centred))) } }
            times = (0 until n).map { k -> byName[k].orEmpty().mapNotNull { it.time }.sorted().toLongArray() }
            photos = (0 until n).map { k -> byName[k].orEmpty().map { it.photoId }.toHashSet() }
            for ((k, fs) in byName) if (k in 0 until n) counts[k] = fs.size
        }

        val canSort: Boolean get() = counts.all { it >= p.minLabels }
        val known: Int get() = centres.count { it != null }

        private fun centred(f: F): FloatArray = FloatArray(mean.size) { f.print[it] - mean[it] }

        /** How much the piece looks like each name (NaN for names with no faces yet). */
        fun scores(piece: Piece): FloatArray {
            val v = Prints.normalise(average(piece.faces.map(::centred)))
            val t = piece.time
            return FloatArray(n) { k ->
                val c = centres[k] ?: return@FloatArray Float.NaN
                if (piece.faces.any { it.photoId in photos[k] }) return@FloatArray Float.NaN
                Prints.dot(v, c) + if (t == null) 0f else p.timeWeight * near(times[k], t)
            }
        }

        /**
         * Sorts every piece it is sure of, best first, so that two pieces from one photo never go to
         * the same name. Returns each sorted piece with its name.
         */
        fun sortAll(pieces: List<Piece>): List<Pair<Piece, Int>> {
            val taken = photos.map { HashSet(it) }
            val out = ArrayList<Pair<Piece, Int>>()
            for ((pc, g) in pieces.mapNotNull { pc -> guess(pc)?.takeIf { it.second >= p.margin }?.let { pc to it } }.sortedByDescending { it.second.second }) {
                val k = g.first
                if (pc.faces.any { it.photoId in taken[k] }) continue
                taken[k] += pc.faces.map { it.photoId }
                out += pc to k
            }
            return out
        }

        /** The best name and how far ahead of the next it is; null until two names have faces. */
        fun guess(piece: Piece): Pair<Int, Float>? {
            if (known < 2) return null
            val s = scores(piece)
            val order = s.indices.filter { !s[it].isNaN() }.sortedByDescending { s[it] }
            if (order.isEmpty()) return null
            // Only one name left (the others are in its photos already): could still be someone else, so not sure.
            if (order.size == 1) return order[0] to 0f
            return order[0] to (s[order[0]] - s[order[1]])
        }

        fun sure(piece: Piece): Int? = guess(piece)?.takeIf { it.second >= p.margin }?.first

        /** The piece worth asking about next: one unlike anyone named so far, then the biggest unclear ones. */
        fun next(pieces: List<Piece>): Piece? {
            if (pieces.isEmpty()) return null
            if (counts.any { it == 0 }) {
                if (known == 0) return pieces.maxBy { it.size }
                return pieces.sortedByDescending { it.size }.take(12).minBy { pc -> scores(pc).filter { !it.isNaN() }.max() }
            }
            return pieces.maxBy { pc -> pc.size / (1f + 10f * (guess(pc)?.second ?: 0f).coerceAtLeast(0f)) }
        }

        private fun near(ts: LongArray, t: Long): Float {
            if (ts.isEmpty()) return 0f
            var i = ts.binarySearch(t)
            if (i < 0) i = -i - 1
            var best = Long.MAX_VALUE
            if (i < ts.size) best = minOf(best, abs(ts[i] - t))
            if (i > 0) best = minOf(best, abs(t - ts[i - 1]))
            return exp(-(best / 86_400_000f) / p.timeDays)
        }
    }

    private fun average(list: List<FloatArray>): FloatArray {
        val out = FloatArray(list.firstOrNull()?.size ?: 0)
        for (v in list) for (i in out.indices) out[i] += v[i]
        if (list.isNotEmpty()) for (i in out.indices) out[i] /= list.size
        return out
    }
}
