package com.glasstv.launcher.stage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import android.text.TextUtils
import com.glasstv.launcher.data.Images
import com.glasstv.launcher.data.TvApp
import com.glasstv.launcher.gl.Painter
import com.glasstv.launcher.gl.Tex
import com.glasstv.launcher.look.Face
import com.glasstv.launcher.look.Fonts
import com.glasstv.launcher.look.Hues
import com.glasstv.launcher.look.Skin
import com.glasstv.launcher.look.Tone
import com.glasstv.launcher.look.Tones
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A picture on its way, or here. */
class Shot {
    @Volatile var hues: Hues? = null; internal set
    var tex: Tex? = null; internal set
    /** What color it is at its edge, if that's one color: what it grows into when it opens. */
    @Volatile var edge = 0; internal set
    /** Goes from 0 to 1 once it's here, so it comes up instead of popping in. */
    var k = 0f
    internal var seen = 0
    @Volatile internal var failed = 0L
}

/**
 * Every picture on the stage. They're read, sized and colored by helpers, and
 * put on the graphics chip a little at a time in between frames, so a picture
 * turning up never makes the remote wait.
 */
class Pictures(private val context: Context, private val fonts: Fonts, private val g: Painter, private val helpers: Executor, private val wake: () -> Unit) {

    private class Ready(val key: String, val shot: Shot, val w: Int, val h: Int, val strips: List<Bitmap>, val mips: Boolean) { var next = 0; var tex: Tex? = null }

    private val shots = HashMap<String, Shot>()
    private val ready = ConcurrentLinkedQueue<Ready>()
    private var now: Ready? = null
    private var frame = 0

    /** Whether any that's been asked for is still on its way. */
    val busy: Boolean get() = now != null || ready.isNotEmpty() || shots.values.any { it.tex == null && it.failed == 0L && frame - it.seen < 30 }

    /** All that are here, up at once: for a picture of the screen. */
    fun settle() { for (s in shots.values) if (s.tex != null) s.k = 1f }

    fun clear(gone: Boolean) { if (!gone) shots.values.forEach(::drop); shots.clear(); now = null; ready.clear() }

    /** Lets go of [s]. Whoever still has it finds nothing in it. */
    private fun drop(s: Shot) { s.tex?.let(g::forget); s.tex = null }

    /** Once a frame. Puts one more thing on the chip, brings up what's new, and lets go of what hasn't been seen for a long time. True while there's more to do. */
    fun next(dt: Float): Boolean {
        frame++; var busy = false
        val r = now ?: ready.poll()?.also { now = it }
        if (r != null) {
            busy = true
            if (shots[r.key] !== r.shot) { r.strips.forEach(Bitmap::recycle); r.tex?.let(g::forget); now = null }
            else if (r.strips.size == 1) { r.shot.tex = g.upload(r.strips[0], r.mips); r.strips[0].recycle(); now = null }
            else if (r.next < r.strips.size) { val t = r.tex ?: g.room(r.w, r.h).also { r.tex = it }; val b = r.strips[r.next]; g.strip(t, r.next * TALLEST, b); b.recycle(); r.next++ }
            else { g.finish(r.tex!!); r.shot.tex = r.tex; now = null }
        }
        for (s in shots.values) if (s.tex != null && s.k < 1f && frame - s.seen < 3) { s.k = min(1f, s.k + dt / .22f); busy = true }
        // Big ones, the kind that fill the page, take a lot of room: only the last few are kept.
        if (frame % 60 == 0) { val big = shots.entries.filter { e -> e.value.tex?.let { it.w * it.h > 500_000 } == true }; if (big.size > BIGGEST) for (e in big.sortedBy { it.value.seen }.take(big.size - BIGGEST)) if (frame - e.value.seen > 90) { shots.remove(e.key); drop(e.value) } }
        if (frame % 600 == 0 && shots.size > 160) { val it = shots.entries.iterator(); while (it.hasNext()) { val e = it.next().value; if (frame - e.seen > 1200) { drop(e); it.remove() } } }
        return busy || ready.isNotEmpty()
    }

    /** Says [s] is still being looked at. */
    fun keep(s: Shot) { s.seen = frame }

    private inline fun shot(key: String, crossinline make: (Shot) -> Bitmap?, mips: Boolean = false): Shot {
        val s = shots.getOrPut(key) { Shot().also { s -> helpers.execute { develop(key, s, mips) { make(s) } } } }
        s.seen = frame; return s
    }

    private fun develop(key: String, s: Shot, mips: Boolean, make: () -> Bitmap?) {
        var b = runCatching(make).getOrNull(); if (b == null) { s.failed = System.currentTimeMillis(); return }
        if (b.config != Bitmap.Config.ARGB_8888) b = b.copy(Bitmap.Config.ARGB_8888, false) ?: return
        // A big one goes over in strips, a frame for each.
        val whole = b; val strips = if (b.width * b.height < 500_000) listOf(b) else (0 until b.height step TALLEST).map { y -> Bitmap.createBitmap(whole, 0, y, whole.width, min(TALLEST, whole.height - y)) }
        ready += Ready(key, s, b.width, b.height, strips, mips); wake()
    }

    // ------------------------------------------------------------- what there is

    /** An app's banner, or its icon on a card of its color when it hasn't one. */
    fun app(a: TvApp): Shot = shot("app:" + a.packageName + a.updatedAt + System.identityHashCode(a.banner ?: a.icon), { s -> face(a).also { s.edge = edgeOf(it) } }, mips = true).also { if (it.hues == null) it.hues = a.hues }

    /** GlassTV's own icon. */
    fun icon(px: Int = 224): Tex? = shot("icon$px", { androidx.core.content.ContextCompat.getDrawable(context, com.glasstv.launcher.R.mipmap.ic_launcher)?.let { d -> Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { b -> d.setBounds(0, 0, px, px); d.draw(Canvas(b)) } } }, mips = true).tex

    private fun edgeOf(b: Bitmap): Int {
        val at = intArrayOf(b.getPixel(3, 3), b.getPixel(b.width - 4, 3), b.getPixel(3, b.height - 4), b.getPixel(b.width - 4, b.height - 4), b.getPixel(b.width / 2, 2), b.getPixel(b.width / 2, b.height - 3))
        fun apart(x: Int, y: Int) = maxOf(kotlin.math.abs(Color.red(x) - Color.red(y)), kotlin.math.abs(Color.green(x) - Color.green(y)), kotlin.math.abs(Color.blue(x) - Color.blue(y)))
        return if (at.all { apart(it, at[0]) < 34 }) Color.rgb(at.sumOf { Color.red(it) } / 6, at.sumOf { Color.green(it) } / 6, at.sumOf { Color.blue(it) } / 6) else 0
    }

    private fun face(a: TvApp): Bitmap {
        val b = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888); val c = Canvas(b); val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val banner = a.banner
        if (banner != null) { c.drawColor(Tone.lch(a.hues.accent).let { Tone.of(it[1], min(it[0], 30f), 24f) }); c.drawBitmap(banner, cover(banner.width, banner.height, 320f, 180f), RectF(0f, 0f, 320f, 180f), p) }
        else { val h = Tone.lch(a.hues.accent); c.drawColor(Tone.of(h[1], min(h[0], 40f), 40f)); c.drawBitmap(a.icon, null, RectF(114f, 44f, 206f, 136f), p) }
        return b
    }

    /** A picture somebody handed over, no bigger than it's shown. */
    fun given(key: String, from: Bitmap): Shot = shot(key, { s ->
        // Some players hand over one that only the graphics chip can read.
        val b = if (from.config == Bitmap.Config.HARDWARE) from.copy(Bitmap.Config.ARGB_8888, false) else from
        s.hues = Hues.ofArt(b); val k = 400f / max(b.width, b.height); if (k < .8f) Bitmap.createScaledBitmap(b, (b.width * k).roundToInt().coerceAtLeast(1), (b.height * k).roundToInt().coerceAtLeast(1), true) else b.copy(Bitmap.Config.ARGB_8888, false) }, mips = true)

    /** Whatever's at [uri], about [wide] pixels wide, with its colors. */
    fun at(uri: String, wide: Int): Shot {
        val key = "$wide|$uri"; shots[key]?.let { if (it.tex == null && it.failed != 0L && System.currentTimeMillis() - it.failed > 60_000L) shots.remove(key) }
        return shot(key, { s -> Images.load(context, uri, wide)?.let { b -> val k = wide.toFloat() / b.width; val fit = if (k < .8f) Bitmap.createScaledBitmap(b, wide, (b.height * k).roundToInt().coerceAtLeast(1), true) else b; s.hues = Hues.ofArt(fit); fit } }, mips = wide < 700)
    }

    /**
     * A card: a picture that melts into its own color, what it is under it, and
     * how far along you are. Baked, as one picture, at the size it is with the
     * remote on it.
     */
    fun card(i: Item, look: Skin, dark: Boolean): Shot {
        val a = i.app; val step = (i.done * 60).roundToInt()
        return shot("card:${i.key}|${i.art}|${i.line}|$step|$look|$dark", { s ->
            val art = i.art?.let { Images.load(context, it, 420) }; val hues = if (art != null) Hues.ofArt(art) else a?.hues ?: i.hues; s.hues = hues; bake(i, art, hues, look, dark)
        })
    }

    private fun bake(i: Item, art: Bitmap?, hues: Hues, look: Skin, dark: Boolean): Bitmap {
        val k = g.scale * Home.CARD_GROWS; val w = Home.CARD_W; val h = Home.CARD_H; val b = Bitmap.createBitmap((w * k).roundToInt(), (h * k).roundToInt(), Bitmap.Config.ARGB_8888); val c = Canvas(b); c.save(); c.concat(android.graphics.Matrix().apply { setScale(k, k) })
        val ground = Tones.card(look, hues, dark); val ink = Tones.cardInk(hues, dark); val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG); c.drawColor(ground); val foot = 92f
        if (art != null) c.drawBitmap(art, cover(art.width, art.height, w, foot, down = if (art.height > art.width) .22f else .4f), RectF(0f, 0f, w, foot), p)
        else i.app?.let { a -> val m = a.banner ?: a.icon; val mw = if (a.banner != null) 84f else 42f; val mh = mw * m.height / m.width; c.drawBitmap(m, null, RectF((w - mw) / 2, 34f - mh / 2, (w + mw) / 2, 34f + mh / 2), p) }
        val stops = FloatArray(9) { it / 8f }
        if (art != null) { p.shader = LinearGradient(0f, 30f, 0f, 78f, IntArray(9) { val v = it / 8f; Tone.clear(ground, v * v * (3 - 2 * v)) }, stops, Shader.TileMode.CLAMP); c.drawRect(0f, 30f, w, h, p); p.shader = null }
        val t = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
        fun line(s: String, face: Face, size: Float, y: Float, alpha: Float) { fonts.set(t, look, face, size); t.color = Tone.clear(ink, alpha); c.drawText(TextUtils.ellipsize(s, t, w - 24, TextUtils.TruncateAt.END).toString(), 12f, y, t) }
        val bar = i.done >= 0f; val d = if (bar) 0f else 5f; line(i.name, Face.BOLD, 13f, 82f + d, 1f); line(i.line, Face.MID, 10.5f, 95.5f + d, .76f)
        if (bar) {
            p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = 3f; p.color = Tone.clear(ink, .2f); c.drawLine(13.5f, 103.8f, w - 13.5f, 103.8f, p)
            p.color = Tones.of(look, hues, dark).primary; c.drawLine(13.5f, 103.8f, 13.5f + (w - 27) * max(.02f, i.done), 103.8f, p)
        }
        c.restore(); return b
    }

    companion object {
        private const val TALLEST = 200
        private const val BIGGEST = 8

        /** The part of a [w] by [h] picture that covers [tw] by [th]. */
        fun cover(w: Int, h: Int, tw: Float, th: Float, down: Float = .5f): Rect {
            val k = max(tw / w, th / h); val cw = (tw / k).roundToInt().coerceAtMost(w); val ch = (th / k).roundToInt().coerceAtMost(h); val x = (w - cw) / 2; val y = ((h - ch) * down).roundToInt()
            return Rect(x, y, x + cw, y + ch)
        }
    }
}
