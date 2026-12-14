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
import app.paperalloy.memorystack.scan.Analyzer
import app.paperalloy.memorystack.scan.Gallery
import java.util.concurrent.TimeUnit

/**
 * Finds new photos, reads them in slices of a few minutes (WorkManager stops a worker after ten),
 * and when all are read, rebuilds the events.
 */
class AnalyseWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (!Gallery.hasPhotos(ctx)) return Result.failure()
        val dao = (ctx as MemoryStackApp).db.photos()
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
                    Events.regroup(dao)
                    return Result.retry()
                }
            }
        }
        Events.regroup(dao)
        return Result.success()
    }

    companion object {
        private const val BATCH = 40
        private const val SLICE_MS = 7 * 60_000L
        private const val NAME = "analyse"

        fun start(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<AnalyseWorker>()
                .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, req)
        }

        fun regroupOnly(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<RegroupWorker>().build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("regroup", ExistingWorkPolicy.REPLACE, req)
        }
    }
}

class RegroupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Events.regroup((applicationContext as MemoryStackApp).db.photos())
        return Result.success()
    }
}
