package com.glasstv.launcher.stage

import com.glasstv.launcher.Assistant
import com.glasstv.launcher.data.Finding
import com.glasstv.launcher.data.TvProgram
import com.glasstv.launcher.gl.Frame
import com.glasstv.launcher.gl.Painter
import com.glasstv.launcher.look.Face
import com.glasstv.launcher.look.Tone
import com.glasstv.launcher.look.Type
import kotlin.math.max

/**
 * Search: what's typed is looked for in your apps and in everything on the home
 * screen, as it's typed. For whatever isn't there, there's Gemini, and the apps
 * that have a search of their own.
 */
class Search(private val s: Stage) : Page {

    private enum class Look { TILE, CARD, COVER, WORD }
    private class Hit(key: String, val look: Look, x: Float, y: Float, w: Float, h: Float, m: Motion, r: Float, mark: String, name: String, val node: Node?, val line: Line?, act: () -> Unit) : Spot(key, x, y, w, h, m, r, mark, name, act = act)
    private class Line(val title: String, val y: Float, m: Motion) { val sx = m.spring(0f, 170f, 1f); var hits: List<Hit> = emptyList() }

    private val m = s.motion
    private var text = ""
    private var typing = false
    private var t = 0f
    private val field = Hit("field", Look.WORD, X, 34f, WIDE, 54f, m, 27f, "search", "Search", null, null) { type() }
    private var lines: List<Line> = emptyList()
    private var here: Hit = field
    private val sy = m.spring(0f, 200f, 1f)
    private var foot = 0f
    /** What there is to ask that knows more than this TV does: Gemini, or Google Assistant, or nobody. */
    private val assistant: String? = Assistant.name(s.context)
    override val sky get() = true

    init { field.f.to = 1f; build(); type() }

    // ------------------------------------------------------------- the words

    private fun type() { if (typing) return; typing = true; land(field); s.host.type(text, false, { v -> text = v; build(); s.wake() }, { v -> typing = false; if (v != null) { text = v; build(); first()?.let(::land) } else if (text.isBlank()) leave(); s.wake() }) }
    private fun first() = lines.firstOrNull()?.hits?.firstOrNull()

    /** What was looked for stays, for next time, once something has come of it. */
    private fun keep() { val w = text.trim(); if (w.length < 2) return; val all = listOf(w) + recent().filter { !it.equals(w, true) }; s.host.main { it.settings.searched = all.take(MOST).joinToString("\n") } }
    private fun recent() = s.set.searched.split('\n').filter { it.isNotBlank() }

    // -------------------------------------------------------- what there is

    private fun build() {
        val words = Finding.plain(text); val out = ArrayList<Line>(); var y = 134f; val was = here.id
        fun line(title: String, high: Float, after: Float, hits: (Line) -> List<Hit>) { val l = Line(title, y, m); l.hits = hits(l); if (l.hits.isEmpty()) return; out += l; y += high + after }
        fun <T> best(all: List<T>, name: (T) -> String, more: (T) -> String? = { null }) = all.map { it to max(Finding.fits(Finding.plain(name(it)), words) * 2, if (Finding.fits(Finding.plain(more(it).orEmpty()), words) > 0) 1 else 0) }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }.take(MANY)
        if (words.isEmpty()) {
            val old = recent(); if (old.isNotEmpty()) line("Recent", 42f, 60f) { l -> pills(l, old.map { w -> Triple(w, "") { text = w; build(); first()?.let(::land); Unit } } + Triple("Clear", "bin") { s.host.main { it.settings.searched = "" }; land(field); text = ""; lines = emptyList(); type() }) }
        } else {
            val apps = best(s.scene.apps.values.toList(), s.store::labelOf, { it.label })
            line("Apps", s.home.tileH, 74f) { l -> apps.mapIndexed { i, a -> val it = Scene.app(s.store, a, "find "); thing(l, it, Look.TILE, X + i * (s.home.tileW + 16), s.home.tileW, s.home.tileH) } }
            val shown = s.scene.rows.flatMap { it.items }.filter { it.program != null && it.kind != Kind.APP }; val more = s.store.previews.values.flatten().map { p -> Scene.show(s.store, p, s.scene.apps[p.packageName], "find") }
            val shows = best((shown + more).distinctBy { it.program!!.packageName + "|" + it.name.lowercase() }, { it.name }, { it.program?.subtitle })
            line("Shows", Home.CARD_H, 56f) { l -> shows.filter { it.kind == Kind.CARD }.mapIndexed { i, it -> thing(l, it, Look.CARD, X + i * (Home.CARD_W + 14), Home.CARD_W, Home.CARD_H) } }
            line("Music and Podcasts", Home.COVER, 94f) { l -> shows.filter { it.kind == Kind.COVER }.mapIndexed { i, it -> thing(l, it, Look.COVER, X + i * (Home.COVER + 20.67f), Home.COVER, Home.COVER) } }
            line("Look Further", s.home.tileH, 74f) { l -> further(l) }
        }
        lines = out; foot = y; val same = out.firstNotNullOfOrNull { l -> l.hits.firstOrNull { it.id == was } }
        if (here !== field) { here.f.to = 0f; here = same ?: field; here.f.jump(1f) }; if (here === field) { field.f.to = 1f; sy.to = 0f }; s.wake()
    }

    private fun thing(l: Line, it: Item, look: Look, x: Float, w: Float, h: Float): Hit {
        val n = Node(it, m); lateinit var hit: Hit
        hit = Hit(it.key, look, x, l.y, w, h, m, if (look == Look.TILE) 14f * w / 126f else 18f, "", it.name, n, l) { keep(); s.page = Opening(s, it, place(hit), s.home.huesOf(n)) }; return hit
    }

    /**
     * Gemini first, and then every app that can be asked. Gemini is asked out loud,
     * as it is from the home screen: it takes no typed words from another app.
     */
    private fun further(l: Line): List<Hit> {
        val w = s.home.tileW; val h = s.home.tileH; val out = ArrayList<Hit>(); var x = X; val words = text.trim()
        if (assistant != null) { out += Hit(GEMINI, Look.TILE, x, l.y, w, h, m, 14f * w / 126f, "spark", "Ask $assistant", null, l) { keep(); s.host.gemini() }; x += w + 16 }
        for (k in s.store.takers) {
            val a = s.scene.apps[k.packageName] ?: continue; val name = s.store.labelOf(a)
            // Opened the way a show is: with an address of its own.
            val p = TvProgram(0L, a.packageName, words, null, null, null, null, k.find(words), null, null, 0L, 0)
            out += thing(l, Item("in ${a.packageName}", Kind.APP, "Search $name", hues = a.hues, app = a, program = p), Look.TILE, x, w, h); x += w + 16
        }
        return out
    }

    private fun pills(l: Line, all: List<Triple<String, String, () -> Unit>>): List<Hit> { var x = X; return all.map { (name, mark, act) -> val said = s.type.short(name, Face.BOLD, 14f, 220f); val w = s.type.measure(said, Face.BOLD, 14f) + (if (mark.isEmpty()) 40 else 60); Hit("w $name", Look.WORD, x, l.y, w, 42f, m, 21f, mark, said, null, l, act).also { x += w + 10 } } }

    // --------------------------------------------------------------- drawing

    override fun step(dt: Float): Boolean { t += dt; return typing }

    private fun place(h: Hit): Home.Place {
        val grow = when (h.look) { Look.CARD -> Home.CARD_GROWS; Look.COVER -> Home.COVER_GROWS; else -> Home.TILE_GROWS }; val k = 1 + (grow - 1) * h.f.v
        return Home.Place(h.x - (h.line?.sx?.v ?: 0f) + h.w / 2, h.y - sy.v + h.h / 2, h.w * k, h.h * k, h.r * k)
    }

    override fun draw(into: Frame?) {
        val g = s.g; val b = s.back; val y = s.type; b.ready(400f, false, true); g.into(into); b.draw(400f, true); val c = b.shown; if (!b.shows) g.veil(c.ground, if (b.air != null) .12f else .42f); val y0 = sy.v
        for (l in lines) { val top = l.y - y0; if (top > Painter.TALL + 30) continue; y.say(l.title, Face.HEAD, 17.5f, X + 4, top - 14, c.ink, smooth(60f, 100f, top)); for (h in l.hits) if (h !== here) hit(h) }
        if (here !== field) hit(here)
        // The field, with what's typed in it. It goes up with the rest.
        val up = y0 * .9f; val away = clamp(1 - y0 / 120); if (away > 0f) {
            val i = s.button(X, field.y - up, WIDE, field.h, 27f, if (typing) 0f else field.f.v, false, away, c.ink, fill = if (b.dark) .14f else .10f); y.mark("search", 24f, X + 32, field.y - up + 27, i, away)
            var shown = text; while (shown.length > 1 && y.measure(shown, Face.BOLD, 22f) > WIDE - 110) shown = shown.drop(1); val w = if (shown.isEmpty()) 0f else y.say(shown, Face.BOLD, 22f, X + 60, field.y - up + 34.6f, i, away)
            if (shown.isEmpty()) y.say("Apps, shows and music", Face.MID, 20f, X + (if (typing) 66 else 60), field.y - up + 34f, i, away * .55f); if (typing && t % 1.06f < .6f) g.piece(X + 62 + w, field.y - up + 15, 2.4f, 25f, 1.2f, i, 1f, away)
        }
        if (lines.isEmpty()) y.say(if (text.isNotBlank()) "Nothing on this TV goes by that name." else if (assistant != null) "For whatever isn’t on this TV, there’s $assistant, and the apps with a search of their own." else if (s.store.takers.isNotEmpty()) "Whatever isn’t on this TV can go on to an app with a search of its own." else "In your apps, and in everything on the home screen.", Face.MID, 14.5f, X + 4, 124f, c.quiet)
    }

    private fun hit(h: Hit) {
        val g = s.g; val c = s.back.shown; val p = place(h); if (p.cy - p.h > Painter.TALL + 20 || p.cy + p.h < -20 || p.cx - p.w > Painter.WIDE || p.cx + p.w < 0) return; val f = clamp(h.f.v); val n = h.node
        if (h.look == Look.WORD) { val i = s.button(p.cx - h.w / 2, p.cy - h.h / 2, h.w, h.h, h.r, h.f.v, false, 1f, c.ink); val left = p.cx - h.w / 2 + 20; if (h.mark.isNotEmpty()) s.type.mark(h.mark, 18f, left + 7, p.cy, i); s.type.say(h.name, Face.BOLD, 14f, left + (if (h.mark.isEmpty()) 0 else 20), p.cy + 5, i); return }
        if (n != null) { if (f > .01f) g.glow(p.cx - p.w / 2, p.cy - p.h / 2, p.w, p.h, p.r, s.home.glowOf(n), (if (s.back.dark) .19f else .17f) * f, 24f); s.home.face(n, p) }
        else {
            // Gemini, in no color but the page's. On its way, it breathes till it's there.
            if (f > .01f) g.glow(p.cx - p.w / 2, p.cy - p.h / 2, p.w, p.h, p.r, c.lit, .13f * f, 24f); val i = Tone.mix(c.onContainer, c.litInk, f); val k = if (s.asking) kotlin.math.sin(s.asked * 5.2f) else 0f
            g.piece(p.cx - p.w / 2, p.cy - p.h / 2, p.w, p.h, p.r, Tone.mix(c.container, c.lit, f)); s.type.mark(h.mark, 30f, p.cx, p.cy, i, if (s.asking) .82f + .18f * k else 1f, p.w / h.w * (1 + .16f * k))
        }
        val under = p.cy + p.h / 2
        if (h.look == Look.TILE) s.type.say(s.type.short(h.name, Face.BOLD, 13f, h.w + 14), Face.BOLD, 13f, p.cx, under + 18, c.ink, .74f + .26f * f, Type.Align.CENTER)
        if (h.look == Look.COVER) { s.type.say(s.type.short(h.name, Face.BOLD, 12.5f, h.w + 10), Face.BOLD, 12.5f, p.cx, under + 19, c.ink, 1f, Type.Align.CENTER); s.type.say(s.type.short(n?.item?.line.orEmpty(), Face.MID, 11f, h.w + 14), Face.MID, 11f, p.cx, under + 34, c.quiet, 1f, Type.Align.CENTER) }
    }

    // ------------------------------------------------------------ the remote

    override fun press(p: Press) {
        val h = here; val i = lines.indexOf(h.line)
        when {
            p == Press.BACK -> leave()
            p == Press.HOME || p == Press.CONTROL -> { leave(); s.home.first(); if (p == Press.CONTROL) s.over = ControlCenter(s) }
            p == Press.OK -> h.act()
            p.dx != 0 -> h.line?.hits?.let { all -> all.getOrNull(all.indexOf(h) + p.dx) }?.let(::land)
            p == Press.DOWN -> lines.getOrNull(i + 1)?.let { l -> land(under(l, h)) }
            p == Press.UP -> if (i > 0) land(under(lines[i - 1], h)) else if (h !== field) land(field)
        }
        s.wake()
    }

    /** The one in [l] that's right under where the remote is. */
    private fun under(l: Line, from: Hit): Hit { if (from === field) return l.hits.first(); val x = from.x - (from.line?.sx?.to ?: 0f) + from.w / 2; return l.hits.minByOrNull { kotlin.math.abs(it.x - l.sx.to + it.w / 2 - x) }!! }

    private fun land(h: Hit) {
        if (h !== here) { here.f.to = 0f; here = h; h.f.to = 1f; s.landed(h.name, h.x - (h.line?.sx?.to ?: 0f) + h.w / 2, h.w, h.h) }; val l = h.line
        if (l == null) { sy.to = 0f; return }
        if (h.x - l.sx.to < X) l.sx.to = max(0f, h.x - X) else if (h.x + h.w - l.sx.to > X + WIDE) l.sx.to = h.x + h.w - X - WIDE
        sy.to = if (l === lines.first()) 0f else clamp(l.y - 170, 0f, max(0f, foot - Painter.TALL + 10)); h.node?.let { s.back.become(s.home.huesOf(it)) }
    }

    private fun leave() { if (typing) s.host.stopTyping(); s.dissolve(); s.home.here?.let { s.back.become(s.home.huesOf(it)) }; s.page = null }

    private companion object { const val X = Home.X0; const val WIDE = Home.WIDE; const val MANY = 14; const val MOST = 8; const val GEMINI = "gemini" }
}
