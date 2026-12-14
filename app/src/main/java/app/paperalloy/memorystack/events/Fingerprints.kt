package app.paperalloy.memorystack.events

import kotlin.math.sqrt

/**
 * Colour fingerprints: what a scene, or one person's clothes, look like.
 *
 * 12 hues x 2 saturations x 2 brightnesses for colourful pixels, plus 4 grey levels (black, dark,
 * light, white) for the rest: 52 bins, normalised to sum 1. Two fingerprints compare by histogram
 * intersection, 0 (nothing alike) to 1 (same colours in the same amounts).
 */
object Fingerprints {
    const val BINS = 52

    /** Pixels as 0xRRGGBB ints. */
    fun of(pixels: IntArray): FloatArray {
        val h = FloatArray(BINS)
        val hsv = FloatArray(3)
        for (p in pixels) {
            rgbToHsv((p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF, hsv)
            h[bin(hsv)] += 1f
        }
        return normalise(h)
    }

    fun bin(hsv: FloatArray): Int {
        val (hue, s, v) = Triple(hsv[0], hsv[1], hsv[2])
        if (s < 0.2f || v < 0.12f) {
            return 48 + when {
                v < 0.2f -> 0
                v < 0.5f -> 1
                v < 0.8f -> 2
                else -> 3
            }
        }
        val hb = ((hue / 30f).toInt()).coerceIn(0, 11)
        val sb = if (s < 0.55f) 0 else 1
        val vb = if (v < 0.6f) 0 else 1
        return hb * 4 + sb * 2 + vb
    }

    fun rgbToHsv(r: Int, g: Int, b: Int, out: FloatArray) {
        val rf = r / 255f; val gf = g / 255f; val bf = b / 255f
        val max = maxOf(rf, gf, bf); val min = minOf(rf, gf, bf)
        val d = max - min
        val hue = when {
            d == 0f -> 0f
            max == rf -> 60f * (((gf - bf) / d) % 6f)
            max == gf -> 60f * (((bf - rf) / d) + 2f)
            else -> 60f * (((rf - gf) / d) + 4f)
        }
        out[0] = if (hue < 0) hue + 360f else hue
        out[1] = if (max == 0f) 0f else d / max
        out[2] = max
    }

    fun normalise(h: FloatArray): FloatArray {
        val sum = h.sum()
        if (sum > 0f) for (i in h.indices) h[i] /= sum
        return h
    }

    fun similarity(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += minOf(a[i], b[i])
        return s
    }

    /** Stored as one byte per bin; renormalised on reading. */
    fun toBytes(h: FloatArray): ByteArray {
        val max = h.maxOrNull()?.takeIf { it > 0f } ?: 1f
        return ByteArray(h.size) { i -> (h[i] / max * 255f + 0.5f).toInt().coerceIn(0, 255).toByte() }
    }

    fun fromBytes(b: ByteArray, offset: Int = 0): FloatArray =
        normalise(FloatArray(BINS) { i -> (b[offset + i].toInt() and 0xFF).toFloat() })

    /** Several fingerprints back to back (one per person's outfit). */
    fun listFromBytes(b: ByteArray?): List<FloatArray> =
        if (b == null) emptyList() else (0 until b.size / BINS).map { fromBytes(b, it * BINS) }

    fun listToBytes(list: List<FloatArray>): ByteArray? =
        if (list.isEmpty()) null else list.fold(ByteArray(0)) { acc, h -> acc + toBytes(h) }

    /** Labels ("Stage:0.81,Crowd:0.64") as a vector; cosine similarity between two photos. */
    fun parseLabels(s: String): Map<String, Float> =
        s.split(',').mapNotNull { e -> e.substringBeforeLast(':', "").takeIf { it.isNotEmpty() }?.let { it to (e.substringAfterLast(':').toFloatOrNull() ?: 0f) } }.toMap()

    fun labelSimilarity(a: Map<String, Float>, b: Map<String, Float>): Float {
        if (a.isEmpty() || b.isEmpty()) return 0f
        var dot = 0f
        for ((k, v) in a) b[k]?.let { dot += v * it }
        val na = sqrt(a.values.sumOf { (it * it).toDouble() }).toFloat()
        val nb = sqrt(b.values.sumOf { (it * it).toDouble() }).toFloat()
        return if (na == 0f || nb == 0f) 0f else dot / (na * nb)
    }
}
