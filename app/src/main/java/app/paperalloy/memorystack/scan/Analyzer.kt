package app.paperalloy.memorystack.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import app.paperalloy.memorystack.data.Photo
import app.paperalloy.memorystack.events.Fingerprints
import app.paperalloy.memorystack.events.PhotoTimes
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.tasks.await
import kotlin.math.max

/**
 * Reads one photo with on-device ML Kit: when and where (EXIF, file name), faces, what's in it
 * (labels), the colours of the scene and of each person's clothes. Nothing leaves the phone.
 */
class Analyzer(private val ctx: Context) : AutoCloseable {

    private val faces = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setMinFaceSize(0.05f)
            .build(),
    )
    private val labeler = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.4f).build())

    suspend fun analyse(photo: Photo, withLocation: Boolean): Photo {
        val uri = Uri.parse(photo.uri)
        val exif = readExif(uri, withLocation)
        val time = PhotoTimes.of(exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: exif?.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED), photo.name)
        val latLon = exif?.latLong?.takeIf { it[0] != 0.0 || it[1] != 0.0 }

        val bmp = decode(uri)
        try {
            if (bmp.width < 200 || bmp.height < 200) return photo.copy(analysed = true, skipped = "too small")
            val input = InputImage.fromBitmap(bmp, 0)
            val found = faces.process(input).await()
                .filter { it.boundingBox.width() >= bmp.width * 0.04f }
                .sortedByDescending { it.boundingBox.width() }
            val outfits = found.take(MAX_PEOPLE).mapNotNull { outfit(bmp, it.boundingBox) }
            val labels = labeler.process(input).await().joinToString(",") { l ->
                l.text.replace(Regex("[,:]"), " ") + ":" + "%.2f".format(java.util.Locale.ROOT, l.confidence)
            }
            val all = IntArray(bmp.width * bmp.height)
            bmp.getPixels(all, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            return photo.copy(
                analysed = true,
                time = time.millis,
                timeKind = time.kind.name,
                lat = latLon?.get(0),
                lon = latLon?.get(1),
                faces = found.size,
                labels = labels,
                scene = Fingerprints.toBytes(Fingerprints.of(all)),
                outfits = Fingerprints.listToBytes(outfits),
                error = null,
            )
        } finally {
            bmp.recycle()
        }
    }

    /**
     * Clothes: the area below a face, about as wide as the shoulders and down to the chest.
     * Skipped when most of it is outside the picture (a close-up face).
     */
    private fun outfit(bmp: Bitmap, face: Rect): FloatArray? {
        val w = face.width()
        val h = face.height()
        val cx = face.centerX()
        val want = Rect(cx - (w * 1.2f).toInt(), face.bottom + (h * 0.15f).toInt(), cx + (w * 1.2f).toInt(), face.bottom + (h * 2.2f).toInt())
        val r = Rect(want)
        if (!r.intersect(0, 0, bmp.width, bmp.height)) return null
        if (r.width() * r.height() < want.width() * want.height() * 0.35f || r.width() < 8 || r.height() < 8) return null
        val px = IntArray(r.width() * r.height())
        bmp.getPixels(px, 0, r.width(), r.left, r.top, r.width(), r.height())
        return Fingerprints.of(px)
    }

    private fun readExif(uri: Uri, withLocation: Boolean): ExifInterface? {
        // GPS is only visible through the original file, which needs the media-location permission.
        val tries = if (withLocation) listOf({ MediaStore.setRequireOriginal(uri) }, { uri }) else listOf({ uri })
        for (t in tries) {
            val r = runCatching { ctx.contentResolver.openInputStream(t())?.use { ExifInterface(it) } }.getOrNull()
            if (r != null) return r
        }
        return null
    }

    /** Decoded with EXIF rotation applied, longest side 512 px: enough for faces and colours. */
    private fun decode(uri: Uri): Bitmap {
        val src = ImageDecoder.createSource(ctx.contentResolver, uri)
        return ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            if (longest > MAX_SIDE) {
                val scale = MAX_SIDE.toDouble() / longest
                decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
            }
        }
    }

    override fun close() {
        faces.close()
        labeler.close()
    }

    companion object {
        private const val MAX_SIDE = 512
        private const val MAX_PEOPLE = 4
    }
}
