package com.music.bitchord.widget

import kotlin.math.abs

/** The arithmetic of a moving widget cover, apart from anything that needs a phone. See [MediaWidgetMotion]. */
internal object WidgetClip {

    /** Pictures a second. The launcher lays the widget out again for each, so this is not free. */
    const val FPS = 20

    /** Pictures in one loop: three seconds. */
    const val LOOP = FPS * 3

    /** How many at the loop's end dissolve into its beginning, so that it has no seam. */
    const val DISSOLVE = 10

    /** Pictures to take off the clip for one loop. */
    const val CAPTURED = LOOP + DISSOLVE

    /** All of a loop's pictures together, at two bytes a pixel, stay under this. */
    const val MAX_BYTES = 12 * 1024 * 1024

    /** Which captured pictures make picture [index] of the loop: [second] drawn over [first] at [amount]. */
    data class Mix(val first: Int, val second: Int, val amount: Float)

    /**
     * The loop runs from capture [DISSOLVE] on. Its last pictures dissolve into the ones captured
     * just before it, whose next one is where it starts again.
     */
    fun mix(index: Int, loop: Int = LOOP, dissolve: Int = DISSOLVE): Mix {
        val first = index + dissolve
        val into = index - (loop - dissolve)
        return if (into < 0) Mix(first, first, 0f) else Mix(first, into, (into + 1f) / (dissolve + 1f))
    }

    /** The size to draw pictures for a [width] x [height] widget at, which the launcher scales back up. */
    fun size(width: Int, height: Int, loop: Int = LOOP): Pair<Int, Int> {
        val most = MAX_BYTES / 2.0 / loop
        val scale = minOf(1.0, kotlin.math.sqrt(most / (width.toDouble() * height)))
        return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
    }

    /** The part of a clip's width and height that fills [width] x [height] when cropped from its centre. */
    fun shown(clipWidth: Int, clipHeight: Int, width: Int, height: Int): Pair<Float, Float> {
        val clip = clipWidth.toFloat() / clipHeight
        val target = width.toFloat() / height
        return if (clip > target) target / clip to 1f else 1f to clip / target
    }

    /**
     * Whether [argb], rows of [width], is a picture the decoder's buffer was misread for: mostly
     * the green that zeroed chroma gives, and noisy with it. A cover that is merely green isn't.
     */
    fun looksMisread(argb: IntArray, width: Int): Boolean {
        var green = 0
        var change = 0L
        for (at in argb.indices) {
            val r = argb[at] shr 16 and 0xFF
            val g = argb[at] shr 8 and 0xFF
            val b = argb[at] and 0xFF
            if (g > r + 60 && g > b + 60) green++
            if (at % width != 0) {
                val before = argb[at - 1]
                change += abs(r - (before shr 16 and 0xFF)) + abs(g - (before shr 8 and 0xFF)) + abs(b - (before and 0xFF))
            }
        }
        return green > argb.size * 0.35 && change / 3.0 / argb.size > 8
    }
}
