package com.music.bitchord.ui.player

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SteppedMotionTest {
    @Test
    fun `a fade starts and ends exactly where the smooth one does`() {
        assertEquals(0f, steppedFade(0f, 3))
        assertEquals(1f, steppedFade(1f, 3))
        assertEquals(4, (0..100).map { steppedFade(it / 100f, 3) }.distinct().size)
    }

    @Test
    fun `the drift never strays a pixel from the smooth one, and is drawn far less often`() {
        val phases = (0..960).map { it / 960f * 1.41f } // 8 s at 120 Hz
        phases.forEach { assertTrue(abs(steppedDrift(it) - it) <= 0.0066f) }
        assertTrue(phases.map(::steppedDrift).distinct().size < 230)
    }
}
