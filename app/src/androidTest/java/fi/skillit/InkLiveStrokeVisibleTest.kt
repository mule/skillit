package fi.skillit

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import fi.skillit.ink.DigitInkView
import fi.skillit.ink.InkBoxes
import fi.skillit.ink.InkBoxesController
import org.junit.Assert.assertTrue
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

    private fun event(down: Long, action: Int, x: Float, y: Float): MotionEvent {
        val props = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS }
        val coords = MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = .6f; size = .1f }
        return MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, arrayOf(props), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, 0x1002 or 0x4000, 0)
    }

    /** Pixels inside the view's on-screen rect that look like ink (dark green-black brush). */
    private fun inkPixels(shot: Bitmap): Int {
        val loc = IntArray(2)
        rule.runOnUiThread { view.getLocationOnScreen(loc) }
        var n = 0
        for (y in loc[1] + 8 until (loc[1] + view.height - 8).coerceAtMost(shot.height))
            for (x in loc[0] + 8 until (loc[0] + view.width - 8).coerceAtMost(shot.width)) {
                val c = shot.getPixel(x, y)
                if (Color.red(c) < 70 && Color.green(c) < 80 && Color.blue(c) < 80) n++
            }
        return n
    }

    private fun screenshot(): Bitmap {
        rule.waitForIdle()
        SystemClock.sleep(150) // let the frame with the latest MOVE reach the display
        return InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()!!
    }

    @Test fun strokeIsVisibleBeforeThePenLifts() {
        rule.setContent { SkillitTheme { InkBoxes(3, controller, boxSize = 150.dp) } }
        rule.waitForIdle()
        val before = inkPixels(screenshot())

        val down = SystemClock.uptimeMillis()
        val x = view.row.let { it.boxLeft(0) + it.boxWidth / 2 }
        val h = view.height.toFloat()
        rule.runOnUiThread {
            view.dispatchTouchEvent(event(down, MotionEvent.ACTION_DOWN, x, h * .2f))
            for (i in 1..12) view.dispatchTouchEvent(event(down, MotionEvent.ACTION_MOVE, x, h * (.2f + .6f * i / 12)))
        }
        val during = inkPixels(screenshot())
        rule.runOnUiThread { view.dispatchTouchEvent(event(down, MotionEvent.ACTION_UP, x, h * .8f)) }
        val after = inkPixels(screenshot())

        // A 0.6 × box-height line with a ~4.5 dp brush is hundreds of pixels. Require a clear signal mid-stroke.
        assertTrue("ink visible while the pen is down: before=$before during=$during after=$after", during - before > 150)
        assertTrue("ink still visible after lifting: before=$before after=$after", after - before > 150)
    }
}
