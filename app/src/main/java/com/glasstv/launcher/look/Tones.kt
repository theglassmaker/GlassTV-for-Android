package com.glasstv.launcher.look

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Color, by how light it looks: a hue is kept, and moved to the lightness it's
 * needed at. So a pale banner and a dark one both give a page that can be read.
 */
object Tone {
    private fun lin(v: Float) = if (v <= .04045f) v / 12.92f else ((v + .055f) / 1.055f).pow(2.4f)
    private fun enc(v: Float): Float { val k = v.coerceIn(0f, 1f); return if (k <= .0031308f) 12.92f * k else 1.055f * k.pow(1 / 2.4f) - .055f }

    /** How much color [c] has, which (in radians), and how light it is (0 to 100). */
    fun lch(c: Int): FloatArray {
        val r = lin(Color.red(c) / 255f); val g = lin(Color.green(c) / 255f); val b = lin(Color.blue(c) / 255f)
        fun f(t: Float) = if (t > .008856f) cbrt(t) else 7.787f * t + 16f / 116
        val x = f((.4124f * r + .3576f * g + .1805f * b) / .95047f); val y = f(.2126f * r + .7152f * g + .0722f * b); val z = f((.0193f * r + .1192f * g + .9505f * b) / 1.08883f)
        val a = 500 * (x - y); val bb = 200 * (y - z)
        return floatArrayOf(hypot(a, bb), atan2(bb, a), 116 * y - 16)
    }

    /** [hue] at lightness [t], with as much of [chroma] as there is room for there. */
    fun of(hue: Float, chroma: Float, t: Float): Int {
        var c = chroma
        while (true) {
            val fy = (t + 16) / 116; val fx = fy + c * cos(hue) / 500; val fz = fy - c * sin(hue) / 200
            fun inv(v: Float) = if (v > .206893f) v * v * v else (v - 16f / 116) / 7.787f
            val x = .95047f * inv(fx); val y = inv(fy); val z = 1.08883f * inv(fz)
            val r = 3.2406f * x - 1.5372f * y - .4986f * z; val g = -.9689f * x + 1.8758f * y + .0415f * z; val b = .0557f * x - .204f * y + 1.057f * z
            if ((min(r, min(g, b)) > -.002f && max(r, max(g, b)) < 1.002f) || c <= 0f) return rgb(enc(r), enc(g), enc(b))
            c = max(0f, c - 1.5f)
        }
    }

    fun rgb(r: Float, g: Float, b: Float): Int = Color.rgb((r * 255 + .5f).toInt().coerceIn(0, 255), (g * 255 + .5f).toInt().coerceIn(0, 255), (b * 255 + .5f).toInt().coerceIn(0, 255))

    /** [a] on its way to [b]. */
    fun mix(a: Int, b: Int, k: Float): Int {
        if (k <= 0f) return a; if (k >= 1f) return b
        fun at(s: Int): Int { val x = (a ushr s) and 255; val y = (b ushr s) and 255; return (x + (y - x) * k + .5f).toInt() }
        return -0x1000000 or (at(16) shl 16) or (at(8) shl 8) or at(0)
    }

    /** [c], [a] of the way to solid. */
    fun clear(c: Int, a: Float): Int = (c and 0xFFFFFF) or ((a.coerceIn(0f, 1f) * 255 + .5f).toInt() shl 24)

    const val FULL = 36f

    /** How much color something may have here: more than a dull picture has, and less than a loud one. */
    fun accent(own: Float) = min(own * 1.6f, FULL)
}

/** The two colors a picture brings: the one it's known by, and the one it ends in. */
class Hues(val accent: Int, val foot: Int) {
    companion object {
        /** Before anything is known: GlassTV's own blue. */
        val OWN = Hues(0xFF3F8CF0.toInt(), 0xFF2A4FA8.toInt())
        fun of(c: Int) = Hues(c, c)

        /** An app, from its banner: one color, the page's and its own. A black and white one stays gray. */
        fun ofBanner(b: Bitmap): Hues = read(b).let { Hues(it.accent, it.accent) }

        /** A show, from its picture: what stands out in it, and what's at its foot, where it melts into the page. */
        fun ofArt(b: Bitmap): Hues = read(b)

        private fun read(source: Bitmap): Hues {
            val w = 32; val h = 18
            val small = runCatching {
                val soft = if (source.config == Bitmap.Config.HARDWARE) source.copy(Bitmap.Config.ARGB_8888, false) else source
                // Halved a time or two first, so every part of a big picture counts and not one dot in thirty.
                val half = if (soft.width > w * 6) Bitmap.createScaledBitmap(soft, w * 4, h * 4, true) else soft
                Bitmap.createScaledBitmap(half, w, h, true)
            }.getOrNull() ?: return OWN
            val px = IntArray(w * h); small.getPixels(px, 0, w, 0, 0, w, h)
            val bins = 24; val weight = FloatArray(bins); val a = FloatArray(bins); val b = FloatArray(bins); val l = FloatArray(bins)
            var all = 0f; var color = 0f; var fa = 0f; var fb = 0f; var fl = 0f; var fw = 0f; var ma = 0f; var mb = 0f; var ml = 0f
            for (i in px.indices) {
                val c = px[i]; if (Color.alpha(c) < 100) continue
                val (chroma, hue, light) = Tone.lch(c).let { Triple(it[0], it[1], it[2]) }
                all += 1f; color += chroma; val ca = chroma * cos(hue); val cb = chroma * sin(hue); ma += ca; mb += cb; ml += light
                // Next to black and white, what color there is means little.
                val room = ((light - 6f) / 18f).coerceIn(0f, 1f) * ((99f - light) / 10f).coerceIn(0f, 1f)
                val k = chroma.pow(1.35f) * room; val bin = (((hue / 6.2831853f + 1f) % 1f) * bins).toInt().coerceIn(0, bins - 1)
                weight[bin] += k; a[bin] += ca * k; b[bin] += cb * k; l[bin] += light * k
                if (i / w > h * .5f && i % w < w * .7f) { fw += 1f; fa += ca; fb += cb; fl += light }
            }
            if (all == 0f) return OWN
            if (color / all < 3.5f) { val gray = Tone.of(atan2(mb, ma), min(hypot(ma, mb) / all, 4f), 55f); return Hues(gray, gray) }
            var best = 0; var most = -1f
            for (i in 0 until bins) { val s = weight[i] + .7f * (weight[(i + 1) % bins] + weight[(i + bins - 1) % bins]); if (s > most) { most = s; best = i } }
            var sw = 0f; var sa = 0f; var sb = 0f; var sl = 0f
            for (d in -1..1) { val i = (best + d + bins) % bins; sw += weight[i]; sa += a[i]; sb += b[i]; sl += l[i] }
            val accent = Tone.of(atan2(sb, sa), hypot(sa, sb) / sw, (sl / sw).coerceIn(30f, 78f))
            val foot = if (fw > 0f) Tone.of(atan2(fb, fa), hypot(fa, fb) / fw, (fl / fw).coerceIn(12f, 80f)) else accent
            return Hues(accent, foot)
        }
    }
}

/** What a page is colored with. Every look has the same names for it. */
class Tones(
    val wash: Int, val ground: Int, val spot: Int,
    /** The dock's glass, which is the page's opposite, and what's written on it. */
    val bar: Int, val barInk: Int,
    /** What the remote is on, when it's a button: the lightest thing on a dark page and the deepest on a light one. */
    val lit: Int, val litInk: Int,
    val ink: Int, val quiet: Int, val container: Int, val onContainer: Int, val primary: Int, val onPrimary: Int
) {
    fun to(o: Tones, k: Float) = if (k >= 1f) o else Tones(
        Tone.mix(wash, o.wash, k), Tone.mix(ground, o.ground, k), Tone.mix(spot, o.spot, k), Tone.mix(bar, o.bar, k), Tone.mix(barInk, o.barInk, k), Tone.mix(lit, o.lit, k), Tone.mix(litInk, o.litInk, k),
        Tone.mix(ink, o.ink, k), Tone.mix(quiet, o.quiet, k), Tone.mix(container, o.container, k), Tone.mix(onContainer, o.onContainer, k), Tone.mix(primary, o.primary, k), Tone.mix(onPrimary, o.onPrimary, k)
    )

    fun same(o: Tones) = wash == o.wash && ground == o.ground && spot == o.spot && bar == o.bar && lit == o.lit && ink == o.ink && container == o.container && primary == o.primary

    companion object {
        fun of(look: Skin, hues: Hues, dark: Boolean): Tones = when (look) { Skin.MATERIAL -> glass(hues, dark); Skin.ORIGINAL -> plain(hues, dark); Skin.SEA -> sea(hues, dark) }

        private class Page(val hue: Float, val chroma: Float, val footOwn: Float, val ph: Float)
        private fun page(h: Hues): Page { val a = Tone.lch(h.accent); val f = Tone.lch(h.foot); return Page(a[1], Tone.accent(a[0]), f[0], if (f[0] < 4f) a[1] else f[1]) }

        /** Material Glass: the page in the color a picture ends in, and what's on it in the one it's known by. */
        private fun glass(hues: Hues, dark: Boolean): Tones {
            val g = page(hues)
            fun p(t: Float, c: Float, most: Float) = Tone.of(g.ph, min(max(c, min(4f, most)), most), t)
            fun t(v: Float, most: Float = Tone.FULL) = Tone.of(g.hue, min(g.chroma, most), v)
            val f = g.footOwn
            return if (dark) Tones(
                wash = p(17f, f * 1.2f, 17f), ground = p(7.5f, f, 9f), spot = p(12.5f, f, 11f), bar = Tone.of(g.ph, min(max(f, 6f), 14f), 84f), barInk = Tone.of(g.ph, 14f, 14f),
                lit = Tone.of(g.ph, min(max(f, 4f), 7f), 95f), litInk = Tone.of(g.ph, 16f, 13f), ink = t(92f, 4f), quiet = t(80f, 8f), container = t(31f, 28f), onContainer = t(95f, 8f), primary = t(80f), onPrimary = t(16f, 22f)
            ) else Tones(
                wash = p(85f, f * 1.3f, 17f), ground = p(95f, f, 8f), spot = p(90.5f, f, 11f), bar = Tone.of(g.ph, min(max(f, 8f), 20f), 27f), barInk = Tone.of(g.ph, 6f, 96f),
                lit = Tone.of(g.ph, min(max(f, 10f), 30f), 22f), litInk = Tone.of(g.ph, 5f, 98f), ink = t(10f, 4f), quiet = t(30f, 8f), container = t(85f, 20f), onContainer = t(16f, 22f), primary = t(40f), onPrimary = 0xFFFFFFFF.toInt()
            )
        }

        /** Original: the same, flat, with nothing seen through anything. */
        private fun plain(hues: Hues, dark: Boolean): Tones {
            val t = glass(hues, dark); val g = page(hues); val c = min(g.footOwn, 34f)
            return Tones(
                wash = Tone.of(g.ph, min(c * 1.2f, 34f), if (dark) 26f else 80f), ground = Tone.of(g.ph, min(c, 20f), if (dark) 10f else 93f), spot = Tone.of(g.ph, min(c, 24f), if (dark) 16f else 87f),
                bar = Tone.of(g.ph, min(c, 24f), if (dark) 24f else 99f), barInk = t.ink, lit = t.primary, litInk = t.onPrimary, ink = t.ink, quiet = t.quiet, container = t.container, onContainer = t.onContainer, primary = t.primary, onPrimary = t.onPrimary
            )
        }

        private const val PAPER = 0xFFF4F5F0.toInt()
        private const val TIDE = 0xFF0E1716.toInt()

        /** Sea Glass: pastel on paper by day, deep and lit from its edges at night. */
        class Pigment(val body: Int, val edge: Int, val ink: Int)
        fun pigment(c: Int, dark: Boolean): Pigment {
            val (own, h) = Tone.lch(c).let { it[0] to it[1] }
            return if (dark) Pigment(Tone.of(h, min(own * .7f, 26f), 41f), Tone.of(h, min(own * .7f, 28f), 74f), Tone.of(h, 9f, 92f)) else Pigment(Tone.of(h, min(own * .6f, 20f), 85f), Tone.of(h, min(own * .5f, 14f), 94f), Tone.of(h, 30f, 31f))
        }

        private fun sea(hues: Hues, dark: Boolean): Tones {
            val p = pigment(hues.foot, dark); val q = pigment(hues.accent, dark); val base = if (dark) TIDE else PAPER
            val fog = if (dark) 0xFF33403D.toInt() else 0xFFE6E6DE.toInt(); val ink = if (dark) 0xFFE8EEEA.toInt() else 0xFF233C37.toInt()
            return Tones(
                wash = Tone.mix(base, p.body, if (dark) .55f else .85f), ground = Tone.mix(base, p.body, if (dark) .16f else .22f), spot = Tone.mix(base, q.body, if (dark) .30f else .42f), bar = Tone.mix(fog, p.body, .45f), barInk = ink,
                lit = if (dark) 0xFFDCE8E2.toInt() else 0xFFFFFFFF.toInt(), litInk = 0xFF1D332E.toInt(), ink = ink, quiet = if (dark) 0xFFA3B1AA.toInt() else 0xFF5F6C65.toInt(), container = Tone.mix(fog, p.body, .5f), onContainer = ink,
                primary = if (dark) q.edge else q.ink, onPrimary = if (dark) 0xFF10201C.toInt() else 0xFFFFFFFF.toInt()
            )
        }

        /** What a card is made of, in the colors of what's on it. */
        fun plate(hues: Hues, dark: Boolean): FloatArray { val c = Tone.lch(Tone.mix(hues.foot, hues.accent, .22f)); return floatArrayOf(min(Tone.accent(c[0]), if (dark) 18f else 19f), c[1]) }
        fun card(look: Skin, hues: Hues, dark: Boolean): Int = if (look == Skin.SEA) Tone.mix(if (dark) 0xFF16211F.toInt() else 0xFFFBFAF5.toInt(), pigment(hues.foot, dark).body, if (dark) .5f else .55f) else plate(hues, dark).let { Tone.of(it[1], it[0], if (dark) 21f else 86f) }
        fun cardInk(hues: Hues, dark: Boolean): Int = plate(hues, dark).let { if (dark) Tone.of(it[1], 6f, 95f) else Tone.of(it[1], 14f, 14f) }

        /** The glow round something, in its own color, or in no color to speak of. */
        fun glow(hues: Hues, dark: Boolean, own: Boolean): Int { val c = Tone.lch(hues.accent); return Tone.of(c[1], if (own) min(Tone.accent(c[0]), if (dark) 34f else 40f) else min(c[0], 5f), if (dark) (if (own) 70f else 88f) else (if (own) 52f else 34f)) }
    }
}

/** The three looks. */
enum class Skin { MATERIAL, ORIGINAL, SEA }
