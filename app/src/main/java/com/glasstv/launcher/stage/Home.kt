package com.glasstv.launcher.stage

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import com.glasstv.launcher.data.ClockStyle
import com.glasstv.launcher.data.Glow
import com.glasstv.launcher.data.Names
import com.glasstv.launcher.data.Updates
import com.glasstv.launcher.gl.Painter
import com.glasstv.launcher.gl.Pane
import com.glasstv.launcher.gl.Tex
import com.glasstv.launcher.look.Face
import com.glasstv.launcher.look.Hues
import com.glasstv.launcher.look.Skin
import com.glasstv.launcher.look.Tone
import com.glasstv.launcher.look.Tones
import com.glasstv.launcher.look.Type
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Something on the home screen, and how it's moving: it stays the same one while what it shows changes. */
class Node(@JvmField var item: Item, m: Motion) {
    /** How much the remote is on it. */
    val f = m.lift()
    /** How far it still is from its place, after things have moved. */
    val slide = m.spring(0f, 260f, .82f)
    val rise = m.spring(0f, 260f, .82f)
    lateinit var line: Line
    var i = 0
    var x = 0f
    var w = 0f
    var h = 0f
    /** Whether it's all there: something new comes up in its place once the others have made room. */
    val come = m.spring(1f, 95f, 1f)
    val seen get() = smooth(.38f, 1f, come.v)
    /** Its name, cut to the room there is. */
    var short = ""
    /** Picked up, to be moved. */
    var held = 0f
    val kind get() = item.kind
}

/** A row of them, [y] down the page. */
class Line(val id: String, m: Motion) { var title: String? = null; var y = 0f; var h = 0f; var gap = 0f; var grid = -1; var nodes: List<Node> = emptyList(); val sx = m.spring(0f, 170f, 1f); val dock get() = id == Row.DOCK; val corner get() = id == "corner" }

/** The home screen: the corner, the dock, and the rows under it. Everything in dp, on a page that goes down. */
class Home(private val s: Stage) {

    val motion = Motion()
    private val nodes = HashMap<String, Node>()
    private val kept = HashMap<String, Line>()
    var lines: List<Line> = emptyList(); private set
    var r = 1; private set
    var i = 0; private set
    val scroll = motion.spring(0f, 190f, 1f)
    val down: Float get() = scroll.v

    var tileW = 126f; private set
    var tileH = 71f; private set
    private var columns = 6

    /** What's opening right now, and so isn't in its place. */
    var away: Node? = null
    /** What a sheet has grown out of. It's the sheet now, till that goes back. */
    var gone: Node? = null

    val here: Node? get() = lines.getOrNull(r)?.nodes?.getOrNull(i)
    val empty: Boolean get() = lines.size < 2
    fun x(n: Node) = n.x + n.slide.v - (if (n.line.corner) 0f else n.line.sx.v)

    // -------------------------------------------------------- setting it out

    /** Puts [scene] in its places. What was there already slides from where it was. */
    fun set(scene: Scene) {
        val old = here; val oldKey = old?.item?.key; val oldLine = old?.line?.id; val oldI = i; val first = lines.isEmpty()
        val before = HashMap<Node, FloatArray>(); for (l in lines) if (!l.corner) for (n in l.nodes) before[n] = floatArrayOf(x(n), l.y + n.rise.v)
        columns = scene.columns; tileW = when (columns) { 7 -> 107f; 5 -> 150f; else -> 126f }; tileH = (tileW * 9 / 16).roundToInt().toFloat()
        // Up at the top there's room for what's said of whatever the remote is on. The dock comes under that, or the rows you've put above it.
        val out = arrayListOf(line("corner").apply { y = 22f; h = 36f }); var y = if (scene.rows.firstOrNull()?.title == null) 190f else 206f; val dockGap = (WIDE - PAD * 2 - columns * tileW) / (columns - 1); val gridGap = (WIDE - columns * tileW) / (columns - 1)
        for ((n, row) in scene.rows.withIndex()) {
            val kind = row.items[0].kind; val l = line(row.id); l.title = row.title; l.grid = row.grid; l.y = y
            l.h = when { kind == Kind.CARD -> CARD_H; kind == Kind.COVER -> COVER; else -> tileH }; l.gap = when { l.dock -> dockGap; row.grid >= 0 -> gridGap; kind == Kind.CARD -> 14f; kind == Kind.COVER -> 20.67f; else -> 16f }
            var x = X0 + if (l.dock) PAD else 0f
            l.nodes = row.items.mapIndexed { i, it ->
                val key = row.id.takeIf { row.grid < 0 && !row.dock }?.let { id -> "$id " + it.key } ?: it.key
                val n = nodes.getOrPut(key) { Node(it, motion).also { n -> if (!first) { n.come.jump(0f); n.come.to = 1f } } }; if (n.item !== it) { if (n.item.name != it.name) n.short = ""; n.item = it }
                n.line = l; n.i = i; n.w = if (it.kind == Kind.CARD) CARD_W else if (it.kind == Kind.COVER) COVER else tileW; n.h = if (it.kind == Kind.CARD) CARD_H else if (it.kind == Kind.COVER) COVER else tileH; n.x = x; x += n.w + l.gap; n
            }
            // The dock has no title that needs room, and what's next to All Apps' last line does.
            val next = scene.rows.getOrNull(n + 1); out += l
            y += l.h + when { l.dock -> 79f; row.grid >= 0 && (next?.grid ?: -1) >= 0 -> 40f; kind == Kind.COVER -> 94f; kind == Kind.CARD -> 56f; else -> 74f } - if (next?.dock == true) 18f else 0f
        }
        lines = out; corner()
        val live = HashSet<Node>(); for (l in out) live += l.nodes; nodes.values.retainAll(live)
        for (l in out) { val w = l.nodes.lastOrNull()?.let { it.x + it.w - X0 } ?: 0f; l.sx.to = min(l.sx.to, max(0f, w - WIDE + (if (l.dock) PAD else 0f))); if (first) l.sx.jump(l.sx.to) }
        for ((n, at) in before) if (n in live) { val dx = at[0] - (n.x - n.line.sx.v); val dy = at[1] - n.line.y; if (abs(dx) + abs(dy) > 1f && abs(dx) < 1000 && abs(dy) < 400) { n.slide.from(dx); n.rise.from(dy) } else if (abs(dx) + abs(dy) <= 1f) Unit else { n.slide.jump(0f); n.rise.jump(0f) }; n.slide.to = 0f; n.rise.to = 0f }
        // The remote stays on what it was on; if that's gone, on what's in its place.
        var at: Node? = null; if (oldKey != null) at = out.firstNotNullOfOrNull { l -> l.nodes.firstOrNull { it.item.key == oldKey && it.line.id == oldLine } } ?: out.firstNotNullOfOrNull { l -> l.nodes.firstOrNull { it.item.key == oldKey } }
        if (at == null) at = (out.firstOrNull { it.id == oldLine } ?: out.getOrNull(min(max(r, 1), out.size - 1)))?.nodes?.let { it.getOrNull(min(oldI, it.size - 1)) } ?: out.getOrNull(1)?.nodes?.firstOrNull()
        onward?.let { (row, key) -> out.firstOrNull { it.id == row }?.nodes?.firstOrNull { it.item.key == key } }?.let { onward = null; at = it }
        if (at != null) go(at, 0, first || oldKey == null)
    }

    private fun line(id: String) = kept.getOrPut(id) { Line(id, motion) }

    // ------------------------------------------------------------ the corner

    /** What's by the clock, as words. Said again when a minute has gone by. */
    private var clock = ""; private var date = ""; private var degrees = ""; private var sky = "clear"
    private fun pill(id: String) = nodes.getOrPut("pill:$id") { Node(Item("pill:$id", Kind.PILL, id), motion) }

    /** Works out the corner: what's in it, and how wide each is. */
    fun corner() {
        val l = line("corner"); val t = s.type; val set = s.set; val f = s.scene.forecast; val now = s.scene.now; val at = Date(); val out = ArrayList<Node>(); var x = X0 + WIDE
        fun put(n: Node, w: Float, left: Float) { n.line = l; n.w = w; n.h = 36f; n.x = left; out += n }
        val names = arrayListOf("control"); if (set.typeButton) names += "search"; if (set.searchButton) names += "spark"
        for (id in names) { x -= 36; put(pill(id), 36f, x); x -= 8 }
        clock = clockOf(at); date = if (set.showDate) SimpleDateFormat("EEE, MMM d", Locale.US).format(at) else ""
        degrees = if (set.weather && f != null) "${f.now.temperature}°" else ""; sky = Outside.mark(f?.now?.sky, Outside.up(f))
        if (clock.isNotEmpty() || date.isNotEmpty() || degrees.isNotEmpty()) {
            var w = 14f; if (degrees.isNotEmpty()) w += 27 + t.measure(degrees, Face.BOLD, 13.5f) + 13; if (date.isNotEmpty()) w += t.measure(date, Face.MID, 13.5f) + 13; w += if (clock.isNotEmpty()) t.measure(clock, Face.BOLD, 16f) + 16 else 3f; put(pill("time"), w, x - w); x -= w + 8
        }
        if (now != null && set.nowPlayingPill) { val n = pill("now"); n.short = t.cut(now.title, Face.BOLD, 13f, min(250f, x - X0 - 70)); put(n, 44 + t.measure(n.short, Face.BOLD, 13f) + 16, X0) }
        out.sortBy { it.x }; out.forEachIndexed { i, n -> n.i = i }; l.nodes = out; if (r == 0) i = min(i, out.size - 1)
    }

    fun clockOf(at: Date): String = when (s.set.clock) {
        ClockStyle.Off -> ""; ClockStyle.H24 -> SimpleDateFormat("H:mm", Locale.US).format(at); ClockStyle.H12 -> SimpleDateFormat("h:mm", Locale.US).format(at)
        ClockStyle.Auto -> SimpleDateFormat(if (android.text.format.DateFormat.is24HourFormat(s.context)) "H:mm" else "h:mm", Locale.US).format(at)
    }

    // ------------------------------------------------------------ the remote

    private var last: Node? = null

    private fun go(n: Node, dir: Int = 0, atOnce: Boolean = false) {
        val moved = last !== n; if (moved) last?.f?.to = 0f; last = n; val l = n.line; r = lines.indexOf(l).coerceAtLeast(0); i = n.i; if (atOnce) n.f.jump(1f) else n.f.to = 1f
        if (!l.corner) { val pad = if (l.dock) PAD else 0f; val left = n.x - l.sx.to; if (left < X0 + pad) l.sx.to = max(0f, n.x - X0 - pad) else if (left + n.w > X0 + WIDE - pad) l.sx.to = n.x + n.w - X0 - WIDE + pad; if (atOnce) l.sx.jump(l.sx.to) }
        // The first screen stays where it is down to the dock, if that much fits on it.
        val end = lines.last(); val top = r <= 1 || r <= lines.indexOfFirst { it.dock } && l.y + l.h + 22 <= Painter.TALL; scroll.to = if (top) 0f else clamp(l.y - (if (l.grid >= 0) 226 else if (l.h == COVER) 196 else 208), 0f, max(0f, end.y + end.h + 64 - Painter.TALL)); if (atOnce) scroll.jump(scroll.to)
        if (n.kind != Kind.PILL) s.back.become(huesOf(n), atOnce)
        if (!l.corner) { s.back.picture(n.item.behind, dir, atOnce); if (scroll.to < 40f) tell(n.item, dir, atOnce) }
        if (moved) { s.back.nudge(if (dir == 0) .6f else dir.toFloat()); s.landed(n.item, n.x - (if (l.corner) 0f else l.sx.to) + n.w / 2, if (l.corner) 36f else n.w, n.h) }; s.wake()
    }

    /** Whether [n] is still somewhere on the page. */
    fun has(n: Node) = lines.any { n in it.nodes }

    /** Back to the start. */
    fun first() { onward = null; lines.getOrNull(1)?.nodes?.firstOrNull()?.let { go(it) } }
    /** Still on what the remote was on, with its colors round it again. */
    fun stay() { here?.let { go(it) } }
    fun to(n: Node) = go(n)

    /**
     * Where to go on from: a row, and which one in it. Android may throw GlassTV away while
     * an app is in front, and then this is all that's left of where you were. The rows come
     * in one after another then, so it waits for that one, or until the remote is used.
     */
    var onward: Pair<String, String>? = null

    fun move(dx: Int, dy: Int) {
        onward = null; val l = lines.getOrNull(r) ?: return; val n = here ?: return
        if (dx != 0) { val to = l.nodes.getOrNull(i + dx); if (to == null) bump(dx) else go(to, dx); return }
        val next = lines.getOrNull(r + dy); if (next == null || next.nodes.isEmpty()) return bump(0)
        // Straight up or down: whichever is under it.
        val x = n.x + n.w / 2 - l.sx.to * (if (l.corner) 0 else 1); val off = if (next.corner) 0f else next.sx.to
        go(next.nodes.minByOrNull { val left = it.x - off; if (x < left) left - x else if (x > left + it.w) x - left - it.w else 0f }!!)
    }

    /** Nothing further that way: it gives a little, and comes back. */
    private fun bump(dx: Int) { val n = here ?: return; if (n.kind != Kind.PILL) n.slide.push(dx * 130f); s.wake() }

    // ----------------------------------------------------- what's said of it

    private class Said(val item: Item, val dir: Int, var k: Float, var wait: Float) { var title = "" ; var about = ""; var size = 37f }
    private var says: Said? = null
    private var said: Said? = null

    private fun tell(it: Item, dir: Int, atOnce: Boolean = false) {
        val now = says; if (now != null && now.item.key == it.key && now.item.title == it.title && now.item.about == it.about) return
        val same = now != null && now.item.key == it.key; if (now != null && now.k > .02f && !same) said = Said(now.item, now.dir, now.k, 0f).also { n -> n.title = now.title; n.about = now.about; n.size = now.size }
        says = Said(it, dir, if (atOnce || same) 1f else 0f, if (now == null || same) 0f else .07f)
    }

    /** All of it in its place, and what's said of it said. */
    fun rest() { motion.finish(); said = null; says?.let { it.k = 1f; it.wait = 0f } }

    fun step(dt: Float): Boolean {
        var busy = motion.step(dt)
        says?.let { a -> if (a.wait > 0f) { a.wait -= dt; busy = true } else if (a.k < 1f) { a.k = min(1f, a.k + (1.002f - a.k) * (1 - kotlin.math.exp(-dt * 11))); busy = true } }
        said?.let { it.k -= dt / .08f; busy = true; if (it.k <= 0f) said = null }
        return busy
    }

    // --------------------------------------------------------------- drawing

    fun huesOf(n: Node): Hues = n.item.art?.let { if (n.kind == Kind.CARD) s.pictures.card(n.item, s.back.skin, s.back.dark).hues else s.pictures.at(it, 232).hues } ?: n.item.hues
    fun glowOf(n: Node): Int = Tones.glow(huesOf(n), s.back.dark, s.set.glow == Glow.Color)
    /** The glow round [n], at [p]: round a cookie for what's playing. */
    fun shineAt(n: Node, p: Place, alpha: Float, reach: Float) { val round = n.kind == Kind.COVER && n.item.playing; val e = if (round) 8f else 0f; s.g.glow(p.cx - p.w / 2 + e, p.cy - p.h / 2 + e, p.w - e * 2, p.h - e * 2, if (round) p.w / 2 else p.r, glowOf(n), alpha, reach) }
    private val shine: Float get() = if (s.set.glow == Glow.Off) 0f else if (s.back.dark) .19f else .17f

    private val dock: Line? get() = lines.firstOrNull { it.dock }
    /** Whether any glass can be seen, to see through. */
    private val glassy: Boolean get() = down < max(110f, (dock?.y ?: 0f) + tileH + 40)

    /** Draws all of it: on [into], or on the screen. */
    fun draw(into: com.glasstv.launcher.gl.Frame?) {
        val g = s.g; val b = s.back; val y0 = down; b.ready(y0, glassy); g.into(into); b.draw(y0); if (lines.isEmpty()) return
        val away = clamp(1 - y0 / 90); val dock = dock; val mine = here
        if (glassy) {
            if (away > 0f) { val even = b.glass(even = true); for (n in lines[0].nodes) if (n.f.v < .98f && n !== gone && n !== this.away) g.glass(Pane(n.x, 22f - y0 * .55f, n.w, 36f, 18f, b.shown.container, b.firm(.5f), b.shown.onContainer), even, away) }
            if (dock != null) { val last = dock.nodes.last(); bar(X0, dock.y - y0, min(WIDE, last.x + last.w + PAD - X0), tileW, tileH) }
        }
        shelf()
        for (l in lines) {
            val y = l.y - y0; if (y > Painter.TALL + 40 || y + l.h < -70) continue
            l.title?.let { s.type.say(it, Face.HEAD, 17.5f, X0 + 4, y - 14, b.shown.ink, smooth(-10f, 30f, y - 20)) }; for (n in l.nodes) if (n !== mine && n !== this.away && n !== gone) one(n, y0)
        }
        if (mine != null && mine !== this.away && mine !== gone) one(mine, y0)
    }

    /**
     * The dock's glass, for tiles [tw] by [th] with their top at [y]. In Material Glass
     * there's next to no color in it, so it's what's behind it that shows: blurred in
     * Frosted, clear and bent in Liquid.
     */
    private fun bar(x: Float, y: Float, w: Float, tw: Float, th: Float) {
        val b = s.back; val m = b.skin == Skin.MATERIAL
        s.g.glass(Pane(x, y - PAD, w, th + PAD * 2, 14f * tw / 126f + PAD, b.shown.bar, if (!m) b.firm(.46f) else if (b.liquid) .08f else .24f, if (m) 0 else b.shown.barInk), b.glass(bend = if (b.liquid) 46f else 35f))
    }

    /** A home screen's corner by itself, at [x], [y]: letters, and the end of the dock. For a close-up, in whatever look is on just then. */
    fun close(into: com.glasstv.launcher.gl.Frame, name: String, x: Float, y: Float) {
        val b = s.back; b.ready(0f, true); s.g.into(into); b.draw(0f); s.type.say(name, Face.TITLE, 42f, x + 20, y + 54, b.shown.ink, space = -.019f)
        bar(x + 18, y + 88, WIDE, 126f, 71f); lines.firstOrNull { it.dock }?.nodes?.take(3)?.forEachIndexed { i, n -> face(n, Place(x + 18 + PAD + 63 + i * 140, y + 88 + 35.5f, 126f, 71f, 14f)) }
    }

    private fun one(n: Node, y0: Float) = when (n.kind) { Kind.CARD -> card(n, y0); Kind.COVER -> cover(n, y0); Kind.PILL -> pill(n, y0); else -> tile(n, y0) }

    /** Where it is on the screen right now, as big as it is right now: its middle, its size, its corners. */
    class Place(val cx: Float, val cy: Float, val w: Float, val h: Float, val r: Float)
    fun place(n: Node): Place {
        if (n.kind == Kind.PILL) { val e = 2.5f * n.f.v; return Place(n.x + n.w / 2, 40f - down * .55f, n.w + e * 2, 36 + e * 2, 18 + e) }
        val grow = when (n.kind) { Kind.CARD -> CARD_GROWS; Kind.COVER -> COVER_GROWS; else -> TILE_GROWS }; val f = n.f.v; val k = (1 + (grow - 1) * f + n.held) * lerp(.84f, 1f, n.seen); val up = if (n.kind == Kind.CARD) 0f else 2 * f
        return Place(x(n) + n.w / 2, n.line.y + n.rise.v + n.h / 2 - up - down, n.w * k, n.h * k, (if (n.kind == Kind.CARD || n.kind == Kind.COVER) 18f else 14f * tileW / 126f) * k)
    }

    /** The thing itself, wherever it's wanted. */
    fun face(n: Node, p: Place, alpha: Float = 1f, clipL: Float = 0f, clipR: Float = 0f, clip: Float = 0f) {
        val g = s.g; val left = p.cx - p.w / 2; val top = p.cy - p.h / 2; val it = n.item; val b = s.back
        when (n.kind) {
            Kind.APP -> app(it.app!!, left, top, p.w, p.h, p.r, alpha, clipL, clipR, clip)
            Kind.FOLDER -> {
                g.piece(left, top, p.w, p.h, p.r, Tone.mix(b.shown.container, b.shown.onContainer, .10f), if (b.dark) .92f else .96f, alpha)
                val pad = p.w * .06f; val w = (p.w - pad * 3) / 2; val h = (p.h - pad * 3) / 2; it.inside.take(4).forEachIndexed { i, a -> s.pictures.app(a).let { t -> t.tex?.let { x -> g.tile(x, left + pad + (i % 2) * (w + pad), top + pad + (i / 2) * (h + pad), w, h, p.r * .42f, alpha * t.k, small = true) } } }
            }
            Kind.INPUT -> { g.piece(left, top, p.w, p.h, p.r, Tone.mix(b.shown.container, b.shown.onContainer, .06f), 1f, alpha); s.type.mark("input", 26f, p.cx, p.cy, b.shown.onContainer, alpha) }
            Kind.CARD -> { val t = s.pictures.card(it, b.skin, b.dark); if (t.k < 1f) g.piece(left, top, p.w, p.h, p.r, Tones.card(b.skin, t.hues ?: it.hues, b.dark), 1f, alpha); t.tex?.let { x -> g.tile(x, left, top, p.w, p.h, p.r, alpha * t.k) } }
            Kind.COVER -> art(it, left, top, p.w, p.r, alpha)
            Kind.PILL -> Unit
        }
    }

    private fun app(a: com.glasstv.launcher.data.TvApp, x: Float, y: Float, w: Float, h: Float, r: Float, alpha: Float, clipL: Float = 0f, clipR: Float = 0f, clip: Float = 0f) {
        val t = s.pictures.app(a); if (t.k < 1f) s.g.piece(x, y, w, h, r, Tone.lch(a.hues.accent).let { Tone.of(it[1], min(it[0], 30f), if (s.back.dark) 24f else 78f) }, 1f, alpha * .6f)
        t.tex?.let { s.g.tile(it, x, y, w, h, r, alpha * t.k, clipL = clipL, clipR = clipR, clip = clip) }
    }

    /** A square picture. What's playing is a cookie, with how far along it is round it. */
    fun art(it: Item, x: Float, y: Float, w: Float, r: Float, alpha: Float) {
        val b = s.back; val t = it.art?.let { u -> s.pictures.at(u, 232) }
        if (t?.tex == null || t.k < 1f) { s.g.piece(x, y, w, w, if (it.playing) w / 2 else r, Tones.card(b.skin, t?.hues ?: it.hues, b.dark), 1f, alpha); if (t?.tex == null) s.type.mark("note", 30f, x + w / 2, y + w / 2, Tones.cardInk(it.hues, b.dark), alpha * .5f) }
        val tex = t?.tex ?: return
        if (it.playing) { val d = w * (89f / 104); val o = (w - d) / 2; s.g.tile(tex, x + o, y + o, d, d, d / 2, alpha * t.k, cookie = 1f); s.g.pic(ring(t.hues ?: it.hues, max(0f, it.done), 104f, 4f), x, y, w, w, alpha) } else s.g.tile(tex, x, y, w, w, r, alpha * t.k)
    }

    private fun tile(n: Node, y0: Float) {
        val p = place(n); if (p.cx + p.w < -20 || p.cx - p.w > Painter.WIDE + 20) return; val f = n.f.v; val l = n.line; val here = n.seen; if (here <= 0f) return
        if (f > .01f) shineAt(n, p, shine * clamp(f) * here, 24f)
        // More of the dock than fits goes out at its ends.
        if (l.dock && l.nodes.size > columns && f < .5f) { val more = l.nodes.last().let { it.x + it.w - X0 + PAD - WIDE } - l.sx.v; face(n, p, here, if (l.sx.v > 1f) X0 + 3 else -50f, if (more > 1f) X0 + WIDE - 3 else Painter.WIDE + 50, 15f) } else face(n, p, here)
        // What's on the dock is named at the top of the page, while that's on the screen.
        if ((!l.dock || scroll.to >= 40f) && s.set.names != Names.Never) { if (n.short.isEmpty()) n.short = s.type.cut(n.item.name, Face.BOLD, 13f, tileW * 1.25f); val a = (if (s.set.names == Names.Always) 1f else smooth(.4f, .95f, f)) * here; s.type.say(n.short, Face.BOLD, 13f, p.cx, l.y + n.rise.v - y0 + n.h / 2 - 2 * f + (n.h * (1 + (TILE_GROWS - 1) * f)) / 2 + (if (l.dock) 27 else 18), s.back.shown.ink, a, Type.Align.CENTER) }
    }

    private fun card(n: Node, y0: Float) {
        val p = place(n); if (p.cx + p.w < -20 || p.cx - p.w > Painter.WIDE + 20) return; val here = n.seen; if (here <= 0f) return; if (n.f.v > .01f) shineAt(n, p, shine * clamp(n.f.v) * here, 26f); face(n, p, here)
    }

    private fun cover(n: Node, y0: Float) {
        val p = place(n); if (p.cx + p.w < -30 || p.cx - p.w > Painter.WIDE + 30) return; val f = n.f.v; val it = n.item; val here = n.seen; if (here <= 0f) return
        if (f > .01f) shineAt(n, p, shine * clamp(f) * here, 24f)
        face(n, p, here); if (n.short.isEmpty()) n.short = s.type.cut(it.name, Face.BOLD, 12.5f, COVER + 10); val y = n.line.y + n.rise.v + COVER + 4 * f - y0
        s.type.say(n.short, Face.BOLD, 12.5f, p.cx, y + 20, s.back.shown.ink, here, Type.Align.CENTER); s.type.say(s.type.short(it.line, Face.MID, 11f, COVER + 14), Face.MID, 11f, p.cx, y + 35, s.back.shown.quiet, here, Type.Align.CENTER)
    }

    private fun pill(n: Node, y0: Float) {
        val away = clamp(1 - y0 / 90); if (away <= 0f) return; val g = s.g; val c = s.back.shown; val f = clamp(n.f.v); val e = 2.5f * n.f.v; val y = 22 - y0 * .55f; val ink = Tone.mix(c.onContainer, c.litInk, f)
        if (f > .01f) { g.glow(n.x - e, y - e, n.w + e * 2, 36 + e * 2, 18 + e, c.lit, (if (s.back.dark) .11f else .10f) * f * away, 20f); g.piece(n.x - e, y - e, n.w + e * 2, 36 + e * 2, 18 + e, c.lit, 1f, f * away) }
        inside(n, y, ink, away)
    }

    /** What's written in a pill, with its top at [y]. */
    fun inside(n: Node, y: Float, ink: Int, away: Float) {
        if (away <= 0f) return; val g = s.g; val t = s.type; val cy = y + 18
        when (n.item.name) {
            "now" -> { val now = s.scene.now ?: return; val art = s.playing()?.tex; if (art != null) g.tile(art, n.x + 5, y + 5, 26f, 26f, 13f, away, cookie = 1f, turn = .2f, small = true) else t.mark("note", 18f, n.x + 19, cy, ink, away); t.say(n.short, Face.BOLD, 13f, n.x + 40, cy + 4.6f, ink, away * if (now.isPlaying) 1f else .7f) }
            "time" -> {
                var x = n.x + 14; if (degrees.isNotEmpty()) { t.mark(sky, 20f, x + 10, cy, ink, away); x += 27; x += t.say(degrees, Face.BOLD, 13.5f, x, cy + 4.8f, ink, away) + 13 }
                if (date.isNotEmpty()) x += t.say(date, Face.MID, 13.5f, x, cy + 4.8f, ink, away * .84f) + 13; if (clock.isNotEmpty()) t.say(clock, Face.BOLD, 16f, x, cy + 5.7f, ink, away)
            }
            // On its way: it breathes till it's there.
            "spark" -> { val k = if (s.asking) sin(s.asked * 5.2f) else 0f; t.mark("spark", 20f, n.x + 18, cy, ink, away * (if (s.asking) .82f + .18f * k else 1f), 1 + .16f * k) }
            else -> {
                t.mark(n.item.name, 20f, n.x + 18, cy, ink, away)
                // There's an update in there.
                if (n === lines[0].nodes.last() && Updates.newer != null) g.piece(n.x + 25, y + 6, 7f, 7f, 3.5f, Tone.mix(s.back.shown.primary, ink, clamp(n.f.v)), 1f, away)
            }
        }
    }

    private fun shelf() {
        val y0 = down; val away = clamp(1 - y0 / 110); val up = y0 * .9f; if (away <= 0f) return; val c = s.back.shown; val t = s.type
        fun one(a: Said, k: Float, slide: Float) {
            if (k <= .01f) return; val it = a.item; val x = X0 + 4 + slide; val alpha = k * away; if (a.title.isEmpty()) { while (a.size > 29f && t.measure(it.title, Face.TITLE, a.size) > 590f) a.size -= 1f; a.title = t.cut(it.title, Face.TITLE, a.size, 590f); a.about = t.cut(it.about, Face.MID, 14f, 460f) }
            if (it.over != null) { t.say(it.over, Face.BOLD, 13.5f, x, 90 - up, c.primary, alpha); t.say(a.title, Face.TITLE, a.size, x - 1.5f, 128 - up, c.ink, alpha, space = -.019f); t.say(a.about, Face.MID, 14f, x, 151 - up, c.quiet, alpha) }
            else t.say(a.title, Face.TITLE, a.size, x - 1.5f, 140 - up, c.ink, alpha, space = -.019f)
        }
        said?.let { one(it, it.k, -it.dir * 14 * (1 - it.k)) }; says?.let { one(it, it.k, it.dir * 22 * (1 - it.k)) }
    }

    // ---------------------------------------------------- round what's playing

    private val rings = LinkedHashMap<String, Tex>()

    /** How far along something is, round a cookie [size] across. */
    fun ring(hues: Hues, done: Float, size: Float, wide: Float): Tex {
        val step = (done * 100).roundToInt(); val key = "${hues.accent} ${hues.foot} $step ${s.back.dark} ${s.back.skin} $size"; rings[key]?.let { return it }
        while (rings.size > 6) { val k = rings.keys.first(); s.g.forget(rings.remove(k)!!) }
        val t = Tones.of(s.back.skin, hues, s.back.dark); val k = s.g.scale * 1.1f; val px = (size * k).roundToInt(); val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888); val c = Canvas(b); val big = (size / 2 - wide / 2) * k; val mid = px / 2f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = wide * k; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        fun path(to: Float) = Path().apply { for (i in 0..200) { val a = to * i / 200; val q = big * edge(a); val x = mid + q * sin(a); val y = mid - q * cos(a); if (i == 0) moveTo(x, y) else lineTo(x, y) } }
        val whole = (PI * 2).toFloat(); p.color = Tone.clear(t.ink, .2f); c.drawPath(path(whole).apply { close() }, p); if (step > 0) { p.color = t.primary; c.drawPath(path(whole * step / 100f), p) }
        return s.g.upload(b).also { rings[key] = it; b.recycle() }
    }

    fun forget(gone: Boolean) { if (!gone) rings.values.forEach(s.g::forget); rings.clear(); again() }
    /** Names are cut to size again: it's another look, with letters of another width. */
    fun again() { for (n in nodes.values) n.short = ""; says?.title = ""; said = null }

    companion object {
        const val X0 = 54f
        /** How much of the dock there is round what's on it. */
        const val PAD = 13f
        const val WIDE = 852f
        const val CARD_W = 159.2f
        const val CARD_H = 112f
        const val COVER = 104f
        const val TILE_GROWS = 1.17f
        const val CARD_GROWS = 1.09f
        const val COVER_GROWS = 1.10f

        /** How far out the seven-sided cookie's edge is, [a] round from the top. */
        fun edge(a: Float): Float {
            val lobe = (PI * 2 / 7).toFloat(); val t = abs(a - lobe * floor(a / lobe + .5f)); val q = .39777f
            if (t <= .3076f) { val h = .60223f * sin(t); return .60223f * cos(t) + sqrt(max(0f, q * q - h * h)) }
            val f = lobe / 2 - t; val h = 1.29396f * sin(f); return 1.29396f * cos(f) - sqrt(max(0f, q * q - h * h))
        }
    }
}
