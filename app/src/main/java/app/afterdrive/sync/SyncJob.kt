package app.afterdrive.sync

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/**
 * Runs [WebSync] overnight (about 3 AM, charging) or every N minutes, only on an unmetered network (home Wi-Fi).
 * If nothing changed since the last upload it does no network calls at all.
 */
class SyncJob : JobService() {
    @Volatile private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val ctx = applicationContext
        WebSync.init(ctx)
        val overnight = WebSync.intervalMin == WebSync.OVERNIGHT
        if (overnight && !inNightWindow()) {
            // Charger or Wi-Fi wasn't there during the night: skip, try again next night.
            schedule(ctx, force = true); return false
        }
        worker = Thread {
            val ok = WebSync.run(ctx)
            if (overnight) {
                // A failure retries after 10 min (still inside the night window); otherwise book next night.
                val retry = !ok && WebSync.configured && inNightWindow()
                // Booking the next night replaces (and so ends) this run; same job ID.
                if (retry) jobFinished(params, true) else schedule(ctx, force = true)
            } else jobFinished(params, !ok && WebSync.configured)
        }.also { it.start() }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        private const val ID = 4207
        private const val NIGHT_HOUR = 3

        /** 02:30–05:59: late enough to be charging overnight, early enough to be done before morning. */
        private fun inNightWindow(): Boolean {
            val c = java.util.Calendar.getInstance()
            val m = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
            return m in 150 until 360
        }

        private fun msUntilNextNight(): Long {
            val now = System.currentTimeMillis()
            val c = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.HOUR_OF_DAY, NIGHT_HOUR); set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
            }
            if (c.timeInMillis <= now) c.add(java.util.Calendar.DAY_OF_YEAR, 1)
            return c.timeInMillis - now
        }

        /** (Re)schedules to match [WebSync.intervalMin]; cancels when it's 0 (manual only). */
        fun schedule(ctx: Context, force: Boolean = false) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            WebSync.init(ctx)
            val min = WebSync.intervalMin
            val pending = js.allPendingJobs.firstOrNull { it.id == ID }
            if (min == WebSync.OVERNIGHT) {
                // One-shot job at 3 AM that also needs the charger and Wi-Fi; it books the next night itself.
                if (!force && pending != null && !pending.isPeriodic) return
                js.schedule(
                    JobInfo.Builder(ID, ComponentName(ctx, SyncJob::class.java))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                        .setRequiresCharging(true)
                        .setMinimumLatency(msUntilNextNight())
                        .setPersisted(true)
                        .setBackoffCriteria(10 * 60_000L, JobInfo.BACKOFF_POLICY_LINEAR)
                        .build()
                )
                return
            }
            if (min <= 0) { if (pending != null) js.cancel(ID); return }
            if (pending != null && pending.isPeriodic && pending.intervalMillis == min * 60_000L) return
            js.schedule(
                JobInfo.Builder(ID, ComponentName(ctx, SyncJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setPeriodic(min * 60_000L)
                    .setPersisted(true)
                    .setBackoffCriteria(10 * 60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .build()
            )
        }
    }
}
