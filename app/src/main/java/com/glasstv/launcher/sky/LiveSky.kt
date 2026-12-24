package com.glasstv.launcher.sky

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import com.glasstv.launcher.gl.Frame
import com.glasstv.launcher.gl.Painter
import com.glasstv.launcher.gl.Tex
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * A sky, going on: its pictures are made once, away from the drawing, and from
 * then on they're only moved. [dusk]: a daytime sky in a dark look. A drawn one has
 * its own colors for that. A photo goes the way a day does: what's bright comes down,
 * and blue goes last.
 */
class LiveSky(val air: Air, val real: Boolean, val dusk: Boolean) {

    private val deep = if (dusk && !real) Skies.deep(air) else emptyMap()
    private val pieces = if (real) Skies.real(air, dusk) else Skies.drawn(air)
    private val fall = air.falls.takeIf { !(it == Fall.STARS && !real) }
    private val drops = fall?.let { Skies.field(it, real) }.orEmpty()
    private val falling = ByteBuffer.allocateDirect(maxOf(1, drops.size) * 32).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val numbers = FloatArray(drops.size * 8)

    private val pictures = HashMap<String, Tex>()
    private val developed = ConcurrentLinkedQueue<Pair<String, Bitmap>>()
    @Volatile private var all = false
    @Volatile private var dropped = false
    /** The pieces at the back that never move, as one picture. */
    private var still: Frame? = null
    private var from = 0

    /** Whether all of it is there to be drawn. */
    var ready = false
        private set
    /** Nothing in it moves unless this is on: a TV that's slow, or someone who'd rather it didn't. */
    var moving = true

    private var t = 0f
    private var strikeIn = 2.2f
    private var struck = 9f
    private var which = 0
    private var whereX = 900f
    private var turned = false

    // ----------------------------------------------------------- making it

    /** Makes its pictures, for a screen [tall] pixels high. [done] is called, there, each time one more is ready. */
    fun load(context: Context, tall: Int, on: Executor, done: () -> Unit) {
        val unit = tall / Skies.TALL
        val sizes = LinkedHashMap<String, Piece>(); for (p in pieces) sizes[p.key].let { if (it == null || it.w < p.w) sizes[p.key] = p }
        on.execute {
            for ((key, p) in sizes) {
                if (dropped) return@execute
                val b = runCatching { if (p.draw != null) draw(p, unit) else photo(context, key, p.w * unit) }.getOrNull() ?: continue
                developed += key to (if (dusk && p.draw == null) atDusk(key, b) else b); done()
            }
            all = true; done()
        }
    }

    private fun draw(p: Piece, unit: Float): Bitmap {
        // A cloud is drawn at one size and shown at several: all of a kind share the biggest.
        val cloud = p.key.startsWith("cloud"); val w = ceil(p.w * unit).toInt().coerceAtLeast(1); val h = ceil(p.h * unit).toInt().coerceAtLeast(1); val k = if (cloud) p.w / 160f * unit else unit
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b); c.sized(k, k); p.draw?.invoke(Pen(c, deep)); return b
    }

    private fun photo(context: Context, name: String, wide: Float): Bitmap? {
        val id = context.resources.getIdentifier(name, "drawable", context.packageName); if (id == 0) return null
        val o = BitmapFactory.Options().apply { inScaled = false; inJustDecodeBounds = true }; BitmapFactory.decodeResource(context.resources, id, o)
        o.inJustDecodeBounds = false; o.inSampleSize = if (o.outWidth >= wide * 2) 2 else 1; return BitmapFactory.decodeResource(context.resources, id, o)
    }

    /** A photo of a day's sky, for a dark look. The sun is let off lightly, and where the sky is all but white from it, it's blue again. */
    private fun atDusk(key: String, b: Bitmap): Bitmap {
        val w = b.width; val h = b.height; val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        val by = when (key) { "wx_dawnsun", "wx_goldsun" -> SUN; "wx_sky_gold" -> ROSE; else -> DUSK }; val glare = key == "wx_sky_clear"
        for (i in px.indices) {
            val c = px[i]; if (c ushr 24 == 0) continue; val r = (c shr 16) and 255; val g = (c shr 8) and 255; val a = c and 255; val e = if (glare) GLARE[minOf(r, g, a)] else 0f
            val r1 = by[0][r]; val g1 = by[1][g]; val b1 = by[2][a]
            px[i] = (c and -0x1000000) or ((r1 + (50 - r1) * e).toInt() shl 16) or ((g1 + (90 - g1) * e).toInt() shl 8) or (b1 + (152 - b1) * e).toInt()
        }
        val out = if (b.isMutable) b else Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); out.setHasAlpha(true); out.setPixels(px, 0, w, 0, 0, w, h); return out
    }

    /** Puts the next picture on the chip; one at a time, so nothing waits for them. True while there are more to come. */
    fun develop(g: Painter): Boolean {
        if (ready) return false
        val next = developed.poll()
        if (next != null) { pictures[next.first] = g.upload(next.second, mips = !next.first.startsWith("cloud") && !next.first.startsWith("h")); next.second.recycle(); return true }
        if (all) ready = true
        return false
    }

    fun forget(g: Painter) { dropped = true; pictures.values.forEach(g::forget); pictures.clear(); still?.let(g::forget); still = null; developed.clear() }

    // ------------------------------------------------------------- going on

    fun step(dt: Float) {
        t += dt; val f = fall ?: return; val wide = Skies.WIDE - Skies.SPARE * 2; val lean = if (real) f.leanReal else f.lean
        if (f != Fall.STARS) for (d in drops) {
            d.y += d.v * dt; d.x += (if (d.l > 0f) -lean * d.v else sin(t * .7f + d.p) * SWAY[d.near]) * dt
            if (d.y > Skies.TALL + 14) { d.y = -50f; d.x = Random.nextFloat() * (wide + 109) - 20 }; if (d.x < -40) d.x += wide + 79; if (d.x > wide + 39) d.x -= wide + 79
        }
        if (f == Fall.STORM) { struck += dt; if (struck > strikeIn + 1.3f) { struck = 0f; strikeIn = 6 + Random.nextFloat() * 6; which = Random.nextInt(3); whereX = 260 + Random.nextFloat() * 1000; turned = Random.nextBoolean() } }
    }

    /** Caught just as lightning strikes: for a picture of it. */
    fun flash() { struck = strikeIn + .12f }

    /** A flash: twice, and the light goes out of the cloud after it. */
    private fun flicker(t: Float, keys: FloatArray): Float {
        if (t <= 0f || t >= 1f) return 0f
        val p = 1 - (1 - t).pow(1.7f); var i = 0; while (i + 3 < keys.size - 1 && p > keys[i + 2]) i += 2
        return keys[i + 1] + (keys[i + 3] - keys[i + 1]) * ((p - keys[i]) / (keys[i + 2] - keys[i])).coerceIn(0f, 1f)
    }

    /** Draws all of it, as it is now, in [f]. */
    fun paint(g: Painter, f: Frame) {
        val u = Painter.TALL / Skies.TALL; val back = still ?: g.frame(f.w, f.h).also { s ->
            g.into(s); fun sky(c: String) = inkOf(deep[c] ?: c).let { if (dusk && real) -0x1000000 or (DUSK[0][(it shr 16) and 255] shl 16) or (DUSK[1][(it shr 8) and 255] shl 8) or DUSK[2][it and 255] else it }
            g.ramp(sky(air.top), sky(air.middle), sky(air.foot)); from = 0
            while (from < pieces.size && pieces[from].still) { val p = pieces[from++]; pictures[p.key]?.let { g.pic(it, (p.x - Skies.SPARE) * u, p.y * u, p.w * u, p.h * u, p.alpha, p.flip) } }
            still = s
        }
        g.into(f); g.back(back.tex, 0f, 0f, Painter.WIDE, Painter.TALL)
        val b = if (fall == Fall.STORM) (struck - strikeIn) / 1.3f else -1f
        for (i in from until pieces.size) {
            val p = pieces[i]; val tex = pictures[p.key] ?: continue
            if (p.bolt >= 10) { if (p.bolt - 10 == which) g.pic(tex, (whereX - Skies.SPARE) * u, 70 * u, p.w * u, p.h * u, flicker(b * 1.71f, BOLT), turned); continue }
            var x = p.x + p.drift * t; val y = p.y + if (p.float != 0f) sin(t * .5f + p.x) * p.float else 0f; if (p.sway != 0f) x += sin(t * .11f) * p.sway
            if (p.drift != 0f) { val span = Skies.WIDE + p.w; x = ((x + p.w) % span + span) % span - p.w }
            var a = p.alpha; if (p.lit) a = if (b <= 0f) 0f else a * (.15f + .85f * flicker(b, LIT)); if (p.bolt >= 0) a = .16f + .84f * flicker(b * 1.4f - p.bolt * .12f, DRAWN)
            g.pic(tex, (x - Skies.SPARE) * u, y * u, p.w * u, p.h * u, a, p.flip, if (p.turn != 0f) t * p.turn else p.lean)
        }
        rain(g, u); if (b > 0f) g.veil(0xFFCCD9FF.toInt(), flicker(b * 1.18f, FLASH))
    }

    private fun rain(g: Painter, u: Float) {
        val f = fall ?: return; var k = 0; val rain = f == Fall.RAIN || f == Fall.STORM
        for (d in drops) {
            numbers[k] = d.x; numbers[k + 1] = d.y; numbers[k + 2] = d.l; numbers[k + 3] = d.w * (if (rain) (if (real) 1f else .62f) else if (f == Fall.STARS) 1.6f else 1.3f)
            numbers[k + 4] = if (f == Fall.STARS) { val s = sin(t * d.beat + d.p); d.a * (.45f + .55f * s * s) } else d.a; numbers[k + 5] = if (rain) (if (real) f.leanReal else f.lean) else 0f; numbers[k + 6] = if (rain) 0f else 1f; k += 8
        }
        falling.position(0); falling.put(numbers); val white = -1; val blue = 0xFF80A8D9.toInt()
        val day = f == Fall.SNOW && !real && !air.dark && !dusk
        if (rain) g.fall(falling, drops.size, u, if (real) 0xFFCFE3FF.toInt() else 0xFF80B0E0.toInt(), if (real) .06f else 1f, if (real) 0xFFF2FAFF.toInt() else 0xFFA6D1FF.toInt(), 1f)
        else g.fall(falling, drops.size, u, if (day) blue else white, if (day) .9f else 1f, if (day) blue else white, if (day) .9f else 1f)
    }

    private companion object {
        val SWAY = floatArrayOf(5f, 9f, 14f)
        val BOLT = floatArrayOf(0f, 0f, .05f, 1f, .16f, .35f, .24f, 1f, .42f, .7f, 1f, 0f)
        val LIT = floatArrayOf(0f, 0f, .05f, .95f, .15f, .3f, .22f, 1f, 1f, 0f)
        val DRAWN = floatArrayOf(0f, 0f, .05f, 1f, .16f, .35f, .24f, 1f, .5f, .8f, 1f, 0f)
        val FLASH = floatArrayOf(0f, 0f, .05f, .16f, .15f, .04f, .22f, .12f, 1f, 0f)
        fun darker(red: Float, green: Float, blue: Float, by: Float) = floatArrayOf(red, green, blue).map { k -> IntArray(256) { v -> (k * (v / 255f / .95f).pow(by) * 255 + .5f).toInt().coerceIn(0, 255) } }
        val DUSK = darker(.425f, .447f, .519f, 1.45f)
        val ROSE = darker(.50f, .365f, .43f, 1.45f)
        val SUN = darker(.93f, .79f, .60f, 1.15f)
        val GLARE = FloatArray(256) { v -> val k = ((v / 255f - .45f) / .50f).coerceIn(0f, 1f); k * k * (3 - 2 * k) * .85f }
    }
}
