package app.paperalloy.memorystack

import app.paperalloy.memorystack.events.EventKind
import app.paperalloy.memorystack.events.Fingerprints
import app.paperalloy.memorystack.events.Grouper
import app.paperalloy.memorystack.events.PhotoSignals
import app.paperalloy.memorystack.events.PhotoTime
import app.paperalloy.memorystack.events.PhotoTimes
import app.paperalloy.memorystack.events.TimeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class EventsTest {
    private val utc = ZoneOffset.UTC
    private fun at(s: String) = LocalDateTime.parse(s).toInstant(utc).toEpochMilli()

    @Test fun datesFromNamesAndExif() {
        assertEquals(PhotoTime(at("2025-03-14T18:22:05"), TimeKind.EXACT), PhotoTimes.fromName("IMG_20250314_182205.jpg", utc))
        assertEquals(PhotoTime(at("2025-03-14T18:22:05"), TimeKind.EXACT), PhotoTimes.fromName("PXL_20250314_182205123.jpg", utc))
        assertEquals(PhotoTime(at("2025-03-14T18:22:05"), TimeKind.EXACT), PhotoTimes.fromName("20250314_182205.jpg", utc))
        assertEquals(TimeKind.RECEIVED, PhotoTimes.fromName("IMG-20250314-WA0012.jpg", utc).kind)
        assertEquals(TimeKind.DAY, PhotoTimes.fromName("photo 2025-03-14.jpg", utc).kind)
        assertEquals(TimeKind.NONE, PhotoTimes.fromName("DSC01234.jpg", utc).kind)
        assertEquals(TimeKind.NONE, PhotoTimes.fromName("1710400000123.jpg", utc).kind)
        assertEquals(PhotoTime(at("2024-12-01T09:30:00"), TimeKind.EXACT), PhotoTimes.of("2024:12:01 09:30:00", "IMG-20250314-WA0012.jpg", utc))
        assertEquals(TimeKind.RECEIVED, PhotoTimes.of("0000:00:00 00:00:00", "IMG-20250314-WA0012.jpg", utc).kind)
        assertNull(PhotoTimes.fromExif(null, utc).millis)
    }

    @Test fun fingerprintsRoundTrip() {
        val red = Fingerprints.of(IntArray(100) { 0xD01010 })
        val alsoRed = Fingerprints.fromBytes(Fingerprints.toBytes(red))
        val blue = Fingerprints.of(IntArray(100) { 0x1020D0 })
        assertTrue(Fingerprints.similarity(red, alsoRed) > 0.99f)
        assertTrue(Fingerprints.similarity(red, blue) < 0.01f)
    }

    private val red = Fingerprints.of(IntArray(100) { 0xC01818 })
    private val gold = Fingerprints.of(IntArray(100) { 0xD4A020 })
    private val white = Fingerprints.of(IntArray(100) { 0xF0F0F0 })
    private val navy = Fingerprints.of(IntArray(100) { 0x14204A })
    private val hall = Fingerprints.of(IntArray(100) { i -> if (i % 2 == 0) 0xE0C080 else 0x602010 })
    private val park = Fingerprints.of(IntArray(100) { i -> if (i % 2 == 0) 0x30A030 else 0x80C0F0 })

    private var nextId = 1L
    private fun photo(time: PhotoTime, outfits: List<FloatArray>, scene: FloatArray, labels: String, folder: String = "dcim/camera/", lat: Double? = null, lon: Double? = null, name: String = "p${nextId}.jpg") =
        PhotoSignals(nextId++, folder, name, time, lat, lon, scene, Fingerprints.parseLabels(labels), outfits)

    @Test fun weddingDaysSplitByOutfitsAndForwardedPhotosJoin() {
        val mehndi = (0 until 6).map { photo(PhotoTime(at("2025-03-13T19:00:00") + it * 600_000L, TimeKind.EXACT), listOf(gold, gold), hall, "Stage:0.8,Crowd:0.6") }
        val nikah = (0 until 6).map { photo(PhotoTime(at("2025-03-14T19:00:00") + it * 600_000L, TimeKind.EXACT), listOf(white, red), hall, "Stage:0.8,Crowd:0.6") }
        // Same people a day later in the same clothes: the day goes on.
        val brunch = (0 until 4).map { photo(PhotoTime(at("2025-03-15T11:00:00") + it * 600_000L, TimeKind.EXACT), listOf(white, red), park, "Plant:0.8,Sky:0.7") }
        // Forwarded on WhatsApp three days later, no EXIF: nikah clothes and hall.
        val forwarded = (0 until 3).map { photo(PhotoTime(at("2025-03-17T12:00:00"), TimeKind.RECEIVED), listOf(white, red), hall, "Stage:0.8,Crowd:0.6", folder = "whatsapp/media/") }
        // An unrelated batch on WhatsApp: a navy-suit office party nobody photographed themselves.
        val party = (0 until 4).map { photo(PhotoTime(at("2025-03-17T12:00:00"), TimeKind.RECEIVED), listOf(navy, navy), park, "Suit:0.8,Table:0.6", folder = "whatsapp/media/") }

        val events = Grouper().group(mehndi + nikah + brunch + forwarded + party)
        fun eventOf(p: PhotoSignals) = events.single { p.id in it.photoIds }

        assertEquals(mehndi.map { it.id }.toSet(), eventOf(mehndi[0]).photoIds.toSet())
        val nikahEvent = eventOf(nikah[0])
        assertTrue(brunch.all { it.id in nikahEvent.photoIds })
        assertTrue(forwarded.all { it.id in nikahEvent.photoIds })
        assertEquals(EventKind.DATED, nikahEvent.kind)
        val shared = eventOf(party[0])
        assertEquals(EventKind.SHARED, shared.kind)
        assertEquals(party.map { it.id }.toSet(), shared.photoIds.toSet())
    }

    @Test fun tripStaysOneEventAwayFromHome() {
        val home = (0 until 25).map { photo(PhotoTime(at("2025-01-01T10:00:00") + it * 86_400_000L * 3, TimeKind.EXACT), emptyList(), park, "Room:0.7", lat = 17.385, lon = 78.486) }
        val trip = (0 until 3).flatMap { d ->
            (0 until 4).map { i -> photo(PhotoTime(at("2025-06-10T09:00:00") + d * 86_400_000L + i * 1_800_000L, TimeKind.EXACT), listOf(listOf(red, navy, white)[d]), park, "Sky:0.8", lat = 15.49 + d * 0.05, lon = 73.82) }
        }
        val events = Grouper().group(home + trip)
        val tripEvents = events.filter { e -> trip.any { it.id in e.photoIds } }
        assertEquals(1, tripEvents.size)
        assertEquals(trip.size, tripEvents.single().photoIds.size)
    }
}
