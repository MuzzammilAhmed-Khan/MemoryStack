package app.paperalloy.memorystack.events

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** How much a photo's time can be trusted. */
enum class TimeKind {
    /** No date at all. */
    NONE,
    /** Taken at this moment (camera EXIF, or a camera file name with a time). */
    EXACT,
    /** Taken on this day, time unknown. */
    DAY,
    /** Received on this day (WhatsApp): taken on it or some days before. */
    RECEIVED,
}

data class PhotoTime(val millis: Long?, val kind: TimeKind) {
    companion object {
        val NONE = PhotoTime(null, TimeKind.NONE)
    }
}

/**
 * When a photo was taken. File dates can't be trusted (copies reset them), so only the photo's own
 * EXIF and the date cameras and WhatsApp write into file names count.
 */
object PhotoTimes {

    private val EXIF = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")

    // 20250314, 2025-03-14, 2025_03_14, optionally followed by a time 123456 / 12-34-56 / 12.34.56.
    private val NAME = Regex(
        "(?<![0-9])((?:19|20)[0-9]{2})[-_]?(0[1-9]|1[0-2])[-_]?(0[1-9]|[12][0-9]|3[01])" +
            "(?:[-_ ]?([01][0-9]|2[0-3])[-_.]?([0-5][0-9])[-_.]?([0-5][0-9])[0-9]{0,3})?(?![0-9])",
    )
    private val WHATSAPP = Regex("-WA[0-9]{3,}", RegexOption.IGNORE_CASE)

    fun fromExif(dateTimeOriginal: String?, zone: ZoneId = ZoneId.systemDefault()): PhotoTime {
        val s = dateTimeOriginal?.trim()?.takeIf { it.length >= 19 } ?: return PhotoTime.NONE
        val t = runCatching { LocalDateTime.parse(s.substring(0, 19), EXIF) }.getOrNull() ?: return PhotoTime.NONE
        if (t.year < 1990) return PhotoTime.NONE // unset camera clocks write 0000:00:00 or 1970
        return PhotoTime(t.atZone(zone).toInstant().toEpochMilli(), TimeKind.EXACT)
    }

    fun fromName(name: String, zone: ZoneId = ZoneId.systemDefault()): PhotoTime {
        val m = NAME.find(name) ?: return PhotoTime.NONE
        val (y, mo, d) = m.destructured
        val day = runCatching { LocalDate.of(y.toInt(), mo.toInt(), d.toInt()) }.getOrNull() ?: return PhotoTime.NONE
        if (WHATSAPP.containsMatchIn(name)) {
            return PhotoTime(day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), TimeKind.RECEIVED)
        }
        val h = m.groupValues[4]
        if (h.isEmpty()) return PhotoTime(day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), TimeKind.DAY)
        val t = day.atTime(h.toInt(), m.groupValues[5].toInt(), m.groupValues[6].toInt())
        return PhotoTime(t.atZone(zone).toInstant().toEpochMilli(), TimeKind.EXACT)
    }

    /** EXIF first, then the file name. */
    fun of(exifDate: String?, name: String, zone: ZoneId = ZoneId.systemDefault()): PhotoTime =
        fromExif(exifDate, zone).takeIf { it.kind != TimeKind.NONE } ?: fromName(name, zone)
}
