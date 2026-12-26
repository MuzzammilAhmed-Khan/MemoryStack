package app.paperalloy.memorystack.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.paperalloy.memorystack.scan.Media
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A photo, or a video's thumbnail, cropped to fill [modifier]. */
@Composable
fun MediaThumb(uri: String, modifier: Modifier, px: Int = 384) {
    if (!Media.isVideo(uri)) {
        AsyncImage(model = uri, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
        return
    }
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.loadThumbnail(Uri.parse(uri), Size(px, px), null) }.getOrNull() }
    }
    val b = bmp
    if (b != null) Image(b.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop)
    else Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
}

/** "▶ 0:42" in a corner of a video's tile. */
@Composable
fun VideoBadge(ms: Long?, modifier: Modifier = Modifier) {
    Box(modifier.padding(4.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
        Text("▶ " + (ms?.let(Media::length) ?: ""), color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
    }
}

/** Plays a video in the phone's own player. */
fun play(ctx: android.content.Context, uri: String) {
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { ctx.startActivity(i) }
}
