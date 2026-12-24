package com.glasstv.launcher.stage

import com.glasstv.launcher.HomeKeyService
import com.glasstv.launcher.Remote
import com.glasstv.launcher.gl.Painter
import com.glasstv.launcher.look.Face
import com.glasstv.launcher.look.Type

/** Waits for a button on the remote, which opens Control Center from then on. */
class ButtonSheet(s: Stage) : Sheet(s, floatArrayOf(440f, 420f, 80f, 40f, 20f), floatArrayOf(Painter.WIDE / 2 - 180, 134f, 360f, 250f)) {

    @Volatile private var got = 0
    private val has = s.set.controlKey

    init {
        val cancel = Spot("cancel", if (has == 0) 24f else 184f, 188f, if (has == 0) 312f else 152f, 42f, s.motion, 21f, "", "Cancel") { close() }
        val none = Spot("none", 24f, 188f, 152f, 42f, s.motion, 21f, "", "Only Home") { s.host.main { it.settings.controlKey = 0 }; close() }
        lay(if (has == 0) listOf(cancel) else listOf(none, cancel), cancel)
        s.host.main { HomeKeyService.learn = { code -> got = code; s.wake() } }
    }

    override fun step(dt: Float): Boolean {
        val code = got; if (code != 0) { got = 0; s.host.main { it.settings.controlKey = code }; s.say("${Remote.name(code)} opens Control Center now", "check"); close() }
        return super.step(dt)
    }

    override fun close(after: () -> Unit) { s.host.main { HomeKeyService.learn = null }; super.close(after) }

    override fun paint(x: Float, y: Float, a: Float) {
        val t = s.type; val i = s.back.shown.onContainer; val cx = x + 180; val center = Type.Align.CENTER
        t.mark("remote", 40f, cx, y + 46, i, a); t.say("Press a Button on Your Remote", Face.BOLD, 18f, cx, y + 96, i, a, center)
        t.say("The star, for example. It opens Control Center", Face.MID, 13f, cx, y + 122, i, a * .8f, center); t.say("in any app from then on, and not what it did before.", Face.MID, 13f, cx, y + 141, i, a * .8f, center)
        if (has != 0) t.say("Now it’s ${Remote.name(has)}.", Face.MID, 13f, cx, y + 166, i, a * .8f, center)
        for (it in spots) labeled(it, x, y, a)
    }
}
