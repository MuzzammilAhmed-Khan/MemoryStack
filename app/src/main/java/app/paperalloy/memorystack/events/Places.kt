package app.paperalloy.memorystack.events

import android.content.Context
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream
import kotlin.math.cos
import kotlin.math.floor

/**
 * Town names for photo locations, worked out on the phone from a bundled list of places with
 * 1000+ people (GeoNames, CC BY 4.0). Nothing is looked up online.
 */
class Places private constructor(
    private val lat: FloatArray,
    private val lon: FloatArray,
    private val name: Array<String>,
    private val cc: Array<String>,
    private val admin: Array<String>,
    private val pop: IntArray,
    private val countries: Map<String, String>,
    private val states: Map<String, String>,
) {
    private val cells = HashMap<Int, IntArray>().also { m ->
        val lists = HashMap<Int, MutableList<Int>>()
        for (i in lat.indices) lists.getOrPut(cell(lat[i].toDouble(), lon[i].toDouble())) { ArrayList() } += i
        lists.forEach { (k, v) -> m[k] = v.toIntArray() }
    }

    /** Where a photo was taken. */
    data class Place(val town: String, val state: String?, val country: String?, val cc: String)

    /**
     * The town at a point: the nearest place within 25 km, unless a big city whose reach covers the
     * point is close, so the suburbs of a city are called by the city's name.
     */
    fun at(la: Double, lo: Double): Place? {
        var best = -1
        var bestKm = MAX_KM
        var big = -1
        for (dy in -1..1) for (dx in -1..1) {
            val ids = cells[cell(la + dy, lo + dx)] ?: continue
            for (i in ids) {
                val km = km(la, lo, lat[i].toDouble(), lon[i].toDouble())
                if (km < bestKm) { bestKm = km; best = i }
                if (km < reach(pop[i]) && (big < 0 || pop[i] > pop[big])) big = i
            }
        }
        if (best < 0) return null
        val i = if (big >= 0 && pop[big] > pop[best]) big else best
        return Place(name[i], states["${cc[i]}.${admin[i]}"], countries[cc[i]], cc[i])
    }

    companion object {
        private const val MAX_KM = 25.0

        /** How far out a city of this size still counts as that city. */
        private fun reach(pop: Int) = when {
            pop >= 5_000_000 -> 30.0
            pop >= 1_000_000 -> 20.0
            pop >= 300_000 -> 12.0
            else -> 0.0
        }

        private fun cell(la: Double, lo: Double): Int {
            val y = floor(la).toInt().coerceIn(-90, 90) + 90
            val x = Math.floorMod(floor(lo).toInt() + 180, 360)
            return y * 360 + x
        }

        fun km(a: Double, b: Double, c: Double, d: Double): Double {
            val dy = (c - a) * 111.2
            val dx = (d - b) * 111.2 * cos(Math.toRadians((a + c) / 2))
            return kotlin.math.sqrt(dx * dx + dy * dy)
        }

        @Volatile private var loaded: Places? = null

        /** Gzipped text; not named .gz, or the build unpacks and renames it. */
        private const val FILE = "places.bin"

        /** The list, or null when it can't be read: albums then just go without town names. */
        fun orNull(ctx: Context): Places? = runCatching { get(ctx) }
            .onFailure { android.util.Log.w("MemoryStack", "places: ${it.javaClass.simpleName}") }.getOrNull()

        /** The bundled list, read once (about half a second). */
        fun get(ctx: Context): Places = loaded ?: synchronized(this) {
            loaded ?: ctx.assets.open(FILE).use(::read).also { loaded = it }
        }

        fun read(input: InputStream): Places {
            val r = BufferedReader(InputStreamReader(GZIPInputStream(input), Charsets.UTF_8), 1 shl 16)
            var line = r.readLine()
            while (line.startsWith("#")) line = r.readLine()
            fun count(l: String) = l.substringAfter('\t').toInt()
            val countries = HashMap<String, String>()
            repeat(count(line)) { val c = r.readLine().split('\t'); countries[c[0]] = c[1] }
            line = r.readLine()
            val states = HashMap<String, String>()
            repeat(count(line)) { val c = r.readLine().split('\t'); states[c[0]] = c[1] }
            line = r.readLine()
            val n = count(line)
            val lat = FloatArray(n); val lon = FloatArray(n); val pop = IntArray(n)
            val name = arrayOfNulls<String>(n); val cc = arrayOfNulls<String>(n); val admin = arrayOfNulls<String>(n)
            for (i in 0 until n) {
                val c = r.readLine().split('\t')
                lat[i] = c[0].toFloat(); lon[i] = c[1].toFloat(); name[i] = c[2]
                cc[i] = c[3].intern(); admin[i] = c[4].intern(); pop[i] = c[5].toInt()
            }
            @Suppress("UNCHECKED_CAST")
            return Places(lat, lon, name as Array<String>, cc as Array<String>, admin as Array<String>, pop, countries, states)
        }

        /**
         * A short name for where an album's photos were taken: the towns most of them were taken in
         * ("Shimla, Manali"), with the country when it isn't the home country.
         */
        fun label(places: List<Place>, homeCc: String?): String {
            if (places.isEmpty()) return ""
            val towns = places.groupingBy { it.town }.eachCount().entries.sortedByDescending { it.value }
            val shown = towns.filter { it.value * 5 >= places.size }.take(3).map { it.key }.ifEmpty { listOf(towns.first().key) }
            val abroad = places.map { it.cc }.distinct().singleOrNull()?.takeIf { it != homeCc }
            val country = abroad?.let { c -> places.first { it.cc == c }.country }
            return shown.joinToString(", ") + if (country != null) ", $country" else ""
        }
    }
}
