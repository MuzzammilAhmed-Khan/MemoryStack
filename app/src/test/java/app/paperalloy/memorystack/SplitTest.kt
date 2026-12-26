package app.paperalloy.memorystack

import app.paperalloy.memorystack.events.Fingerprints
import app.paperalloy.memorystack.faces.People
import app.paperalloy.memorystack.faces.Prints
import app.paperalloy.memorystack.faces.Split
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SplitTest {
    private val hour = 3_600_000L
    private val rnd = Random(7)

    /** Look-alikes: a shared family face plus a small personal part. */
    private val family = FloatArray(64) { rnd.nextFloat() - 0.5f }
    private fun own() = FloatArray(64) { rnd.nextFloat() - 0.5f }
    private fun face(personal: FloatArray, noise: Float = 0.25f) =
        Prints.normalise(FloatArray(64) { family[it] * 3f + personal[it] * 1.2f + (rnd.nextFloat() - 0.5f) * noise * 3f })

    private fun outfit(bin: Int) = Fingerprints.normalise(FloatArray(Fingerprints.BINS) { if (it == bin) 0.8f else 0.2f / (Fingerprints.BINS - 1) })

    @Test fun namesAreSplitOnCommasAndAnd() {
        assertEquals(listOf("Ali", "Sara", "Zoya"), Split.names("Ali, Sara and Zoya"))
        assertEquals(listOf("Ali", "sara"), Split.names("Ali & sara /ALI"))
        assertTrue(Split.isMixed("A, B"))
        assertTrue(!Split.isMixed("Muhammad Ali"))
    }

    @Test fun sameClothesSameDayIsOnePieceButNotAcrossPhotosOrDays() {
        val a = own()
        val fs = listOf(
            Split.F(1, 10, 0, face(a), outfit(3)),
            Split.F(2, 11, hour, face(a), outfit(3)),
            Split.F(3, 12, 2 * hour, face(a), outfit(20)), // other clothes
            Split.F(4, 11, hour, face(a), outfit(3)), // same photo as 2
            Split.F(5, 13, 30 * hour, face(a), outfit(3)), // next day
            Split.F(6, 14, null, face(a), outfit(3)), // no date
        )
        val pieces = Split.pieces(fs).map { it.ids.toSet() }
        assertTrue(setOf(1L, 2L) in pieces)
        assertTrue(pieces.none { 2L in it && 4L in it })
        assertTrue(pieces.none { 3L in it && it.size > 1 })
        assertTrue(pieces.none { 5L in it && 1L in it })
        assertTrue(setOf(6L) in pieces)
    }

    @Test fun aFewExamplesSortLookAlikes() {
        val a = own(); val b = own()
        val fa = (0 until 40).map { Split.F(it.toLong(), it.toLong(), null, face(a), null) }
        val fb = (0 until 40).map { Split.F(100L + it, 100L + it, null, face(b), null) }
        val group = fa + fb
        // The family face makes everyone look alike to the plain comparison.
        val raw = Prints.dot(Prints.normalise(FloatArray(64) { i -> fa.sumOf { it.print[i].toDouble() }.toFloat() }), Prints.normalise(FloatArray(64) { i -> fb.sumOf { it.print[i].toDouble() }.toFloat() }))
        assertTrue("look-alikes $raw", raw > 0.8f)
        val labels = (fa.take(3).map { it.id to 0 } + fb.take(3).map { it.id to 1 }).toMap()
        val m = Split.Model(group, labels, 2)
        assertTrue(m.canSort)
        val rest = (fa.drop(3).map { it to 0 } + fb.drop(3).map { it to 1 })
        val sorted = rest.mapNotNull { (f, k) -> m.sure(Split.Piece(listOf(f)))?.let { it to k } }
        val right = sorted.count { it.first == it.second }
        assertTrue("sorted ${sorted.size}", sorted.size >= rest.size * 0.7)
        assertTrue("right $right of ${sorted.size}", right >= sorted.size * 0.95)
    }

    @Test fun noGuessUntilTwoNamesHaveFaces() {
        val a = own()
        val fs = (0 until 5).map { Split.F(it.toLong(), it.toLong(), null, face(a), null) }
        val m = Split.Model(fs, mapOf(0L to 0), 2)
        assertNull(m.guess(Split.Piece(listOf(fs[1]))))
        assertTrue(!m.canSort)
    }

    @Test fun aNewFaceBetweenTwoLookAlikesGoesToTheirNotSurePile() {
        val a = own(); val b = own()
        val known = mapOf(
            1L to (0 until 5).map { People.Item(it.toLong(), it.toLong(), face(a, 0f)) },
            2L to (0 until 5).map { People.Item(10L + it, 10L + it, face(b, 0f)) },
            3L to (0 until 5).map { People.Item(20L + it, 20L + it, Prints.normalise(FloatArray(64) { i -> (face(a, 0f)[i] + face(b, 0f)[i]) })) },
        )
        val mid = People.Item(99, 99, Prints.normalise(FloatArray(64) { i -> face(a, 0f)[i] + face(b, 0f)[i] }))
        val out = People.group(known, listOf(mid), mixed = setOf(3L))
        assertEquals(listOf(3L to listOf(99L)), out.map { it.first to it.second.map { i -> i.id } })
        // Without a pile, it waits rather than being guessed.
        val noPile = People.group(known - 3L, listOf(mid))
        assertTrue(noPile.none { it.first != null })
    }

    @Test fun sortingNeverPutsSomeoneTwiceInOnePhoto() {
        val a = own(); val b = own()
        val fa = (0 until 10).map { Split.F(it.toLong(), it.toLong(), null, face(a), null) }
        // Two faces of a in photo 500 (a mirror, a poster): only one of them may go to a.
        val extra = listOf(Split.F(50, 500, null, face(a), null), Split.F(51, 500, null, face(a), null))
        val fb = (0 until 10).map { Split.F(100L + it, 100L + it, null, face(b), null) }
        val labels = (fa.take(4).map { it.id to 0 } + fb.take(4).map { it.id to 1 }).toMap()
        val m = Split.Model(fa + fb + extra, labels, 2)
        val sorted = m.sortAll(extra.map { Split.Piece(listOf(it)) })
        assertTrue(sorted.count { it.second == 0 } <= 1)
        // A piece from a photo a is already in is never guessed as a.
        val inPhoto = Split.Piece(listOf(Split.F(60, fa[0].photoId, null, face(a), null)))
        assertTrue(m.guess(inPhoto)?.first != 0)
    }
}
