package com.livingroom.player

import android.content.Context
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock

internal object LibraryScans {
    const val WORK_TAG = "stella-library-scan"
    const val REQUEST_TAG = "stella-library-rescan"
    const val RETRY_UNMATCHED = "retryUnmatched"
    private const val PERIODIC = "stella-library-periodic"
    private const val RETRY = "stella-library-offline-retry"
    internal val scanLock = ReentrantLock()
    internal val cancellation = AtomicLong()

    fun clearLegacySchedules(context: Context) {
        WorkManager.getInstance(context).apply {
            cancelUniqueWork(PERIODIC)
            cancelUniqueWork(RETRY)
        }
    }

    fun request(context: Context, followCurrent: Boolean, retryUnmatched: Boolean) {
        val request = OneTimeWorkRequest.Builder(LibraryScanWorker::class.java)
            .setInputData(workDataOf(RETRY_UNMATCHED to retryUnmatched))
            .addTag(WORK_TAG).addTag(REQUEST_TAG).build()
        val policy = if (followCurrent) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork(REQUEST_TAG, policy, request)
    }

    fun cancelCurrent(context: Context) {
        cancellation.incrementAndGet()
        WorkManager.getInstance(context).cancelUniqueWork(REQUEST_TAG)
    }
}

class LibraryScanWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        // A scheduled job from an older installed version can race with upgrade cleanup.
        if (LibraryScans.REQUEST_TAG !in tags) return Result.success()
        val before = LibraryScans.cancellation.get()
        fun cancelled() = isStopped || before != LibraryScans.cancellation.get()
        try {
            LibraryScans.scanLock.lockInterruptibly()
        } catch (_: InterruptedException) {
            return Result.success()
        }
        try {
            if (cancelled()) return Result.success()
            val library = MediaLibrary(applicationContext)
            val changed = library.scan(::cancelled)
            if (cancelled()) return Result.success()
            val published = CountDownLatch(1)
            RecentImportsChannel.schedule(applicationContext, prepareArtwork = changed, complete = published::countDown)
            published.await(8, TimeUnit.SECONDS)
            val settings = library.tmdbSettings
            val retryUnmatched = inputData.getBoolean(LibraryScans.RETRY_UNMATCHED, false)
            val updated = !cancelled() && settings.token.isNotBlank() && library.enrich(settings, retryUnmatched, ::cancelled)
            if (!cancelled() && updated) {
                val enriched = CountDownLatch(1)
                RecentImportsChannel.schedule(applicationContext, complete = enriched::countDown)
                enriched.await(8, TimeUnit.SECONDS)
            }
            return Result.success()
        } catch (_: CancellationException) {
            return Result.success()
        } catch (_: InterruptedException) {
            return Result.success()
        } catch (failure: Exception) {
            Log.w(MediaLibrary.SCAN_TAG, "Scan failed (${failure.javaClass.simpleName})")
            return Result.failure()
        } finally {
            LibraryScans.scanLock.unlock()
        }
    }
}
