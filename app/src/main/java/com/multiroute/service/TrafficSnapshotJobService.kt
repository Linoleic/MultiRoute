package com.multiroute.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.multiroute.data.RouteConfigProvider
import com.multiroute.data.TrafficSnapshotCollector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

object TrafficSnapshotScheduler {
    const val JOB_ID = 41030
    const val INTERVAL_MS = 30L * 60L * 1000L

    fun syncSchedule(context: Context) {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        val enabled = RouteConfigProvider.isTrafficBackgroundSnapshotEnabled(context)
        if (!enabled) {
            scheduler.cancel(JOB_ID)
            return
        }
        if (scheduler.getPendingJob(JOB_ID) != null) return
        val component = ComponentName(context, TrafficSnapshotJobService::class.java)
        val info = JobInfo.Builder(JOB_ID, component)
            .setPeriodic(INTERVAL_MS)
            .setPersisted(true)
            .build()
        scheduler.schedule(info)
    }
}

/**
 * Low-frequency (30-minute) local-only traffic counter snapshot job.
 * Reads `/proc/net/dev` and `MULTIROUTE_STATS` via root and performs zero network requests.
 */
class TrafficSnapshotJobService : JobService() {
    private var runningJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        if (!RouteConfigProvider.isTrafficBackgroundSnapshotEnabled(applicationContext)) {
            return false
        }
        runningJob = CoroutineScope(Dispatchers.IO).launch {
            try {
                TrafficSnapshotCollector.captureAndPersist(applicationContext)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        runningJob?.cancel()
        runningJob = null
        return false
    }
}
