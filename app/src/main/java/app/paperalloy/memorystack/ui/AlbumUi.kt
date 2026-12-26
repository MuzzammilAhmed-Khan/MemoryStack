package app.paperalloy.memorystack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.paperalloy.memorystack.MemoryStackApp
import app.paperalloy.memorystack.data.EventRow
import app.paperalloy.memorystack.events.Albums
import app.paperalloy.memorystack.events.Places
import androidx.compose.foundation.combinedClickable
import app.paperalloy.memorystack.work.AnalyseWorker
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * One album. Tap photos to pick them, then move them to another album (or a new one, which splits
 * this one) or take them out. Any change keeps the album as the user left it; [onKept] gets its album id.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun EventScreen(e: EventRow, events: List<EventRow>, busyDays: Set<LocalDate>, onKept: (Long) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val dao = (ctx.applicationContext as MemoryStackApp).db.photos()
    val photos by remember(e.id) { dao.photosOf(e.id) }.collectAsState(initial = emptyList())
    var picked by remember(e.albumId ?: -e.id) { mutableStateOf(emptySet<Long>()) }
    var moving by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun timed(x: EventRow) = oneDay(x) in busyDays
    var viewing by remember(e.id) { mutableStateOf<Int?>(null) }
    val places by androidx.compose.runtime.produceState<Places?>(null) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { Places.get(ctx) }.getOrNull() } }
    // In the order shown: by day.
    val ordered = remember(photos) { photos.sortedWith(compareBy({ it.time == null }, { it.time ?: 0L }, { it.name })) }
    viewing?.let { at ->
        val shots = remember(ordered, places) { ordered.map { p -> Shot(p.uri, caption(p.time, p.lat, p.lon, places)) } }
        PhotoViewer(shots, at, onClose = { viewing = null })
        return
    }

    fun change(regroup: Boolean = true, block: suspend () -> Long) {
        scope.launch {
            onKept(block())
            if (regroup) AnalyseWorker.regroupOnly(ctx)
        }
    }

    fun moveTo(to: EventRow?, name: String?) {
        val ids = photos.map { it.id }.filter { it in picked }
        moving = false
        picked = emptySet()
        change { Albums.move(dao, ids, e, to, name) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(e.name ?: title(e, timed(e)), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable { renaming = true }) },
                navigationIcon = { OutlinedButton(onClick = onBack, modifier = Modifier.padding(start = 8.dp)) { Text("Back") } },
            )
        },
        bottomBar = {
            if (picked.isNotEmpty()) {
                Surface(tonalElevation = 3.dp) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("${picked.size} picked", Modifier.weight(1f))
                        TextButton(onClick = { picked = emptySet() }) { Text("Clear") }
                        TextButton(onClick = {
                            val ids = picked.toList()
                            picked = emptySet()
                            change { Albums.takeOut(dao, ids, e) }
                        }) { Text("Take out") }
                        Button(onClick = { moving = true }) { Text("Move to…") }
                    }
                }
            }
        },
    ) { pad ->
        LazyVerticalGrid(GridCells.Adaptive(110.dp), Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(4.dp)) {
            item(key = "head", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (e.name != null) Text(title(e, timed(e)), style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { renaming = true }) { Text(if (e.name == null) "Name it" else "Rename") }
                        if (e.albumId == null) {
                            OutlinedButton(onClick = { change(regroup = false) { Albums.keep(dao, e) } }) { Text("Keep as it is") }
                        } else {
                            TextButton(onClick = {
                                scope.launch {
                                    Albums.release(dao, e)
                                    AnalyseWorker.regroupOnly(ctx)
                                }
                                onBack()
                            }) { Text("Let the app regroup it") }
                        }
                    }
                    Text(
                        (if (e.albumId != null) "✓ Kept as you left it: regrouping won't change it. " else "") +
                            "Tap a photo to see it. Press and hold to pick photos, then move them to another album, to a new one, or out of this one.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
            // Several days: one section per day.
            val days = ordered.groupBy { p -> p.time?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() } }
            val dated = days.keys.filterNotNull().sorted()
            val sections = if (dated.size > 1) dated.map { it to days.getValue(it) } + listOfNotNull(days[null]?.let { null to it }) else listOf(null to ordered)
            sections.forEachIndexed { i, (day, list) ->
                if (dated.size > 1) {
                    item(key = "day-$i", span = { GridItemSpan(maxLineSpan) }) {
                        Row(Modifier.padding(start = 6.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (day == null) "Shared later" else "Day ${i + 1} · ${DAY.format(day)}",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f),
                            )
                            // Picking a whole day makes splitting a long album quick.
                            val ids = list.map { it.id }.toSet()
                            val all = picked.containsAll(ids)
                            TextButton(onClick = { picked = if (all) picked - ids else picked + ids }) { Text(if (all) "Unpick day" else "Pick day") }
                        }
                    }
                }
                items(list, key = { it.id }) { p ->
                    val on = p.id in picked
                    Box(
                        Modifier.padding(2.dp).aspectRatio(1f).combinedClickable(
                            onClick = { if (picked.isNotEmpty()) picked = if (on) picked - p.id else picked + p.id else viewing = ordered.indexOfFirst { it.id == p.id } },
                            onLongClick = { picked = if (on) picked - p.id else picked + p.id },
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        AsyncImage(
                            model = p.uri,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(4.dp)),
                        )
                        if (on) {
                            Box(
                                Modifier.fillMaxSize().clip(RoundedCornerShape(4.dp))
                                    .border(4.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                            )
                            Text("✓", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.headlineMedium)
                        }
                    }
                }
            }
        }
    }

    if (renaming) {
        var name by remember { mutableStateOf(e.name.orEmpty()) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Name this album") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") })
                    Text("Leave it empty to show the date.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(onClick = {
                    renaming = false
                    change(regroup = false) { Albums.rename(dao, e, name) }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }

    if (moving) {
        // Albums around this one in the list: the likely places for photos that landed in the wrong one.
        val at = events.indexOfFirst { it.id == e.id }.coerceAtLeast(0)
        val near = events.subList((at - NEAR).coerceAtLeast(0), (at + NEAR + 1).coerceAtMost(events.size)).filter { it.id != e.id }
        var newName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { moving = false },
            title = { Text("Move ${picked.size} photos to") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(newName, { newName = it }, label = { Text("New album") }, singleLine = true, modifier = Modifier.weight(1f))
                            Button(onClick = { moveTo(null, newName) }) { Text("Move") }
                        }
                    }
                    items(near, key = { it.id }) { o ->
                        Row(
                            Modifier.fillMaxWidth().clickable { moveTo(o, null) }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AsyncImage(o.coverUri, null, Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
                            Column(Modifier.weight(1f)) {
                                Text(o.name ?: title(o, timed(o)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${o.size} photos", color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { moving = false }) { Text("Cancel") } },
        )
    }
}

/** How many albums before and after this one the move list offers. */
private const val NEAR = 8

private val WHEN = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM yyyy · h:mm a")

/** "Sat 12 Oct 2024 · 6:40 pm · Hyderabad": when and where a photo was taken, as far as known. */
fun caption(time: Long?, lat: Double?, lon: Double?, places: Places?): String? {
    val t = time?.let { WHEN.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())).replace("AM", "am").replace("PM", "pm") }
    val p = if (places != null && lat != null && lon != null) places.at(lat, lon)?.town else null
    return listOfNotNull(t, p).joinToString(" · ").ifEmpty { null }
}
