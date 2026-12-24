package com.glasstv.launcher.stage

import com.glasstv.launcher.data.CrashLog
import com.glasstv.launcher.gl.Painter
import com.glasstv.launcher.look.Face

/** "GlassTV stopped last time": what went wrong, so a photo of it can be sent on, and what usually helps when it keeps happening. */
class CrashSheet(s: Stage, private val report: CrashLog.Report) : Sheet(s, floatArrayOf(440f, 500f, 80f, 40f, 20f), floatArrayOf(Painter.WIDE / 2 - 330, 60f, 660f, 0f)) {

    private val lines = report.summary.lines().flatMap { s.type.wrap(it.trim(), mid, 11.5f, 600f, 2) }.take(12)

    init {
        val high = 126f + lines.size * 17 + 70; box = floatArrayOf(box[0], (Painter.TALL - high) / 2, box[2], high); val y = high - 58
        val ok = Spot("ok", 24f, y, 120f, 40f, s.motion, 20f, "check", "OK") { seen { } }
        lay(listOfNotNull(ok, if (report.inALoop) Spot("clear", 152f, y, 320f, 40f, s.motion, 20f, "bin", "Clear What I’ve Watched and Played") { seen { it.clearWatched() } } else null), ok)
    }

    private fun seen(then: (com.glasstv.launcher.data.LauncherStore) -> Unit) { s.host.main { CrashLog.dismiss(s.context); then(it) }; close() }
    override fun press(p: Press) { if (p == Press.BACK) seen { } else super.press(p) }

    override fun paint(x: Float, y: Float, a: Float) {
        val t = s.type; val i = s.back.shown.onContainer; t.say(if (report.inALoop) "GlassTV Keeps Stopping" else "GlassTV Stopped Last Time", Face.TITLE, 24f, x + 28, y + 50, i, a, space = -.01f)
        t.say("At ${report.time}. A photo of this is all that’s needed to fix it.", mid, 13f, x + 28, y + 76, i, a * .8f)
        lines.forEachIndexed { n, l -> t.say(l, mid, 11.5f, x + 28, y + 106 + n * 17, i, a * .92f) }; for (it in spots) labeled(it, x, y, a)
    }
}
