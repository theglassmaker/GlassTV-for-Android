package com.glasstv.launcher.stage

/**
 * Notices a TV whose graphics chip can't draw this many pixels in time.
 * [period]: how long the screen gives each frame, in milliseconds.
 */
class Strain(private val period: Float) {
    private var gaps = 0f
    private var works = 0f
    private var n = 0
    private var bad = 0
    private var skip = SETTLE

    /** Back on the screen: the TV has more to do than this for a moment. */
    fun rest() { skip = maxOf(skip, 45); gaps = 0f; works = 0f; n = 0 }

    /**
     * One more frame, while something moves: [gap] milliseconds after the one
     * before it, of which this thread was busy for [work]. True when it's time
     * to draw with fewer pixels.
     */
    fun frame(gap: Float, work: Float): Boolean {
        // The first ones after starting are slow for other reasons, and a long stop is something else altogether.
        if (skip > 0) { skip--; return false }; if (gap > 120f) return false
        gaps += gap; works += work; if (++n < WINDOW) return false
        val g = gaps / n; val w = works / n; gaps = 0f; works = 0f; n = 0
        // Late, and it's the chip that's being waited for, not this thread's own work.
        if (g > maxOf(period * 1.2f, period + 2f) && w < g * .6f) bad++ else if (bad > 0) bad--
        if (bad < ENOUGH) return false
        bad = 0; skip = SETTLE; return true
    }

    private companion object { const val WINDOW = 40; const val ENOUGH = 4; const val SETTLE = 240 }
}
