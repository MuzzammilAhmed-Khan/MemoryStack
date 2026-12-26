package app.paperalloy.memorystack.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import app.paperalloy.memorystack.faces.People
import app.paperalloy.memorystack.faces.Split
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.lazy.grid.LazyGridState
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

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun PersonScreen(person: PersonCard, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val db = (ctx.applicationContext as MemoryStackApp).db
    val faces by remember(person.id) { db.people().facesOf(person.id) }.collectAsState(initial = emptyList())
    val everyone by remember { db.people().cards(1) }.collectAsState(initial = emptyList())
    var name by remember(person.id) { mutableStateOf(person.name.orEmpty()) }
    var picked by remember(person.id) { mutableStateOf(setOf<Long>()) }
    var moving by remember { mutableStateOf(false) }
    var splitting by remember { mutableStateOf(false) }
    var viewing by remember(person.id) { mutableStateOf<Int?>(null) }
    viewing?.let { at ->
        val shots = remember(faces) { faces.map { Shot(it.uri, person.name, it.left, it.top, it.right, it.bottom) } }
        PhotoViewer(shots, at, onClose = { viewing = null })
        return
    }
    var sortNames by remember(person.id) { mutableStateOf<List<String>?>(null) }
    val scope = rememberCoroutineScope()

    sortNames?.let { names ->
        androidx.activity.compose.BackHandler { sortNames = null }
        SortScreen(person, names, onDone = { sortNames = null })
        return
    }

    fun moveTo(to: Long?, newName: String?) {
        val ids = picked.toList()
        moving = false
        picked = emptySet()
        scope.launch {
            val target = People.move(db.people(), ids, to, newName)
            People.tidy(db.people(), listOf(person.id, target))
            // Album cards list the names, so rebuild them.
            AnalyseWorker.regroupOnly(ctx)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(person.name ?: "Who is this?") },
                navigationIcon = { OutlinedButton(onClick = onBack, modifier = Modifier.padding(start = 8.dp)) { Text("Back") } },
            )
        },
        bottomBar = {
            if (picked.isNotEmpty()) {
                Surface(tonalElevation = 3.dp) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("${picked.size} picked", Modifier.weight(1f))
                        TextButton(onClick = { picked = emptySet() }) { Text("Clear") }
                        Button(onClick = { moving = true }) { Text("Move to…") }
                    }
                }
            }
        },
    ) { pad ->
        LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(8.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.weight(1f))
                        Button(onClick = {
                            scope.launch {
                                db.people().rename(person.id, name.trim().ifEmpty { null })
                                AnalyseWorker.regroupOnly(ctx)
                            }
                            onBack()
                        }) { Text("Save") }
                    }
                    val mixed = Split.names(person.name).takeIf { it.size > 1 }
                    if (mixed != null) {
                        Button(onClick = { sortNames = mixed }, modifier = Modifier.fillMaxWidth()) {
                            Text("Sort these faces into ${mixed.joinToString(", ")}")
                        }
                    } else {
                        OutlinedButton(onClick = { splitting = true }, modifier = Modifier.fillMaxWidth()) { Text("More than one person here? Sort them") }
                    }
                    Text(
                        "Tap a face to see the whole photo. Press and hold to pick faces, then Move to… to move them by hand.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
            items(faces, key = { it.id }) { f ->
                val on = f.id in picked
                Box(
                    Modifier.padding(4.dp).combinedClickable(
                        onClick = { if (picked.isNotEmpty()) picked = if (on) picked - f.id else picked + f.id else viewing = faces.indexOfFirst { it.id == f.id } },
                        onLongClick = { picked = if (on) picked - f.id else picked + f.id },
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    FaceThumb(f.uri, f.left, f.top, f.right, f.bottom, 88.dp)
                    if (on) {
                        Box(Modifier.size(88.dp).clip(CircleShape).border(4.dp, MaterialTheme.colorScheme.primary, CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)))
                        Text("✓", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
    }

    if (splitting) {
        var who by remember { mutableStateOf(person.name?.let { "$it, " }.orEmpty()) }
        AlertDialog(
            onDismissRequest = { splitting = false },
            title = { Text("Who is in this group?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Their names, with commas between them.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(who, { who = it }, singleLine = true, label = { Text("Names") })
                }
            },
            confirmButton = {
                val names = Split.names(who)
                Button(enabled = names.size > 1, onClick = {
                    splitting = false
                    scope.launch {
                        // The group itself becomes the "not sure" pile, named after everyone in it.
                        db.people().rename(person.id, names.joinToString(", "))
                        sortNames = names
                    }
                }) { Text("Sort") }
            },
            dismissButton = { TextButton(onClick = { splitting = false }) { Text("Cancel") } },
        )
    }

    if (moving) {
        val others = everyone.filter { it.id != person.id && it.name != null }
        var newName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { moving = false },
            title = { Text("Move ${picked.size} faces to") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(newName, { newName = it }, label = { Text("New person") }, singleLine = true, modifier = Modifier.weight(1f))
                            Button(onClick = { moveTo(null, newName) }) { Text("Move") }
                        }
                    }
                    items(others, key = { it.id }) { o ->
                        Row(
                            Modifier.fillMaxWidth().clickable { moveTo(o.id, null) }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            FaceThumb(o.uri, o.left, o.top, o.right, o.bottom, 40.dp)
                            Text(o.name!!, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${o.size}", color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { moving = false }) { Text("Cancel") } },
        )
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
            if (app.paperalloy.memorystack.scan.Media.isVideo(uri)) return@withContext runCatching { videoFace(ctx, uri, left, top, right, bottom, px) }.getOrNull()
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

/**
 * Everyone, as a grid: the ones without a name first (most photos first), then the named ones by
 * name. The grid keeps its place, so after naming someone the next one is right there.
 */
@Composable
fun PeopleTab(everyone: List<PersonCard>, grid: LazyGridState, modifier: Modifier, onOpen: (Long) -> Unit) {
    var all by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val shown = everyone.filter { all || it.size >= PEOPLE_MIN }
    val unnamed = shown.filter { it.name.isNullOrBlank() }.sortedByDescending { it.size }
    val named = shown.filter { !it.name.isNullOrBlank() }.sortedBy { it.name!!.lowercase() }
    val few = everyone.count { it.size in 1 until PEOPLE_MIN }
    LazyVerticalGrid(GridCells.Adaptive(92.dp), modifier.fillMaxSize(), state = grid, contentPadding = PaddingValues(12.dp)) {
        if (unnamed.isNotEmpty()) {
            item(key = "h-unnamed", span = { GridItemSpan(maxLineSpan) }) { Heading("Not named yet · ${unnamed.size}") }
            items(unnamed, key = { it.id }) { PersonTile(it, onOpen) }
        }
        if (named.isNotEmpty()) {
            item(key = "h-named", span = { GridItemSpan(maxLineSpan) }) { Heading("Named · ${named.size}") }
            items(named, key = { it.id }) { PersonTile(it, onOpen) }
        }
        if (few > 0) {
            item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                TextButton(onClick = { all = !all }) {
                    Text(if (all) "Hide people seen in only 1 or 2 photos" else "Show $few more seen in only 1 or 2 photos")
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 8.dp))
}

@Composable
private fun PersonTile(p: PersonCard, onOpen: (Long) -> Unit) {
    Column(Modifier.padding(4.dp).clickable { onOpen(p.id) }, horizontalAlignment = Alignment.CenterHorizontally) {
        FaceThumb(p.uri, p.left, p.top, p.right, p.bottom, 76.dp)
        Text(p.name ?: "Name?", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("${p.size} photos", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
    }
}

/** Someone seen in fewer photos than this is listed only on request. */
private const val PEOPLE_MIN = 3

/** A face cut out of a video's middle frame (the frame its box was found on). */
private fun videoFace(ctx: android.content.Context, uri: String, left: Float, top: Float, right: Float, bottom: Float, px: Int): Bitmap {
    val f = app.paperalloy.memorystack.scan.Media.frame(ctx, Uri.parse(uri), 1280)
    val w = f.width; val h = f.height
    val cx = (left + right) / 2 * w
    val cy = (top + bottom) / 2 * h
    val half = max((right - left) * w, (bottom - top) * h) * 0.8f
    val x0 = (cx - half).toInt().coerceIn(0, w - 1); val y0 = (cy - half).toInt().coerceIn(0, h - 1)
    val x1 = (cx + half).toInt().coerceIn(x0 + 1, w); val y1 = (cy + half).toInt().coerceIn(y0 + 1, h)
    val crop = Bitmap.createBitmap(f, x0, y0, x1 - x0, y1 - y0)
    val out = if (crop.width > px * 2) Bitmap.createScaledBitmap(crop, px, (px.toFloat() * crop.height / crop.width).toInt().coerceAtLeast(1), true) else crop
    if (out !== f) f.recycle()
    return out
}
