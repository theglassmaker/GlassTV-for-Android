package com.glasstv.launcher.stage

import com.glasstv.launcher.data.Updates
import com.glasstv.launcher.gl.Painter
import com.glasstv.launcher.look.Face
import com.glasstv.launcher.look.Tone
import kotlin.math.roundToInt

/** A newer GlassTV: what's new in it, and a button that gets it. */
class UpdateSheet(s: Stage) : Sheet(s, floatArrayOf(440f, 500f, 80f, 40f, 20f), floatArrayOf(Painter.WIDE / 2 - 270, 60f, 540f, 0f)) {

    private var lines: List<String> = emptyList()
    private var shown: Any? = null
    private var over = false

    init { build() }

    private fun build() {
        val now = Updates.state; shown = now; val r = Updates.newer
        val more = when (now) { is Updates.State.Asking -> "Android asks once whether GlassTV may install its own updates. Allow it, and come back."; is Updates.State.Failed -> now.why; else -> null }
        lines = (listOfNotNull(more) + if (more == null) r?.notes.orEmpty().lines().filter { it.isNotBlank() } else emptyList()).flatMap { l -> if (l.startsWith(Updates.HEAD)) listOf(l) else s.type.wrap(l, mid, 13.5f, 484f, 3) }.let { if (it.size > MOST) it.take(MOST - 1) + "…" else it }
        val high = 104f + lines.size * 21 + 74; box = floatArrayOf(box[0], (Painter.TALL - high) / 2, box[2], high); val y = high - 60; val go = Spot("go", 28f, y, 300f, 42f, s.motion, 21f, "update", word(now)) { act() }
        val busy = now is Updates.State.Loading || now is Updates.State.Installing; val later = Spot("later", 340f, y, 172f, 42f, s.motion, 21f, "", if (busy) "Hide" else "Not Now") { close() }
        // While it's at it there's nothing to press but the other one.
        val had = spots.isNotEmpty(); val at = if (busy) later else if (over) go else here?.takeIf { it.id == "later" }?.let { later } ?: go; over = busy; here = null; lay(listOf(go, later), at); if (had) here?.f?.jump(1f)
    }

    private fun word(now: Updates.State) = when (now) { is Updates.State.Asking -> "Open the Setting"; is Updates.State.Failed -> if (now.release == null) "Look Again" else "Try Again"; is Updates.State.Loading -> ""; is Updates.State.Installing -> "Installing"; else -> "Update" }
    private fun act() = s.host.main { val c = it.context; when (val now = Updates.state) { is Updates.State.Asking -> Updates.allow(c); is Updates.State.Failed -> if (now.release == null) Updates.look(c, true) else Updates.install(c); else -> Updates.install(c) } }

    override fun step(dt: Float): Boolean { if (shown !== Updates.state) build(); if (Updates.newer == null && Updates.state !is Updates.State.Failed && Updates.state !is Updates.State.Looking) close(); return super.step(dt) }

    override fun paint(x: Float, y: Float, a: Float) {
        val t = s.type; val i = s.back.shown.onContainer; val r = Updates.newer; t.say(if (r == null) "Updates" else "GlassTV ${r.version}", Face.TITLE, 27f, x + 28, y + 52, i, a, space = -.012f); if (r != null) t.say("You have ${Updates.current(s.context)}", mid, 13f, x + 29, y + 75, i, a * .78f)
        lines.forEachIndexed { n, l -> val head = l.startsWith(Updates.HEAD); t.say(if (head) l.drop(1) else l, if (head) bold else mid, 13.5f, x + 28, y + 108 + n * 21, i, a * .94f) }; val now = Updates.state
        for (it in spots) if (it.id == "go" && now is Updates.State.Loading) {
            // How far along it is, in the button itself.
            val ink = s.button(x + it.x, y + it.y, it.w, it.h, it.r, 0f, false, a); val c = s.back.shown; val w = it.h + (it.w - it.h) * now.done; s.g.piece(x + it.x, y + it.y, w, it.h, it.r, c.primary, 1f, a); val said = "${(now.done * 100).roundToInt()}%"; val sw = t.measure(said, bold, 13f)
            t.say(said, bold, 13f, x + it.x + it.w / 2 - sw / 2, y + it.y + it.h / 2 + 4.6f, if (w > it.w / 2) Tone.mix(ink, c.onPrimary, 1f) else ink, a)
        } else labeled(it, x, y, a)
    }

    private companion object { const val MOST = 14 }
}
