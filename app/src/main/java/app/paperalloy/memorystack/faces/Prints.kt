package app.paperalloy.memorystack.faces

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Face print arithmetic, kept free of Android so it can be tested. */
object Prints {

    fun normalise(v: FloatArray): FloatArray {
        var s = 0f
        for (x in v) s += x * x
        val n = sqrt(s).takeIf { it > 0f } ?: return v
        return FloatArray(v.size) { v[it] / n }
    }

    fun dot(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    fun toBytes(v: FloatArray): ByteArray = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { asFloatBuffer().put(v) }.array()

    fun fromBytes(b: ByteArray): FloatArray = FloatArray(b.size / 4).also { ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }

    /**
     * The turn + scale + shift (no stretching) that best moves [src] points onto [dst], as the
     * nine values of an android.graphics.Matrix.
     */
    fun similarity(src: List<Pair<Float, Float>>, dst: List<Pair<Float, Float>>): FloatArray {
        val n = src.size
        val sx = src.sumOf { it.first.toDouble() } / n
        val sy = src.sumOf { it.second.toDouble() } / n
        val dx = dst.sumOf { it.first.toDouble() } / n
        val dy = dst.sumOf { it.second.toDouble() } / n
        var num1 = 0.0
        var num2 = 0.0
        var den = 0.0
        for (i in 0 until n) {
            val ax = src[i].first - sx
            val ay = src[i].second - sy
            val bx = dst[i].first - dx
            val by = dst[i].second - dy
            num1 += ax * bx + ay * by
            num2 += ax * by - ay * bx
            den += ax * ax + ay * ay
        }
        val a = if (den > 0) num1 / den else 1.0
        val b = if (den > 0) num2 / den else 0.0
        val tx = dx - (a * sx - b * sy)
        val ty = dy - (b * sx + a * sy)
        return floatArrayOf(a.toFloat(), (-b).toFloat(), tx.toFloat(), b.toFloat(), a.toFloat(), ty.toFloat(), 0f, 0f, 1f)
    }
}
