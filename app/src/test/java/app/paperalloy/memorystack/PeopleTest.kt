package app.paperalloy.memorystack

import app.paperalloy.memorystack.faces.People
import app.paperalloy.memorystack.faces.Prints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PeopleTest {

    @Test fun alignmentFindsTurnScaleAndShift() {
        val src = listOf(0f to 0f, 10f to 0f, 5f to 5f)
        // dst = src turned 90 degrees, doubled, moved by (3, 4)
        val dst = src.map { (x, y) -> (-2 * y + 3) to (2 * x + 4) }
        val m = Prints.similarity(src, dst)
        for ((s, d) in src.zip(dst)) {
            assertEquals(d.first, m[0] * s.first + m[1] * s.second + m[2], 1e-3f)
            assertEquals(d.second, m[3] * s.first + m[4] * s.second + m[5], 1e-3f)
        }
    }

    @Test fun printsRoundTrip() {
        val v = Prints.normalise(FloatArray(512) { it.toFloat() - 200 })
        assertTrue(Prints.fromBytes(Prints.toBytes(v)).contentEquals(v))
    }

    private val rnd = Random(7)
    private fun person() = Prints.normalise(FloatArray(512) { rnd.nextFloat() * 2 - 1 })
    private fun photoOf(p: FloatArray) = Prints.normalise(FloatArray(512) { p[it] + (rnd.nextFloat() * 2 - 1) * 0.05f })

    @Test fun facesOfOnePersonGoTogetherAndStrangersStayApart() {
        val a = person(); val b = person(); val c = person()
        var id = 0L
        val loose = (0 until 6).map { People.Item(id++, 100L + it, photoOf(a)) } +
            (0 until 4).map { People.Item(id++, 200L + it, photoOf(b)) } +
            listOf(People.Item(id++, 300L, photoOf(c))) // seen once: not a person yet
        val groups = People.group(emptyMap(), loose)
        assertEquals(2, groups.size)
        assertEquals(setOf(6, 4), groups.map { it.second.size }.toSet())
        assertTrue(groups.all { it.first == null })
    }

    @Test fun newFacesJoinTheNamedPersonAndTwoFacesInOnePhotoAreTwoPeople() {
        val a = person()
        val known = mapOf(42L to (0 until 3).map { People.Item(it.toLong(), 10L + it, photoOf(a)) })
        // A new photo with a twin-like face of a, twice in the same photo: only one can be a.
        val loose = listOf(People.Item(100, 500, photoOf(a)), People.Item(101, 500, photoOf(a)))
        val groups = People.group(known, loose)
        val toA = groups.single { it.first == 42L }.second
        assertEquals(1, toA.size)
    }
}
