package app.paperalloy.memorystack.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import app.paperalloy.memorystack.MemoryStackApp
import app.paperalloy.memorystack.events.Albums
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import app.paperalloy.memorystack.data.Counts
import app.paperalloy.memorystack.data.PersonCard
import app.paperalloy.memorystack.data.EventRow
import app.paperalloy.memorystack.scan.Gallery
import app.paperalloy.memorystack.work.AnalyseWorker
import coil3.compose.AsyncImage
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val db = (application as MemoryStackApp).db
        val dao = db.photos()
        // Pick up new photos and rebuild events each time the app opens.
        if (Gallery.hasPhotos(this)) AnalyseWorker.start(this)
        setContent {
            MaterialTheme {
                val counts by dao.counts().collectAsState(initial = null)
                val events by dao.events().collectAsState(initial = emptyList())
                val people by db.people().cards(MIN_PERSON_PHOTOS).collectAsState(initial = emptyList())
                var open by rememberSaveable { mutableStateOf<Long?>(null) }
                var openPerson by rememberSaveable { mutableStateOf<Long?>(null) }
                // Everyone, not just those shown in the row: a group being sorted keeps its page while it empties.
                val everyone by db.people().cards(0).collectAsState(initial = emptyList())
                val person = everyone.firstOrNull { it.id == openPerson }
                // Kept out here so the list stays where it was after opening an event and coming back.
                val homeList = rememberLazyListState()
                val peopleGrid = rememberLazyGridState()
                var tab by rememberSaveable { mutableStateOf(0) }
                // A fixed album keeps its album id through regroups (the event id changes), so it stays open.
                var openAlbum by rememberSaveable { mutableStateOf<Long?>(null) }
                val event = openAlbum?.let { a -> events.firstOrNull { it.albumId == a } } ?: events.firstOrNull { it.id == open }
                // Days with more than one album: those titles also show the time, so they can be told apart.
                val busyDays = remember(events) { events.mapNotNull { oneDay(it) }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys }
                if (person != null) {
                    BackHandler { openPerson = null }
                    PersonScreen(person, onBack = { openPerson = null })
                } else if (event != null) {
                    val close = { open = null; openAlbum = null }
                    BackHandler { close() }
                    EventScreen(event, events, busyDays, onKept = { openAlbum = it }, onBack = close)
                } else {
                    if (tab != 0) BackHandler { tab = 0 }
                    HomeScreen(counts, events, people, everyone, busyDays, homeList, peopleGrid, tab, onTab = { tab = it }, onOpen = { open = it }, onPerson = { openPerson = it })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(
    counts: Counts?,
    events: List<EventRow>,
    people: List<PersonCard>,
    everyone: List<PersonCard>,
    busyDays: Set<java.time.LocalDate>,
    listState: LazyListState,
    peopleGrid: LazyGridState,
    tab: Int,
    onTab: (Int) -> Unit,
    onOpen: (Long) -> Unit,
    onPerson: (Long) -> Unit,
) {
    val ctx = LocalContext.current
    var allowed by remember { mutableStateOf(Gallery.hasPhotos(ctx)) }
    var videos by remember { mutableStateOf(Gallery.hasVideos(ctx)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allowed = Gallery.hasPhotos(ctx)
        videos = Gallery.hasVideos(ctx)
        if (allowed) AnalyseWorker.start(ctx, again = true)
    }
    val dao = (ctx.applicationContext as MemoryStackApp).db.photos()
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    Scaffold(
        topBar = { TopAppBar(title = { Text(if (tab == 0) "MemoryStack" else "People") }) },
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(tab == 0, onClick = { onTab(0) }, icon = { Icon(Icons.Filled.DateRange, null) }, label = { Text("Albums") })
                NavigationBarItem(tab == 1, onClick = { onTab(1) }, icon = { Icon(Icons.Filled.Person, null) }, label = { Text("People") })
            }
        },
    ) { pad ->
        if (tab == 1) {
            PeopleTab(everyone, peopleGrid, Modifier.padding(pad), onPerson)
            return@Scaffold
        }
        LazyColumn(Modifier.fillMaxSize().padding(pad), state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!allowed) {
                            Text("MemoryStack groups your photos into events by who is in them, what they wear, where and when. Everything stays on this phone.")
                            Button(onClick = { ask.launch(Gallery.request) }) { Text("Allow photo access") }
                        } else {
                            val c = counts
                            if (c != null) {
                                val photos = c.total - c.skipped
                                Text("${c.analysed - c.skipped} of $photos photos read · ${c.skipped} skipped (screenshots, saved posts, stickers)")
                                Text("With a date: ${c.withTime} · with a place: ${c.withPlace} · with people: ${c.withFaces}")
                                Text("${events.size} events · ${c.inEvents} photos in them")
                                if (c.withFaces > 0) Text("Faces recognised in ${c.printed} of ${c.withFaces} photos with people · ${people.size} people")
                            }
                            if (!videos) {
                                Text("Videos can go into the albums too, next to the photos taken around them.", style = MaterialTheme.typography.bodySmall)
                                OutlinedButton(onClick = { ask.launch(Gallery.requestVideos) }) { Text("Allow video access") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { AnalyseWorker.start(ctx) }) { Text("Read new photos") }
                                OutlinedButton(onClick = { AnalyseWorker.regroupOnly(ctx) }) { Text("Regroup") }
                            }
                        }
                    }
                }
            }
            if (events.isNotEmpty()) item {
                Text(
                    "Swipe an album right to keep it as it is, left to merge it with the one below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
            itemsIndexed(events, key = { _, e -> e.id }) { i, e ->
                val below = events.getOrNull(i + 1)
                SwipeCard(
                    onKeep = {
                        scope.launch {
                            if (e.albumId != null) snack.showSnackbar("Already kept. Open it to change it.")
                            else {
                                Albums.keep(dao, e)
                                snack.showSnackbar("Kept. New photos won't be added to it.")
                            }
                        }
                    },
                    onMerge = below?.let { b ->
                        {
                            scope.launch {
                                val undo = Albums.merge(dao, e, b)
                                AnalyseWorker.regroupOnly(ctx)
                                if (snack.showSnackbar("Merged with the album below", "Undo", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                                    Albums.undo(dao, undo)
                                    AnalyseWorker.regroupOnly(ctx)
                                }
                            }
                        }
                    },
                ) { EventCard(e, oneDay(e) in busyDays, onClick = { onOpen(e.id) }) }
            }
            item {
                Text(
                    "Place names: GeoNames (geonames.org), CC BY 4.0. Face recognition: AuraFace.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
    }
}

/** Right: keep the album as it is. Left: merge it with the one below. The card springs back either way. */
@Composable
private fun SwipeCard(onKeep: () -> Unit, onMerge: (() -> Unit)?, content: @Composable () -> Unit) {
    val keep by rememberUpdatedState(onKeep)
    val merge by rememberUpdatedState(onMerge)
    val state = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
        when (v) {
            SwipeToDismissBoxValue.StartToEnd -> keep()
            SwipeToDismissBoxValue.EndToStart -> merge?.invoke()
            else -> {}
        }
        false
    })
    SwipeToDismissBox(
        state,
        enableDismissFromEndToStart = onMerge != null,
        backgroundContent = {
            val left = state.dismissDirection == SwipeToDismissBoxValue.EndToStart
            Box(
                Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 20.dp),
                contentAlignment = if (left) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Text(if (left) "Merge with the album below" else "✓ Keep as it is", color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        },
    ) { content() }
}

@Composable
private fun EventCard(e: EventRow, withTime: Boolean, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            MediaThumb(e.coverUri, Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)))
            Spacer(Modifier.width(12.dp))
            Column {
                Text((e.name ?: title(e, withTime)) + if (e.albumId != null) "  ✓" else "", style = MaterialTheme.typography.titleMedium)
                if (e.name != null) Text(title(e, withTime), style = MaterialTheme.typography.bodySmall)
                Text((if (e.videos > 0) "${e.size - e.videos} photos · ${e.videos} videos" else "${e.size} photos") + if (e.people > 0) " · up to ${e.people} people" else "", style = MaterialTheme.typography.bodyMedium)
                if (e.who.isNotEmpty()) Text(e.who, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                if (e.labels.isNotEmpty()) Text(e.labels, style = MaterialTheme.typography.bodySmall)
                Text(place(e), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

/** Someone seen in fewer photos than this is not listed under People (yet). */
private const val MIN_PERSON_PHOTOS = 3

internal val DAY = DateTimeFormatter.ofPattern("d MMM yyyy")

/** Where the event was, as far as the photos tell. */
internal fun place(e: EventRow): String {
    if (e.located == 0) return "No location in these photos"
    val km = e.homeKm
    val where = when {
        km == null -> null
        km < 2 -> "at home"
        km < 30 -> "${"%.0f".format(km)} km from home"
        else -> "%,.0f km from home".format(km)
    }
    if (e.place.isNotEmpty()) return listOfNotNull(e.place, where).joinToString(" · ")
    return "${e.located} of ${e.size} photos located · " + (where ?: "home not known yet")
}

private val CLOCK = DateTimeFormatter.ofPattern("h:mm a")

/** The day of a dated album that starts and ends on one day, else null. */
internal fun oneDay(e: EventRow): java.time.LocalDate? {
    if (e.kind != "DATED") return null
    fun d(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
    val s = e.start?.let(::d) ?: return null
    return s.takeIf { e.end == null || d(e.end) == s }
}

internal fun title(e: EventRow, withTime: Boolean = false): String {
    if (withTime && e.start != null) {
        val day = oneDay(e)
        if (day != null) return DAY.format(day) + " · " + CLOCK.format(Instant.ofEpochMilli(e.start).atZone(ZoneId.systemDefault())).lowercase()
    }
    fun d(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
    return when (e.kind) {
        "SHARED" -> "Shared on " + (e.start?.let { DAY.format(d(it)) } ?: "unknown day")
        "UNDATED" -> "Undated"
        "TRIP" -> {
            val s = e.start?.let(::d)
            val t = e.end?.let(::d)
            if (s == null || t == null) "Trip" else "Trip · ${DAY.format(s)} – ${DAY.format(t)} · ${java.time.temporal.ChronoUnit.DAYS.between(s, t) + 1} days"
        }
        else -> {
            val s = e.start?.let(::d)
            val t = e.end?.let(::d)
            when {
                s == null -> "Undated"
                t == null || t == s -> DAY.format(s)
                else -> "${DAY.format(s)} – ${DAY.format(t)} · ${java.time.temporal.ChronoUnit.DAYS.between(s, t) + 1} days"
            }
        }
    }
}
