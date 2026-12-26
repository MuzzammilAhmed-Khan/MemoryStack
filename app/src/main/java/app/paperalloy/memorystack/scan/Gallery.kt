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
        Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED, Manifest.permission.ACCESS_MEDIA_LOCATION)
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.ACCESS_MEDIA_LOCATION)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION)
    }

    fun hasPhotos(ctx: Context): Boolean = granted(ctx, if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE) ||
        (Build.VERSION.SDK_INT >= 34 && granted(ctx, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))

    fun hasLocation(ctx: Context): Boolean = granted(ctx, Manifest.permission.ACCESS_MEDIA_LOCATION)

    /** Full video access (below Android 13 the storage permission covers videos too). */
    fun hasVideos(ctx: Context): Boolean = Build.VERSION.SDK_INT < 33 || granted(ctx, Manifest.permission.READ_MEDIA_VIDEO)

    /** Asking for videos alone, for people who allowed photos before videos were read. */
    val requestVideos: Array<String> = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_VIDEO) else emptyArray()

    private fun granted(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    /** Every image and video the permissions let us see (ids are shared across both). */
    fun list(ctx: Context): List<Photo> {
        val out = ArrayList<Photo>()
        read(ctx, MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), video = false, out)
        if (hasVideos(ctx) || Build.VERSION.SDK_INT >= 34) {
            runCatching { read(ctx, MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), video = true, out) }
        }
        return out
    }

    private fun read(ctx: Context, collection: android.net.Uri, video: Boolean, out: MutableList<Photo>) {
        val cols = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.DURATION,
        )
        ctx.contentResolver.query(collection, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = c.getString(1).orEmpty()
                val folder = c.getString(2).orEmpty().lowercase()
                val mime = c.getString(3).orEmpty()
                val w = c.getInt(5)
                val h = c.getInt(6)
                val ms = if (video) c.getLong(8) else null
                out += Photo(
                    id = id,
                    uri = ContentUris.withAppendedId(collection, id).toString(),
                    name = name,
                    folder = folder,
                    mime = mime,
                    modified = c.getLong(4) * 1000,
                    added = c.getLong(7) * 1000,
                    skipped = skipReason(folder, name, mime, w, h) ?: ms?.let { videoSkip(folder, it) },
                    // Skipped photos need no analysing.
                    analysed = false,
                    duration = ms,
                ).let { if (it.skipped != null) it.copy(analysed = true) else it }
            }
        }
    }

    /** Videos that aren't moments: GIFs sent as videos, clips under a second. */
    fun videoSkip(folder: String, ms: Long): String? = when {
        "animated gif" in folder.lowercase() -> "animation or drawing"
        ms in 0 until 1000 -> "too short"
        else -> null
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
