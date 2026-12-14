package app.paperalloy.memorystack.scan

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import app.paperalloy.memorystack.data.Photo

object Gallery {

    /** Full photo access, plus where photos were taken. */
    val request: Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED, Manifest.permission.ACCESS_MEDIA_LOCATION)
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.ACCESS_MEDIA_LOCATION)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION)
    }

    fun hasPhotos(ctx: Context): Boolean = granted(ctx, if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE) ||
        (Build.VERSION.SDK_INT >= 34 && granted(ctx, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))

    fun hasLocation(ctx: Context): Boolean = granted(ctx, Manifest.permission.ACCESS_MEDIA_LOCATION)

    private fun granted(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    /** Every image the permission lets us see. */
    fun list(ctx: Context): List<Photo> {
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val cols = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.DATE_ADDED,
        )
        val out = ArrayList<Photo>()
        ctx.contentResolver.query(collection, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = c.getString(1).orEmpty()
                val folder = c.getString(2).orEmpty().lowercase()
                val mime = c.getString(3).orEmpty()
                val w = c.getInt(5)
                val h = c.getInt(6)
                out += Photo(
                    id = id,
                    uri = ContentUris.withAppendedId(collection, id).toString(),
                    name = name,
                    folder = folder,
                    mime = mime,
                    modified = c.getLong(4) * 1000,
                    added = c.getLong(7) * 1000,
                    skipped = skipReason(folder, name, mime, w, h),
                    // Skipped photos need no analysing.
                    analysed = false,
                ).let { if (it.skipped != null) it.copy(analysed = true) else it }
            }
        }
        return out
    }

    /** Not photos of life: screenshots, saved posts, stickers, icons. */
    fun skipReason(folder: String, name: String, mime: String, w: Int, h: Int): String? {
        val f = folder.lowercase()
        val n = name.lowercase()
        return when {
            mime == "image/gif" || mime == "image/svg+xml" -> "animation or drawing"
            "screenshot" in f || n.startsWith("screenshot") || "screen record" in f -> "screenshot"
            SOCIAL.any { it in f } -> "saved from social media"
            "sticker" in f || "meme" in f -> "sticker or meme"
            w in 1 until MIN_SIDE || h in 1 until MIN_SIDE -> "too small"
            else -> null
        }
    }

    private const val MIN_SIDE = 480
    private val SOCIAL = listOf("instagram", "instander", "reddit", "pinterest", "twitter", "snapchat", "sharechat", "facebook", "threads")
}
