package com.glasstv.launcher.stage

import com.glasstv.launcher.Leaving
import com.glasstv.launcher.data.Appearance
import com.glasstv.launcher.data.LauncherStore
import com.glasstv.launcher.data.Look
import com.glasstv.launcher.data.Settings
import com.glasstv.launcher.gl.Frame
import com.glasstv.launcher.gl.Tex
import com.glasstv.launcher.look.Face
import com.glasstv.launcher.look.Type

/** The first time GlassTV opens: a few things to choose and to allow, one at a time, all of which can be left for later. */
class Welcome(private val s: Stage) : Page {

    private class Choice(id: String, x: Float, y: Float, w: Float, h: Float, m: Motion, name: String, mark: String = "", on: () -> Boolean = NEVER, val main: Boolean = false, val pic: (() -> Tex?)? = null, act: () -> Unit) : Spot(id, x, y, w, h, m, h / 2, mark, name, on, act)

    private var step = 0
    private var title = ""
    private var body: List<String> = emptyList()
    private var state: () -> Pair<String, Boolean>? = { null }
    private var spots: List<Choice> = emptyList()
    private var here: Choice? = null
    private val stills = Stills(s)
    private var built = ""
    override val sky get() = true

    init { build() }

    private fun known() = "$step ${s.store.homeReady} ${s.store.mediaAccess} ${s.store.tvAccess} ${s.set.look} ${s.set.appearance} ${s.set.behind}"

    private fun build() {
        built = known(); val m = s.motion; val out = ArrayList<Choice>(); state = { null }
        fun say(t: String, b: String) { title = t; body = s.type.wrap(b, Face.MID, 17f, if (step == 0) 520f else 640f, 5) }
        var x = LEFT; val y = 398f
        fun button(id: String, name: String, main: Boolean = false, act: () -> Unit) { val w = s.type.measure(name, Face.BOLD, 15f) + 52; out += Choice(id, x, y, w, 48f, m, name, main = main, act = act); x += w + 12 }
        fun next() = go(step + 1)
        fun set(change: (LauncherStore) -> Unit): () -> Unit = { s.host.main(change) }
        fun ask(allowed: Boolean, name: String, act: () -> Unit) { if (allowed) button("next", "Continue", true) { next() } else { button("ask", name, true, act); button("later", "Later") { next() } } }
        when (step) {
            0 -> { say("Welcome to GlassTV", "A home screen that takes its colors from what you watch. There are a few things to choose, and it takes about a minute."); button("start", "Start", true) { next() }; button("restore", "Restore a Backup") { Gallery.backups(s) { uri -> s.host.main { t -> Leaving.restore(t, uri) { ok -> if (ok) finish() else s.say("That file can’t be read", "info") } } } }; button("skip", "Skip") { finish() } }
            1 -> {
                say("Pick a Look", ""); Look.entries.forEachIndexed { i, l -> out += Choice("l:$l", LEFT + i * 262f, 172f, 244f, 137f, m, l.label, on = { s.set.look == l }, pic = { stills.look(l) }, act = set { it.settings.look = l }) }
                button("next", "Continue", true) { next() }; x += 18; for (a in Appearance.entries) { out += Choice("a:$a", x, y, 104f, 48f, m, a.label, a.name.lowercase(), { s.set.appearance == a }, act = set { it.settings.appearance = a }); x += 112 }
            }
            2 -> {
                say("Pick a Background", ""); val pics = listOf(Triple(Settings.SHOWS, "Show Colors") { stills.colors() }, Triple(Settings.LIVE, "Live Weather") { stills.sky(Outside.air(s.scene.forecast)) }, Triple(Settings.WALL + "glass_petals", "A Picture") { com.glasstv.launcher.data.Wallpapers.uriFor(s.context, com.glasstv.launcher.data.Wallpapers.byId("glass_petals"), s.back.dark)?.let { s.pictures.at(it, 500).tex } })
                pics.forEachIndexed { i, (id, name, pic) -> out += Choice("b:$id", LEFT + i * 262f, 172f, 244f, 137f, m, name, on = { s.set.behind == id }, pic = pic, act = set { it.settings.behind = id }) }; button("next", "Continue", true) { next() }
            }
            3 -> { say("The Home Button", "Google TV has no setting for choosing a home screen, so GlassTV listens for the Home button instead: a press goes home, and a hold opens Control Center in any app. In Accessibility, turn on “GlassTV Home Button”, and come back." + if (Leaving.blocked(s.context)) " Android is blocking that switch because GlassTV came from a file. The README has the command that unblocks it." else ""); state = { if (s.store.homeReady) "Home opens GlassTV" to true else "Not on yet" to false }; ask(s.store.homeReady, "Open Accessibility") { s.host.main { Leaving.accessibility(s.context) } } }
            4 -> { say("What’s Playing", "With notification access, Control Center can play and pause anything, and what you watch is there under Continue Watching. It stays on this TV, and notifications themselves are never read."); state = { if (s.store.mediaAccess) "Allowed" to true else "Not yet" to false }; ask(s.store.mediaAccess, "Allow It") { s.host.main { Leaving.media(s.context) } } }
            5 -> { say("Your Shows", "Some apps share what’s on in them with the TV’s home screen. Android asks once whether GlassTV may see it."); state = { if (s.store.tvAccess) "Allowed" to true else "Not yet" to false }; ask(s.store.tvAccess, "Allow It") { s.host.main { Leaving.askShows?.invoke() } } }
            else -> { say("That’s It", "Hold OK on anything to see what you can do with it. The switches in the corner open Control Center, and so does holding Home. Everything else is in Settings."); button("done", "Go Home", true) { finish() } }
        }
        val was = here?.id; spots = out; here = out.firstOrNull { it.id == was } ?: out.firstOrNull { it.main }; here?.f?.jump(1f); s.wake()
    }

    private fun go(n: Int) { if (n < step) s.hear(Sound.BACK); s.dissolve(); here = null; step = n; build() }
    private fun finish() { stills.forget(); s.host.main { it.settings.onboarded = true }; s.dissolve(); s.page = null }

    override fun step(dt: Float): Boolean { if (built != known()) build(); return stills.develop() }

    override fun draw(into: Frame?) {
        val b = s.back; b.ready(400f, false, true); s.g.into(into); b.draw(400f, true); val c = b.shown; val t = s.type; if (!b.shows) s.g.veil(c.ground, if (b.air != null) .12f else .42f)
        if (step == 0) s.pictures.icon(432)?.let { s.g.tile(it, 660f, 162f, 208f, 208f, 52f) }
        t.say(title, Face.TITLE, 44f, LEFT - 2, 128f, c.ink, space = -.021f); body.forEachIndexed { i, l -> t.say(l, Face.MID, 17f, LEFT, 172f + i * 27, c.quiet) }
        state()?.let { (text, ok) -> val y = 186f + body.size * 27; t.mark(if (ok) "check" else "info", 20f, LEFT + 10, y, if (ok) c.primary else c.quiet); t.say(text, Face.BOLD, 15f, LEFT + 28, y + 5.4f, if (ok) c.primary else c.quiet) }
        val at = here; for (pass in 0..1) for (it in spots) {
            if ((it === at) != (pass == 1)) continue; val f = it.f.v; val pic = it.pic
            if (pic != null) {
                val k = 1 + .07f * f; val w = it.w * k; val h = it.h * k; val x = it.x + it.w / 2 - w / 2; val y = it.y + it.h / 2 - h / 2; if (f > .01f) s.g.glow(x, y, w, h, 20 * k, c.lit, .15f * clamp(f), 22f); s.g.piece(x, y, w, h, 20 * k, c.container, .7f); pic()?.let { p -> s.g.tile(p, x, y, w, h, 20 * k, small = true) }
                if (it.on()) { s.g.piece(x + w - 35, y + 9, 26f, 26f, 13f, c.primary, 1f, lift = .1f, night = b.dark); t.mark("check", 18f, x + w - 22, y + 22, c.onPrimary) }; t.say(it.name, Face.BOLD, 15f, it.x + it.w / 2, it.y + it.h + 26 + 4 * f, c.ink, align = Type.Align.CENTER)
            } else { val i = s.button(it.x, it.y, it.w, it.h, it.r, f, it.main || it.on(), 1f, c.ink); val m = if (it.mark.isEmpty()) 0f else 26f; val w = m + t.measure(it.name, Face.BOLD, 15f); val l = it.x + it.w / 2 - w / 2; if (m > 0) t.mark(it.mark, 19f, l + 9, it.y + it.h / 2, i); t.say(it.name, Face.BOLD, 15f, l + m, it.y + it.h / 2 + 5.4f, i) }
        }
        for (i in 0..6) s.g.piece(LEFT + i * 14, 486f, 7f, 7f, 3.5f, c.ink, if (i == step.coerceAtMost(6)) .9f else .25f)
    }

    override fun press(p: Press) {
        val h = here ?: return
        when { p == Press.OK -> { val at = step; h.act(); s.hear(if (s.page !== this) Sound.LAUNCH else if (step != at) Sound.OPEN else if (h.switches) Sound.ON else Sound.TAP) }; p == Press.BACK -> if (step > 0) go(step - 1) else if (s.set.onboarded) finish(); p.arrow -> nearest(spots, h, p)?.let { h.f.to = 0f; here = it; it.f.to = 1f; s.landed(it.name, it.x + it.w / 2, it.w, it.h) } }
    }

    private companion object { const val LEFT = 92f }
}
