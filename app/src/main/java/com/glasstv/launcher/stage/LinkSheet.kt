package com.glasstv.launcher.stage

import android.graphics.Bitmap
import com.glasstv.launcher.gl.Painter
import com.glasstv.launcher.gl.Tex
import com.glasstv.launcher.look.Face
import com.glasstv.launcher.look.Type

/** Somewhere on the web, as a code to point a phone at: a TV has no browser. */
class LinkSheet(s: Stage, private val link: Link) : Sheet(s, floatArrayOf(440f, 420f, 80f, 40f, 20f), floatArrayOf(Painter.WIDE / 2 - 150, 74f, 300f, 392f)) {

    /** A page, and its code: a line of it to each number, a square to each bit. */
    enum class Link(val title: String, val address: String, private val rows: String) {
        X("The Glass Maker on X", "x.com/thegIassmaker", "1fc6777f,10493f41,175a3e5d,174db45d,1751645d,10506741,1fd5557f,92b00,95bb4b4,3a3cc77,1d68b59d,b1a6dab,6f70b2d,17ad0d55,d67a411,1f1d3069,dcbb1a2,179f8c79,3e76d19,2037e28,1d664df9,1bf515,1fcffb51,104a6f1b,1754c7f1,1749182e,1746578b,105ccdeb,1fc17992"),
        COFFEE("Buy Me a Coffee", "buymeacoffee.com/theglassmaker", "1fdf1f7f,105a1441,174bf45d,1758c85d,174a325d,10450641,1fd5557f,174e00,16eb984b,8321ef1,15e65486,152c87f1,13f4080c,1107fe47,8d34767,42b8502,18fd159a,901a92e,14fc34b4,68b2ac4,a5c8ffc,17d51f,1fd19f5a,105a1518,174469f4,175e7899,17529c25,104ff14a,1fdf67e2");

        internal fun picture(): Bitmap {
            val lines = rows.split(",").map { it.toInt(16) }; val n = lines.size; val b = Bitmap.createBitmap(n * EACH, n * EACH, Bitmap.Config.ARGB_8888)
            val px = IntArray(b.width * b.height) { i -> val x = i % b.width / EACH; val y = i / b.width / EACH; if (lines[y] shr (n - 1 - x) and 1 == 1) INK else -1 }
            b.setPixels(px, 0, b.width, 0, 0, b.width, b.height); return b
        }
        private companion object { const val EACH = 12; const val INK = 0xFF14141A.toInt() }
    }

    private var code: Tex? = null
    init { lay(listOf(Spot("done", 24f, 330f, 252f, 42f, s.motion, 21f, "check", "Done") { close() }), null); here = spots[0].also { it.f.to = 1f } }

    override fun close(after: () -> Unit) = super.close { code?.let(s.g::forget); code = null; after() }

    override fun paint(x: Float, y: Float, a: Float) {
        val t = s.type; val i = s.back.shown.onContainer; val c = code ?: s.g.upload(link.picture(), mips = true).also { code = it }; val cx = x + 150; val center = Type.Align.CENTER
        t.say(link.title, Face.BOLD, 17f, cx, y + 40, i, a, center); s.g.piece(cx - 101, y + 58, 202f, 202f, 26f, -1, 1f, a); s.g.pic(c, cx - 83, y + 76, 166f, 166f, a)
        t.say("Point your phone’s camera at it", Face.MID, 13f, cx, y + 286, i, a * .8f, center); t.say(link.address, Face.BOLD, 12.5f, cx, y + 306, i, a, center); for (it in spots) labeled(it, x, y, a)
    }
}
