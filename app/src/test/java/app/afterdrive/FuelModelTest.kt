package app.afterdrive

import app.afterdrive.obd.Fuel
import app.afterdrive.obd.FuelMethod
import app.afterdrive.obd.FuelModel
import app.afterdrive.obd.Pid
import app.afterdrive.obd.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelModelTest {
    private fun lph(r: Reading, l: Double = 0.999, f: Fuel = Fuel.E10) = FuelModel.fuelLps(r, l, f) * 3600

    @Test fun picksBestMethodTheCarSupports() {
        assertEquals(FuelMethod.FUEL_RATE, FuelModel.pickMethod(setOf(Pid.FUEL_RATE, Pid.MAF, Pid.MAP)))
        assertEquals(FuelMethod.MAF, FuelModel.pickMethod(setOf(Pid.MAF, Pid.MAP)))
        assertEquals(FuelMethod.SPEED_DENSITY, FuelModel.pickMethod(setOf(Pid.MAP)))
        assertEquals(FuelMethod.LOAD, FuelModel.pickMethod(emptySet()))
    }

    @Test fun speedDensityMatchesHandCalculation() {
        // 40 kPa, 2000 rpm, 20°C, 0.999 L: air 6.73 g/s, /14.1 /745 = 2.31 L/h
        assertEquals(2.31, lph(Reading(2000.0, 60.0, 20.0, mapKpa = 40.0, lambda = 1.0)), 0.03)
    }

    @Test fun mafIgnoresEngineSize() {
        val r = Reading(2000.0, 60.0, mafGs = 10.0, lambda = 1.0)
        assertEquals(10 / 14.1 / 745 * 3600, lph(r), 1e-6)
        assertEquals(lph(r, 1.0), lph(r, 3.0), 1e-9)
    }

    @Test fun reportedRateIsUsedAsIs() = assertEquals(5.0, lph(Reading(2000.0, 60.0, fuelRateLph = 5.0)), 1e-9)

    @Test fun coastingInGearBurnsNothing() {
        assertTrue(FuelModel.isFuelCut(Reading(2000.0, 60.0, mapKpa = 20.0, lambda = 2.0), Fuel.E10))
        assertEquals(0.0, lph(Reading(2000.0, 60.0, mapKpa = 20.0, lambda = 2.0)), 0.0)
        // MAF car without lambda or MAP: open loop at low load
        assertTrue(FuelModel.isFuelCut(Reading(2000.0, 60.0, mafGs = 3.0, load = 10.0, fuelStatus = 4), Fuel.E10))
        assertFalse(FuelModel.isFuelCut(Reading(2000.0, 60.0, mafGs = 40.0, load = 95.0, fuelStatus = 4), Fuel.E10))
    }

    @Test fun lowPressureAloneIsNotCoastingWhenLambdaSaysFuelling() =
        assertFalse(FuelModel.isFuelCut(Reading(2500.0, 110.0, mapKpa = 21.0, lambda = 1.0), Fuel.E10))

    @Test fun leanDieselCruiseIsNotTreatedAsFuelCut() {
        val r = Reading(1800.0, 90.0, mafGs = 25.0, lambda = 2.5, load = 40.0)
        assertFalse(FuelModel.isFuelCut(r, Fuel.DIESEL))
        assertEquals(25 / (14.5 * 2.5) / 832 * 3600, lph(r, 1.6, Fuel.DIESEL), 1e-6)
    }

    @Test fun dieselWithoutLambdaFollowsLoad() {
        val lo = lph(Reading(1800.0, 90.0, mafGs = 25.0, load = 20.0), 1.6, Fuel.DIESEL)
        val hi = lph(Reading(1800.0, 90.0, mafGs = 25.0, load = 80.0), 1.6, Fuel.DIESEL)
        assertEquals(4.0, hi / lo, 1e-6)
    }

    @Test fun stoppedEngineBurnsNothing() = assertEquals(0.0, lph(Reading(0.0, 0.0, mapKpa = 100.0)), 0.0)
}
