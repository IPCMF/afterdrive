package app.afterdrive

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import app.afterdrive.ui.HoldButton
import app.afterdrive.ui.HoldIconButton
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Deleting needs a full hold: a tap or a hold that's let go early must do nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 34])
class HoldButtonTest {
    @get:Rule val rule = createComposeRule()

    private fun check(node: () -> androidx.compose.ui.test.SemanticsNodeInteraction, count: () -> Int) {
        // Otherwise the test clock runs ahead while the button animates, and every press becomes a full hold.
        rule.mainClock.autoAdvance = false
        node().performTouchInput { click() }
        rule.mainClock.advanceTimeBy(3000)
        assertEquals("tap", 0, count())

        node().performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(600)
        node().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(3000)
        assertEquals("early release", 0, count())

        node().performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(3000)
        node().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(3000)
        assertEquals("full hold", 1, count())
    }

    @Test fun textButton() {
        var n = 0
        rule.setContent { Column { HoldButton("Hold to delete") { n++ } } }
        check({ rule.onNodeWithText("Hold to delete") }) { n }
    }

    @Test fun iconButton() {
        var n = 0
        rule.setContent { Column { HoldIconButton(Icons.Outlined.Delete, "Hold to delete trip") { n++ } } }
        check({ rule.onNodeWithContentDescription("Hold to delete trip") }) { n }
    }
}
