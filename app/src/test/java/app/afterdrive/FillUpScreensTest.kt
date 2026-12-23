package app.afterdrive

import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import app.afterdrive.data.Db
import app.afterdrive.data.Prefs
import app.afterdrive.data.Trip
import app.afterdrive.data.Units
import app.afterdrive.ui.C
import app.afterdrive.ui.EndPlacesCard
import app.afterdrive.ui.Receipts
import app.afterdrive.ui.TripsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FillUpScreensTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun save(name: String) {
        val v = rule.activity.window.decorView
        val img = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(img)) }
        File("build/startup").mkdirs()
        File("build/startup/$name.png").outputStream().use { img.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun pump() = repeat(20) { rule.mainClock.advanceTimeBy(50); Thread.sleep(15) }

    private fun trips(name: String) {
        val t = System.currentTimeMillis()
        Db.insertTrip(Trip(startMs = t - 9e6.toLong(), endMs = t - 8e6.toLong(), lastActiveMs = t - 8e6.toLong(), distKm = 12.0, rawFuelL = 0.6, pricePpl = 140.0, open = false))
        Db.insertTrip(Trip(startMs = t - 600_000, endMs = t, lastActiveMs = t, distKm = 9.0, rawFuelL = 0.45, pricePpl = 140.0))
        rule.mainClock.autoAdvance = false
        rule.setContent { Column(Modifier.background(C.bg)) { TripsScreen({}, {}) } }
        pump()
        val b = rule.onNodeWithContentDescription("Hold to save trip").assertExists()
        save(name)
        // A tap or a short press does nothing.
        b.performTouchInput { down(center) }; rule.mainClock.advanceTimeBy(500); save("$name-held"); b.performTouchInput { up() }; pump()
        assertNotNull(Db.openTrip())
        b.performTouchInput { down(center) }; rule.mainClock.advanceTimeBy(1400); b.performTouchInput { up() }
        pump(); pump()
        assertNull(Db.openTrip()); assertEquals(2, Db.trips().size)
    }
    @Test @Config(sdk = [28], qualifiers = "w360dp-h720dp-xhdpi") fun saveButton() = trips("save360")
    @Test @Config(sdk = [28], qualifiers = "w320dp-h480dp-hdpi", fontScale = 1.3f) fun saveButtonTiny() = trips("save320")

    @Test @Config(sdk = [28], qualifiers = "w360dp-h720dp-xhdpi")
    fun receipt() {
        val t = System.currentTimeMillis()
        Db.completeRefuel(Db.addRefuel(true, t - 9e8.toLong()), 30.0, 140.0, true)
        Prefs.totalRawFuelL += 25.0; Prefs.totalKm += 300 / Units.MI_PER_KM
        Db.completeRefuel(Db.addRefuel(true, t - 1000), 27.5, 139.9, true, 312.0)
        Db.addRefuel(true, t)
        rule.mainClock.autoAdvance = false
        rule.setContent { Column(Modifier.background(C.bg)) { Receipts(Db.refuels()); EndPlacesCard() } }
        pump()
        rule.onNodeWithText("Tap to add litres and cost").assertExists()
        rule.onNodeWithText("27.50 L · 139.9p/L · 312 mi").assertExists(); rule.onNodeWithText("51.6 mpg").assertExists()
        save("receipts")
    }

    /** Pop-ups are only drawn, not typed into: the simulator never settles with a text field open in one. */
    private fun drawDialog(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { rule.activity.setContent { content() } }
        repeat(20) { rule.mainClock.advanceTimeBy(50); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)); Thread.sleep(15) }
        val v = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
        val img = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(img))
        File("build/startup/$name.png").outputStream().use { img.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun form(name: String) {
        val t = System.currentTimeMillis()
        Db.completeRefuel(Db.addRefuel(true, t - 9e8.toLong()), 30.0, 140.0, true)
        Prefs.totalKm += 300 / Units.MI_PER_KM
        Db.completeRefuel(Db.addRefuel(true, t), 27.5, 139.9, true, 312.0)
        drawDialog(name) { app.afterdrive.ui.AfterdriveTheme { app.afterdrive.ui.RefuelDialog(Db.lastRefuel()!!) {} } }
    }
    @Test @Config(sdk = [28], qualifiers = "w360dp-h720dp-xhdpi") fun receiptForm() = form("form360")
    @Test @Config(sdk = [28], qualifiers = "w320dp-h480dp-hdpi", fontScale = 1.3f) fun receiptFormTiny() = form("form320")
}
