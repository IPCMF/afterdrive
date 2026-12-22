package app.afterdrive

import androidx.compose.ui.graphics.Color
import app.afterdrive.ui.ChartDot
import app.afterdrive.ui.axisTicks
import app.afterdrive.ui.trendOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AxisChartTest {
    private fun d(x: Double, y: Double, w: Double = 1.0) = ChartDot(x, y, Color.White, weight = w)

    @Test fun ticksAreRoundAndCoverTheData() {
        assertEquals(listOf(-10.0, -5.0, 0.0, 5.0, 10.0), axisTicks(-8.0, 8.0, 4))
        for ((lo, hi) in listOf(11.6 to 13.2, 44.0 to 57.0, 0.0 to 15.0, 5.0 to 5.0)) {
            val t = axisTicks(lo, hi)
            assertTrue(t.size >= 2 && t.first() <= lo + 1e-6 && t.last() >= hi - 1e-6)
        }
    }

    @Test fun trendFollowsTheLine() {
        val t = trendOf(listOf(d(0.0, 40.0), d(5.0, 45.0, 3.0), d(10.0, 50.0)))!!
        assertEquals(1.0, t.b, 1e-9); assertEquals(40.0, t.a, 1e-9)
    }

    @Test fun noTrendWithoutSpread() { assertNull(trendOf(listOf(d(5.0, 40.0), d(5.0, 50.0)))) }
}
