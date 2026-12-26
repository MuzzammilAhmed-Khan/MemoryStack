package app.paperalloy.memorystack.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.paperalloy.memorystack.MemoryStackApp
import app.paperalloy.memorystack.events.Events
import app.paperalloy.memorystack.events.Places
import app.paperalloy.memorystack.faces.FacePrinter
import app.paperalloy.memorystack.faces.People
import app.paperalloy.memorystack.scan.Analyzer
import app.paperalloy.memorystack.scan.Gallery
import app.paperalloy.memorystack.scan.Outfits
import java.util.concurrent.TimeUnit

/**
 * Finds new photos, reads them in slices of a few minutes (WorkManager stops a worker after ten),
 * and when all are read, rebuilds the events.
 */
class AnalyseWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (!Gallery.hasPhotos(ctx)) return Result.failure()
        val db = (ctx as MemoryStackApp).db
        val dao = db.photos()
        val people = db.people()
        // Every slice starts by listing the gallery (a few seconds): an interrupted job still sees new photos.
        val found = Gallery.list(ctx)
        dao.insertNew(found)
        dao.setAdded(found)
        val present = found.map { it.id }.toHashSet()
        dao.ids().filter { it !in present }.chunked(500).forEach { dao.delete(it) }
        val withLocation = Gallery.hasLocation(ctx)
        val started = System.currentTimeMillis()
        Analyzer(ctx).use { a ->
            while (true) {
                val batch = dao.pending(BATCH)
                if (batch.isEmpty()) break
                for (p in batch) {
                    val done = try {
                        a.analyse(p, withLocation)
                    } catch (e: Exception) {
                        p.copy(analysed = true, error = e.message ?: e.javaClass.simpleName)
                    }
                    dao.update(done)
                }
                if (System.currentTimeMillis() - started > SLICE_MS) {
                    // Show the events found so far while the rest is read.
                    Events.regroup(dao, people, Places.orNull(applicationContext))
                    return Result.retry()
                }
            }
        }
        // Then face prints, for photos of people (not ID cards or screens, and one copy of each picture).
        val toPrint = Events.withoutCopies(dao.usable().filterNot { Events.isPaper(it) }).filter { it.faces > 0 && it.printed == 0 }
        val skipCopies = dao.usable().filter { it.printed == 0 && it.faces > 0 }.map { it.id }.toSet() - toPrint.map { it.id }.toSet()
        skipCopies.forEach { dao.setPrinted(it) }
        if (toPrint.isNotEmpty()) {
            FacePrinter(ctx).use { fp ->
                for (p in toPrint) {
                    try {
                        val faces = fp.prints(p)
                        if (faces.isNotEmpty()) people.insertFaces(faces)
                    } catch (e: Exception) {
                        android.util.Log.w("MemoryStack", "face prints failed: ${e.javaClass.simpleName}")
                    }
                    dao.setPrinted(p.id)
                    if (System.currentTimeMillis() - started > SLICE_MS) {
                        android.util.Log.i("MemoryStack", "faces ${fp.printedFaces} in ${fp.modelMs} ms")
                        People.update(people)
                        Events.regroup(dao, people, Places.orNull(applicationContext))
                        return Result.retry()
                    }
                }
                android.util.Log.i("MemoryStack", "faces ${fp.printedFaces} in ${fp.modelMs} ms")
            }
        }
        // Clothes for faces read before 0.4.3 (quick: no face model).
        if (!Outfits.fillIn(ctx, people, started + SLICE_MS)) {
            People.update(people)
            return Result.retry()
        }
        People.update(people)
        Events.regroup(dao, people, Places.orNull(applicationContext))
        return Result.success()
    }

    companion object {
        private const val BATCH = 40
        private const val SLICE_MS = 7 * 60_000L
        private const val NAME = "analyse"

        /** Reads new photos. [again]: run once more after a run already going (new access was just granted). */
        fun start(ctx: Context, again: Boolean = false) {
            val req = OneTimeWorkRequestBuilder<AnalyseWorker>()
                .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(NAME, if (again) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP, req)
        }

        fun regroupOnly(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<RegroupWorker>().build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("regroup", ExistingWorkPolicy.REPLACE, req)
        }
    }
}

class RegroupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val db = (applicationContext as MemoryStackApp).db
        People.update(db.people())
        Events.regroup(db.photos(), db.people(), Places.orNull(applicationContext))
        return Result.success()
    }
}
