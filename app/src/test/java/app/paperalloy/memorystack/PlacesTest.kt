package app.paperalloy.memorystack

import app.paperalloy.memorystack.events.Places
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class PlacesTest {
    private val places = Places.read(gz(
        """
        # test
        C	2
        IN	India
        AE	United Arab Emirates
        A	2
        IN.40	Telangana
        AE.03	Dubai
        P	4
        17.3850	78.4867	Hyderabad	IN	40	6809970
        17.4399	78.4983	Secunderabad	IN	40	217910
        17.5600	78.2000	Small Village	IN	40	2000
        25.0657	55.1713	Dubai	AE	03	3790000
        """.trimIndent() + "\n",
    ))

    private fun gz(s: String): ByteArrayInputStream {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(s.toByteArray()) }
        return ByteArrayInputStream(out.toByteArray())
    }

    @Test fun suburbsTakeTheBigCitysName() {
        // Right next to Secunderabad, but well inside Hyderabad's reach.
        assertEquals("Hyderabad", places.at(17.44, 78.50)!!.town)
        assertEquals("Telangana", places.at(17.44, 78.50)!!.state)
        // Out of the city's reach: the nearest small place.
        assertEquals("Small Village", places.at(17.57, 78.19)!!.town)
        // Far from everything.
        assertNull(places.at(10.0, 70.0))
    }

    @Test fun labelsListMainTownsAndCountryAbroad() {
        val hyd = places.at(17.38, 78.48)!!
        val vil = places.at(17.57, 78.19)!!
        val dxb = places.at(25.07, 55.17)!!
        assertEquals("Hyderabad", Places.label(List(9) { hyd } + vil, "IN"))
        assertEquals("Hyderabad, Small Village", Places.label(List(6) { hyd } + List(4) { vil }, "IN"))
        assertEquals("Dubai, United Arab Emirates", Places.label(List(3) { dxb }, "IN"))
        assertEquals("", Places.label(emptyList(), "IN"))
    }
}
