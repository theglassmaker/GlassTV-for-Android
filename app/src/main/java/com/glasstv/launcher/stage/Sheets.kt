package com.glasstv.launcher.stage

import com.glasstv.launcher.HomeActivity
import com.glasstv.launcher.Leaving
import com.glasstv.launcher.data.Appearance
import com.glasstv.launcher.data.Settings
import com.glasstv.launcher.data.TempUnit
import com.glasstv.launcher.data.Updates
import com.glasstv.launcher.gl.Painter
import com.glasstv.launcher.gl.Pane
import com.glasstv.launcher.look.Face
import com.glasstv.launcher.look.Hues
import com.glasstv.launcher.look.Skin
import com.glasstv.launcher.look.Tone
import com.glasstv.launcher.look.Tones
import com.glasstv.launcher.look.Type
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

/** A sheet of glass that grows out of what was pressed, and goes back into it. [from]: what that was, when it turns into the sheet. */
abstract class Sheet(protected val s: Stage, private val out: FloatArray, protected var box: FloatArray, private val r: Float = 30f, val from: Node? = null) : Over {

    protected val p = s.motion.spring(0f, 190f, .74f)
    protected var spots: List<Spot> = emptyList()
    protected var here: Spot? = null
    private var shut = false
    private var after: () -> Unit = {}
    override val veil get() = clamp(p.v) * .88f
    override val blur get() = if (s.back.liquid) 5f else 15f
    protected val bold = Face.BOLD
    protected val mid = Face.MID
    /** Pressed when there's nothing further that way. */
    protected open fun beyond(p: Press) = Unit

    init { p.to = 1f }

    protected fun lay(all: List<Spot>, first: Spot?) { val was = here?.id; spots = all; here?.f?.to = 0f; here = all.firstOrNull { it.id == was } ?: first; here?.f?.to = 1f }
    protected fun land(it: Spot) { here?.f?.to = 0f; here = it; it.f.to = 1f; s.landed(it.name.ifEmpty { it.id }, box[0] + it.x + it.w / 2, it.w, it.h); s.wake() }

    override fun step(dt: Float): Boolean { if (shut && p.v < .03f) { if (s.over === this) s.over = null; val go = after; after = {}; go() }; return shut }

    override fun draw() {
        // What's by the clock may have got wider or narrower meanwhile.
        if (from?.kind == Kind.PILL) { out[0] = from.x; out[2] = from.w }
        val k = p.v; val e = clamp(k); val more = (k - e) * 14; val b = s.back; val x = lerp(out[0], box[0], e) - more; val y = lerp(out[1], box[1], e); val w = lerp(out[2], box[2], e) + more * 2; val h = lerp(out[3], box[3], e) + more * 2
        // It starts out as the button it was, and takes on its own color on the way.
        val c = b.shown; val pill = from?.kind == Kind.PILL; val q = if (from == null) 0f else 1 - smooth(0f, .28f, e); val on = if (pill) clamp(from!!.f.v) else 1f; val round = lerp(out[4], r, e); val ink = Tone.mix(c.onContainer, c.litInk, if (pill) on else 0f)
        if (pill) s.g.glow(x, y, w, h, round, c.lit, (if (b.dark) .11f else .10f) * q * on, 20f)
        s.g.glass(Pane(x, y, w, h, round, Tone.mix(c.container, if (pill) c.lit else Tone.mix(c.container, c.onContainer, .10f), q * on), lerp(b.firm(.56f), 1f, q * on), if (q > 0f) 0 else c.onContainer), s.over(if (b.skin == Skin.MATERIAL) 30f else 0f), if (s.above) smooth(0f, .3f, e) * (if (b.liquid) .88f else .93f) else 1f)
        if (from != null) { val f = 1 - smooth(.02f, .24f, e); if (f > 0f) if (pill) s.home.inside(from, 22f, ink, f) else s.home.face(from, Home.Place(out[0] + out[2] / 2, out[1] + out[3] / 2, out[2], out[3], out[4]), f) }
        // What's on it is only ever on the glass, however big that is by now. The last of a glow may go over its edge.
        val a = smooth(.62f, .98f, k); val spill = 26 * smooth(.93f, 1f, k); if (a > 0f) s.g.within(x - spill, y - spill, w + spill * 2, h + spill * 2) { paint(box[0] + (x - box[0]) * .5f, box[1], a) }
    }

    /** What's on it, once it's there: [a] of the way. */
    protected abstract fun paint(x: Float, y: Float, a: Float)

    override fun close(after: () -> Unit) { if (shut) return; shut = true; this.after = after; p.pace(330f, .95f); p.to = 0f; s.wake() }

    override fun press(p: Press) {
        if (shut) return; val h = here
        when { p == Press.BACK -> { s.hear(Sound.BACK); close() }; p == Press.OK -> if (h != null) { val was = h.on(); h.act(); s.hear(if (shut) (if (h.id == "later") Sound.BACK else Sound.OPEN) else if (!h.switches) Sound.TAP else if (was) Sound.OFF else Sound.ON) }; p.arrow && h != null -> nearest(spots, h, p)?.let(::land) ?: beyond(p) }; s.wake()
    }

    // ------------------------------------------------ what's commonly on one

    /** A glyph and a word, in the middle of a button. */
    protected fun labeled(it: Spot, x: Float, y: Float, a: Float, size: Float = 13f) { val i = s.button(x + it.x, y + it.y, it.w, it.h, it.r, it.f.v, it.on(), a); val m = if (it.mark.isEmpty()) 0f else 25f; val w = m + s.type.measure(it.name, bold, size); val l = x + it.x + it.w / 2 - w / 2; if (m > 0) s.type.mark(it.mark, 18f, l + 9, y + it.y + it.h / 2, i, a); s.type.say(it.name, bold, size, l + m, y + it.y + it.h / 2 + size * .355f, i, a) }

    /** A glyph, what it is, and how it is. */
    protected fun tiled(it: Spot, state: String, x: Float, y: Float, a: Float) { val i = s.button(x + it.x, y + it.y, it.w, it.h, 19f, it.f.v, it.on(), a); val my = y + it.y + it.h / 2; s.type.mark(it.mark, 21f, x + it.x + 25, my, i, a); s.type.say(s.type.short(it.name, bold, 12.5f, it.w - 52), bold, 12.5f, x + it.x + 44, my - 3, i, a); s.type.say(s.type.short(state, mid, 10.5f, it.w - 52), mid, 10.5f, x + it.x + 44, my + 12, i, a * .82f) }

    companion object { fun from(n: Node?): FloatArray = if (n == null) floatArrayOf(440f, 500f, 80f, 40f, 20f) else floatArrayOf(n.x, 22f, n.w, 36f, 18f) }
}

/**
 * What isn't an app: what's playing, light and dark, the weather, sleep, and the way
 * into both settings. Over another app it's the time and the weather instead of what
 * only the home screen has, and it comes from the same corner.
 */
class ControlCenter(s: Stage, button: Node? = if (s.above) null else s.home.lines[0].nodes.lastOrNull()) : Sheet(s, if (s.above) floatArrayOf(870f, 22f, 36f, 36f, 18f) else from(button), floatArrayOf(Home.X0 + Home.WIDE - 330, 16f, 336f, 0f), from = button?.takeIf { s.home.down < 20f && s.page == null }) {

    private val states = HashMap<String, () -> String>()
    /** How far down what's playing is. */
    private var player = 0f

    init { build(true) }

    private fun build(first: Boolean = false) {
        val m = s.motion; val pad = 12f; val half = 152f; val out = ArrayList<Spot>(); states.clear(); var y = if (s.above) pad + HEAD else pad; val now = s.scene.now; val host = s.host
        // Side by side when there are two of them: one above the other, it all wouldn't fit.
        val news = Updates.newer.takeIf { !s.above }; val ready = s.above || s.store.homeReady; val both = news != null && !ready; val wide = if (both) half else 312f
        if (news != null) { out += Spot("update", pad, y, wide, 52f, m, 19f, "update", if (both) "GlassTV ${news.version}" else "GlassTV ${news.version} Is Here") { close { s.over = UpdateSheet(s) } }; states["update"] = { "See what’s new" } }
        if (!ready) { out += Spot("home", if (both) pad + half + 8 else pad, y, wide, 52f, m, 19f, "home", if (both) "Home Button" else "Set Up the Home Button") { close { host.main { Leaving.accessibility(s.context) } } }; states["home"] = { if (both) "Set it up" else "So it opens GlassTV" } }
        if (news != null || !ready) y += 60
        player = y - pad
        if (now != null) { out += Spot("previous", pad + 112, y + 56, 44f, 34f, m, 17f, "previous", "Previous") { host.main { it.nowPlaying.previous() } }; out += Spot("play", pad + 162, y + 56, 74f, 34f, m, 14f, "play", "Play", { true }) { s.hear(Sound.TAP); host.main { it.nowPlaying.playPause() } }; out += Spot("next", pad + 242, y + 56, 44f, 34f, m, 17f, "next", "Next") { host.main { it.nowPlaying.next() } }; y += 108 }
        else if (!s.store.mediaAccess && !s.above) { out += Spot("media", pad, y, 312f, 52f, m, 19f, "bell", "See What’s Playing") { close { host.main { Leaving.media(s.context) } } }; states["media"] = { "Allow notification access" }; y += 60 }
        if (!s.above) { for ((i, a) in Appearance.entries.withIndex()) out += Spot(a.name, pad + i * 106, y, 100f, 42f, m, 21f, a.name.lowercase(), a.label, { s.set.appearance == a }) { host.main { it.settings.appearance = a } }; y += 52 }
        var i = 0; fun tile(id: String, mark: String, name: String, state: () -> String, on: () -> Boolean = { false }, act: () -> Unit) { out += Spot(id, pad + (i % 2) * (half + 8), y + (i / 2) * 66, half, 58f, m, 19f, mark, name, on, act); states[id] = state; i++ }
        // Over another app, what's part of GlassTV's own screen opens there.
        fun there(what: String) = close { host.main { HomeActivity.open(s.context, what) } }
        if (!s.above) tile("live", "partly", "Live Weather", { if (s.set.behind == Settings.LIVE) "On" else "Off" }, { s.set.behind == Settings.LIVE }) { host.main { it.settings.behind = if (it.settings.behind == Settings.LIVE) Settings.SHOWS else Settings.LIVE } }
        tile("sleep", "sleep", "Sleep Timer", { Asleep.left() }, { Asleep.on }) { host.main { Asleep.next(s.context) ; s.wake() } }
        tile("saver", "saver", "Screensaver", { "Start now" }) { if (s.above) there(HomeActivity.SAVER) else close { s.dissolve(); s.page = Saver(s) } }
        val input = s.store.inputs.firstOrNull(); if (input != null) tile("input", "input", input.label, { "Switch to it" }) { close { host.open(Item(input.id, Kind.INPUT, input.label, input = input)) } } else tile("remotes", "bluetooth", "Bluetooth", { "Remotes and more" }) { close { host.main { Leaving.bluetooth(s.context) } } }
        tile("wifi", if (Online.now(s.context)) "wifi" else "offline", "Internet", { if (Online.now(s.context)) "Connected" else "Not connected" }) { close { host.main { Leaving.wifi(s.context) } } }
        tile("display", "display", "Display", { "Picture and sound" }) { close { host.main { Leaving.display(s.context) } } }
        if (s.above) tile("find", "search", "Search", { "Apps and shows" }) { there(HomeActivity.SEARCH) }
        y += 3 * 66 + 2
        out += Spot("set", pad, y, half, 42f, m, 21f, "widgets", "GlassTV") { if (s.above) there(HomeActivity.SETTINGS) else close { SettingsPage.open(s) } }; out += Spot("tv", pad + half + 8, y, half, 42f, m, 21f, "settings", "TV Settings") { close { host.main { Leaving.settings(s.context) } } }
        box = floatArrayOf(box[0], box[1], box[2], y + 42 + pad); lay(out, if (first) out.firstOrNull { it.id == "play" } ?: out.first { it.id == if (s.above) "sleep" else s.set.appearance.name } else here)
    }

    private var was = s.scene.now?.title
    override fun step(dt: Float): Boolean { val n = s.scene.now?.title; if ((n == null) != (was == null)) { was = n; build() }; return super.step(dt) }

    override fun beyond(p: Press) { if (p == Press.LEFT) { s.hear(Sound.BACK); close() } }

    override fun paint(x: Float, y: Float, a: Float) {
        val now = s.scene.now; val t = s.type; val d = s.back.dark
        if (now != null) {
            val shot = s.playing(); val h = shot?.hues ?: s.scene.apps[now.packageName]?.hues ?: Hues.OWN; val c = Tones.plate(h, d); val fill = Tone.of(c[1], minOf(c[0] * 1.6f, 30f), if (d) 27f else 82f); val ink = if (d) Tone.of(c[1], 6f, 96f) else Tone.of(c[1], 14f, 13f)
            val q = y + player; s.g.piece(x + 12, q + 12, 312f, 100f, 21f, fill, 1f, a, if (s.back.skin == Skin.ORIGINAL) 0f else .7f, night = d); val done = if (now.duration > 0) now.positionNow().toFloat() / now.duration else 0f
            shot?.tex?.let { s.g.tile(it, x + 26, q + 24, 76f, 76f, 38f, a, cookie = 1f, small = true) } ?: t.mark("note", 34f, x + 64, q + 62, ink, a * .7f); s.g.pic(s.home.ring(h, done, 92f, 4f), x + 18, q + 16, 92f, 92f, a)
            t.say(t.short(now.title, bold, 13.5f, 186f), bold, 13.5f, x + 124, q + 39, ink, a); t.say(t.short(now.artist ?: now.appLabel, mid, 11.5f, 186f), mid, 11.5f, x + 124, q + 55, ink, a * .8f)
            for (id in arrayOf("previous", "play", "next")) { val it = spots.firstOrNull { q -> q.id == id } ?: continue; val i = s.button(x + it.x, y + it.y, it.w, it.h, it.r, it.f.v, it.on(), a, ink); t.mark(if (id == "play" && now.isPlaying) "pause" else it.mark, 20f, x + it.x + it.w / 2, y + it.y + it.h / 2, i, a) }
        }
        for (it in spots) { val st = states[it.id]; if (st != null) tiled(it, st(), x, y, a) else if (it.w >= 100f) labeled(it, x, y, a) }
        if (s.above) head(x, y, a)
    }

    /** What time it is and what it's like outside, which an app in front hides. */
    private fun head(x: Float, y: Float, a: Float) {
        val t = s.type; val i = s.back.shown.onContainer; val at = Date(); val right = x + box[2] - 24; val f = s.scene.forecast?.takeIf { s.set.weather && at.time - it.fetchedAt < 2 * 3_600_000L }; val day = SimpleDateFormat("EEEE, MMM d", Locale.US).format(at)
        t.say(s.home.clockOf(at).ifEmpty { SimpleDateFormat("h:mm", Locale.US).format(at) }, Face.TITLE, 31f, x + 23, y + 47, i, a, space = -.01f)
        if (f == null) return t.say(day, bold, 13f, right, y + 41, i, a, Type.Align.RIGHT).let {}
        val degrees = "${f.now.temperature}°"; t.say(day, bold, 13f, right, y + 32, i, a, Type.Align.RIGHT); t.say(degrees, mid, 12.5f, right, y + 50, i, a * .85f, Type.Align.RIGHT); t.mark(Outside.mark(f.now.sky, Outside.up(f)), 17f, right - t.measure(degrees, mid, 12.5f) - 13, y + 45.8f, i, a * .85f)
    }

    private companion object { const val HEAD = 54f }
}

/** The weather: now, the next hours and the next days. */
class WeatherSheet(s: Stage, button: Node? = s.home.lines[0].nodes.firstOrNull { it.item.name == "time" }) : Sheet(s, from(button), place(s), from = button) {

    private var unit = s.set.tempUnit

    init { build() }

    private fun build() {
        unit = s.set.tempUnit; val w = box[2]; val y = box[3] - 52; val m = s.motion; val f = s.scene.forecast != null
        val c = Spot("city", 12f, y, 132f, 40f, m, 20f, "place", if (f) "City" else "Choose a City") { close { CitySheet.open(s) } }; val l = Spot("live", 150f, y, 132f, 40f, m, 20f, "wall", "Live Weather", { s.set.behind == Settings.LIVE }) { s.host.main { it.settings.behind = if (it.settings.behind == Settings.LIVE) Settings.SHOWS else Settings.LIVE } }
        val u = Spot("unit", 288f, y, w - 300, 40f, m, 20f, "", if (unit == TempUnit.Celsius) "°F" else "°C") { s.host.main { it.settings.tempUnit = if (it.settings.tempUnit == TempUnit.Celsius) TempUnit.Fahrenheit else TempUnit.Celsius; it.refreshWeather() } }
        val was = here?.id; lay(listOf(c, l, u), l); if (was != null) here?.f?.jump(1f)
    }

    /** The button says which kind there'd be next. */
    override fun step(dt: Float): Boolean { if (unit != s.set.tempUnit) build(); return super.step(dt) }

    override fun paint(x: Float, y: Float, a: Float) {
        val i = s.back.shown.onContainer; val t = s.type; val w = box[2]; val f = s.scene.forecast; val center = Type.Align.CENTER
        if (f == null) { t.say("No Weather Yet", Face.TITLE, 24f, x + 22, y + 46, i, a); t.say("It’s checked every half hour.", mid, 12.5f, x + 22, y + 68, i, a * .8f) }
        else {
            val now = f.now; t.mark(Outside.mark(now.sky, Outside.up(f)), 42f, x + 40, y + 44, i, a); t.say("${now.temperature}°", Face.TITLE, 35f, x + 70, y + 56, i, a)
            t.say(t.short(s.set.weatherCity?.name ?: now.place ?: "Outside", bold, 15f, 170f), bold, 15f, x + w - 20, y + 38, i, a, Type.Align.RIGHT); t.say("${now.sky.label}, feels like ${f.feelsLike}°", mid, 12f, x + w - 20, y + 56, i, a * .8f, Type.Align.RIGHT)
            val h24 = android.text.format.DateFormat.is24HourFormat(s.context); val step = (w - 72) / 5
            f.hours.take(6).forEachIndexed { n, h -> val cx = x + 36 + n * step; t.say(if (n == 0) "Now" else com.glasstv.launcher.data.Weather.hourLabel(h.time, h24), mid, 11f, cx, y + 92, i, a * .8f, center); t.mark(Outside.mark(h.sky, h.isDay), 22f, cx, y + 111, i, a); t.say("${h.temperature}°", bold, 13f, cx, y + 139, i, a, center) }
            s.g.piece(x + 20, y + 152, w - 40, 1f, .5f, i, .14f, a); val low = f.days.take(5).minOf { it.low }; val high = f.days.take(5).maxOf { it.high }; val span = max(1, high - low).toFloat(); val bar = 128f; val bx = x + w - 20 - 32 - bar
            f.days.take(5).forEachIndexed { n, d ->
                val cy = y + 172 + n * 25; t.say(if (n == 0) "Today" else SimpleDateFormat("EEEE", Locale.US).format(d.date), bold, 12.5f, x + 22, cy + 4.4f, i, a); t.mark(Outside.mark(d.sky, true), 20f, x + 122, cy, i, a)
                t.say("${d.low}°", mid, 12f, bx - 9, cy + 4.2f, i, a * .75f, Type.Align.RIGHT); t.say("${d.high}°", bold, 12f, x + w - 20, cy + 4.2f, i, a, Type.Align.RIGHT)
                s.g.piece(bx, cy - 2, bar, 4f, 2f, i, .16f, a); val l = (d.low - low) / span; val r = (d.high - low) / span; s.g.piece(bx + bar * l, cy - 2, max(4f, bar * (r - l)), 4f, 2f, s.back.shown.primary, 1f, a)
            }
        }
        for (it in spots) labeled(it, x, y, a, 12.5f)
    }

    companion object { private fun place(s: Stage): FloatArray { val n = s.home.lines[0].nodes.firstOrNull { it.item.name == "time" }; val w = 352f; val r = n?.let { it.x + it.w } ?: 700f; return floatArrayOf(clamp(r - w, Home.X0, Home.X0 + Home.WIDE - w), 16f, w, if (s.scene.forecast != null) 362f else 146f) } }
}

/** A folder, opened: its apps, in the same tiles as the dock's. */
class FolderSheet(s: Stage, private val n: Node) : Sheet(s, s.home.place(n).let { floatArrayOf(it.cx - it.w / 2, it.cy - it.h / 2, it.w, it.h, it.r) }, place(s, n), from = n) {
    private val apps = n.item.inside

    init { val w = s.home.tileW; val h = s.home.tileH; lay(apps.mapIndexed { i, a -> Spot(a.packageName, PAD + (i % ACROSS) * (w + GAP), 62f + (i / ACROSS) * (h + 34), w, h, s.motion, 14f, "", s.store.labelOf(a)) { s.page = Opening(s, Item(a.packageName, Kind.APP, s.store.labelOf(a), hues = a.hues, app = a), spot(i), a.hues); s.over = null } }, null); here = spots.firstOrNull()?.also { it.f.to = 1f } }

    private fun spot(i: Int): Home.Place { val it = spots[i]; val k = 1 + .13f * it.f.v; return Home.Place(box[0] + it.x + it.w / 2, box[1] + it.y + it.h / 2, it.w * k, it.h * k, 14 * k) }

    override fun paint(x: Float, y: Float, a: Float) {
        val i = s.back.shown.onContainer; s.type.say(n.item.name, Face.TITLE, 22f, x + PAD, y + 40, i, a, space = -.01f)
        if (apps.isEmpty()) s.type.say("Nothing in here yet.", mid, 13f, x + PAD, y + 76, i, a * .8f)
        val at = here; for (pass in 0..1) spots.forEachIndexed { j, it -> if ((it === at) != (pass == 1)) return@forEachIndexed; val p = spot(j); val f = it.f.v; val app = apps[j]; val dx = x - box[0]; if (f > .01f) s.g.glow(p.cx + dx - p.w / 2, p.cy - p.h / 2, p.w, p.h, p.r, Tones.glow(app.hues, s.back.dark, true), .19f * clamp(f) * a, 24f)
            s.pictures.app(app).let { t -> t.tex?.let { x2 -> s.g.tile(x2, p.cx + dx - p.w / 2, p.cy - p.h / 2, p.w, p.h, p.r, a * t.k) } }; s.type.say(s.type.short(it.name, bold, 12.5f, it.w + 20), bold, 12.5f, p.cx + dx, y + it.y + it.h + 18 + 4 * f, i, a * (.72f + .28f * clamp(f)), Type.Align.CENTER) }
    }

    override fun press(p: Press) {
        val h = here; val f = n.item.folder
        if (p == Press.HOLD && h != null && f != null) { val i = spots.indexOf(h); val a = apps[i]; val node = Node(Item(a.packageName, Kind.APP, h.name, hues = a.hues, app = a), s.motion).also { it.line = n.line }; s.over = Menu(s, node, spot(i), listOf(Menu.Choice("folder", "Take Out of the Folder") { s.host.main { it.layoutStore.removeFromFolder(f.id, a.packageName) } }, Menu.Choice("info", "App Info") { s.host.main { Leaving.info(s.context, a.packageName) } })) } else super.press(p)
    }

    companion object {
        private const val ACROSS = 4; private const val PAD = 24f; private const val GAP = 18f
        private fun place(s: Stage, n: Node): FloatArray { val c = n.item.inside.size; val across = c.coerceIn(2, ACROSS); val rows = max(1, (c + ACROSS - 1) / ACROSS); val w = PAD * 2 + across * s.home.tileW + (across - 1) * GAP; val h = 62 + rows * (s.home.tileH + 34) + 4; val p = s.home.place(n); return floatArrayOf(clamp(p.cx - w / 2, 34f, Painter.WIDE - 34 - w), clamp(p.cy - h / 3, 24f, Painter.TALL - 24 - h), w, h) }
    }
}
