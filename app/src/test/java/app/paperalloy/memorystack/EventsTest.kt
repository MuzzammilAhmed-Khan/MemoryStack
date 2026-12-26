package app.paperalloy.memorystack

import app.paperalloy.memorystack.events.Event
import app.paperalloy.memorystack.events.EventKind
import app.paperalloy.memorystack.events.Events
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
    private fun photo(time: PhotoTime, outfits: List<FloatArray>, scene: FloatArray, labels: String, folder: String = "dcim/camera/", lat: Double? = null, lon: Double? = null, name: String = "p${nextId}.jpg", arrived: Long = time.millis ?: 0) =
        PhotoSignals(nextId++, folder, name, time, lat, lon, scene, Fingerprints.parseLabels(labels), outfits, arrived)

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
        // Home: a few photos on many different days.
        val home = (0 until 25).map { photo(PhotoTime(at("2025-01-01T10:00:00") + it * 86_400_000L * 3, TimeKind.EXACT), emptyList(), park, "Room:0.7", lat = 17.385, lon = 78.486) }
        // A trip: many more photos than home, mostly at one hotel, a day with no photos in the middle,
        // a different outfit every day, and some photos without a location.
        val trip = listOf(0, 1, 3, 4).flatMap { d ->
            (0 until 12).map { i ->
                val located = i % 3 != 0
                photo(
                    PhotoTime(at("2025-06-10T09:00:00") + d * 86_400_000L + i * 1_800_000L, TimeKind.EXACT),
                    listOf(listOf(red, navy, white, gold, red)[d]), park, "Sky:0.8",
                    lat = if (located) 21.4225 + (i % 2) * 0.001 else null, lon = if (located) 39.8262 else null,
                )
            }
        }
        // Back home the next day: not part of the trip.
        val after = (0 until 4).map { photo(PhotoTime(at("2025-06-15T18:00:00") + it * 600_000L, TimeKind.EXACT), listOf(red), park, "Room:0.7", lat = 17.385, lon = 78.486) }
        val events = Grouper().group(home + trip + after)
        val tripEvents = events.filter { e -> trip.any { it.id in e.photoIds } }
        assertEquals(1, tripEvents.size)
        assertEquals(EventKind.TRIP, tripEvents.single().kind)
        assertEquals(trip.map { it.id }.toSet(), tripEvents.single().photoIds.toSet())
        assertTrue(events.none { e -> e.kind == EventKind.TRIP && after.any { it.id in e.photoIds } })
    }

    @Test fun outingAcrossTownIsNotATrip() {
        val home = (0 until 25).map { photo(PhotoTime(at("2025-01-01T10:00:00") + it * 86_400_000L * 3, TimeKind.EXACT), emptyList(), park, "Room:0.7", lat = 17.385, lon = 78.486) }
        // Two evenings 10 km away, different clothes: two events.
        val outings = (0 until 2).flatMap { d -> (0 until 4).map { i -> photo(PhotoTime(at("2025-07-01T19:00:00") + d * 86_400_000L + i * 600_000L, TimeKind.EXACT), listOf(listOf(red, navy)[d]), hall, "Stage:0.8", lat = 17.44, lon = 78.40) } }
        val events = Grouper().group(home + outings)
        assertEquals(2, events.count { e -> outings.any { it.id in e.photoIds } })
    }

    @Test fun relativesTripSentInBatchesIsOneEvent() {
        val home = (0 until 25).map { photo(PhotoTime(at("2023-06-01T10:00:00") + it * 86_400_000L * 5, TimeKind.EXACT), emptyList(), park, "Room:0.7", lat = 17.385, lon = 78.486) }
        // Two relatives send their trip photos over Nearby Share: no location, a new outfit every day.
        val outfitsByDay = listOf(red, navy, white, gold, red, navy, white)
        fun sent(days: IntRange, arrivedAt: String) = days.flatMap { d ->
            (0 until 4).map { i -> photo(PhotoTime(at("2023-10-29T10:00:00") + d * 86_400_000L + i * 3_600_000L, TimeKind.EXACT), listOf(outfitsByDay[d]), hall, "Building:0.7", folder = "download/nearby share/", arrived = at(arrivedAt) + i * 1000L + d * 10_000L) }
        }
        val first = sent(0..4, "2023-11-06T20:00:00")
        val second = sent(3..6, "2023-11-08T09:00:00")
        // Meanwhile at home: our own selfies, located at home.
        val mine = (0 until 4).map { photo(PhotoTime(at("2023-10-31T21:00:00") + it * 300_000L, TimeKind.EXACT), listOf(gold), park, "Selfie:0.9", lat = 17.385, lon = 78.486) }
        val events = Grouper().group(home + first + second + mine)
        val trip = events.filter { e -> (first + second).any { it.id in e.photoIds } }
        assertEquals(1, trip.size)
        assertEquals((first + second).map { it.id }.toSet(), trip.single().photoIds.toSet())
        assertTrue(mine.none { it.id in trip.single().photoIds })
    }

    @Test fun quietDayInsideATransferDoesNotSplitTheTrip() {
        // One transfer, 18 days of photos, with a day and a bit (48 h) without any photo near the end.
        val days = (0 until 14) + (16 until 18)
        val sent = days.flatMap { d -> (0 until 5).map { i -> photo(PhotoTime(at("2023-10-18T19:50:00") + d * 86_400_000L + i * 600_000L, TimeKind.EXACT), listOf(listOf(red, navy, white, gold)[d % 4]), hall, "Building:0.7", folder = "download/nearby share/", arrived = at("2023-11-04T11:00:00") + d * 1000L + i) } }
        val events = Grouper().group(sent)
        assertEquals(1, events.size)
        assertEquals(sent.size, events.single().photoIds.size)
    }

    @Test fun copiesOfAPhotoCountOnce() {
        fun ph(id: Long, folder: String, name: String, look: Byte, time: Long? = null) = app.paperalloy.memorystack.data.Photo(
            id = id, uri = "u$id", name = name, folder = folder, mime = "image/jpeg", modified = 0, added = id,
            time = time, timeKind = if (time != null) "EXACT" else "RECEIVED", scene = ByteArray(52) { look },
        )
        val photos = listOf(
            ph(1, "mediasorter/x/", "IMG-20241013-WA0001.jpg", 1),
            ph(2, "pictures/whatsapp/", "IMG-20241013-WA0001.jpg", 1),
            ph(3, "download/quick share/", "20240501_101010 (1).jpg", 2, 5_000L),
            ph(4, "download/quick share/", "20240501_101010.jpg", 2, 5_000L),
            ph(5, "pictures/whatsapp/", "IMG-20241013-WA0002.jpg", 1), // same look, different photo name and no exact time: kept
        )
        val kept = Events.withoutCopies(photos).map { it.id }.toSet()
        assertEquals(setOf(2L, 3L, 5L), kept)
    }

    @Test fun sharedOnOneDayIsOneAlbum() {
        val z = java.time.ZoneOffset.UTC
        val d = at("2024-10-13T00:00:00")
        val events = listOf(
            Event(EventKind.SHARED, listOf(1, 2, 3), d, d),
            Event(EventKind.SHARED, listOf(4, 5, 6), d, d),
            Event(EventKind.SHARED, listOf(7, 8, 9), d + 86_400_000L, d + 86_400_000L),
            Event(EventKind.DATED, listOf(10, 11, 12), d, d + 3_600_000L),
        )
        val out = Events.sharedByDay(events, z)
        assertEquals(3, out.size)
        assertEquals(listOf(1L, 2, 3, 4, 5, 6), out.single { it.kind == EventKind.SHARED && it.start == d }.photoIds)
    }

    @Test fun ownCameraIsNeverATransfer() {
        // A busy week on the phone's own camera: separate days, even if the files were copied back at once.
        val days = (0 until 4).flatMap { d -> (0 until 5).map { i -> photo(PhotoTime(at("2024-02-01T10:00:00") + d * 86_400_000L + i * 600_000L, TimeKind.EXACT), listOf(listOf(red, navy, white, gold)[d]), park, "Sky:0.7", arrived = at("2024-03-01T10:00:00")) } }
        val events = Grouper().group(days)
        assertEquals(4, events.size)
    }

    @Test fun albumsFixedByHandStayAsTheyAre() {
        fun ph(id: Long, album: Long?, time: Long?, folder: String = "dcim/camera/") = app.paperalloy.memorystack.data.Photo(
            id = id, uri = "u$id", name = "IMG_$id.jpg", folder = folder, mime = "image/jpeg", modified = 0, added = id,
            time = time, timeKind = if (time != null) "EXACT" else "NONE", scene = ByteArray(52) { id.toByte() }, albumId = album,
        )
        val kept = Events.keptEvents(listOf(ph(1, 7, 3_000), ph(2, 7, 1_000), ph(3, 7, null), ph(4, 9, null)))
        assertEquals(2, kept.size)
        val (dated, a) = kept.single { it.second == 7L }
        assertEquals(EventKind.DATED, dated.kind)
        assertEquals(1_000L, dated.start)
        assertEquals(3_000L, dated.end)
        assertEquals(listOf(2L, 1L, 3L), dated.photoIds)
        assertEquals(7L, a)
        assertEquals(EventKind.UNDATED, kept.single { it.second == 9L }.first.kind)

        // Of two copies, the one in an album wins even from a folder of copies.
        fun copy(id: Long, album: Long?, folder: String) = ph(id, album, 5_000, folder).copy(name = "same.jpg", scene = ByteArray(52) { 3 })
        val left = Events.withoutCopies(listOf(copy(10, null, "dcim/camera/"), copy(11, 4, "download/"))).map { it.id }
        assertEquals(listOf(11L), left)
    }
}
