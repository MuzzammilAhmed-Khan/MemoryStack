package app.paperalloy.memorystack.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.paperalloy.memorystack.MemoryStackApp
import app.paperalloy.memorystack.data.PersonCard
import app.paperalloy.memorystack.work.AnalyseWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

@Composable
fun PeopleRow(people: List<PersonCard>, onOpen: (Long) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("People", style = MaterialTheme.typography.titleMedium)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(people, key = { it.id }) { p ->
                Column(Modifier.width(76.dp).clickable { onOpen(p.id) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    FaceThumb(p.uri, p.left, p.top, p.right, p.bottom, 68.dp)
                    Text(p.name ?: "Name?", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${p.size} photos", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonScreen(person: PersonCard, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val db = (ctx.applicationContext as MemoryStackApp).db
    val faces by remember(person.id) { db.people().facesOf(person.id) }.collectAsState(initial = emptyList())
    var name by remember(person.id) { mutableStateOf(person.name.orEmpty()) }
    val scope = rememberCoroutineScope()
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(person.name ?: "Who is this?") },
            navigationIcon = { OutlinedButton(onClick = onBack, modifier = Modifier.padding(start = 8.dp)) { Text("Back") } },
        )
    }) { pad ->
        LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(8.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.weight(1f))
                    Button(onClick = {
                        scope.launch {
                            db.people().rename(person.id, name.trim().ifEmpty { null })
                            // Album cards list the names, so rebuild them.
                            AnalyseWorker.regroupOnly(ctx)
                        }
                    }) { Text("Save") }
                }
            }
            items(faces, key = { it.id }) { f ->
                Box(Modifier.padding(4.dp)) { FaceThumb(f.uri, f.left, f.top, f.right, f.bottom, 88.dp) }
            }
        }
    }
}

/** A face cut out of its photo, decoded just big enough for the circle. */
@Composable
fun FaceThumb(uri: String?, left: Float?, top: Float?, right: Float?, bottom: Float?, size: Dp) {
    val ctx = LocalContext.current
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { size.roundToPx() }
    val bmp by produceState<Bitmap?>(null, uri, left, top) {
        if (uri == null || left == null || top == null || right == null || bottom == null) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, Uri.parse(uri))) { d, info, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val fw = (right - left) * info.size.width
                    // Scale so the face (with a margin) is about the size of the circle.
                    val scale = min(1.0, px / (fw * 1.6).coerceAtLeast(1.0))
                    val w = (info.size.width * scale).toInt().coerceAtLeast(1)
                    val h = (info.size.height * scale).toInt().coerceAtLeast(1)
                    d.setTargetSize(w, h)
                    val cx = (left + right) / 2 * w
                    val cy = (top + bottom) / 2 * h
                    val half = max((right - left) * w, (bottom - top) * h) * 0.8f
                    d.crop = Rect(
                        (cx - half).toInt().coerceIn(0, w - 1), (cy - half).toInt().coerceIn(0, h - 1),
                        (cx + half).toInt().coerceIn(1, w), (cy + half).toInt().coerceIn(1, h),
                    )
                }
            }.getOrNull()
        }
    }
    val m = Modifier.size(size).clip(CircleShape)
    val b = bmp
    if (b != null) Image(b.asImageBitmap(), null, m, contentScale = ContentScale.Crop)
    else Box(m.background(MaterialTheme.colorScheme.surfaceVariant))
}
