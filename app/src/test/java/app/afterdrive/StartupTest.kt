package app.afterdrive

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import app.afterdrive.data.Prefs
import app.afterdrive.service.ObdService
import app.afterdrive.ui.MainActivity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Opens the app on old and new Android versions and on small, large-text and tablet screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StartupTest {
    private fun open(name: String): View {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        repeat(12) { Thread.sleep(40); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200)) }
        val v = a.window.decorView
        assertTrue(v.width > 0 && v.height > 0)
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        val dir = File("build/startup").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
        return v
    }

    @Test @Config(sdk = [23, 28, 31, 34], qualifiers = "w360dp-h640dp-xhdpi")
    fun firstRunOpens() { open("setup-${android.os.Build.VERSION.SDK_INT}") }

    @Test @Config(sdk = [23, 28, 31, 34], qualifiers = "w360dp-h640dp-xhdpi")
    fun dashboardOpensWithNoPermissions() { Prefs.setupDone = true; open("dash-${android.os.Build.VERSION.SDK_INT}") }

    @Test @Config(sdk = [28], qualifiers = "w320dp-h480dp-hdpi", fontScale = 1.3f)
    fun tinyScreenWithLargeText() { Prefs.setupDone = true; open("tiny") }

    @Test @Config(sdk = [28], qualifiers = "w640dp-h360dp-land-xhdpi")
    fun landscape() { Prefs.setupDone = true; open("land") }

    @Test @Config(sdk = [34], qualifiers = "w800dp-h1280dp-xhdpi")
    fun tablet() { Prefs.setupDone = true; open("tablet") }

    /** Android 12+ kills an app whose Bluetooth service starts before "nearby devices" is allowed. */
    @Test @Config(sdk = [34])
    fun serviceWaitsForBluetoothPermission() {
        val app = RuntimeEnvironment.getApplication()
        Prefs.setupDone = true
        ObdService.start(app)
        assertTrue(shadowOf(app).nextStartedService == null)
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        ObdService.start(app)
        assertFalse(shadowOf(app).nextStartedService == null)
    }
}
