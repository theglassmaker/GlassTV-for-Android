package com.glasstv.launcher.stage

import android.content.Context
import com.glasstv.launcher.data.LauncherStore
import com.glasstv.launcher.data.SoundKind
import com.glasstv.launcher.gl.Frame
import com.glasstv.launcher.gl.Painter
import com.glasstv.launcher.look.Face
import com.glasstv.launcher.look.Fonts
import com.glasstv.launcher.look.Hues
import com.glasstv.launcher.look.Tone
import com.glasstv.launcher.look.Tones
import com.glasstv.launcher.look.Type
import java.util.concurrent.Executor
import kotlin.math.min

/** What the remote can say. */
enum class Press(val dx: Int = 0, val dy: Int = 0) { LEFT(-1, 0), RIGHT(1, 0), UP(0, -1), DOWN(0, 1), OK, HOLD, BACK, HOME, CONTROL, PLAY; val arrow get() = dx != 0 || dy != 0 }

/** What can be heard, and what it's in. */
enum class Sound {
    /** From one thing to the next, and when there's nothing further that way. */
    MOVE, EDGE,
    /** A press that does something right there. */
    TAP,
    /** Something comes up, or goes away again. */
    OPEN, BACK,
    /** An app opens. */
    LAUNCH,
    ON, OFF,
    /** Picked up to be moved, and put down. */
    LIFT, DROP,
    NONE
}

/** What the stage asks of the app it's in. All of it may be asked from the stage's own thread. */
interface Host {
    /** Something to be done on the main thread: anything that changes the store, or leaves GlassTV. */
    fun main(block: (LauncherStore) -> Unit)
    /** There's something to draw. */
    fun wake()
    fun open(i: Item)
    fun gemini()
    fun openPlaying()
    /** Brings the TV's keyboard up over [start]. [said] is told what's typed as it is, and [done] when it's finished; null if it was put away. */
    fun type(start: String, words: Boolean, said: (String) -> Unit, done: (String?) -> Unit)
    fun stopTyping()
    /** What the remote's on now, for whoever's having it read to them. */
    fun landed(what: String)
    /** Something to be heard: a little higher or lower than it's written ([rate]), and from which [side], -1 to 1. [of]: the kind it's heard in, if not the one that's chosen. */
    fun sound(what: Sound, rate: Float, side: Float, of: SoundKind? = null) = Unit
    /** What a kind of sound is like, for whoever has just chosen it, or how loud it is. */
    fun preview(of: SoundKind) = Unit
    /** There'll be something to draw in [seconds]. */
    fun wakeIn(seconds: Float) = Unit
    /** Whether the TV should stay on by itself, without its own screensaver. */
    fun awake(on: Boolean) = Unit
    /** Nothing can be drawn on this TV, and this is why. */
    fun failed(why: Throwable) = Unit
    /** What was over another app has gone again. */
    fun done() = Unit
}

/** Something over the home screen: a menu, a sheet. The home screen is held still behind it. */
interface Over {
    /** How dark what's behind it is, 0 to 1 of [Stage.DARKER]. */
    val veil: Float
    /** How blurred it is, through glass. */
    val blur: Float get() = 8f
    fun step(dt: Float): Boolean = false
    fun draw()
    fun press(p: Press)
    fun close(after: () -> Unit = {})
}

/** Something in the home screen's place: Settings, the screensaver, an app opening. */
interface Page {
    /** Covers all of it. If not, the home screen is still drawn, behind it. */
    val whole: Boolean get() = true
    /** Has the sky moving behind it. */
    val sky: Boolean get() = false
    /** Moves, but slowly: half as many frames do. */
    val drifting: Boolean get() = false
    fun step(dt: Float): Boolean = false
    fun draw(into: Frame?)
    fun press(p: Press)
    /** Something else has taken its place. */
    fun end() = Unit
}

/**
 * GlassTV's screen, all of it. It's drawn here, by hand, on a thread of its own,
 * so the remote never waits for anything else the TV is doing: a frame is only
 * ever what's on the screen, from the back forward, and when nothing moves
 * nothing is drawn at all.
 *
 * [above]: it's over another app. Then there's nothing of its own on it but a sheet,
 * and that app can be seen all round it.
 */
class Stage(val context: Context, val store: LauncherStore, val host: Host, val helpers: Executor, val above: Boolean = false) {

    lateinit var g: Painter; private set
    lateinit var type: Type; private set
    lateinit var pictures: Pictures; private set
    private val fonts = Fonts(context)
    val set get() = store.settings
    var scene: Scene = Scene(emptyList(), null, null, 6, emptyMap()); private set

    val home = Home(this)
    val back = Backdrop(this)
    val motion = Motion()

    /** What's over the home screen, and what's in its place. */
    var over: Over? = null
        set(v) { field = v; home.gone = (v as? Sheet)?.from; stale = true; settling = .5f; wake(); if (above && v == null) host.done() }
    /** How long what's under a sheet still has to come to rest. */
    private var settling = 0f
    var page: Page? = null
        set(v) { val was = field; if ((v is Saver) != (was is Saver)) host.awake(v is Saver); field = v; if (was !== v) was?.end(); if (v !is Opening) home.away = null; stale = true; wake() }

    /** Gemini has been asked for, and isn't there yet. */
    var asking = false
        set(v) { field = v; stale = true; wake() }
    /** For how long, which its glyph moves by. */
    var asked = 0f; private set

    fun wake() = host.wake()

    // --------------------------------------------------------------- starting

    private var made = false
    /** Whether there's been a screen to draw on yet. Nothing can be shown before that. */
    val ready get() = made

    /** The graphics chip is there, [w] by [h]. It may have been before, and forgotten everything. */
    fun start(w: Int, h: Int, screen: Int = 0) {
        cover = null; if (made) { back.forget(true); home.forget(true); type.clear(true); pictures.clear(true); held = null; soft = null; spare = null; old = null }
        g = Painter(); g.screen = screen; g.size(w, h); type = Type(fonts, g).also { it.look = back.skin }; pictures = Pictures(context, fonts, g, helpers) { wake() }; made = true
        if (shown && !above) home.set(scene); stale = true; back.fresh = true
    }

    /** The screen's another size. */
    fun size(w: Int, h: Int) { val was = (g.scale * Painter.WIDE).toInt(); if (was == w) return; back.forget(false); home.forget(false); type.clear(); if (w > was) { cover = null; pictures.clear(false) }; listOfNotNull(held, soft, spare, old).forEach(g::forget); held = null; soft = null; spare = null; old = null; g.size(w, h); if (shown) home.set(scene); stale = true }

    private var shown = false
    private var setAs = ""

    /** Shows [next]. The look may have changed along with it, and then the old one goes out over the new. */
    fun show(next: Scene) {
        val s = set; val look = "${s.look}${s.finish}${s.appearance}${s.glow}${s.behind}${s.dim}${s.previews}${s.tileSize}${s.names}"; val restyled = shown && look != setAs
        if (restyled || !shown) dissolve(); setAs = look; motion.calm = s.lessMotion; home.motion.calm = s.lessMotion
        val first = !shown || scene.rows.isEmpty(); scene = next; shown = true; type.look = back.skin; if (first) dissolve()
        if (above) { if (restyled) { back.again(); back.fresh = true }; stale = true; return wake() }
        home.set(next); if (restyled) { home.again(); home.corner(); back.again(); back.fresh = true }; stale = true; changed(); wake()
    }

    /** What's told when the scene has changed: a page that shows some of it. */
    var changed: () -> Unit = {}

    /** A minute has gone by. */
    fun tick() { home.corner(); if (back.air != null || set.appearance == com.glasstv.launcher.data.Appearance.Auto) back.again(); stale = true; wake() }

    // -------------------------------------------------------------- the clock

    enum class Pace { REST, SLOW, FULL }

    /** Moves everything on by [dt] seconds, and says how soon it wants to be asked again. */
    fun step(dt: Float): Pace {
        var busy = pictures.next(dt); if (busy) stale = true
        if (above) { if (back.step(dt, true)) { busy = true; stale = true }; if (motion.step(dt)) busy = true; if (over?.step(dt) == true) busy = true; type.next(); return if (busy) Pace.FULL else Pace.REST }
        if (home.step(dt)) { busy = true; stale = true }
        if (settling > 0f) { settling -= dt; if (over != null && page != null) stale = true }
        val still = over != null || page?.let { !it.sky } ?: false
        if (back.step(dt, still)) { busy = true; stale = true }
        if (motion.step(dt)) busy = true
        if (over?.step(dt) == true) busy = true
        if (page?.step(dt) == true) busy = true
        if (stepToast(dt)) busy = true
        if (asking) { asked += dt; busy = true; stale = true } else asked = 0f
        if (leaving > 0f) { leaving = maxOf(0f, leaving - dt / .34f); busy = true }
        type.next()
        return if (busy) Pace.FULL else if (back.drifting || page?.drifting == true) Pace.SLOW else Pace.REST
    }

    // ----------------------------------------------------------------- frames

    /** The home screen, held still, and how the glass over it sees that. */
    private var held: Frame? = null
    private var soft: Frame? = null
    private var spare: Frame? = null
    private var old: Frame? = null
    private var leaving = 0f
    /** The home screen has changed since it was last held. */
    var stale = true

    /** A frame as big as the screen, to draw something in on the way to somewhere else. */
    fun whole(): Frame = whole(held).also { held = it; stale = true }
    private fun whole(f: Frame?) = f ?: g.frame((Painter.WIDE * g.scale).toInt(), (Painter.TALL * g.scale).toInt())
    private fun small(f: Frame?) = f ?: g.frame((160 * g.scale).toInt(), (90 * g.scale).toInt())

    /**
     * Whether there's a window on the screen to see any of this in. An app in front
     * takes it away, and Android brings it back over the app by itself, fading it in.
     * That's all there is to see of coming home: nothing here moves meanwhile.
     */
    var seen = false; private set
    /** The window has gone, so what was opening has opened. */
    fun leave() { seen = false; leaving = 0f; if (page is Opening) page = null; if (above) { if (over != null) over = null } else home.here?.let { store.place = it.line.id to it.item.key } }
    /** There's a window. Whatever has changed since the last one is as it should be from the first frame on. */
    fun arrive() { if (!seen) { seen = true; if (!above) rest() }; stale = true }
    /** Everything is where it was going, at once. */
    fun rest() { home.rest(); motion.finish(); back.rest(); stale = true; wake() }

    /** Lets what's on the screen now go out over whatever's next. */
    fun dissolve() { if (!made || !drawn || !seen) return; val f = whole(old); old = f; if (leaving > .5f) return; paint(f, false); leaving = 1f; wake() }
    private var drawn = false

    fun draw() { paint(null, true); drawn = true }

    /**
     * Draws Control Center once without anybody seeing it, before it's to come up over
     * an app: what's written on it takes a moment the first time.
     */
    fun warm() { if (over != null) return; val c = ControlCenter(this); motion.finish(); above(c) }

    /** Over another app. What the sheet's glass sees is a page in that app's colors, since the app itself can't be. */
    private fun above(o: Over?) {
        if (o != null) {
            val h = held ?: g.frame((320 * g.scale).toInt(), (180 * g.scale).toInt()).also { held = it; stale = true }
            if (stale) { stale = false; back.ready(0f, false); g.into(h); back.draw(0f, true); val a = small(soft).also { soft = it }; val b = small(spare).also { spare = it }; g.soften(h.tex, a, b, 5f) }
        }
        g.into(null); if (o != null) { g.veil(0xFF000000.toInt(), (if (back.dark) DARKER else LIGHTER) * o.veil); o.draw() }
    }

    private fun paint(into: Frame?, all: Boolean) {
        if (above) return above(over)
        val p = page; val o = over
        // A sheet can be over a page as well as over the home screen.
        val on = p?.takeIf { it.whole && o != null }
        if (p != null && p.whole && on == null) p.draw(into)
        else if (o != null || p != null) {
            val h = whole(held); if (held == null) stale = true; held = h
            if (stale) { stale = false; if (on != null) on.draw(h) else home.draw(h); val a = small(soft).also { soft = it }; val b = small(spare).also { spare = it }; g.soften(h.tex, a, b, o?.blur ?: 8f) }
            g.into(into); if (p != null && on == null) { g.whole(h.tex); p.draw(into) } else { g.whole(h.tex, 1 - (if (back.dark) DARKER else LIGHTER) * o!!.veil); o.draw() }
        } else home.draw(into)
        if (all) { toast(); old?.let { if (leaving > 0f) g.fade(it.tex, leaving * leaving * (3 - 2 * leaving)) } }
    }

    /** What a sheet over the home screen is made of. There are words on those, so even Liquid is a little blurred there. */
    fun over(bend: Float = 30f, even: Boolean = false) = back.glass(held!!.tex, soft!!.tex, bend, even, false)

    // ------------------------------------------------------------- the remote

    fun press(p: Press) {
        val o = over; val q = page; heard = null; pressed(p); val now = page
        val w = heard ?: when {
            now !== q -> if (now is Opening) Sound.LAUNCH else if (now == null || p == Press.BACK) Sound.BACK else Sound.OPEN
            over !== o -> if (over == null) Sound.BACK else Sound.OPEN
            p.arrow -> Sound.EDGE
            p == Press.OK -> Sound.TAP
            else -> Sound.NONE
        }
        sound(w)
    }

    // ----------------------------------------------------------- what's heard

    private var heard: Sound? = null
    /** Where across the screen the remote is, and how big what it's on is: a big thing sounds a little deeper than a small one. */
    private var hx = 480f; private var big = 9000f
    /** What this press sounds like. The first to say is right, and if nobody does, it goes by what came of it. */
    fun hear(w: Sound) { if (heard == null) heard = w }
    /** Heard now, whether there's been a press or not. */
    fun sound(w: Sound, of: SoundKind? = null) { if (w != Sound.NONE) host.sound(w, if (w == Sound.MOVE) (1 - .07f * kotlin.math.ln(big / 9000f)).coerceIn(.9f, 1.15f) else 1f, (hx - 480) / 480, of) }
    /** The remote's on something else now: [what], whose middle is at [x], and which is [w] by [h]. */
    fun landed(what: String, x: Float, w: Float, h: Float) { hx = x; big = min(w, 160f) * h; hear(Sound.MOVE); host.landed(what) }

    private fun pressed(p: Press) {
        wake(); val o = over; val q = page
        if (above) { if (p == Press.HOME || p == Press.CONTROL) { hear(Sound.BACK); o?.close() } else if (p == Press.PLAY) { hear(Sound.TAP); host.main { it.nowPlaying.playPause() } } else o?.press(p); return }
        if (q != null) { if (o == null || !q.whole) return q.press(p); if (p != Press.HOME && p != Press.CONTROL) return o.press(p); over = null; return q.press(p) }
        if (p == Press.CONTROL) { hear(if (o is ControlCenter) Sound.BACK else Sound.OPEN); if (o is ControlCenter) o.close() else if (o == null) over = ControlCenter(this) else o.close { over = ControlCenter(this) }; return }
        if (p == Press.HOME) { if (o != null) hear(Sound.BACK); o?.close(); home.first(); return }
        if (o != null) return o.press(p)
        val n = home.here ?: return
        when {
            p.arrow -> home.move(p.dx, p.dy)
            p == Press.PLAY -> { hear(Sound.TAP); val now = scene.now ?: return; host.main { it.nowPlaying.playPause() }; say(if (now.isPlaying) "Paused" else "Playing", if (now.isPlaying) "pause" else "play") }
            p == Press.BACK -> if (home.r != 1) home.first() else if (home.i != 0) home.first()
            p == Press.HOLD -> if (n.kind != Kind.PILL) over = Menu.of(this, n)
            p == Press.OK -> ok(n)
        }
    }

    /**
     * The Home button. A hold opens Control Center over wherever you were, or closes it.
     * [away]: something else was in front. Then a press is the way out of that, and you're
     * back where you left off. Otherwise it goes back to the [start].
     */
    fun homeKey(held: Boolean, away: Boolean, start: Boolean = !away) {
        // Then Android is already bringing this up, so it's all as it should be at once. What can still be seen of before goes out over it.
        if (away) { dissolve(); if (page is Opening) page = null }
        val q = page
        when {
            held -> if (over is ControlCenter) over?.close() else if (q !is Welcome) { page = null; over = ControlCenter(this) }
            q is Opening -> q.back()
            q != null && (start || q is Welcome) -> press(Press.HOME)
            else -> { over?.close(); (q as? SettingsPage)?.close(); page = null; if (start) home.first() else home.stay() }
        }
        if (away) rest()
    }

    private fun ok(n: Node) {
        when (n.kind) {
            Kind.PILL -> when (n.item.name) { "control" -> over = ControlCenter(this); "time" -> if (set.weather) over = WeatherSheet(this) else SettingsPage.open(this, "clock"); "now" -> openPlaying(n); "spark" -> host.gemini(); "search" -> { dissolve(); page = Search(this) } }
            Kind.FOLDER -> over = FolderSheet(this, n)
            Kind.INPUT -> host.open(n.item)
            else -> launch(n)
        }
    }

    /** Opens it: it grows till it's all there is, and by then the app is there. */
    fun launch(n: Node) { page = Opening(this, n.item, home.place(n), home.huesOf(n), n) }

    /** Opens the app of what's playing. */
    private fun openPlaying(n: Node) {
        val now = scene.now ?: return; val a = scene.apps[now.packageName] ?: return host.openPlaying(); val shot = playing()?.takeIf { it.tex != null }
        page = Opening(this, Item(a.packageName, Kind.APP, store.labelOf(a), hues = a.hues, app = a), home.place(n), shot?.hues ?: a.hues, n, shot)
    }

    fun landed(i: Item, x: Float, w: Float, h: Float) { landed(listOf(i.name, i.line).filter { it.isNotEmpty() }.joinToString(", "), x, w, h) }

    private var cover: Shot? = null
    private var coverOf = ""
    /** The picture of what's playing. The last one stays until the next one is here. */
    fun playing(): Shot? {
        val n = scene.now; val next = n?.art?.let { pictures.given("now:" + n.artKey, it) } ?: n?.artUri?.let { pictures.at(it, 400) }; val old = cover; val of = n?.packageName.orEmpty()
        if (next == null || next.tex != null || next.failed != 0L || old?.tex == null || of != coverOf) { cover = next; coverOf = of; return next }
        pictures.keep(old); return old
    }

    // --------------------------------------------------------- a word or two

    private class Note(val text: String, val mark: String, val k: Spring) { var left = 2.1f }
    private var note: Note? = null

    /** A word at the foot of the screen, for a moment. */
    fun say(text: String, mark: String) { val k = motion.spring(0f, 260f, .74f); note = Note(text, mark, k); k.to = 1f; wake() }
    private fun stepToast(dt: Float): Boolean { val n = note ?: return false; n.left -= dt; if (n.left <= 0f) n.k.to = 0f; if (n.left < 0f && n.k.v < .02f) note = null; return true }

    private fun toast() {
        val n = note ?: return; val c = back.shown; val k = n.k.v; val w = 60 + type.measure(n.text, Face.BOLD, 13.5f); val y = lerp(Painter.TALL + 8, Painter.TALL - 66, k); val x = Painter.WIDE / 2 - w / 2; val a = clamp(k * 1.4f)
        g.piece(x, y, w, 40f, 20f, c.lit, .97f, a, lift = .12f, night = back.dark); type.mark(n.mark, 18f, x + 24, y + 20, c.litInk, a); type.say(n.text, Face.BOLD, 13.5f, x + 40, y + 24.8f, c.litInk, a)
    }

    // --------------------------------------------------- pieces every sheet has

    /**
     * A flat button. The one the remote is on is filled in, a little bigger, with
     * the least of a glow. Gives back the ink for what's on it. [on]: it's chosen,
     * or switched on. [fill] is how strong it is when it's neither.
     */
    fun button(x: Float, y: Float, w: Float, h: Float, r: Float, f: Float, on: Boolean = false, alpha: Float = 1f, ink: Int = back.shown.onContainer, color: Int = ink, fill: Float = if (back.dark) .12f else .085f, edge: Float = .55f): Int {
        val c = back.shown; val e = 2.5f * f; val k = clamp(f); val d = back.dark; val light = if (back.skin == com.glasstv.launcher.look.Skin.ORIGINAL) 0f else edge
        if (k > .01f) g.glow(x - e, y - e, w + e * 2, h + e * 2, r + e, c.lit, (if (d) .11f else .10f) * k * alpha, 20f)
        if (k < 1f && (on || fill > 0f)) if (on) g.piece(x, y, w, h, r, c.primary, 1f, alpha, light, night = d) else g.piece(x, y, w, h, r, color, fill, alpha, light, night = d)
        if (k > .01f) g.piece(x - e, y - e, w + e * 2, h + e * 2, r + e, c.lit, 1f, k * alpha)
        return Tone.mix(if (on) c.onPrimary else ink, c.litInk, k)
    }

    companion object { const val DARKER = .34f; const val LIGHTER = .20f }
}

/** Something on a sheet or a page the remote can be on. */
open class Spot(val id: String, var x: Float, var y: Float, var w: Float, var h: Float, m: Motion, var r: Float = 18f, val mark: String = "", val name: String = "", val on: () -> Boolean = NEVER, val act: () -> Unit = {}) {
    val f = m.lift()
    /** Whether it's something that's on or off, and not only pressed. */
    val switches get() = on !== NEVER
    companion object { val NEVER: () -> Boolean = { false } }
}

/** The nearest of [all] that way from [from], or null. */
fun <T : Spot> nearest(all: List<T>, from: Spot, p: Press): T? {
    val cx = from.x + from.w / 2; val cy = from.y + from.h / 2; var best: T? = null; var near = 1e9f
    for (it in all) {
        if (it === from) continue; val x = it.x + it.w / 2; val y = it.y + it.h / 2; val ahead = if (p.dx != 0) (x - cx) * p.dx else (y - cy) * p.dy; if (ahead < 4) continue
        val aside = if (p.dx != 0) maxOf(0f, kotlin.math.abs(y - cy) - (it.h + from.h) / 2 + 6) else maxOf(0f, kotlin.math.abs(x - cx) - (it.w + from.w) / 2 + 6); val d = ahead + aside * 5 + kotlin.math.abs(if (p.dx != 0) y - cy else x - cx) * .15f; if (d < near) { near = d; best = it }
    }
    return best
}
