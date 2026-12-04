package com.powertracker.platform

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.powertracker.PowertrackerApp
import com.powertracker.data.cloud.UploadOutcome
import java.util.concurrent.TimeUnit

/** Asks for a cloud backup run in the background; [force] skips the hourly throttle (a finished session, Try now). */
fun interface CloudScheduler {
    fun request(force: Boolean)

    companion object {
        /** Asks nothing: the default everywhere but [com.powertracker.MainActivity], so tests stay off the network. */
        val NONE = CloudScheduler { }
    }
}

/** Queues [CloudBackupWorker] with WorkManager: one run at a time, when there is a network. */
class WorkManagerCloudScheduler(context: Context) : CloudScheduler {
    private val work = WorkManager.getInstance(context.applicationContext)

    /**
     * Unforced and forced requests are queued under names of their own, each [ExistingWorkPolicy.KEEP]: a request while
     * one of its kind is queued or running is dropped, as that one uploads the log, but a forced request (a finished
     * session) is never dropped for an unforced one that the hourly throttle may stop. Should both run at once, the
     * service's single-flight runs the forced one after the other. A forced job's retries stay forced.
     */
    override fun request(force: Boolean) {
        val request = OneTimeWorkRequestBuilder<CloudBackupWorker>()
            .setConstraints(ONLINE)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setInputData(workDataOf(CloudBackupWorker.FORCE to force))
            .build()
        val name = if (force) CloudBackupWorker.FORCED_WORK else CloudBackupWorker.UNIQUE_WORK
        work.enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request)
    }

    /** The daily run, which stands in for the web app's upload when it goes to the background. */
    fun scheduleDaily() {
        val request = PeriodicWorkRequestBuilder<CloudBackupWorker>(24, TimeUnit.HOURS)
            .setConstraints(ONLINE)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        work.enqueueUniquePeriodicWork(CloudBackupWorker.DAILY_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    private companion object {
        val ONLINE = Constraints(requiredNetworkType = NetworkType.CONNECTED)
    }
}

/**
 * One cloud backup run ([com.powertracker.data.cloud.CloudBackupService.maybeUpload]). Only [UploadOutcome.FAILED] is
 * tried again, later: the server could not be reached (UNREACHABLE: no network, a timeout, or an answer that is not the
 * API's), it asked to wait (RATE_LIMITED), or the run failed some other way (an upload answered NOT_FOUND, an error on
 * the phone). [UploadOutcome.TOO_LARGE] is not: the log will not shrink by trying again. Every other outcome is done
 * with. What is still to back up stays pending in the state, for the Settings line and the 7-day card.
 */
class CloudBackupWorker(
    context: Context,
    params: WorkerParameters,
    private val upload: suspend (force: Boolean) -> UploadOutcome,
) : CoroutineWorker(context, params) {
    /** The constructor WorkManager calls. */
    constructor(context: Context, params: WorkerParameters) : this(context, params, { force ->
        (context.applicationContext as PowertrackerApp).container.cloud.maybeUpload(force, System.currentTimeMillis())
    })

    override suspend fun doWork(): Result =
        if (upload(inputData.getBoolean(FORCE, false)) == UploadOutcome.FAILED) Result.retry() else Result.success()

    companion object {
        const val FORCE = "force"
        const val UNIQUE_WORK = "cloud-backup"
        const val FORCED_WORK = "cloud-backup-forced"
        const val DAILY_WORK = "cloud-backup-daily"
    }
}
