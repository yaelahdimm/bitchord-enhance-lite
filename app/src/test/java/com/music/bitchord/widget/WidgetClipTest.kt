package com.music.bitchord.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class WidgetClipTest {

    @Test
    fun `the loop ends where it begins`() {
        assertEquals(WidgetClip.Mix(4, 4, 0f), WidgetClip.mix(0, loop = 10, dissolve = 4))
        // Four pictures dissolving into captures 0 to 3; capture 4 is the first of the loop.
        assertEquals(WidgetClip.Mix(10, 0, 0.2f), WidgetClip.mix(6, loop = 10, dissolve = 4))
        assertEquals(WidgetClip.Mix(13, 3, 0.8f), WidgetClip.mix(9, loop = 10, dissolve = 4))
    }

    @Test
    fun `every picture of the loop was captured`() {
        for (index in 0 until WidgetClip.LOOP) {
            val mix = WidgetClip.mix(index)
            assertTrue(mix.first in 0 until WidgetClip.CAPTURED && mix.second in 0 until WidgetClip.CAPTURED)
        }
    }

    @Test
    fun `any widget's loop fits the memory set for it and keeps its shape`() {
        for ((width, height) in listOf(480 to 480, 1100 to 520, 520 to 1100, 200 to 150)) {
            val (w, h) = WidgetClip.size(width, height)
            assertTrue(w.toLong() * h * 2 * WidgetClip.LOOP <= WidgetClip.MAX_BYTES)
            assertEquals(width.toFloat() / height, w.toFloat() / h, 0.02f)
        }
        assertEquals(200 to 150, WidgetClip.size(200, 150))
    }

    @Test
    fun `a clip fills the widget from its centre, whichever way it is longer`() {
        assertEquals(1f to 1f, WidgetClip.shown(640, 640, 320, 320))
        assertEquals(1f to 0.5f, WidgetClip.shown(640, 640, 400, 200))
        assertEquals(0.5f to 1f, WidgetClip.shown(640, 320, 200, 200))
    }

    @Test
    fun `green noise is a misread picture, green or busy covers are not`() {
        val random = Random(1)
        fun picture(pixel: () -> Int) = IntArray(100 * 100) { 0xFF000000.toInt() or pixel() }
        assertTrue(WidgetClip.looksMisread(picture { random.nextInt(130, 256) shl 8 }, 100))
        assertFalse(WidgetClip.looksMisread(picture { 0x8ACE00 }, 100))
        assertFalse(WidgetClip.looksMisread(picture { 0x00C800 }, 100))
        assertFalse(WidgetClip.looksMisread(picture { random.nextInt(0x1000000) }, 100))
    }
}
