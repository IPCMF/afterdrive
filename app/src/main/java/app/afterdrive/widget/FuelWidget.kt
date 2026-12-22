package app.afterdrive.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import app.afterdrive.R
import app.afterdrive.data.Db
import app.afterdrive.data.Prefs
import app.afterdrive.ui.Period
import app.afterdrive.ui.loadFuelSummary

/** Home-screen widget: miles to empty (since fill-up), a fuel bar, and the last drive. */
class FuelWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        Thread { try { push(ctx, mgr, ids) } finally { pending.finish() } }.start()
    }

    companion object {
        /** Refreshes every placed widget. Safe to call from any thread; does nothing when none are placed. */
        fun update(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, FuelWidget::class.java))
            if (ids.isEmpty()) return
            Thread { try { push(ctx, mgr, ids) } catch (_: Exception) {} }.start()
        }

        private fun push(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
            val v = RemoteViews(ctx.packageName, R.layout.widget_fuel)
            val f = loadFuelSummary(Period.SINCE_FILL)
            val range = f.rangeMiles
            v.setTextViewText(R.id.w_range, range?.let { "%.0f".format(it) } ?: "--")
            v.setTextColor(R.id.w_range, if ((range ?: 999.0) < 40) 0xFFE5484D.toInt() else 0xFF4CC38A.toInt())
            val level = f.fuelLeftL?.let { (it / Prefs.tankLitres * 100).toInt().coerceIn(0, 100) } ?: 0
            v.setProgressBar(R.id.w_fuel, 100, level, false)
            val last = Db.lastClosedTrip()
            if (last != null) {
                v.setTextViewText(R.id.w_last, "Last drive  %.1f mpg · %.1f mi".format(last.avgMpg(), last.miles))
                val day = java.text.SimpleDateFormat("EEE d MMM, HH:mm", java.util.Locale.UK).format(java.util.Date(last.startMs))
                v.setTextViewText(R.id.w_score, if (last.score >= 0) "Score %.0f · %s".format(last.score, day) else day)
            }
            val open = Intent(ctx, app.afterdrive.ui.MainActivity::class.java)
            v.setOnClickPendingIntent(R.id.w_root,
                PendingIntent.getActivity(ctx, 7, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            mgr.updateAppWidget(ids, v)
        }
    }
}
