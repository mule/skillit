package fi.skillit

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import fi.skillit.ink.DigitInkView
import fi.skillit.ink.FRONT_BUFFERED_INK
import fi.skillit.ink.InkBoxes
import fi.skillit.ink.InkBoxesController
import fi.skillit.ink.isEmulator
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The child must see ink under the pen tip *while writing*, not only after lifting the pen.
 *
 * Checks real screen pixels (UiAutomation screenshot = what SurfaceFlinger composites, front-buffered layers included)
 * with the pen still down. An earlier test only checked that the low-latency layer existed; on the Tab S9 it existed
 * but showed nothing mid-stroke (see FRONT_BUFFERED_INK).
 */
class InkLiveStrokeVisibleTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val controller = InkBoxesController()
    private val view: DigitInkView get() = controller.view!!

    @Before fun lightWindowOnly() {
        // The ink filter looks for the dark brush on a light window; a forced-dark window would invert both.
        val night = InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        assumeFalse("dark mode inverts the colours this test looks for", night == Configuration.UI_MODE_NIGHT_YES)
    }

    private fun event(down: Long, action: Int, x: Float, y: Float): MotionEvent {
        val props = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS }
        val coords = MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = .6f; size = .1f }
        return MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, arrayOf(props), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, 0x1002 or 0x4000, 0)
    }

    /** Pixels inside the view's on-screen rect that look like ink (dark green-black brush). */
    private fun inkPixels(shot: Bitmap): Int {
        val loc = IntArray(2)
        var w = 0; var h = 0
        rule.runOnUiThread { view.getLocationOnScreen(loc); w = view.width; h = view.height }
        var n = 0
        for (y in (loc[1] + 8).coerceAtLeast(0) until (loc[1] + h - 8).coerceAtMost(shot.height))
            for (x in (loc[0] + 8).coerceAtLeast(0) until (loc[0] + w - 8).coerceAtMost(shot.width)) {
                val c = shot.getPixel(x, y)
                if (Color.red(c) < 70 && Color.green(c) < 80 && Color.blue(c) < 80) n++
            }
        return n
    }

    private fun shotInk(): Int {
        rule.waitForIdle()
        return inkPixels(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()!!)
    }

    /**
     * Polls screenshots until at least [atLeast] ink pixels show, for up to [timeoutMs]. An empty front buffer stays
     * empty however long we wait, so polling still catches the bug and only removes the frame-timing race.
     */
    private fun awaitInk(atLeast: Int, timeoutMs: Long = 2_000): Int {
        val until = SystemClock.uptimeMillis() + timeoutMs
        var n = shotInk()
        while (n < atLeast && SystemClock.uptimeMillis() < until) { SystemClock.sleep(100); n = shotInk() }
        return n
    }

    /** DOWN plus 12 MOVEs down the middle of box 0. The pen is NOT lifted. Returns the down time. */
    private fun penDownAndMove(): Long {
        val down = SystemClock.uptimeMillis()
        rule.runOnUiThread {
            val x = view.row.let { it.boxLeft(0) + it.boxWidth / 2 }
            val h = view.height.toFloat()
            view.dispatchTouchEvent(event(down, MotionEvent.ACTION_DOWN, x, h * .2f))
            for (i in 1..12) view.dispatchTouchEvent(event(down, MotionEvent.ACTION_MOVE, x, h * (.2f + .6f * i / 12)))
        }
        return down
    }

    private fun penUp(down: Long) = rule.runOnUiThread {
        val x = view.row.let { it.boxLeft(0) + it.boxWidth / 2 }
        view.dispatchTouchEvent(event(down, MotionEvent.ACTION_UP, x, view.height * .8f))
    }

    /** A 0.6 × box-height line with a ~4.5 dp brush is hundreds of pixels; require a clear signal. */
    private val minInk = 150

    private fun assertInkWhileWritingAndAfter() {
        val before = shotInk()
        val down = penDownAndMove()
        val during = awaitInk(before + minInk)
        assertTrue("ink visible while the pen is down: before=$before during=$during", during - before >= minInk)
        penUp(down)
        val after = awaitInk(before + minInk)
        assertTrue("ink still visible after lifting: before=$before after=$after", after - before >= minInk)
    }

    @Test fun strokeIsVisibleBeforeThePenLifts() {
        rule.setContent { SkillitTheme { InkBoxes(3, controller, boxSize = 150.dp) } }
        rule.waitForIdle()
        assertInkWhileWritingAndAfter()
    }

    /**
     * The front-buffered path, reproducing what broke it on the Tab S9: the layer is created at one size and the view
     * then shrinks (as a freeform window did). Runs only when FRONT_BUFFERED_INK is on, on a real device. With the
     * flag off there is nothing to test, and on emulators the front buffer crashes hwui.
     */
    @Test fun frontBufferedStrokeIsVisibleAfterTheViewShrinks() {
        assumeTrue("front-buffered ink is off (FRONT_BUFFERED_INK)", FRONT_BUFFERED_INK)
        assumeFalse("no front buffer on emulators", isEmulator())
        var size by mutableStateOf<Dp>(200.dp)
        rule.setContent { SkillitTheme { InkBoxes(3, controller, boxSize = size, lowLatency = true) } }
        rule.waitForIdle()
        assertTrue("front-buffered layer attached", view.hasLiveLayer)
        size = 150.dp
        rule.waitForIdle()
        assertInkWhileWritingAndAfter()
    }
}
