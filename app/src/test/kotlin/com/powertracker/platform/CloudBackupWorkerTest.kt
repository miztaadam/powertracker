package com.powertracker.platform

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import com.powertracker.data.cloud.UploadOutcome
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The background upload: what each outcome asks of WorkManager, and how the work is queued. */
@RunWith(RobolectricTestRunner::class)
class CloudBackupWorkerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val forces = mutableListOf<Boolean>()

    private fun worker(outcome: UploadOutcome, force: Boolean): CloudBackupWorker =
        TestListenableWorkerBuilder<CloudBackupWorker>(context)
            .setInputData(workDataOf(CloudBackupWorker.FORCE to force))
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker =
                    CloudBackupWorker(appContext, workerParameters) { f -> forces += f; outcome }
            })
            .build()

    @Test
    fun failedOutcomeRetries() = runBlocking {
        assertEquals(ListenableWorker.Result.retry(), worker(UploadOutcome.FAILED, force = true).doWork())
        assertEquals(listOf(true), forces)
    }

    @Test
    fun tooLargeDoesNotRetry() = runBlocking {
        // The log will not shrink by trying again: done with, and the 7-day card says so in time.
        assertEquals(ListenableWorker.Result.success(), worker(UploadOutcome.TOO_LARGE, force = true).doWork())
    }

    @Test
    fun successOutcomeSucceeds() = runBlocking {
        // Every other outcome is done with: nothing to upload, or a state the Settings line and cards show.
        for (outcome in UploadOutcome.entries - UploadOutcome.FAILED) {
            assertEquals(outcome.name, ListenableWorker.Result.success(), worker(outcome, force = false).doWork())
        }
        assertEquals(List(UploadOutcome.entries.size - 1) { false }, forces)
    }

    @Test
    fun schedulerKeepsForcedRequestBesideUnforced() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        val scheduler = WorkManagerCloudScheduler(context)
        scheduler.request(force = false)
        scheduler.request(force = false) // kept out: the one queued already uploads the log (KEEP)
        scheduler.request(force = true) // not dropped for the unforced one, which the hourly throttle may stop
        scheduler.request(force = true) // kept out: the forced one queued already covers it
        scheduler.scheduleDaily()
        val work = WorkManager.getInstance(context)

        val once = work.getWorkInfosForUniqueWork(CloudBackupWorker.UNIQUE_WORK).get().single()
        assertEquals(WorkInfo.State.ENQUEUED, once.state) // waiting for a network
        assertEquals(NetworkType.CONNECTED, once.constraints.requiredNetworkType)
        val forced = work.getWorkInfosForUniqueWork(CloudBackupWorker.FORCED_WORK).get().single()
        assertEquals(WorkInfo.State.ENQUEUED, forced.state)
        assertEquals(NetworkType.CONNECTED, forced.constraints.requiredNetworkType)

        val daily = work.getWorkInfosForUniqueWork(CloudBackupWorker.DAILY_WORK).get().single()
        assertEquals(WorkInfo.State.ENQUEUED, daily.state)
        assertEquals(TimeUnit.HOURS.toMillis(24), daily.periodicityInfo!!.repeatIntervalMillis)
        assertEquals(NetworkType.CONNECTED, daily.constraints.requiredNetworkType)
    }
}
