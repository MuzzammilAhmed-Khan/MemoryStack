package app.paperalloy.memorystack

import app.paperalloy.memorystack.scan.Gallery
import app.paperalloy.memorystack.scan.Media
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaTest {
    @Test fun videoDatesAndPlaces() {
        assertEquals(1714558210000L, Media.date("20240501T101010.000Z"))
        assertNull(Media.date("19040101T000000.000Z")) // no clock
        assertNull(Media.date(null))
        assertEquals(17.385 to 78.4867, Media.location("+17.3850+078.4867/"))
        assertEquals(-33.8688 to 151.2093, Media.location("-33.8688+151.2093+012.000/"))
        assertEquals(null to null, Media.location("+00.0000+000.0000/"))
        assertEquals(null to null, Media.location(null))
    }

    @Test fun lengthsAndSkips() {
        assertEquals("0:42", Media.length(42_400))
        assertEquals("12:05", Media.length(725_000))
        assertEquals("1:02:03", Media.length(3_723_000))
        assertEquals("too short", Gallery.videoSkip("dcim/camera/", 400))
        assertEquals("animation or drawing", Gallery.videoSkip("android/media/com.whatsapp/whatsapp/media/whatsapp animated gifs/", 3000))
        assertNull(Gallery.videoSkip("dcim/camera/", 30_000))
        assertEquals(true, Media.isVideo("content://media/external/video/media/12"))
        assertEquals(false, Media.isVideo("content://media/external/images/media/12"))
    }
}
