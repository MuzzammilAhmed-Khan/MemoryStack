package app.paperalloy.memorystack.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import app.paperalloy.memorystack.data.PeopleDao
import app.paperalloy.memorystack.events.Fingerprints
import kotlin.math.max

/** What someone is wearing: the colours just below their face. */
object Outfits {

    /**
     * Clothes: the area below a face, about as wide as the shoulders and down to the chest.
     * Null when most of it is outside the picture (a close-up face).
     */
    fun of(bmp: Bitmap, face: Rect): FloatArray? {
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

    /** Stored form: the fingerprint, or empty when no clothes show. */
    fun bytes(f: FloatArray?): ByteArray = f?.let(Fingerprints::toBytes) ?: ByteArray(0)

    fun fromBytes(b: ByteArray?): FloatArray? = b?.takeIf { it.size == Fingerprints.BINS }?.let { Fingerprints.fromBytes(it) }

    /**
     * Reads clothes for faces that don't have them yet (faces printed before 0.4.3), a photo at a
     * time, until [until] (a clock time). Returns false when it ran out of time.
     */
    suspend fun fillIn(ctx: Context, dao: PeopleDao, until: Long): Boolean {
        while (true) {
            val batch = dao.undressed(200)
            if (batch.isEmpty()) return true
            for ((_, faces) in batch.groupBy { it.photoId }) {
                val u = faces.first().uri
                val bmp = runCatching { if (Media.isVideo(u)) Media.frame(ctx, Uri.parse(u), 512) else decode(ctx, Uri.parse(u)) }.getOrNull()
                for (f in faces) {
                    val fp = bmp?.let { b ->
                        Outfits.of(b, Rect((f.left * b.width).toInt(), (f.top * b.height).toInt(), (f.right * b.width).toInt(), (f.bottom * b.height).toInt()))
                    }
                    dao.setOutfit(f.id, bytes(fp))
                }
                bmp?.recycle()
                if (System.currentTimeMillis() > until) return false
            }
        }
    }

    private fun decode(ctx: Context, uri: Uri): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            if (longest > 512) {
                val s = 512.0 / longest
                d.setTargetSize((info.size.width * s).toInt().coerceAtLeast(1), (info.size.height * s).toInt().coerceAtLeast(1))
            }
        }
}
