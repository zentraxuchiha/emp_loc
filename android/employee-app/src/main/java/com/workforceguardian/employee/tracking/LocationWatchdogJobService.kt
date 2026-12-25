package com.workforceguardian.employee.tracking

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.workforceguardian.core.network.TokenStore

/**
 * Persistent JobScheduler watchdog (built-in Android API, survives process death & reboots).
 * Ensures LocationTrackingService resumes during active shifts even on aggressive OEM ROMs.
 */
class LocationWatchdogJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        val tokenStore = TokenStore(this)
        if (tokenStore.isLoggedIn &&
            !tokenStore.activeShiftId.isNullOrBlank() &&
            !LocationTrackingService.state.value.isTracking
        ) {
            runCatching { LocationTrackingService.start(this) }
        }
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false

    companion object {
        private const val JOB_ID = 4199

        fun schedule(context: Context) {
            val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val component = ComponentName(context, LocationWatchdogJobService::class.java)
            val info = JobInfo.Builder(JOB_ID, component)
                .setPeriodic(15 * 60 * 1000L) // Android minimum periodic interval
                .setPersisted(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build()
            runCatching { js.schedule(info) }
        }

        fun cancel(context: Context) {
            val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            runCatching { js.cancel(JOB_ID) }
        }
    }
}
