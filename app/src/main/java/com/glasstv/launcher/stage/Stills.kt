package com.glasstv.launcher.stage

import com.glasstv.launcher.data.Look
import com.glasstv.launcher.gl.Frame
import com.glasstv.launcher.gl.Painter
import com.glasstv.launcher.gl.Tex
import com.glasstv.launcher.look.Face
import com.glasstv.launcher.look.Hues
import com.glasstv.launcher.look.Skin
import com.glasstv.launcher.look.Tones
import com.glasstv.launcher.look.Type
import com.glasstv.launcher.sky.Air
import com.glasstv.launcher.sky.LiveSky

/** Little pictures of the real thing, for Settings: made one at a time, so nothing waits for them. */
class Stills(private val s: Stage) {
    private val made = HashMap<String, Frame>()
    private val todo = LinkedHashMap<String, (Frame) -> Boolean>()
    private val skies = HashMap<String, LiveSky>()

    private fun still(key: String, make: (Frame) -> Boolean): Tex? { made[key]?.let { return it.tex }; todo.getOrPut(key) { s.wake(); make }; return null }

    /**
     * The home screen in another look, close up on what's different about it: its
     * letters, its dock, and how much of a show is seen through that. All of the
     * screen would look much the same this small.
     */
    fun look(l: Look): Tex? = still("look $l ${s.set.finish} ${s.back.dark} ${s.set.behind} ${s.set.previews}") { f ->
        // Not before the pictures on it are there. Drawing it is what asks for them, so the first try may be for nothing.
        if (s.pictures.busy) return@still false
        val dock = s.home.lines.firstOrNull { it.dock }?.nodes.orEmpty().map { it.item }; val show = dock.firstOrNull { it.behind != null }.takeIf { s.back.shows && s.set.previews }
        val pic = show?.behind?.let { s.pictures.at(it, 1280) }; if (pic != null && pic.tex == null && pic.failed == 0L) return@still false
        val first = show ?: dock.firstOrNull(); val name = first?.name ?: "GlassTV"; val x = if (show != null) 330f else 500f
        val big = s.whole(); s.pictures.settle(); s.back.asIf(l, pic?.hues ?: first?.hues ?: Hues.OWN, show?.behind) { s.home.close(big, s.type.cut(name, Face.TITLE, 42f, CLOSE - 40), x, 96f) }
        if (s.pictures.busy) return@still false
        val k = Painter.WIDE / CLOSE; s.g.into(f); s.g.back(big.tex, -x * k, -96f * k, Painter.WIDE * k, Painter.TALL * k); true
    }

    /** One kind of weather, as it is in this look. */
    fun sky(a: Air): Tex? {
        val real = s.set.realSky; val dusk = s.back.dark && !a.dark; val key = "sky $a $real $dusk"
        return still(key) { f ->
            val k = skies.getOrPut(key) { LiveSky(a, real, dusk).also { it.load(s.context, 330, s.helpers) { s.wake() } } }; while (k.develop(s.g)) Unit
            if (k.ready) { if (a == Air.STORM) k.flash(); k.step(.01f); k.paint(s.g, f); k.forget(s.g); skies.remove(key); true } else false
        }
    }

    /** A show from the dock, and the page in its colors. */
    fun colors(): Tex? = still("colors ${s.back.skin} ${s.back.dark}") { f ->
        val i = s.home.lines.firstOrNull { it.dock }?.nodes?.map { it.item }?.firstOrNull { it.behind != null }; val shot = i?.behind?.let { s.pictures.at(it, 1280) }
        if (shot != null && shot.tex == null && shot.failed == 0L) return@still false
        val h = shot?.hues ?: i?.hues ?: Hues.OWN; val c = Tones.of(s.back.skin, h, s.back.dark); s.g.into(f); s.g.ground(c.wash, c.ground, c.spot, if (s.back.skin == Skin.SEA) 0f else .85f, 0f); shot?.tex?.let { s.g.melt(it, 252f, 0f, 708f, 398f, 1f) }; true
    }

    /** The time, and nothing else: what it was when it was first asked for. */
    private val now by lazy { s.home.clockOf(java.util.Date()).ifEmpty { "10:10" } }
    fun clock(): Tex? = still("clock") { f -> s.g.into(f); s.g.veil(0xFF000000.toInt(), 1f); s.type.say(now, Face.TITLE, 210f, Painter.WIDE / 2, 345f, -1, .94f, Type.Align.CENTER, -.03f); true }

    /** Makes the next one. True while there are more. */
    fun develop(): Boolean {
        val next = todo.entries.firstOrNull() ?: return false; todo.remove(next.key); val f = s.g.frame(WIDE, TALL)
        if (next.value(f)) { s.g.smaller(f); made[next.key] = f } else { s.g.forget(f); todo[next.key] = next.value }
        return true
    }

    fun forget() { made.values.forEach(s.g::forget); made.clear(); skies.values.forEach { it.forget(s.g) }; skies.clear(); todo.clear() }

    private companion object {
        /** How much of the screen's width a look is shown with. */
        const val CLOSE = 340f
        const val WIDE = 480; const val TALL = 270; init { check(WIDE * 9 == TALL * 16 && Painter.WIDE > 0) }
    }
}
