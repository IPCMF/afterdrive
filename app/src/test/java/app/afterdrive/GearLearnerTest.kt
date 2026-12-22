package app.afterdrive

import app.afterdrive.data.GearLearner
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class GearLearnerTest {
    /** Made-up drives: steady spells in each gear, with clutch slip in between. */
    private fun drive(ratios: DoubleArray, spells: Int): List<GearLearner.Row> {
        val rnd = Random(7); val out = ArrayList<GearLearner.Row>(); var t = 0L
        repeat(spells) {
            val g = rnd.nextInt(ratios.size); var rpm = rnd.nextDouble(1300.0, 2800.0)
            repeat(4 + g * 6) {
                t += 1000; rpm += rnd.nextDouble(-60.0, 60.0)
                out += GearLearner.Row(1, t, ratios[g] * rpm / 1000 * rnd.nextDouble(0.992, 1.008), rpm)
            }
            repeat(3) { t += 1000; out += GearLearner.Row(1, t, rnd.nextDouble(10.0, 90.0), rnd.nextDouble(1100.0, 3000.0)) }
        }
        return out
    }

    @Test fun findsFiveSpeed() {
        val r = doubleArrayOf(7.7, 14.2, 21.8, 29.0, 34.9)
        assertArrayEquals(r, GearLearner.learn(drive(r, 250), 5)!!, 0.5)
    }

    @Test fun findsSixSpeed() {
        val r = doubleArrayOf(7.9, 14.5, 22.0, 30.0, 38.0, 46.0)
        assertArrayEquals(r, GearLearner.learn(drive(r, 250), 6)!!, 0.6)
    }

    @Test fun saysNothingWithoutEnoughData() =
        assertNull(GearLearner.learn(drive(doubleArrayOf(7.7, 14.2, 21.8, 29.0, 34.9), 10), 5))

    @Test fun ignoresAutomatics() = assertNull(GearLearner.learn(emptyList(), 0))
}
