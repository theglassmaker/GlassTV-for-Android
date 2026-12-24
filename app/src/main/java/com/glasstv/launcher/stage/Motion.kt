package com.glasstv.launcher.stage

import kotlin.math.abs
import kotlin.math.sqrt

/** Everything that's on its way somewhere. What has arrived costs nothing. */
class Motion {
    private val going = ArrayList<Spring>()

    /** Gets there without the bounce. */
    var calm = false

    internal fun add(s: Spring) { if (!s.going) { s.going = true; going += s } }

    /** Moves everything on by [dt] seconds. True while anything still moves. */
    fun step(dt: Float): Boolean {
        var i = 0
        while (i < going.size) { val s = going[i]; if (s.step(dt, calm)) i++ else { s.going = false; going[i] = going[going.size - 1]; going.removeAt(going.size - 1) } }
        return going.isNotEmpty()
    }

    /** All of it there, at once. */
    fun finish() { for (s in going) s.arrive(); going.clear() }

    fun spring(v: Float, k: Float, damping: Float) = Spring(this, v, k, damping)
    /** What the remote lands on comes up quickly, and just past, and settles. */
    fun lift() = spring(0f, 420f, .60f)
}

/** Something on its way somewhere: where it is, how fast, and where [to]. [k] is how much it wants to be there, [damping] how little it bounces when it is. */
class Spring internal constructor(private val all: Motion, v: Float, var k: Float, var damping: Float) {
    var v = v; private set
    var speed = 0f; private set
    var to = v
        set(x) { if (field != x) { field = x; all.add(this) } }
    internal var going = false

    fun push(by: Float) { speed += by; all.add(this) }
    /** There, at once. */
    fun jump(x: Float) { v = x; speed = 0f; to = x }
    /** From somewhere else, to where it was going. */
    fun from(x: Float) { v = x; speed = 0f; if (x != to) all.add(this) }
    fun pace(k: Float, damping: Float) { this.k = k; this.damping = damping }
    internal fun arrive() { v = to; speed = 0f; going = false }

    internal fun step(dt: Float, calm: Boolean): Boolean {
        val k = if (calm) k * 1.4f else k; val c = 2 * (if (calm) 1f else damping) * sqrt(k); var left = dt
        while (left > 1e-6f) { val s = minOf(1 / 240f, left); speed += (k * (to - v) - c * speed) * s; v += speed * s; left -= s }
        if (abs(to - v) < .002f && abs(speed) < .02f) { v = to; speed = 0f; return false }
        return true
    }
}

internal fun clamp(v: Float, a: Float = 0f, b: Float = 1f) = if (v < a) a else if (v > b) b else v
internal fun smooth(a: Float, b: Float, v: Float): Float { val t = clamp((v - a) / (b - a)); return t * t * (3 - 2 * t) }
internal fun lerp(a: Float, b: Float, k: Float) = a + (b - a) * k
