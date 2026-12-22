package app.afterdrive.widget

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.afterdrive.R
import app.afterdrive.data.Db
import app.afterdrive.data.Insights
import java.util.Calendar
import java.util.Locale

/**
 * Once a month, the first time the app runs or a trip ends in a new month, posts a summary of last month:
 * miles, mpg, fuel spend and score, compared with the month before.
 */
object MonthlySummary {
    private const val CH = "monthly"

    private fun monthStart(cal: Calendar) = (cal.clone() as Calendar).apply {
        set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }

    fun check(ctx: Context) {
        try { checkInternal(ctx) } catch (_: Exception) {}
    }

    private fun checkInternal(ctx: Context) {
        val sp = ctx.getSharedPreferences("afterdrive_monthly", Context.MODE_PRIVATE)
        val now = Calendar.getInstance()
        val key = now.get(Calendar.YEAR) * 100 + now.get(Calendar.MONTH)
        if (sp.getInt("done", -1) == key) return
        val thisStart = monthStart(now)
        val lastStart = (thisStart.clone() as Calendar).apply { add(Calendar.MONTH, -1) }
        val prevStart = (thisStart.clone() as Calendar).apply { add(Calendar.MONTH, -2) }
        val last = Insights.month(lastStart.timeInMillis, thisStart.timeInMillis)
        sp.edit().putInt("done", key).apply()
        if (last == null) return
        val prev = Insights.month(prevStart.timeInMillis, lastStart.timeInMillis)
        val name = lastStart.getDisplayName(Calendar.MONTH, Calendar.LONG, Locale.UK)

        val ts = Db.trips().filter { it.startMs in lastStart.timeInMillis until thisStart.timeInMillis && it.score >= 0 }
        val score = if (ts.isNotEmpty()) ts.sumOf { it.score * it.miles } / ts.sumOf { it.miles }.coerceAtLeast(0.01) else null

        val title = "Your $name: %.0f miles at %.1f mpg".format(last.miles, last.mpg)
        val lines = buildList {
            add("%d drives · £%.2f of fuel%s".format(last.trips, last.cost, score?.let { " · score %.0f".format(it) } ?: ""))
            if (prev != null) {
                val d = last.mpg - prev.mpg
                add(if (kotlin.math.abs(d) < 0.3) "MPG about the same as the month before."
                    else "MPG %s %.1f on the month before (%.1f).".format(if (d > 0) "up" else "down", kotlin.math.abs(d), prev.mpg))
            }
        }
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CH, "Monthly summary", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(ctx, 8, Intent(ctx, app.afterdrive.ui.MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(lines.first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
            .setAutoCancel(true).setContentIntent(pi).build()
        try { NotificationManagerCompat.from(ctx).notify(300, n) } catch (_: SecurityException) {}
    }
}
