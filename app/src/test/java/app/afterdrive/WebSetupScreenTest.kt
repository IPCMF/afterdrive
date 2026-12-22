package app.afterdrive

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.afterdrive.sync.SetupCode
import app.afterdrive.sync.WebSync
import app.afterdrive.ui.C
import app.afterdrive.ui.WebSyncCard
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WebSetupScreenTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun save(name: String, dialog: Boolean) {
        rule.waitForIdle()
        val v = if (dialog) org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView else rule.activity.window.decorView
        val img = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(img)) }
        File("build/startup").mkdirs()
        File("build/startup/$name.png").outputStream().use { img.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun show(name: String) {
        WebSync.init(RuntimeEnvironment.getApplication())
        rule.setContent { Box(Modifier.background(C.bg)) { WebSyncCard() } }
        save("$name-form", false)
    }

    @Test @Config(sdk = [28], qualifiers = "w360dp-h640dp-xhdpi")
    fun form() { WebSync.init(RuntimeEnvironment.getApplication()); WebSync.repo = ""; show("web"); rule.onNodeWithText("Get a token").assertExists(); rule.onNodeWithText("Paste token").assertExists() }

    private fun code(name: String) {
        WebSync.init(RuntimeEnvironment.getApplication()); WebSync.repo = "local/test"
        show(name)
        rule.onNodeWithText("Set up a device").performClick()
        val c = SetupCode.pretty(WebSync.setupCode)
        rule.onNodeWithText(c.take(9)).assertExists(); rule.onNodeWithText(c.drop(10)).assertExists()
        save("$name-code", true)
        rule.onNodeWithText("Use a QR code instead").performClick()
        rule.onNodeWithContentDescription("Setup QR code").assertExists()
        WebSync.repo = ""
    }

    @Test @Config(sdk = [28], qualifiers = "w360dp-h640dp-xhdpi") fun codeScreen() = code("web360")
    @Test @Config(sdk = [28], qualifiers = "w320dp-h480dp-hdpi", fontScale = 1.3f) fun codeOnTinyScreen() = code("web320")
}
