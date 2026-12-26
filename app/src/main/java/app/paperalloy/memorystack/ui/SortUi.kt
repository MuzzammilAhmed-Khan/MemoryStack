package app.paperalloy.memorystack.ui

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.paperalloy.memorystack.MemoryStackApp
import app.paperalloy.memorystack.data.GroupFace
import app.paperalloy.memorystack.data.PeopleDao
import app.paperalloy.memorystack.data.Person
import app.paperalloy.memorystack.data.PersonCard
import app.paperalloy.memorystack.faces.People
import app.paperalloy.memorystack.faces.Prints
import app.paperalloy.memorystack.faces.Split
import app.paperalloy.memorystack.scan.Outfits
import app.paperalloy.memorystack.work.AnalyseWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

/** Everything the sorting page needs, loaded once; the group's faces leave it as they are sorted. */
private class SortState(
    val names: List<String>,
    /** Person id for each name. */
    val targets: List<Long>,
    val rows: Map<Long, GroupFace>,
    private val group: List<Split.F>,
    pieces: List<Split.Piece>,
    labels: Map<Long, Int>,
) {
    var left by mutableStateOf(pieces)
    var skipped by mutableStateOf(emptySet<Split.Piece>())
    var labels by mutableStateOf(labels)
    var model by mutableStateOf(Split.Model(group, labels, names.size))
    var shown by mutableStateOf<Split.Piece?>(null)
    var message by mutableStateOf<String?>(null)

    init { pickNext() }

    fun pickNext() { shown = model.next(left.filter { it !in skipped }) }

    fun learn(p: Split.Piece, k: Int) {
        left = left - p
        labels = labels + p.ids.associateWith { k }
        model = Split.Model(group, labels, names.size)
        pickNext()
    }

    fun drop(p: Split.Piece) { left = left - p; pickNext() }

    companion object {
        suspend fun load(dao: PeopleDao, bucket: Long, names: List<String>): SortState {
            val targets = names.map { n -> dao.byName(n)?.takeIf { it.id != bucket }?.id ?: dao.insertPerson(Person(name = n)) }
            val rows = dao.groupFaces(listOf(bucket) + targets)
            val fs = rows.associate { it.id to Split.F(it.id, it.photoId, it.time, Prints.fromBytes(it.print), Outfits.fromBytes(it.outfit)) }
            val labels = rows.filter { it.personId != bucket }.associate { it.id to targets.indexOf(it.personId) }
            val pieces = Split.pieces(rows.filter { it.personId == bucket }.map { fs.getValue(it.id) })
            return SortState(names, targets, rows.associateBy { it.id }, fs.values.toList(), pieces, labels)
        }
    }
}


/** Swipe each piece to the person it is: right, left, up, down for the first four names. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SortScreen(bucket: PersonCard, names: List<String>, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val dao = (ctx.applicationContext as MemoryStackApp).db.people()
    val scope = rememberCoroutineScope()
    var st by remember(bucket.id, names) { mutableStateOf<SortState?>(null) }
    LaunchedEffect(bucket.id, names) { st = withContext(Dispatchers.IO) { SortState.load(dao, bucket.id, names) } }
    // Album cards list the names, so rebuild them once sorting is over.
    DisposableEffect(Unit) { onDispose { AnalyseWorker.regroupOnly(ctx) } }
    var viewing by remember { mutableStateOf<List<Shot>?>(null) }
    viewing?.let { shots ->
        PhotoViewer(shots, 0, onClose = { viewing = null })
        return
    }

    fun moveOut(ids: List<Long>, to: Long?) = scope.launch(Dispatchers.IO) {
        val target = People.move(dao, ids, to)
        People.tidy(dao, listOf(bucket.id, target))
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Who is this?") },
            navigationIcon = { OutlinedButton(onClick = onDone, modifier = Modifier.padding(start = 8.dp)) { Text("Done") } },
        )
    }) { pad ->
        val s = st
        if (s == null) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp)) {
            val leftFaces = s.left.sumOf { it.size }
            val counts = s.names.indices.joinToString(" · ") { "${s.names[it]} ${s.model.counts[it]}" }
            Text("$leftFaces faces left · $counts", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
            s.message?.let { Text(it, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium) }

            val piece = s.shown
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (piece == null) {
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(if (s.left.isEmpty()) "All sorted." else "Only the ones you skipped are left.", textAlign = TextAlign.Center)
                        if (s.left.isNotEmpty()) OutlinedButton(onClick = { s.skipped = emptySet(); s.pickNext() }) { Text("Show them again") }
                        Button(onClick = onDone) { Text("Done") }
                    }
                } else {
                    val guess = s.model.guess(piece)
                    val sure = guess?.takeIf { s.model.sure(piece) != null }?.first
                    if (s.names.size <= 4) Edges(s.names, sure)
                    PieceCard(s, piece, guess, onView = { shots -> viewing = shots }, onSwipe = { k ->
                        if (k < s.names.size) {
                            s.message = null
                            moveOut(piece.ids, s.targets[k])
                            s.learn(piece, k)
                        }
                    })
                }
            }

            if (piece != null && s.names.size > 4) {
                // Too many names for four directions: one button each.
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    s.names.forEachIndexed { k, n ->
                        OutlinedButton(onClick = { moveOut(piece.ids, s.targets[k]); s.learn(piece, k) }, modifier = Modifier.fillMaxWidth()) { Text(n) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (piece != null) {
                    TextButton(onClick = { s.skipped = s.skipped + piece; s.pickNext() }) { Text("Not sure") }
                    TextButton(onClick = { moveOut(piece.ids, null); s.drop(piece) }) { Text("Someone else") }
                }
                Spacer(Modifier.weight(1f))
                if (s.model.canSort && s.left.isNotEmpty()) {
                    Button(onClick = {
                        val m = s.model
                        val sorted = m.sortAll(s.left)
                        sorted.groupBy({ it.second }) { it.first }.forEach { (k, ps) -> moveOut(ps.flatMap { it.ids }, s.targets[k]) }
                        sorted.forEach { (p, _) -> s.left = s.left - p }
                        val faces = sorted.sumOf { it.first.size }
                        val rest = s.left.sumOf { it.size }
                        s.message = if (rest == 0) "Sorted the last $faces faces." else "Sorted $faces faces. $rest left that I'm not sure about: keep swiping, or leave them for later."
                        s.pickNext()
                    }) { Text("Sort the rest") }
                } else if (piece != null) {
                    Text("Sort the rest opens after 3 faces of each", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                }
            }
        }
    }
}

/** Which way is who, at the screen edges; the likely one in bold. */
@Composable
private fun Edges(names: List<String>, likely: Int?) {
    Box(Modifier.fillMaxSize()) {
        val spots = listOf(Alignment.CenterEnd, Alignment.CenterStart, Alignment.TopCenter, Alignment.BottomCenter)
        val arrows = listOf("%s →", "← %s", "↑ %s", "↓ %s")
        names.forEachIndexed { k, n ->
            Text(
                arrows[k].format(n),
                Modifier.align(spots[k]).padding(4.dp),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (k == likely) FontWeight.Bold else FontWeight.Normal,
                color = if (k == likely) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.PieceCard(s: SortState, piece: Split.Piece, guess: Pair<Int, Float>?, onView: (List<Shot>) -> Unit, onSwipe: (Int) -> Unit) {
    val far = with(LocalDensity.current) { 110.dp.toPx() }
    var drag by remember(piece) { mutableStateOf(Offset.Zero) }
    val faces = piece.faces.mapNotNull { s.rows[it.id] }.sortedByDescending { (it.right - it.left) * (it.bottom - it.top) }
    val big = faces.first()
    Column(
        Modifier.align(Alignment.Center)
            .offset { IntOffset(drag.x.roundToInt(), drag.y.roundToInt()) }
            .graphicsLayer { rotationZ = drag.x / 60f }
            .pointerInput(piece) {
                detectDragGestures(
                    onDragEnd = {
                        val d = drag
                        drag = Offset.Zero
                        val k = when {
                            abs(d.x) >= abs(d.y) && d.x > far -> 0
                            abs(d.x) >= abs(d.y) && d.x < -far -> 1
                            abs(d.y) > abs(d.x) && d.y < -far -> 2
                            abs(d.y) > abs(d.x) && d.y > far -> 3
                            else -> -1
                        }
                        if (k >= 0) onSwipe(k)
                    },
                    onDragCancel = { drag = Offset.Zero },
                ) { change, amount -> change.consume(); drag += amount }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FaceThumb(big.uri, big.left, big.top, big.right, big.bottom, 180.dp)
        if (faces.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                faces.drop(1).take(4).forEach { f -> FaceThumb(f.uri, f.left, f.top, f.right, f.bottom, 52.dp) }
            }
        }
        val day = piece.time?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(DAY) }
        Text(listOfNotNull(if (piece.size == 1) "1 photo" else "${piece.size} photos", day).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
        val hint = when {
            guess == null -> null
            s.model.sure(piece) != null -> "Looks like ${s.names[guess.first]}"
            else -> "Not sure who"
        }
        hint?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
        TextButton(onClick = {
            onView(faces.map { g -> Shot(g.uri, g.time?.let { t -> Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).format(DAY) }, g.left, g.top, g.right, g.bottom) })
        }) { Text("See the photo") }
        Spacer(Modifier.height(4.dp))
    }
}
