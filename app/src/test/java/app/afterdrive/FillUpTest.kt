package app.afterdrive

import app.afterdrive.data.Db
import app.afterdrive.data.Place
import app.afterdrive.data.Places
import app.afterdrive.data.Prefs
import app.afterdrive.data.Units
import app.afterdrive.service.FuelWatch
import app.afterdrive.service.TripRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ending trips by hand, at the pump and at home, using invented drives in the North Sea. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FillUpTest {
    private val rec = TripRecorder()
    private val now0 = System.currentTimeMillis() - 30 * 60_000L

    /** Drives [sec] seconds at 60 km/h, 0.001 L/s: 1 km a minute. Returns the time it ended. */
    private fun drive(from: Long, sec: Int, lat0: Double = 56.0): Long {
        for (i in 0 until sec) {
            val t = from + i * 1000L
            rec.ensureTrip(t, 13.0, 50.0)
            rec.add(t, 1.0, 60.0, 2000.0, 80.0, 0.001, 50.0, lat0 + i * 0.00015, 3.0, 50.0)
        }
        return from + sec * 1000L
    }

    @Test fun fillUpDuringAStopSplitsTheTrip() {
        val stop = drive(now0, 300); rec.pause()
        val restart = stop + 5 * 60_000L
        val raw0 = Prefs.totalRawFuelL; val km0 = Prefs.totalKm
        drive(restart, 120)
        assertEquals("one trip before the split", 1, Db.trips().size)
        val (raw, km) = rec.splitAtFillUp(restart)
        assertEquals(0.12, raw, 0.002); assertEquals(2.0, km, 0.04)
        val id = Db.addRefuel(true, restart - 1000, raw, km)
        val r = Db.refuels().single { it.id == id }
        assertEquals("tank starts at the pump", raw0, r.totalRawAt, 0.002); assertEquals(km0, r.totalKmAt, 0.04)
        val trips = Db.trips().sortedBy { it.startMs }
        assertEquals(2, trips.size)
        assertFalse(trips[0].open); assertTrue(trips[1].open)
        assertEquals(7.0, trips.sumOf { it.distKm }, 0.001); assertEquals(0.42, trips.sumOf { it.rawFuelL }, 0.0001)
        assertEquals(5.0, trips[0].distKm, 0.04); assertEquals(stop - 1000, trips[0].endMs); assertEquals(restart, trips[1].startMs)
        assertEquals(300, Db.samples(trips[0].id).size); assertEquals(120, Db.samples(trips[1].id).size)
        // Recording carries on in the new trip.
        drive(restart + 120_000, 60)
        assertEquals(trips[1].id, rec.trip!!.id); assertEquals(3.0, rec.trip!!.distKm, 0.04)
        assertEquals(2, Db.trips().size)
    }

    @Test fun tappingAtThePumpEndsTheTrip() {
        val stop = drive(now0, 300); rec.pause()
        rec.logFillUp(stop + 60_000)
        assertNull(Db.openTrip()); assertEquals(1, Db.trips().size); assertNotNull(Db.pendingRefuel())
        val restart = stop + 240_000
        drive(restart, 60)
        assertEquals(2, Db.trips().size)
        // The app then notices the gauge too: nothing changes.
        assertEquals(1.0, rec.splitAtFillUp(restart).second, 0.02); assertEquals(2, Db.trips().size)
        // Tapping twice is still one fill-up.
        rec.logFillUp(restart + 60_000); assertEquals(1, Db.refuels().size)
    }

    @Test fun tappingAfterDrivingOffCutsAtTheStop() {
        val now = System.currentTimeMillis()
        val stop = drive(now - 15 * 60_000L, 300); rec.pause()
        val restart = stop + 300_000
        drive(restart, 200)
        rec.logFillUp(now)
        val t = Db.trips().sortedBy { it.startMs }
        assertEquals(2, t.size); assertEquals(restart, t[1].startMs); assertTrue(Db.lastRefuel()!!.t in stop..restart)
    }

    @Test fun saveEndsTheTripAndTheNextDriveIsNew() {
        val a = drive(now0, 120)
        assertTrue(rec.saveNow()); assertNull(Db.openTrip())
        drive(a, 60)
        assertEquals(2, Db.trips().size)
        rec.pause(); rec.saveNow()
        assertFalse("nothing left to save", rec.saveNow())
    }

    @Test fun engineOffAtHomeEndsTheTripElsewhereDoesNot() {
        Places.all = listOf(Place("Home", 56.02, 3.0))
        drive(now0, 60, 56.1)
        assertFalse(rec.engineOff(56.1, 3.0)); assertNotNull(Db.openTrip())
        assertFalse("no GPS fix", rec.engineOff(0.0, 0.0))
        assertTrue(rec.engineOff(56.0205, 3.0005)); assertNull(Db.openTrip())
        assertEquals(1, Db.trips().size)
    }

    @Test fun gaugeRiseIsAFillUpEvenIfItIsSlow() {
        val w = FuelWatch(20.0, 0)
        assertEquals(FuelWatch.Result.WAIT, w.check(1000, listOf(99.0, 99.0)))
        assertEquals(FuelWatch.Result.WAIT, w.check(5000, listOf(20.0, 21.0, 20.0)))
        assertEquals(FuelWatch.Result.FILLED, w.check(40_000, listOf(21.0, 60.0, 80.0, 99.0, 99.0)))
        assertEquals(FuelWatch.Result.NO_CHANGE, w.check(120_000, listOf(22.0, 25.0, 23.0)))
        assertEquals(FuelWatch.Result.NO_CHANGE, FuelWatch(-1.0, 0).check(1000, listOf(99.0, 99.0, 99.0)))
    }

    @Test fun receiptCalibratesAndAllowsForMissedMiles() {
        val first = Db.addRefuel(true, now0); Db.completeRefuel(first, 30.0, 140.0, true)
        assertEquals("first tank can't calibrate", 1f, Prefs.fuelFactor, 0f)
        Prefs.totalRawFuelL += 25.0; Prefs.totalKm += 300 / Units.MI_PER_KM
        val second = Db.addRefuel(true, now0 + 1000)
        Db.completeRefuel(second, 27.5, 150.0, true)
        assertEquals(1.1f, Prefs.fuelFactor, 0.001f)
        // The dash says 330: the app missed 30 miles, so its own estimate was better than it looked.
        Db.completeRefuel(second, 27.5, 150.0, true, 330.0)
        assertEquals(1.0f, Prefs.fuelFactor, 0.001f)
        val r = Db.lastRefuel()!!
        assertEquals(330 / (27.5 / Units.L_PER_UK_GAL), Db.tankMpg(r)!!, 0.01)
        // A figure that can't be right is ignored; one slightly different is just the odometer.
        assertNull(Db.rawForTank(25.0, 300.0, 3300.0)); assertEquals(25.0, Db.rawForTank(25.0, 300.0, 305.0)!!, 0.0)
        Db.completeRefuel(second, 27.5, 150.0, false)
        assertEquals("part fill", 1f, Prefs.fuelFactor, 0f)
    }

    @Test fun olderTripsAcrossAFillUpAreSplitOnce() {
        val stop = drive(now0, 300); rec.pause()
        val id = Db.addRefuel(true, stop + 120_000)
        drive(stop + 500_000, 200); rec.saveNow()
        Db.setRestVolts(Db.trips().single().id, 12.4)
        assertEquals(1, Db.trips().size)
        val km = Db.trips().sumOf { it.distKm }
        assertEquals(1, TripRecorder.splitOldFillUps()); assertEquals(0, TripRecorder.splitOldFillUps())
        assertEquals(2, Db.trips().size); assertTrue(Db.trips().none { it.open })
        assertEquals(km, Db.trips().sumOf { it.distKm }, 0.001); assertTrue(id > 0)
        assertEquals(listOf(0.0, 12.4), Db.trips().sortedBy { it.startMs }.map { Db.restVolts(it.id) })
    }

    @Test fun aLegWithoutGpsShowsNoRoute() {
        for (i in 0 until 60) { val t = now0 + i * 1000L; rec.ensureTrip(t, 13.0, 20.0); rec.add(t, 1.0, 60.0, 2000.0, 80.0, 0.001, 50.0, 0.0, 0.0, 20.0) }
        rec.pause()
        drive(now0 + 400_000, 120); rec.saveNow()
        Db.addRefuel(true, now0 + 200_000)
        assertEquals(1, TripRecorder.splitOldFillUps())
        val t = Db.trips().sortedBy { it.startMs }
        assertNull(t[0].preview); assertNotNull(t[1].preview)
        // A route left over from an earlier split is cleared too.
        Db.updateTrip(t[0].id, t[0].copy(preview = t[1].preview)); TripRecorder.recalculate(t[0].id)
        assertNull(Db.trip(t[0].id)!!.preview)
    }
}
