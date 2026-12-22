package app.afterdrive.ui

import app.afterdrive.data.Db
import app.afterdrive.data.Prefs
import app.afterdrive.data.Units
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Fmt {
    fun miles(v: Double) = if (v < 10) "%.1f".format(v) else "%.0f".format(v)
    fun money(pounds: Double) = "£%.2f".format(pounds)
    fun mpg(v: Double) = if (v <= 0.0) "--" else "%.1f".format(v)
    fun dur(ms: Long): String {
        val m = ms / 60_000
        return if (m < 60) "$m min" else "${m / 60}h %02dm".format(m % 60)
    }
    fun date(ms: Long): String = SimpleDateFormat("EEE d MMM, HH:mm", Locale.UK).format(Date(ms))
    fun dateShort(ms: Long): String = SimpleDateFormat("d MMM yyyy", Locale.UK).format(Date(ms))
}

enum class Period(val label: String, val days: Int?) {
    SINCE_FILL("Since fill-up", null), LAST_DRIVE("Last drive", null), LAST_DAY("Today", null),
    TWO_WEEKS("Last 2 weeks", 14), YEAR("Last year", 365), ALL("Lifetime", null);
    fun next() = entries[(ordinal + 1) % entries.size]
    /** Blocking (reads the database). */
    fun sinceMs(): Long = when (this) {
        LAST_DRIVE -> Db.lastClosedTrip()?.startMs ?: Db.openTrip()?.startMs ?: 0L
        // "Today" falls back to the most recent day you drove.
        LAST_DAY -> dayStart(Db.trips().firstOrNull()?.startMs ?: System.currentTimeMillis())
        SINCE_FILL -> Db.lastRefuel()?.t ?: 0L
        ALL -> 0L
        else -> System.currentTimeMillis() - days!! * 86_400_000L
    }
    /** Blocking. The label to show: "Today", or the last day driven when that wasn't today. */
    fun displayLabel(): String = if (this != LAST_DAY) label else dayLabel(sinceMs()).let {
        if (it == "Today") it else "Last day driven ($it)"
    }
}

/** Everything the "fuel" tiles need. Blocking — call off the main thread. */
data class FuelSummary(
    val rangeMiles: Double?,
    val fuelLeftL: Double?,
    val fuelPct: Double?,
    val basisMpg: Double,
    val daysSinceFill: Int?,
    val milesSinceFill: Double?,
    val costPerMilePence: Double?,
    /** True when the range uses mpg since a logged fill-up: the figure to trust. */
    val trusted: Boolean = false,
)


fun loadFuelSummary(period: Period = Period.SINCE_FILL): FuelSummary {
    val f = Prefs.fuelFactor
    val last = Db.refuels().firstOrNull()
    val rawSince = last?.let { Prefs.totalRawFuelL - it.totalRawAt }
    val kmSince = last?.let { Prefs.totalKm - it.totalKmAt }
    val milesSince = kmSince?.times(Units.MI_PER_KM)

    // Basis for range: mpg since the last fill-up, else all recorded driving. A single short trip is a
    // poor guide (one cold 1-mile trip read 26 mpg), so it needs 10+ miles; else assume a little under the car's good mpg.
    val all = Db.totalsSince(0)
    val sinceFill = if (milesSince != null && milesSince >= 10 && rawSince != null) Units.mpg(kmSince, rawSince * f) else null
    // The range follows the chosen period's mpg. Since fill-up (10+ miles) is the most trustworthy.
    val periodTotals = if (period == Period.SINCE_FILL) null else Db.totalsSince(period.sinceMs())
    val periodMpg = periodTotals?.takeIf { it.miles >= 0.5 }?.mpg()
    val basis = listOfNotNull(
        if (period == Period.SINCE_FILL) sinceFill else periodMpg,
        sinceFill,
        if (all.miles >= 10) all.mpg() else null,
    ).firstOrNull { it > 5 } ?: app.afterdrive.data.Car.mpgAt(0.9)
    // Since fill-up is the most trustworthy basis, so it is the one shown green on the dashboard.
    val trusted = period == Period.SINCE_FILL

    val tank = Prefs.tankLitres.toDouble()
    val pct = Prefs.lastFuelPct.toDouble().takeIf { it >= 0 }
    // Tank senders often aren't linear (the needle sits high, then falls fast below half), so once
    // a full fill-up is logged, count litres used since then instead of trusting the gauge percentage.
    val lastFull = Db.refuels().firstOrNull { it.full && !it.pending }
    val usedSinceFull = lastFull?.let { (Prefs.totalRawFuelL - it.totalRawAt) * f }
    val left = when {
        usedSinceFull != null -> (tank - usedSinceFull).coerceAtLeast(0.0)
        pct != null -> pct / 100.0 * tank
        else -> null
    }
    val range = left?.let { it / Units.L_PER_UK_GAL * basis }
    val days = last?.let { ((System.currentTimeMillis() - it.t) / 86_400_000L).toInt() }
    val cpm = if (milesSince != null && milesSince > 1 && rawSince != null)
        rawSince * f * Prefs.effectivePricePpl / milesSince else null
    return FuelSummary(range, left, pct, basis, days, milesSince, cpm, trusted)
}

/** Opens the Android share sheet for a file (email it, WhatsApp it, save to Drive...). */
fun shareFile(ctx: android.content.Context, f: java.io.File, mime: String = "text/csv") {
    val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    val i = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = mime
        putExtra(android.content.Intent.EXTRA_STREAM, uri)
        putExtra(android.content.Intent.EXTRA_SUBJECT, f.name)
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(android.content.Intent.createChooser(i, "Send ${f.name}").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
}
