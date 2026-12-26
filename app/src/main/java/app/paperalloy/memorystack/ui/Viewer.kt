package app.paperalloy.memorystack.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.material3.Button
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import app.paperalloy.memorystack.scan.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min

/** One photo to show full size; [left]..[bottom] mark a face on it (fractions of the photo). */
data class Shot(
    val uri: String,
    val caption: String? = null,
    val left: Float? = null,
    val top: Float? = null,
    val right: Float? = null,
    val bottom: Float? = null,
)

/** Photos full screen: swipe between them, pinch or double-tap to zoom, back to close. */
@Composable
fun PhotoViewer(shots: List<Shot>, start: Int, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    if (shots.isEmpty()) { onClose(); return }
    val pager = rememberPagerState(initialPage = start.coerceIn(0, shots.lastIndex)) { shots.size }
    var chrome by remember { mutableStateOf(true) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val ctx = LocalContext.current
        HorizontalPager(pager, Modifier.fillMaxSize(), key = { it }) { i ->
            Box(Modifier.fillMaxSize()) {
                Zoomable(shots[i], onTap = { chrome = !chrome })
                if (Media.isVideo(shots[i].uri)) {
                    Button(onClick = { play(ctx, shots[i].uri) }, modifier = Modifier.align(Alignment.Center)) { Text("▶  Play video") }
                }
            }
        }
        if (chrome) {
            Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.5f)).statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onClose) { Text("Close", color = Color.White) }
                    Text("${pager.currentPage + 1} of ${shots.size}", color = Color.White, style = MaterialTheme.typography.bodyMedium)
                }
                shots[pager.currentPage].caption?.let {
                    Text(it, color = Color.White, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 12.dp, bottom = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun Zoomable(shot: Shot, onTap: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var image by remember { mutableStateOf(Size.Unspecified) }
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f },
                )
            }
            .pointerInput(Unit) {
                // Two fingers zoom; one finger pans only when zoomed in, else the pager gets the swipe.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val ev = awaitPointerEvent()
                        if (ev.changes.size > 1 || scale > 1f) {
                            scale = (scale * ev.calculateZoom()).coerceIn(1f, 6f)
                            offset = if (scale <= 1f) Offset.Zero else offset + ev.calculatePan() * scale
                            ev.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (ev.changes.any { it.pressed })
                }
            }
            .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
    ) {
        if (Media.isVideo(shot.uri)) {
            // The middle frame: the one faces were found on.
            val ctx = LocalContext.current
            val frame by produceState<android.graphics.Bitmap?>(null, shot.uri) {
                value = withContext(Dispatchers.IO) { runCatching { Media.frame(ctx, Uri.parse(shot.uri), 1280) }.getOrNull() }
            }
            frame?.let { b ->
                androidx.compose.runtime.LaunchedEffect(b) { image = Size(b.width.toFloat(), b.height.toFloat()) }
                Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            }
        } else {
            AsyncImage(
                model = shot.uri,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
                onSuccess = { image = it.painter.intrinsicSize },
            )
        }
        val l = shot.left; val t = shot.top; val r = shot.right; val b = shot.bottom
        if (l != null && t != null && r != null && b != null && image != Size.Unspecified && image.width > 0 && image.height > 0) {
            val stroke = with(LocalDensity.current) { 3.dp.toPx() }
            Canvas(Modifier.fillMaxSize()) {
                // Where the photo sits inside the screen when fitted.
                val k = min(size.width / image.width, size.height / image.height)
                val w = image.width * k
                val h = image.height * k
                val x0 = (size.width - w) / 2
                val y0 = (size.height - h) / 2
                val pad = 0.15f * (r - l)
                drawRect(
                    Color(0xFF4FC3F7),
                    topLeft = Offset(x0 + (l - pad).coerceAtLeast(0f) * w, y0 + (t - pad).coerceAtLeast(0f) * h),
                    size = Size(((r - l) + 2 * pad) * w, ((b - t) + 2 * pad) * h),
                    style = Stroke(stroke / scale),
                )
            }
        }
    }
}
