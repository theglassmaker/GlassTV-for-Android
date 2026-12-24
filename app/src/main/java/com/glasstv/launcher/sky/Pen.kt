package com.glasstv.launcher.sky

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.cos
import kotlin.math.sin

/*
 * What the skies are drawn with: a canvas in the few words they need. Angles are
 * radians and colors are "#rrggbb" or "#rrggbbaa". It's GlassCast's pen, and the
 * skies are its skies, laid out for a TV.
 */

internal const val TURN = 6.2831855f

/** The same numbers every time for the same seed, so a picture is always the same picture. */
internal class Rng(private var s: Int) {
    private fun next(): Double {
        s += 0x6D2B79F5
        var t = (s xor (s ushr 15)) * (1 or s)
        t = (t + (t xor (t ushr 7)) * (61 or t)) xor t
        return ((t xor (t ushr 14)).toLong() and 0xffffffffL) / 4294967296.0
    }

    /** 0 to [a]. */
    fun to(a: Float = 1f): Float = (next() * a).toFloat()
    fun of(a: Float, b: Float): Float = (a + next() * (b - a)).toFloat()
}

internal fun inkOf(hex: String): Int = synchronized(inks) {
    inks.getOrPut(hex) {
        val v = hex.substring(1).toLong(16)
        if (hex.length == 9) (((v and 0xff) shl 24) or (v shr 8)).toInt() else (v or 0xff000000L).toInt()
    }
}

private val inks = HashMap<String, Int>()

internal fun Canvas.sized(x: Float, y: Float) = concat(Matrix().apply { setScale(x, y) })

/** [deep]: which color to use instead of another, for the same drawing in a dark look. */
internal class Pen(val c: Canvas, private val deep: Map<String, String> = emptyMap()) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()

    inline fun at(x: Float, y: Float, a: Float = 0f, s: Float = 1f, sy: Float = s, draw: Pen.() -> Unit) {
        c.save()
        c.translate(x, y)
        c.rotate(a * 57.29578f)
        c.sized(s, sy)
        draw()
        c.restore()
    }

    private fun ink(hex: String): Int = inkOf(deep[hex] ?: hex)

    private fun ready(color: Int, shader: Shader? = null) = paint.apply {
        reset()
        isAntiAlias = true
        this.color = color
        this.shader = shader
    }

    fun fill(col: String, shape: Path.() -> Unit) {
        c.drawPath(Path().apply(shape), ready(ink(col)))
    }

    fun fill(shader: Shader, shape: Path.() -> Unit) = c.drawPath(Path().apply(shape), ready(0xff000000.toInt(), shader))

    fun line(col: String, w: Float, shape: Path.() -> Unit) = stroke(ready(ink(col)), w, shape)

    private fun stroke(p: Paint, w: Float, shape: Path.() -> Unit) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = w
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        c.drawPath(Path().apply(shape), p)
    }

    fun ell(col: String, x: Float, y: Float, a: Float, b: Float, t: Float = 0f) {
        val p = ready(ink(col))
        oval.set(x - a, y - b, x + a, y + b)
        if (t == 0f) c.drawOval(oval, p) else {
            c.save()
            c.rotate(t * 57.29578f, x, y)
            c.drawOval(oval, p)
            c.restore()
        }
    }

    fun box(col: String, x: Float, y: Float, w: Float, h: Float, r: Float) {
        c.drawRoundRect(x, y, x + w, y + h, r, r, ready(ink(col)))
    }

    /** [draw], only where [shape] is. */
    inline fun clip(shape: Path.() -> Unit, draw: Pen.() -> Unit) {
        c.save()
        c.clipPath(Path().apply(shape))
        draw()
        c.restore()
    }

    fun glowOf(x: Float, y: Float, r: Float, vararg stops: Pair<Float, String>): Shader =
        RadialGradient(x, y, r, IntArray(stops.size) { ink(stops[it].second) }, FloatArray(stops.size) { stops[it].first }, Shader.TileMode.CLAMP)
}

/** A closed shape from a radius for every angle. */
internal inline fun Path.round(r: Float, n: Int = 90, f: (Float) -> Float) {
    for (i in 0..n) {
        val a = i / n.toFloat() * TURN
        val q = f(a) * r
        if (i == 0) moveTo(cos(a) * q, sin(a) * q) else lineTo(cos(a) * q, sin(a) * q)
    }
    close()
}
