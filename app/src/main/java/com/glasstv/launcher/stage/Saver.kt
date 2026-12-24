package com.glasstv.launcher.stage

import android.os.SystemClock
import com.glasstv.launcher.data.AmbientSource
import com.glasstv.launcher.data.LocalPictures
import com.glasstv.launcher.data.SaverClock
import com.glasstv.launcher.data.SaverPlace
import com.glasstv.launcher.data.Settings
import com.glasstv.launcher.data.Wallpapers
import com.glasstv.launcher.gl.Frame
import com.glasstv.launcher.gl.Painter
import com.glasstv.launcher.gl.Tex
import com.glasstv.launcher.look.Face
import com.glasstv.launcher.look.Tone
import com.glasstv.launcher.look.Type
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * The screensaver: a sky, pictures one after the other, or only the time. Any
 * button ends it, and then it's [before] again. [dream]: Android is what started
 * it, and Android sees to the buttons.
 */
class Saver(private val s: Stage, private val dream: Boolean = false, private val before: Page? = null) : Page {
    /** [shapes]: it's only shapes, cut out, and what's between them is the page. */
    private class Slide(val uri: String, val name: String? = null, val about: String? = null, val shapes: Boolean = false)

    private val source = s.set.ambientSource
    private val every = s.set.saverEvery.seconds.toFloat()
    private val zoom = s.set.saverZoom && !s.set.lessMotion
    private val black = source == AmbientSource.Clock
    private val skies = source == AmbientSource.Weather || source == AmbientSource.Home && s.back.air != null
    override val sky get() = skies
    override var drifting = false; private set

    /** How long it's been on, and since when nothing has had to move. */
    private var t = 0f
    private var rested = 0L
    private var due = -1

    @Volatile private var list: List<Slide> = emptyList()
    @Volatile private var fresh = false
    private var missed = 0
    private var had = s.back.wallAt()

    init {
        if (source == AmbientSource.Weather) s.back.outside = true
        list = when (source) {
            AmbientSource.Home -> s.back.wallAt()?.let { listOf(own(it)) } ?: shows().ifEmpty { pictures() }
            AmbientSource.Shows -> shows().ifEmpty { pictures() }
            AmbientSource.Photos -> { s.helpers.execute { list = photos().ifEmpty { pictures() }; fresh = true; s.wake() }; emptyList() }
            else -> pictures()
        }
    }

    override fun end() { s.back.outside = false; soft.values.forEach(s.g::forget); soft.clear(); spare?.let(s.g::forget); spare = null }

    /** What's on in your apps, in no order, so it isn't always the same one that comes first. */
    private fun shows() = s.scene.rows.flatMap { r -> r.items.mapNotNull { i -> i.program?.let { p -> p.landscapeArt?.let { Slide(it, p.title, i.app?.let(s.store::labelOf)) } } } }.distinctBy { it.uri }.shuffled().take(24)

    /** The ones GlassTV comes with. */
    private fun pictures() = Wallpapers.all.filter { it.resId != null }.shuffled().mapNotNull { w -> Wallpapers.uriFor(s.context, w, s.back.dark)?.let { Slide(it, shapes = w.light != null) } }
    /** The one that's behind the home screen. */
    private fun own(at: String) = Slide(at, shapes = Wallpapers.byId(s.set.behind.removePrefix(Settings.WALL)).let { it.light != null && Settings.WALL + it.id == s.set.behind })

    /** The ones on this TV that are big enough to fill it. */
    private fun photos() = if (!LocalPictures.hasPermission(s.context)) emptyList() else LocalPictures.photos(s.context).shuffled().take(200).map { Slide(it.uri) }

    private fun shot(n: Int) = s.pictures.at(list[n % list.size].uri, 1920)

    /** Shapes on a light page: the words on them are dark. */
    private fun day(n: Int) = list[n % list.size].shapes && !s.back.dark
    /** A dark one of the colors at a picture's foot, for the words to be read on. */
    private fun foot(n: Int): Int = if (list[n % list.size].shapes) Tone.mix(BLACK, s.back.shown.ground, if (s.back.dark) .8f else 1f) else shot(n).hues?.let { h -> Tone.lch(h.foot).let { Tone.of(it[1], minOf(it[0], 24f), 11f) } } ?: 0xFF101014.toInt()

    // --------------------------------------------------------------- moving on

    override fun step(dt: Float): Boolean {
        if (rested > 0L) { t += (SystemClock.uptimeMillis() - rested) / 1000f; rested = 0L }
        if (fresh) { fresh = false; t = 0f; due = -1 }
        t += dt; drifting = false; if (skies || black) return false; val all = list; if (all.isEmpty()) return false
        if (source == AmbientSource.Home) s.back.wallAt()?.let { if (it != had) { had = it; list = listOf(own(it)); return true } }
        if (all.size == 1 && !zoom) t = minOf(t, every - 1)
        val n = (t / every).toInt(); val u = t % every; val it = shot(n)
        // One that can't be had, without the internet for one, is passed over. If that goes for all of them, there are the pictures GlassTV comes with.
        if (it.tex == null && it.failed != 0L) { if (++missed >= all.size) { list = pictures(); missed = 0 }; t = (n + 1) * every; return true } else if (it.tex != null) missed = 0
        if (it.tex == null || it.k < 1f || n > 0 && u < TURN) return true
        // The next one's asked for in good time. Then, if nothing's to move, nothing is drawn till it's its turn.
        if (all.size > 1) shot(n + 1); if (zoom) { drifting = true; return false }
        rested = SystemClock.uptimeMillis(); if (all.size > 1 && due != n) { due = n; s.host.wakeIn(every - u + .03f) }
        return false
    }

    // --------------------------------------------------------------- drawing it

    /** A picture that's taller than the screen is wide is shown whole, with itself behind it, blurred. */
    private val soft = LinkedHashMap<Int, Frame>()
    private var spare: Frame? = null
    private fun tall(t: Tex) = t.w < t.h * 1.3f
    private fun blurred(n: Int) {
        val x = shot(n).tex ?: return; if (!tall(x) || n in soft) return; val g = s.g; while (soft.size >= 2) { val k = soft.keys.first(); g.forget(soft.remove(k)!!) }
        val f = g.frame(320, 180); val o = spare ?: g.frame(320, 180).also { spare = it }; g.into(f); g.tile(x, 0f, 0f, Painter.WIDE, Painter.TALL, 0f, small = true); g.blur(f, o, 22f); soft[n] = f
    }

    private fun put(n: Int, a: Float, age: Float) {
        val g = s.g; val it = shot(n); val x = it.tex ?: return; val z = if (zoom) 1.02f + .05f * age / (every + TURN) else 1f; val k = a * it.k; val f = soft[n]
        if (f == null) { val w = Painter.WIDE * z; val h = Painter.TALL * z; g.tile(x, (Painter.WIDE - w) * (.5f + .3f * sin(n * 2.1f)), (Painter.TALL - h) * .5f, w, h, 0f, k); return }
        g.tile(f.tex, 0f, 0f, Painter.WIDE, Painter.TALL, 0f, k); g.veil(BLACK, .28f * k); val h = Painter.TALL * (z - .02f); val w = h * x.w / x.h; g.tile(x, (Painter.WIDE - w) / 2, (Painter.TALL - h) / 2, w, h, 0f, k)
    }

    override fun draw(into: Frame?) {
        val g = s.g; val b = s.back; val n = (t / every).toInt(); val u = t % every; val turn = if (n > 0) smooth(0f, TURN, u) else 1f; val all = list; val dim = DIM[s.set.saverDim.ordinal]
        if (skies) { b.ready(400f, false, true); g.into(into); b.draw(400f, true) }
        else if (black) { g.into(into); g.veil(BLACK, 1f) }
        else {
            if (all.isNotEmpty()) { if (turn < 1f) blurred(n - 1); blurred(n) }
            // Some of the pictures are only shapes, for the page to show between.
            g.into(into); val c = b.shown; g.ground(c.wash, c.ground, c.spot, 0f, 0f); if (all.isNotEmpty()) { if (turn < 1f) put(n - 1, 1f, every + u); put(n, turn, u) }
        }
        g.veil(BLACK, dim); words(n, turn, if (black) .88f else 1 - dim * .35f)
    }

    private fun words(n: Int, turn: Float, light: Float) {
        val g = s.g; val b = s.back; val t = s.type; val set = s.set; val all = list; val now = Date(); val minute = (now.time / 60_000).toInt()
        // A little over every minute, so it isn't the same dots that are lit all night. On black, a good deal.
        val dx = if (black) 90 * sin(minute * .73f) else DX[minute % DX.size]; val dy = if (black) 74 * cos(minute * 1.13f) else DY[minute % DY.size]
        val big = if (black && set.saverClock == SaverClock.Off) SaverClock.Large else set.saverClock; val middle = black || set.saverPlace == SaverPlace.Middle; val large = big == SaverClock.Large
        val time = if (big == SaverClock.Off) "" else s.home.clockOf(now).ifEmpty { SimpleDateFormat("h:mm", Locale.US).format(now) }; val day = if (set.saverDate) SimpleDateFormat("EEEE, MMMM d", Locale.US).format(now) else ""
        val f = s.scene.forecast?.takeIf { set.saverWeather }; val degrees = f?.let { "${it.now.temperature}°" }.orEmpty()
        val p = s.scene.now?.takeIf { it.isPlaying && set.saverPlaying }; val slide = if (skies || black || all.isEmpty() || !set.saverName) null else all[n % all.size]; val name = (p?.title ?: slide?.name).orEmpty()
        val night = !skies || b.dark; val ink = if (!night) b.shown.ink else if (skies || all.isEmpty()) -1 else { val mine = if (day(n)) b.shown.ink else -1; if (turn < 1f) Tone.mix(if (day(n - 1)) b.shown.ink else -1, mine, turn) else mine }; val shade = if (skies) b.shown.ground else if (all.isEmpty()) BLACK else if (turn < 1f) Tone.mix(foot(n - 1), foot(n), turn) else foot(n)
        if (night && !black && (name.isNotEmpty() || !middle && (time + day + degrees).isNotEmpty())) g.glow(-300f, Painter.TALL + 6, Painter.WIDE + 600, 60f, 1f, shade, (if (skies) .3f else .62f) * light, 165f, true)

        // The date with the weather after it, as one line.
        val size = if (middle) (if (large) 21f else 17f) else if (large) 17f else 15f; val dw = t.measure(day, Face.BOLD, size); val gap = if (day.isEmpty() || degrees.isEmpty()) 0f else 16f; val glyph = if (degrees.isEmpty()) 0f else size * 1.5f + 5; val lw = dw + gap + glyph + t.measure(degrees, Face.BOLD, size)
        fun line(x: Float, y: Float) { t.say(day, Face.BOLD, size, x, y, ink, .92f * light); if (degrees.isNotEmpty()) { t.mark(Outside.mark(f!!.now.sky, Outside.up(f)), size * 1.5f, x + dw + gap + size * .75f, y - size * .36f, ink, .92f * light); t.say(degrees, Face.BOLD, size, x + dw + gap + glyph, y, ink, .92f * light) } }
        val under = lw > 0f
        if (middle) {
            val tall = if (large) 150f else 84f; val cx = Painter.WIDE / 2 + dx; val cy = Painter.TALL / 2 + dy; val w = max(lw, t.measure(time, Face.TITLE, tall, -.03f)); val y = cy + tall * .36f - (if (under) size * 1.1f else 0f)
            // All of the picture a little darker, not only round the words: that would show.
            if (night && !black && w > 0f) g.veil(shade, (if (skies) .16f else .32f) * light)
            t.say(time, Face.TITLE, tall, cx, y, ink, light, Type.Align.CENTER, -.03f); if (under) line(cx - lw / 2, if (time.isEmpty()) cy + size * .36f else y + size * 2.1f)
        } else {
            val y = Painter.TALL - 42 + dy; val x = 60f + dx; if (under) line(x, y); t.say(time, Face.TITLE, if (large) 84f else 46f, x - (if (large) 4f else 2f), if (under) y - (if (large) 28f else 24f) else y, ink, light, space = -.024f)
        }

        // In the other corner, what's playing, or else what the picture is of.
        if (name.isEmpty()) return; val said = t.short(name, Face.BOLD, 15f, 300f); val about = t.short((if (p != null) p.artist ?: p.appLabel else slide?.about).orEmpty(), Face.MID, 13f, 300f); val ox = if (black) dx * .3f else dx; val oy = if (black) dy * .3f else dy
        val a = (if (p != null) 1f else turn * shot(n).k) * light * (if (black) .8f else 1f); val x = Painter.WIDE - 58 + ox; val y = Painter.TALL - 42 + oy; val wide = max(t.measure(said, Face.BOLD, 15f), t.measure(about, Face.MID, 13f)); val cover = if (p != null) s.playing()?.tex else null
        t.say(said, Face.BOLD, 15f, x, if (about.isEmpty()) y else y - 18, ink, a, Type.Align.RIGHT); t.say(about, Face.MID, 13f, x, y, ink, .85f * a, Type.Align.RIGHT); cover?.let { g.tile(it, x - wide - 62, y - 40, 46f, 46f, 23f, a, cookie = 1f, turn = this.t * .2f, small = true) }
    }

    override fun press(p: Press) { s.hear(Sound.NONE); if (dream) return; s.dissolve(); s.page = if (p == Press.HOME) null else before }

    private companion object {
        const val TURN = 1.8f
        const val BLACK = 0xFF000000.toInt()
        val DIM = floatArrayOf(0f, .22f, .42f, .62f)
        val DX = floatArrayOf(0f, 4f, 8f, 4f, 0f, -4f, -8f, -4f); val DY = floatArrayOf(0f, -4f, 0f, 3f, 0f)
    }
}
