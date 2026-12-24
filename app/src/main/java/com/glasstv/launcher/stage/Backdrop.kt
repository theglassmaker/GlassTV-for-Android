package com.glasstv.launcher.stage

import com.glasstv.launcher.data.Appearance
import com.glasstv.launcher.data.Dim
import com.glasstv.launcher.data.Finish
import com.glasstv.launcher.data.Forecast
import com.glasstv.launcher.data.Look
import com.glasstv.launcher.data.Settings
import com.glasstv.launcher.data.Sky
import com.glasstv.launcher.data.Wallpaper
import com.glasstv.launcher.data.Wallpapers
import com.glasstv.launcher.gl.Frame
import com.glasstv.launcher.gl.Glass
import com.glasstv.launcher.gl.Painter
import com.glasstv.launcher.gl.Tex
import com.glasstv.launcher.look.Hues
import com.glasstv.launcher.look.Skin
import com.glasstv.launcher.look.Tones
import com.glasstv.launcher.sky.Air
import com.glasstv.launcher.sky.LiveSky
import java.util.Calendar
import kotlin.math.exp
import kotlin.math.roundToInt

/** What it's like outside, as a picture: by the weather, and by the sun's own times. */
object Outside {
    private const val HOUR = 3_600_000L
    private const val MINUTE = 60_000L

    /** Whether the sun is up, and how far off its rising and setting are. Seven to six, when that isn't known. */
    private fun sun(f: Forecast?, now: Long): Triple<Boolean, Boolean, Boolean> {
        val rise = f?.sunrise ?: 0L; val length = (f?.sunset ?: 0L) - rise
        if (rise <= 0L || length !in 1 until 24 * HOUR) { val h = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY); return Triple(h in 7..17, h == 7, h == 17) }
        val since = Math.floorMod(now - rise, 24 * HOUR)
        return Triple(since < length, since < 55 * MINUTE || since > 24 * HOUR - 30 * MINUTE, since in (length - 50 * MINUTE)..(length + 20 * MINUTE))
    }

    fun up(f: Forecast?, now: Long = System.currentTimeMillis()) = sun(f, now).first

    fun air(f: Forecast?, now: Long = System.currentTimeMillis()): Air {
        val (up, rising, setting) = sun(f, now)
        return when (f?.now?.sky) {
            Sky.Storm -> Air.STORM
            Sky.Rain -> Air.RAIN
            Sky.Snow -> if (up) Air.SNOW else Air.SNOWY_NIGHT
            Sky.Cloudy, Sky.Fog -> if (up) Air.CLOUDY else Air.NIGHT
            else -> if (rising) Air.SUNRISE else if (setting) Air.SUNSET else if (up) Air.CLEAR else Air.NIGHT
        }
    }

    /** Its glyph, by day or by night. */
    fun mark(sky: Sky?, day: Boolean) = when (sky) { Sky.Storm -> "storm"; Sky.Rain -> "rain"; Sky.Snow -> "snow"; Sky.Cloudy, Sky.Fog -> "cloudy"; Sky.PartlyCloudy -> if (day) "partly" else "cloudy"; else -> if (day) "clear" else "night" }
}

/**
 * What everything stands on: the colors of what the remote is on with its
 * picture melting into them, a sky that moves, or a picture. And what the glass
 * sees of it, which is the same thing small and blurred.
 */
class Backdrop(private val s: Stage) {

    private class Picture(val uri: String, val shot: Shot, var pan: Float) { var k = 0f }

    // ------------------------------------------------------------- the colors

    var shown: Tones = Tones.of(Skin.MATERIAL, Hues.OWN, true); private set
    private var from = shown
    private var to = shown
    private var turning = 1f
    private var hues = Hues.OWN

    val dark: Boolean get() = air?.dark == true || when (s.set.appearance) { Appearance.Light -> false; Appearance.Dark -> true; Appearance.Auto -> !Outside.up(s.scene.forecast) }
    /** Another look than the one that's on, for a little picture of it. */
    private var other: Look? = null
    private val look: Look get() = other ?: s.set.look
    val skin: Skin get() = when (look) { Look.Glass -> Skin.MATERIAL; Look.Original -> Skin.ORIGINAL; Look.SeaGlass -> Skin.SEA }
    val liquid: Boolean get() = look == Look.Glass && s.set.finish == Finish.Liquid

    /** The weather outside is what's shown, whatever the home screen has behind it. */
    var outside = false
        set(v) { if (field == v) return; field = v; again(); fresh = true }

    /** The sky behind everything, when there is one. */
    val air: Air? get() = if (s.above) null else if (outside) Outside.air(s.scene.forecast) else s.set.behind.let { b -> if (b == Settings.LIVE) Outside.air(s.scene.forecast) else Air.entries.firstOrNull { it.name == b } }
    val wall: Wallpaper? get() = s.set.behind.let { if (it.startsWith(Settings.WALL) && !outside && !s.above) Wallpapers.byId(it.removePrefix(Settings.WALL)) else null }
    /** Whether it's the colors of what the remote is on. */
    val shows: Boolean get() = air == null && wall == null

    /** Colors for what the remote is on now. A sky or a picture has its own, and keeps them. */
    fun become(h: Hues, atOnce: Boolean = false) {
        hues = h; val own = air?.hues ?: wall?.let { it.hues ?: wallShot?.hues ?: Hues.OWN } ?: h; val next = Tones.of(skin, own, dark)
        if (atOnce) { shown = next; from = next; to = next; turning = 1f } else if (!next.same(to)) { from = shown; to = next; turning = 0f }
    }

    /** Does [draw] as if [look] were the one that's on, with the picture at [at] behind it and its colors [h]. */
    fun asIf(look: Look, h: Hues, at: String?, draw: () -> Unit) {
        val a = shown; val b = from; val c = to; val d = turning; val own = hues; val p = art; val q = was
        other = look; s.type.look = skin; art = at?.let { Picture(it, s.pictures.at(it, 1280), 0f).apply { k = 1f } }; was = null; become(h, true); fresh = true
        try { draw() } finally { other = null; s.type.look = skin; shown = a; from = b; to = c; turning = d; hues = own; art = p; was = q; fresh = true; softAt = -1f }
    }

    /** The same colors again, after something else about the look has changed. */
    fun again() = become(hues, true)

    /** The colors it was turning into, and the picture that was coming, at once. */
    fun rest() { again(); next?.let { n -> next = null; show(n.first, 0) }; was = null; art?.let { it.pan = 0f; if (it.shot.tex != null) it.k = 1f } }

    // ----------------------------------------------------------- the pictures

    private var art: Picture? = null
    private var was: Picture? = null
    private var next: Triple<String?, Int, Float>? = null

    /** The picture of what the remote is on, once it's stayed there a moment. */
    fun picture(uri: String?, dir: Int, atOnce: Boolean = false) {
        if (atOnce) { next = null; show(uri, 0); art?.k = 1f } else next = Triple(uri, dir, .11f)
    }

    private fun show(uri: String?, dir: Int) { if (art?.uri == uri) return; art?.let { if (it.k > .3f) was = it }; art = uri?.let { Picture(it, s.pictures.at(it, 1280), dir * (PAST - 4)) } }

    // ---------------------------------------------------------------- the sky

    private var sky: LiveSky? = null
    private var coming: LiveSky? = null
    /** Whether it's moving right now, and so needs drawing. */
    var drifting = false; private set

    private fun lookUp() {
        val a = air
        if (a == null) { sky?.forget(s.g); sky = null; coming?.forget(s.g); coming = null; return }
        val real = s.set.realSky; val dusk = dark && !a.dark; fun fits(x: LiveSky?) = x != null && x.air == a && x.real == real && x.dusk == dusk
        if (fits(sky)) { coming?.forget(s.g); coming = null; return }
        if (!fits(coming)) { coming?.forget(s.g); coming = LiveSky(a, real, dusk).also { it.load(s.context, (Painter.TALL * s.g.scale * SKY).roundToInt(), s.helpers) { s.wake() } } }
    }

    private var wallShot: Shot? = null
    private var wallUri: String? = null
    /** Where the picture behind everything is, when there is one. The one of the day has to be asked for first. */
    fun wallAt(): String? = wall?.let { if (it.id == Wallpapers.DAILY_ID) daily else Wallpapers.uriFor(s.context, it, dark) }
    private var daily: String? = null
    /** Today's picture, once its address is known. */
    fun today(uri: String?) { if (daily != uri) { daily = uri; fresh = true; s.wake() } }

    /** Moves it all on. True while there's something to see of that. */
    fun step(dt: Float, still: Boolean): Boolean {
        var busy = false; val a = art; val w = was
        if (turning < 1f) { turning = clamp(turning + dt / .38f); shown = from.to(to, smooth(0f, 1f, turning)); busy = true }
        next?.let { (uri, dir, t) -> busy = true; if (t - dt <= 0f) { next = null; show(uri, dir) } else next = Triple(uri, dir, t - dt) }
        if (a != null) { a.shot.seen(); if (a.k < 1f && a.shot.tex != null) { a.k = clamp(a.k + dt / .34f); busy = true }; if (a.pan != 0f) { a.pan *= exp(-dt * 6.5f); if (kotlin.math.abs(a.pan) < .05f) a.pan = 0f; busy = true } }
        if (w != null) { w.shot.seen(); w.k -= dt / .22f; busy = true; if (w.k <= 0f) was = null }
        lookUp()
        coming?.let { c -> if (c.develop(s.g)) busy = true; if (c.ready) { val old = sky; if (old != null) s.dissolve(); sky = c; coming = null; old?.forget(s.g); fresh = true; busy = true } else busy = true }
        val uri = wallAt()
        if (uri != wallUri) { wallUri = uri; wallShot = uri?.let { s.pictures.at(it, 1920) }; fresh = true }
        wallShot?.let { it.seen(); if (it.tex != null && wallDrawn !== it.tex) { fresh = true; again() } }
        drifting = false; val now = sky
        if (now != null && !still && !s.set.lessMotion) { now.step(dt); drifting = true; fresh = true }
        return busy
    }

    private fun Shot.seen() = s.pictures.keep(this)

    // -------------------------------------------------------------- drawing it

    private var base: Frame? = null
    private var soft: Frame? = null
    private var spare: Frame? = null
    private var clear: Frame? = null
    private var wallDrawn: Tex? = null
    /** Something about it has changed that the numbers below don't say. */
    var fresh = true
    private var turned = -1f
    private var was0: Tones? = null
    private var softAt = -1f
    private val turn = s.home.motion.spring(0f, 40f, .72f)
    fun nudge(by: Float) { turn.to += by * .22f }

    fun forget(gone: Boolean) {
        if (!gone) listOfNotNull(base, soft, spare, clear).forEach(s.g::forget); base = null; soft = null; spare = null; clear = null; fresh = true
        if (gone) { sky = null; coming = null } else { sky?.forget(s.g); coming?.forget(s.g); sky = null; coming = null }; art = null; was = null; wallShot = null; wallUri = null; wallDrawn = null
    }

    private fun sized(f: Frame?, k: Float): Frame { val w = (Painter.WIDE * s.g.scale * k).roundToInt(); val h = (Painter.TALL * s.g.scale * k).roundToInt(); if (f != null && f.w == w && f.h == h) return f; f?.let(s.g::forget); return s.g.frame(w, h) }

    private fun pictures(y0: Float, alpha: (Picture) -> Float, draw: (Tex, Float, Float) -> Unit) { for (p in arrayOf(was, art)) { val t = p?.shot?.tex ?: continue; val k = alpha(p); if (k > .004f) draw(t, p.pan, k) } }

    /**
     * Gets it ready, before the screen is drawn on: only what's changed since
     * last time. [y0]: how far the page is down. [glass]: whether there's glass to
     * see through. [plain]: no picture of a show.
     */
    fun ready(y0: Float, glass: Boolean, plain: Boolean = false): Boolean {
        val g = s.g; val a = air; val w = wallShot?.tex.takeIf { wall != null }; val b = sized(base, if (a != null) SKY else if (w != null) 1f else .5f); val new = b !== base; base = b
        // The big shapes only turn where they can be seen.
        val shapes = shows && skin != Skin.SEA; val stale = fresh || new || shapes && turned != turn.v || was0 !== shown; val now = sky
        if (stale) {
            if (a != null && now != null) now.paint(g, b)
            else {
                g.into(b); g.ground(shown.wash, shown.ground, shown.spot, if (shapes) .85f else 0f, turn.v)
                if (w != null) { val i = s.set.dim.ordinal; g.tile(w, 0f, 0f, Painter.WIDE, Painter.TALL, 0f, if (dark) DARK[i] else LIGHT[i]); wallDrawn = w }
            }
            turned = turn.v; was0 = shown; fresh = false
        }
        val fading = shows && s.set.previews && !plain && (art != null || was != null)
        if (glass && skin != Skin.ORIGINAL && (stale || fading || softAt != y0 || liquid && shows && clear == null)) {
            softAt = y0; val f = sized(soft, SOFT).also { soft = it }; val t = sized(spare, SOFT).also { spare = it }
            if (liquid && shows) { val c = sized(clear, .5f).also { clear = it }; g.into(c); g.whole(b.tex); melt(y0, plain) }
            else g.soften(b.tex, f, t, if (skin == Skin.SEA) 7f else 5f) { melt(y0, plain) }
        }
        return stale
    }

    private fun melt(y0: Float, plain: Boolean) {
        if (!shows || !s.set.previews || plain) return
        val fade = clamp(1 - y0 / 170); pictures(y0, { it.k * fade }) { t, pan, k -> s.g.melt(t, 252 + pan, -54 - y0 * .35f, 708f + PAST, 398.25f, k) }
    }

    /** Draws it, on whatever is being drawn on. */
    fun draw(y0: Float, plain: Boolean = false, shade: Float = 1f) { s.g.whole(base!!.tex, shade); melt(y0, plain) }

    /** What a sheet of glass is made of, here, in this look. */
    fun glass(sharp: Tex = (if (liquid && shows) clear?.tex else null) ?: base!!.tex, blurred: Tex = soft?.tex ?: base!!.tex, bend: Float = 35f, even: Boolean = false, crisp: Boolean = liquid): Glass {
        val d = dark
        return when (skin) {
            Skin.ORIGINAL -> Glass(sharp, blurred, false, 0f, 0f, 0f, if (d) .10f else .05f, shown.ground)
            Skin.SEA -> Glass(sharp, blurred, false, 16f, 0f, 1f, if (d) .12f else .06f, shown.ground)
            Skin.MATERIAL -> Glass(sharp, blurred, crisp, bend, if (even) 0f else (if (d) .95f else .62f) * (if (liquid) 1.15f else 1f), if (even) 1f else 0f, if (d) .11f else .05f, shown.ground)
        }
    }

    /** How much color a sheet has in it: [v], or what this look has instead. */
    fun firm(v: Float) = when (skin) { Skin.ORIGINAL -> .94f; Skin.SEA -> minOf(.9f, v + .14f); Skin.MATERIAL -> if (liquid) v - .08f else v }

    companion object {
        /** How sharp a moving sky is, and the page as the glass sees it: shares of the screen. */
        const val SKY = .75f
        const val SOFT = 1 / 6f
        /** How much wider than its place a picture is, to have something left at the edge while it slides. */
        private const val PAST = 30f
        private val DARK = floatArrayOf(.92f, .72f, .56f, .40f)
        private val LIGHT = floatArrayOf(.72f, .50f, .38f, .26f)
        init { check(DARK.size == Dim.entries.size) }
    }
}
