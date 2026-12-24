package com.glasstv.launcher.stage

import com.glasstv.launcher.Leaving
import com.glasstv.launcher.data.LocalPicture
import com.glasstv.launcher.data.LocalPictures
import com.glasstv.launcher.gl.Frame
import com.glasstv.launcher.gl.Painter
import com.glasstv.launcher.look.Face
import com.glasstv.launcher.look.Hues
import com.glasstv.launcher.look.Tone
import com.glasstv.launcher.look.Tones
import com.glasstv.launcher.look.Type
import kotlin.math.max

/**
 * Something opening: what was pressed grows till it's all there is, and then the
 * app is there. Coming home it isn't seen again: that's Android's own fade, from the
 * app to a home screen that's all there already. Only what doesn't open after all
 * goes back to where it was.
 * [cover]: the picture of what's playing, when that's what was pressed.
 */
class Opening(private val s: Stage, private val item: Item, private var from: Home.Place, private val hues: Hues, private val node: Node? = null, private val cover: Shot? = null) : Page {
    private val k = s.motion.spring(0f, 190f, 1f)
    private var shut = false
    private var t = 0f
    private var asked = false
    override val whole get() = k.v > .995f && !shut

    init { k.to = 1f; s.home.away = node }

    /** It isn't opening after all: back to where it came from, wherever that is by now. If that can't be seen, it just goes. */
    fun back() {
        if (shut) return; if (node == null || !s.home.has(node)) return gone()
        shut = true; k.pace(150f, 1f); k.to = 0f; s.wake()
    }
    /** Something has been in front of it: it only goes. */
    fun gone() { s.dissolve(); s.page = null }

    override fun step(dt: Float): Boolean {
        // Not before it has grown a good part of the way: some apps are there at once, and would cut it short.
        t += dt; if (!asked && !shut && t > .15f) { asked = true; s.host.open(item) }
        if (shut && node != null) from = s.home.place(node)
        if (shut && k.v < .012f && s.page === this) s.page = null
        return shut || k.v < .999f || !asked
    }

    override fun draw(into: Frame?) {
        if (whole) s.g.into(into); val e = clamp(k.v); val w = lerp(from.w, Painter.WIDE + 60, e); val h = lerp(from.h, Painter.TALL + 60, e); val cx = lerp(from.cx, Painter.WIDE / 2, e); val cy = lerp(from.cy, Painter.TALL / 2, e); val r = lerp(from.r, 30f, e); val x = cx - w / 2; val y = cy - h / 2
        val a = item.app; val shot = cover ?: if (item.kind == Kind.APP && a != null) s.pictures.app(a) else item.art?.let { at -> if (item.kind == Kind.COVER) s.pictures.at(at, 232) else s.pictures.at(at, 1280).takeIf { it.tex != null } ?: s.pictures.at(at, 420) }
        // What's playing starts out as the button it was, and takes on its own color on the way.
        val color = shot?.edge?.takeIf { it != 0 } ?: Tone.lch((shot?.hues ?: hues).accent).let { Tone.of(it[1], minOf(it[0], 30f), 20f) }; val q = if (node?.kind == Kind.PILL) 1 - smooth(0f, .16f, e) else 0f
        s.g.piece(x, y, w, h, r, Tone.mix(color, s.back.shown.lit, q)); if (q > 0f) s.type.say(node!!.short, Face.BOLD, 13f, node.x + 40, 44.6f - s.home.down * .55f, s.back.shown.litInk, q); val tex = shot?.tex ?: return; if (cover != null) s.pictures.keep(cover)
        // The cover comes out of the corner it was in, and turns a little on the way.
        if (cover != null) { val d = lerp(26f, 210f, e); s.g.tile(tex, lerp(from.cx - from.w / 2 + from.h / 2, cx, e) - d / 2, cy - d / 2, d, d, d / 2, cookie = 1f, turn = .2f + e * .9f, small = d < 100) }
        else if (item.kind == Kind.APP) { val tall = minOf(from.h, from.w * 9 / 16); val bw = lerp(tall * 16 / 9, 310f, e); val bh = bw * 9 / 16; s.g.tile(tex, cx - bw / 2, cy - bh / 2, bw, bh, lerp(minOf(from.r, tall / 4), 24f, e)) }
        else if (item.kind == Kind.COVER) { val g = lerp(1f, 2.4f, e); s.g.tile(tex, cx - from.w * g / 2, cy - from.w * g / 2, from.w * g, from.w * g, from.r * g) }
        else s.g.tile(tex, x, y, w, h, r)
    }

    override fun press(p: Press) { if (p == Press.BACK || p == Press.HOME) { s.hear(Sound.BACK); back() } else s.hear(Sound.NONE) }
}

/** A field with the TV's keyboard under it: for a name, or a town. */
abstract class FieldSheet(s: Stage, protected val title: String, protected var text: String, high: Float) : Sheet(s, floatArrayOf(440f, 60f, 80f, 40f, 20f), floatArrayOf(Painter.WIDE / 2 - 210, 30f, 420f, high)) {
    private var typing = false
    private var t = 0f
    protected val field = Spot("field", 20f, 56f, 380f, 44f, s.motion, 22f, "", "Text") { type() }

    protected fun type() { typing = true; s.host.type(text, true, { v -> text = v; changed(); s.wake() }, { v -> typing = false; if (v != null) { text = v; entered() }; s.wake() }) }
    protected open fun changed() = Unit
    protected abstract fun entered()
    override fun step(dt: Float): Boolean { t += dt; return super.step(dt) || typing }
    override fun close(after: () -> Unit) { if (typing) s.host.stopTyping(); super.close(after) }

    override fun paint(x: Float, y: Float, a: Float) {
        val i = s.back.shown.onContainer; s.type.say(title, bold, 17f, x + 24, y + 37, i, a); val ink = s.button(x + field.x, y + field.y, field.w, field.h, field.r, if (typing) 0f else field.f.v, false, a); var shown = text; while (shown.length > 1 && s.type.measure(shown, bold, 16f) > field.w - 44) shown = shown.drop(1)
        val w = s.type.say(shown, bold, 16f, x + field.x + 20, y + field.y + 27.5f, ink, a); if (typing && t % 1.06f < .6f) s.g.piece(x + field.x + 21 + w, y + field.y + 12, 2f, 20f, 1f, ink, 1f, a)
    }
}

/** A new name for an app or a folder. */
class Naming private constructor(s: Stage, title: String, private val was: String, own: String?, private val save: (String?) -> Unit) : FieldSheet(s, title, was, 168f) {
    private val buttons = listOfNotNull(Spot("save", 20f, 112f, if (own != null) 184f else 380f, 40f, s.motion, 20f, "check", "Save") { entered() }, own?.let { Spot("own", 216f, 112f, 184f, 40f, s.motion, 20f, "again", "Use Its Own Name") { save(null); close() } })
    init { lay(listOf(field) + buttons, field); type() }
    override fun entered() { if (text.isNotBlank() && text != was) save(text.trim()); close() }
    override fun paint(x: Float, y: Float, a: Float) { super.paint(x, y, a); for (b in buttons) labeled(b, x, y, a) }

    companion object {
        fun app(s: Stage, n: Node) { val a = n.item.app ?: return; val renamed = s.store.layout.renamed[a.packageName] != null; s.over = Naming(s, "Rename ${a.label}", n.item.name, a.label.takeIf { renamed }) { v -> s.host.main { it.layoutStore.rename(a.packageName, v) } } }
        fun folder(s: Stage, n: Node) { val f = n.item.folder ?: return; s.over = Naming(s, "Name the Folder", f.name, null) { v -> if (v != null) s.host.main { it.layoutStore.renameFolder(f.id, v) } } }
    }
}

/** The weather's town: typed, and picked out of those there are. */
class CitySheet private constructor(s: Stage) : FieldSheet(s, "Which City?", "", 372f) {
    @Volatile private var found: List<com.glasstv.launcher.data.City> = emptyList()
    @Volatile private var asked = ""
    private var wait = 0f
    private var shownFor: Any? = null

    init { list(); type() }

    private fun list() {
        shownFor = found; val own = Spot("auto", 20f, 316f, 380f, 40f, s.motion, 20f, "place", "Use This TV’s Location", { s.set.weatherCity == null }) { pick(null) }
        lay(listOf(field) + found.take(5).mapIndexed { i, c -> Spot("c$i", 20f, 110f + i * 40, 380f, 36f, s.motion, 18f, "", c.label) { pick(c) } } + own, field)
    }

    private fun pick(c: com.glasstv.launcher.data.City?) { s.host.main { it.settings.setWeatherCity(c); it.refreshWeather() }; close() }
    override fun changed() { wait = .4f }
    override fun entered() { wait = 0f; look(); spots.getOrNull(1)?.takeIf { it.id == "c0" }?.let(::land) }
    private fun look() { val q = text.trim(); if (q.length < 2 || q == asked) return; asked = q; s.helpers.execute { val r = kotlinx.coroutines.runBlocking { com.glasstv.launcher.data.Weather.searchCities(q) }; if (q == asked) { found = r; s.wake() } } }

    override fun step(dt: Float): Boolean { if (wait > 0f) { wait -= dt; if (wait <= 0f) look() }; if (shownFor !== found) { list(); spots.getOrNull(1)?.takeIf { it.id == "c0" && here === field && asked == text.trim() && !typingNow }?.let(::land) }; return super.step(dt) || wait > 0f }
    private val typingNow get() = false

    override fun paint(x: Float, y: Float, a: Float) {
        super.paint(x, y, a); val i = s.back.shown.onContainer; if (found.isEmpty()) s.type.say(if (asked.isEmpty()) "Type a town, in English or its own language." else "No city by that name.", mid, 13f, x + 40, y + 134, i, a * .75f)
        for (it in spots) when { it.id == "auto" -> labeled(it, x, y, a); it.id != "field" -> { val k = s.button(x + it.x, y + it.y, it.w, it.h, it.r, it.f.v, false, a, fill = 0f); s.type.say(s.type.short(it.name, bold, 13f, it.w - 40), bold, 13f, x + it.x + 20, y + it.y + 22.6f, k, a) } }
    }

    companion object { fun open(s: Stage) { s.over = CitySheet(s) } }
}

/** Four digits, for getting into Settings. */
class PinSheet(s: Stage, private val title: String, private val done: (String) -> String?) : Sheet(s, floatArrayOf(440f, 500f, 80f, 40f, 20f), floatArrayOf(Painter.WIDE / 2 - 130, 60f, 260f, 392f)) {
    private var pin = ""
    private var said = title

    init { val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "back"); lay(keys.mapIndexedNotNull { i, k -> if (k.isEmpty()) null else Spot("k$k", 24f + (i % 3) * 74, 116f + (i / 3) * 66, 64f, 56f, s.motion, 28f, if (k == "back") "erase" else "", k) { key(k) } }, null); here = spots.first().also { it.f.to = 1f } }

    fun key(k: String) { if (k == "back") { if (pin.isEmpty()) close() else pin = pin.dropLast(1); return }; if (pin.length >= 4) return; pin += k; if (pin.length == 4) { val next = done(pin); pin = ""; if (next == null) close() else said = next }; s.wake() }

    override fun paint(x: Float, y: Float, a: Float) {
        val i = s.back.shown.onContainer; s.type.say(said, bold, 15f, x + 130, y + 44, i, a, Type.Align.CENTER); for (n in 0..3) s.g.piece(x + 130 - 47 + n * 26, y + 70, 16f, 16f, 8f, i, if (n < pin.length) 1f else .2f, a)
        for (it in spots) { val k = s.button(x + it.x, y + it.y, it.w, it.h, it.r, it.f.v, false, a); if (it.mark.isNotEmpty()) s.type.mark(it.mark, 22f, x + it.x + it.w / 2, y + it.y + it.h / 2, k, a) else s.type.say(it.name, Face.BOLD, 21f, x + it.x + it.w / 2, y + it.y + it.h / 2 + 7.4f, k, a, Type.Align.CENTER) }
    }
}

/** The pictures on this TV, to choose one of. */
class Gallery private constructor(private val s: Stage, private val title: String, private val before: Page?, private val none: String, private val list: () -> List<LocalPicture>, private val chosen: (String) -> Unit) : Page {
    @Volatile private var all: List<LocalPicture>? = null
    private var spots: List<Spot> = emptyList()
    private var built: Any? = null
    private var here: Spot? = null
    private val sy = s.motion.spring(0f, 200f, 1f)
    private var waited = false
    override val sky get() = true

    init { look() }
    private fun look() { s.helpers.execute { all = if (LocalPictures.hasPermission(s.context)) list() else null; s.wake() }; if (!LocalPictures.hasPermission(s.context) && !waited) { waited = true; s.host.main { Leaving.askPictures?.invoke() } } }
    /** Asked again, once Android's been answered. */
    fun again() = look()

    override fun step(dt: Float): Boolean { if (built !== all) { built = all; spots = all.orEmpty().mapIndexed { i, p -> Spot(p.uri, X + (i % 5) * 174f, 100f + (i / 5) * 124f, 156f, 88f, s.motion, 14f, "", p.name) }; here = spots.firstOrNull()?.also { it.f.to = 1f } }; return false }

    override fun draw(into: Frame?) {
        val b = s.back; b.ready(400f, false, true); s.g.into(into); b.draw(400f, true); val c = b.shown; if (!b.shows) s.g.veil(c.ground, .4f); val y0 = sy.v; s.type.say(title, Face.TITLE, 30f, 58f, 62 - y0, c.ink, clamp(1 - y0 / 50), space = -.017f)
        if (spots.isEmpty()) { val l = if (!LocalPictures.hasPermission(s.context)) "GlassTV needs permission to see this TV’s pictures first." else if (all == null) "" else none; s.type.wrap(l, Face.MID, 15f, 620f, 4).forEachIndexed { i, t -> s.type.say(t, Face.MID, 15f, 60f, 112f + i * 24, c.quiet) }; return }
        val at = here; for (pass in 0..1) for (it in spots) { if ((it === at) != (pass == 1)) continue; val y = it.y - y0; if (y > Painter.TALL + 20 || y + it.h < -20) continue; val f = it.f.v; val k = 1 + .10f * f; val w = it.w * k; val h = it.h * k; val x = it.x + it.w / 2 - w / 2; val t = y + it.h / 2 - h / 2; val shot = s.pictures.at(it.id, 340)
            if (f > .01f) s.g.glow(x, t, w, h, 14 * k, shot.hues?.let { q -> Tones.glow(q, b.dark, true) } ?: c.lit, .19f * clamp(f), 24f); if (shot.k < 1f) s.g.piece(x, t, w, h, 14 * k, c.container, .6f); shot.tex?.let { q -> s.g.tile(q, x, t, w, h, 14 * k, shot.k) } }
    }

    override fun press(p: Press) {
        val h = here; if (p == Press.BACK || p == Press.HOME) { s.dissolve(); s.page = if (p == Press.HOME) null else before; return }; if (h == null) { if (p == Press.OK) { waited = false; look() }; return }
        if (p == Press.OK) { val uri = h.id; s.dissolve(); s.page = before; chosen(uri); return }
        if (p.arrow) nearest(spots, h, p)?.let { h.f.to = 0f; here = it; it.f.to = 1f; sy.to = clamp(it.y - 210, 0f, max(0f, spots.last().y + 150 - Painter.TALL)); s.landed(it.name, it.x + it.w / 2, it.w, it.h) }
    }

    companion object {
        private const val X = 58f
        fun open(s: Stage, title: String, chosen: (String) -> Unit) = show(s, Gallery(s, title, s.page, "There are no pictures on this TV yet. Send one over from your phone, or plug in a USB stick, and it’ll be here.", { LocalPictures.list(s.context) }, chosen))
        fun backups(s: Stage, chosen: (String) -> Unit) = show(s, Gallery(s, "Restore a Backup", s.page, "There are no backups on this TV. If yours is somewhere else, send it over as a file.", { com.glasstv.launcher.data.Backup.list(s.context) }, chosen))
        private fun show(s: Stage, g: Gallery) { s.dissolve(); s.page = g }
    }
}
