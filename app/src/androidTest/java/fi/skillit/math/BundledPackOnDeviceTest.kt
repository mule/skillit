package fi.skillit.math

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import fi.skillit.math.ui.MathEnvironment
import fi.skillit.mathgen.MathGen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Loads the bundled pack through the real Android loader, on Android's ICU regex engine.
 *
 * JVM and Robolectric tests use java.util.regex, which accepts an unescaped `}` and other syntax that ICU rejects.
 * A mathgen pattern like that made every word problem fail on the Tab S9, while all JVM tests passed. Pack import
 * then rejects the whole pack (answers are always recomputed), so the child saw "Kertolaskuseikkailua ei voitu avata."
 * This test is what catches that class of bug in CI's emulator job.
 */
class BundledPackOnDeviceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun bundledPackLoadsThroughTheRealLoader() = runBlocking {
        val course = MathEnvironment.android(context).loadCourse()
        assertTrue("pack has lessons", course.stops.isNotEmpty())
    }

    @Test fun everyBundledPackAssetParsesOnDevice() {
        val packs = context.assets.list("packs").orEmpty().filter { it.endsWith(".json") }
        assertTrue("at least one bundled pack", packs.isNotEmpty())
        for (name in packs) {
            val text = context.assets.open("packs/$name").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val pack = MathGen.parsePack(text)
            assertTrue("$name has exercises", pack.units.any { it.exercises.isNotEmpty() })
        }
    }
}
