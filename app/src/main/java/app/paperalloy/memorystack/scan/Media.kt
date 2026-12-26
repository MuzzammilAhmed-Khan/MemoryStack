package app.paperalloy.memorystack.scan

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.max

/**
 * Videos, read like photos: one frame from the middle stands for the whole video (faces, scene,
 * clothes), and the date and place come from the video's own metadata.
 */
object Media {

    fun isVideo(uri: String) = "/video/" in uri

    /** The middle frame, longest side at most [maxSide]. Always the same frame, so face boxes line up. */
    fun frame(ctx: Context, uri: Uri, maxSide: Int): Bitmap = MediaMetadataRetriever().use { r ->
        r.setDataSource(ctx, uri)
        val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        val f = r.getScaledFrameAtTime(ms * 500L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxSide, maxSide)
            ?: r.getFrameAtTime(0)
            ?: error("no frame")
        if (f.config == Bitmap.Config.ARGB_8888 && max(f.width, f.height) <= maxSide) f
        else {
            val s = minOf(1.0, maxSide.toDouble() / max(f.width, f.height))
            Bitmap.createScaledBitmap(f, (f.width * s).toInt().coerceAtLeast(1), (f.height * s).toInt().coerceAtLeast(1), true)
                .copy(Bitmap.Config.ARGB_8888, false).also { f.recycle() }
        }
    }

    data class VideoInfo(val time: Long?, val lat: Double?, val lon: Double?)

    /** When and where a video was taken, from its metadata (location needs the media-location permission). */
    fun info(ctx: Context, uri: Uri, withLocation: Boolean): VideoInfo {
        val tries = if (withLocation) listOf({ MediaStore.setRequireOriginal(uri) }, { uri }) else listOf({ uri })
        for (t in tries) {
            val got = runCatching {
                MediaMetadataRetriever().use { r ->
                    r.setDataSource(ctx, t())
                    val (la, lo) = location(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION))
                    VideoInfo(date(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)), la, lo)
                }
            }.getOrNull()
            if (got != null) return got
        }
        return VideoInfo(null, null, null)
    }

    private val DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

    /** "20240501T101010.000Z" (UTC). Cameras with no clock write 1904 or 1970: no date then. */
    fun date(s: String?): Long? {
        if (s == null || s.length < 15) return null
        val t = runCatching { LocalDateTime.parse(s.substring(0, 15), DATE).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull() ?: return null
        return t.takeIf { it > YEAR_2000 }
    }

    private val ISO6709 = Regex("([+-][0-9]+(?:\\.[0-9]+)?)([+-][0-9]+(?:\\.[0-9]+)?)")

    /** "+17.3850+078.4867/" → 17.385, 78.4867. */
    fun location(s: String?): Pair<Double?, Double?> {
        val m = s?.let { ISO6709.find(it) } ?: return null to null
        val la = m.groupValues[1].toDoubleOrNull()
        val lo = m.groupValues[2].toDoubleOrNull()
        if (la == null || lo == null || (la == 0.0 && lo == 0.0) || la !in -90.0..90.0 || lo !in -180.0..180.0) return null to null
        return la to lo
    }

    private const val YEAR_2000 = 946_684_800_000L

    /** "0:42", "12:05", "1:02:03". */
    fun length(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}
