package com.glasstv.launcher.look

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.PathParser
import com.glasstv.launcher.R
import com.glasstv.launcher.gl.Painter
import com.glasstv.launcher.gl.Tex
import kotlin.math.ceil
import kotlin.math.roundToInt

/** What words are set in. A look has its own for each. */
enum class Face { TITLE, HEAD, BOLD, MID }

/** Which typefaces, and how big a size comes out in them. Safe on any thread. */
class Fonts(private val context: Context) {
    private fun font(id: Int): Typeface = runCatching { ResourcesCompat.getFont(context, id) }.getOrNull() ?: Typeface.DEFAULT

    /**
     * What each look is set in, the same as GlassCast's: a face for each of [Face].
     * Material Glass has Google Sans with its ends rounded, the way its drops are.
     * Original has the same font cut off square, and heavier in its titles.
     */
    private val sets: Map<Skin, List<Typeface>> = run {
        val round = font(R.font.google_sans_round_580); val serif = font(R.font.newsreader_display); val bold = font(R.font.google_sans_text_600)
        mapOf(
            Skin.MATERIAL to listOf(round, round, font(R.font.google_sans_soft_600), font(R.font.google_sans_soft_480)),
            Skin.ORIGINAL to listOf(font(R.font.google_sans_display_700), bold, bold, font(R.font.google_sans_text_500)),
            Skin.SEA to listOf(serif, serif, font(R.font.figtree_semibold), font(R.font.figtree_medium))
        )
    }

    /** Sets [p] up for [face] at [size] pixels. [space]: between letters, as a share of the size. Only Original's titles are set tighter. */
    fun set(p: Paint, look: Skin, face: Face, size: Float, space: Float = 0f) {
        val sea = look == Skin.SEA; p.typeface = sets.getValue(look)[face.ordinal]
        p.textSize = size * (if (sea && face == Face.TITLE) 1.1f else if (sea && face == Face.HEAD) 1.12f else 1f); p.letterSpacing = if (face == Face.TITLE && look != Skin.ORIGINAL) 0f else space
    }
}

/**
 * Words and glyphs, each drawn once, sharp at the size it's shown, and kept on
 * the graphics chip. They're kept as shapes, so one can be written in any ink.
 */
class Type(private val fonts: Fonts, private val g: Painter) {

    class Word(val tex: Tex, val w: Float, val h: Float, val base: Float, val wide: Float) { var seen = 0 }

    /** Which look they're in. Words of the others are kept too. */
    var look = Skin.MATERIAL

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val said = HashMap<Int, HashMap<String, Word>>()
    private val marks = HashMap<Int, HashMap<String, Tex>>()
    private var count = 0
    private var frame = 0

    /** Everything's thrown away and drawn again as it's needed. [gone]: the chip has forgotten it already. */
    fun clear(gone: Boolean = false) {
        if (!gone) { said.values.forEach { m -> m.values.forEach { g.forget(it.tex) } }; marks.values.forEach { m -> m.values.forEach(g::forget) } }
        said.clear(); marks.clear(); shorts.clear(); count = 0
    }

    /** Once a frame: words not seen for a while make room, a few hundred being plenty. */
    fun next() {
        frame++; if (count < 420) return
        for (m in said.values) { val it = m.values.iterator(); while (it.hasNext()) { val w = it.next(); if (frame - w.seen > 240) { g.forget(w.tex); it.remove(); count-- } } }
    }

    private fun key(face: Face, size: Float, space: Float) = face.ordinal + (size * 10).roundToInt() * 8 + (if (space != 0f) 1 shl 20 else 0) + (look.ordinal shl 21)
    private fun set(face: Face, size: Float, space: Float) = fonts.set(paint, look, face, size * g.scale, space)

    /** How wide [t] comes out, in dp. */
    fun measure(t: String, face: Face, size: Float, space: Float = 0f): Float { set(face, size, space); return paint.measureText(t) / g.scale }

    /** [t], cut short with an ellipsis if it's wider than [most]. */
    fun cut(t: String, face: Face, size: Float, most: Float): String { set(face, size, 0f); return TextUtils.ellipsize(t, paint, most * g.scale, TextUtils.TruncateAt.END).toString() }

    private val shorts = HashMap<String, String>()
    /** [cut], for something said every frame: worked out once. */
    fun short(t: String, face: Face, size: Float, most: Float): String { if (shorts.size > 400) shorts.clear(); return shorts.getOrPut(t + "|" + face.ordinal + size + "|" + most + look.ordinal) { cut(t, face, size, most) } }

    /** [t] in lines no wider than [most], at most [lines] of them. */
    fun wrap(t: String, face: Face, size: Float, most: Float, lines: Int): List<String> {
        set(face, size, 0f); val out = ArrayList<String>(); var left = t.trim(); val room = most * g.scale
        while (left.isNotEmpty() && out.size < lines) {
            if (out.size == lines - 1) { out += TextUtils.ellipsize(left, paint, room, TextUtils.TruncateAt.END).toString(); break }
            var n = paint.breakText(left, true, room, null).coerceAtLeast(1)
            if (n < left.length) { val space = left.lastIndexOf(' ', n); if (space > 0) n = space }
            out += left.substring(0, n).trim(); left = left.substring(n).trim()
        }
        return out
    }

    /** Somewhere to draw a shape. The chip reads such a picture four at a time, so its rows have to be that long. */
    private fun shape(w: Int, h: Int) = Bitmap.createBitmap((w + 3) and -4, h, Bitmap.Config.ALPHA_8)

    fun word(t: String, face: Face, size: Float, space: Float = 0f): Word {
        val m = said.getOrPut(key(face, size, space)) { HashMap() }
        m[t]?.let { it.seen = frame; return it }
        set(face, size, space); val s = g.scale; val wide = paint.measureText(t); val w = ceil(wide).toInt() + (6 * s).toInt(); val h = ceil(size * 1.75f * s).toInt(); val base = (size * 1.28f * s).roundToInt()
        val b = shape(w.coerceAtMost(4096), h); paint.color = -1; Canvas(b).drawText(t, 3 * s, base.toFloat(), paint)
        val made = Word(g.upload(b), b.width / s, h / s, base / s, wide / s); b.recycle(); made.seen = frame; m[t] = made; count++
        return made
    }

    private fun snap(v: Float) = (v * g.scale).roundToInt() / g.scale

    enum class Align { LEFT, CENTER, RIGHT }

    /** Writes [t] with its foot at [y]. Says how wide it was. */
    fun say(t: String, face: Face, size: Float, x: Float, y: Float, ink: Int, alpha: Float = 1f, align: Align = Align.LEFT, space: Float = 0f): Float {
        if (t.isEmpty()) return 0f
        val s = word(t, face, size, space); if (alpha <= .003f) return s.wide
        val left = when (align) { Align.LEFT -> x; Align.CENTER -> x - s.wide / 2; Align.RIGHT -> x - s.wide }
        g.word(s.tex, snap(left - 3), snap(y - s.base), s.w, s.h, ink, alpha); return s.wide
    }

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = -1 }

    /** The glyph called [name], [size] across, its middle at [x], [y]. [grow]: shown bigger than that, for a moment. */
    fun mark(name: String, size: Float, x: Float, y: Float, ink: Int, alpha: Float = 1f, grow: Float = 1f) {
        if (alpha <= .003f) return; val d = Glyph.ALL[name] ?: return
        val m = marks.getOrPut((size * 10).roundToInt()) { HashMap() }
        val t = m.getOrPut(name) {
            val px = (size * g.scale).roundToInt(); val b = shape(px, px); val c = Canvas(b); val k = px / d.box
            c.concat(android.graphics.Matrix().apply { setScale(k, k); preTranslate(0f, d.down) })
            for (p in d.paths) { val path: Path = PathParser.createPathFromPathData(p.d); if (p.w > 0f) { line.style = Paint.Style.STROKE; line.strokeWidth = p.w } else line.style = Paint.Style.FILL; c.drawPath(path, line) }
            g.upload(b).also { b.recycle() }
        }
        if (grow != 1f) g.word(t, x - size * grow / 2, y - size * grow / 2, t.w / g.scale * grow, t.h / g.scale * grow, ink, alpha)
        else g.word(t, snap(x - size / 2), snap(y - size / 2), t.w / g.scale, t.h / g.scale, ink, alpha)
    }
}
