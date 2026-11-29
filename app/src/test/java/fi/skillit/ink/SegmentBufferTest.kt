package fi.skillit.ink

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class SegmentBufferTest {
    @Test fun polylineBecomesDrawLinesSegments() {
        val b = SegmentBuffer().apply { add(0f, 0f); add(1f, 2f); add(3f, 4f) }
        // A zero-length first segment (the tap dot), then one segment per step.
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 1f, 2f, 1f, 2f, 3f, 4f), b.toArray(), 0f)
    }

    @Test fun aTapIsOneDot() {
        assertArrayEquals(floatArrayOf(5f, 6f, 5f, 6f), SegmentBuffer().apply { add(5f, 6f) }.toArray(), 0f)
    }

    @Test fun growsPastItsInitialCapacityAndClears() {
        val b = SegmentBuffer()
        repeat(1000) { b.add(it.toFloat(), 0f) }
        assertEquals(4000, b.size)
        assertEquals(998f, b.array[3996]); assertEquals(999f, b.array[3998])
        b.clear(); b.add(7f, 7f)
        assertArrayEquals(floatArrayOf(7f, 7f, 7f, 7f), b.toArray(), 0f)
    }
}
