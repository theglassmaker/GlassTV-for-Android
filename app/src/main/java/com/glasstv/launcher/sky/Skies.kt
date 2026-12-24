package com.glasstv.launcher.sky

import android.graphics.Path
import com.glasstv.launcher.look.Hues
import kotlin.math.cos
import kotlin.math.roundToInt

/** What it can be like outside. */
enum class Air(
    val label: String,
    /** Its glyph, where the weather is written. */
    val mark: String,
    /** Dark whatever the look is: rain, storms and nights. */
    val dark: Boolean,
    /** What the page takes from it. */
    val hues: Hues,
    internal val top: String, internal val middle: String, internal val foot: String
) {
    CLEAR("Clear", "clear", false, Hues(0xFF2F86DC.toInt(), 0xFF6FB4EA.toInt()), "#a9d5ff", "#e3f2ff", "#fbfdff"),
    SUNRISE("Sunrise", "partly", false, Hues(0xFFCB5F8E.toInt(), 0xFF8B8FDC.toInt()), "#a9c0ff", "#e9d8f7", "#ffe3cf"),
    SUNSET("Sunset", "clear", false, Hues(0xFFE36F45.toInt(), 0xFFC4626A.toInt()), "#ffc39a", "#ffdcc8", "#fff1ea"),
    CLOUDY("Cloudy", "cloudy", false, Hues(0xFF5F80A8.toInt(), 0xFF8FA3BD.toInt()), "#cdd8e6", "#e3e9f1", "#f5f7fa"),
    RAIN("Rain", "rain", true, Hues(0xFF4E93D9.toInt(), 0xFF24384F.toInt()), "#17202f", "#1f2b3e", "#26354a"),
    STORM("Storm", "storm", true, Hues(0xFF8A7BFF.toInt(), 0xFF322F63.toInt()), "#14162a", "#23264a", "#3a3a68"),
    SNOW("Snow", "snow", false, Hues(0xFF4F9BD6.toInt(), 0xFFA9C6E4.toInt()), "#c9dcf2", "#e4eefa", "#ffffff"),
    NIGHT("Night", "night", true, Hues(0xFF8C86F2.toInt(), 0xFF232048.toInt()), "#0a0c22", "#141536", "#232048"),
    /** Snow after dark: the night's sky, with it coming down. Only the live weather shows this one. */
    SNOWY_NIGHT("Snow", "snow", true, Hues(0xFF8C86F2.toInt(), 0xFF232048.toInt()), "#0a0c22", "#141536", "#232048");

    internal val falls: Fall? get() = when (this) { RAIN -> Fall.RAIN; STORM -> Fall.STORM; SNOW, SNOWY_NIGHT -> Fall.SNOW; NIGHT -> Fall.STARS; else -> null }

    companion object { val PICKED = entries.filter { it != SNOWY_NIGHT } }
}

internal enum class Fall(val lean: Float, val leanReal: Float) { RAIN(.26f, .24f), STORM(.42f, .34f), SNOW(0f, 0f), STARS(0f, 0f) }

/** One piece of a sky: a picture, where it is, and how it moves. Nothing here is drawn twice; a cloud is only slid along. */
internal class Piece(
    /** Its picture: one of the app's own, or drawn by [draw], which pieces that look the same share. */
    val key: String, val x: Float, val y: Float, val w: Float, val h: Float,
    val alpha: Float = 1f, val flip: Boolean = false,
    /** How fast it goes by, how far it sways and floats, and how fast it turns. */
    val drift: Float = 0f, val sway: Float = 0f, val float: Float = 0f, val turn: Float = 0f, val lean: Float = 0f,
    /** Lit from inside by lightning, or one of the bolts. */
    val lit: Boolean = false, val bolt: Int = -1,
    val draw: (Pen.() -> Unit)? = null
) { val still get() = drift == 0f && sway == 0f && float == 0f && turn == 0f && !lit && bolt < 0 }

/*
 * The skies: GlassCast's own, laid out once for a screen 1664 by 891 with 40 to
 * spare at each side. Clouds drift, rain and snow fall, and everything that moves
 * is a picture that's only slid along, so a TV can keep it up all day.
 */
internal object Skies {
    const val WIDE = 1664f
    const val TALL = 891f
    const val SPARE = 40f

    private class Set { val pieces = ArrayList<Piece>()
        /** Clouds, all of one kind: where each is, and how big. */
        fun puffs(drift: Float, body: String, foot: String, vararg at: Float, gloss: String = "#ffffff66") {
            for (i in at.indices step 3) { val k = at[i + 2]; pieces += Piece("cloud$body$foot$gloss", at[i] - 80 * k, at[i + 1] - 70 * k, 160 * k, 116 * k, drift = drift, draw = { cloud(body, foot, gloss) }) }
        }
        fun art(key: String, x: Float, y: Float, w: Float, h: Float, drift: Float = 0f, sway: Float = 0f, float: Float = 0f, turn: Float = 0f, lean: Float = 0f, bolt: Int = -1, draw: Pen.() -> Unit) { pieces += Piece(key, x, y, w, h, 1f, false, drift, sway, float, turn, lean, false, bolt, draw) }
        /** A hill as it is on a phone, drawn out into a longer one. */
        fun hill(key: String, y: Float, h: Float, turned: Boolean, color: String, from: Float, line: Path.() -> Unit) = art(key, 0f, y, WIDE, h) {
            c.translate(0f, -y); if (turned) c.translate(WIDE, 0f); c.sized(WIDE / 491f * (if (turned) -1f else 1f), 1f)
            fill(color) { moveTo(-14f, 960f); lineTo(-14f, from); lineTo(0f, from); line(); lineTo(505f, 960f); close() }
        }
    }

    private fun Pen.cloud(body: String, foot: String, gloss: String) {
        c.translate(80f, 70f)
        val shape: Path.() -> Unit = { addRoundRect(-74f, -4f, 74f, 34f, 19f, 19f, Path.Direction.CW); addCircle(-34f, -8f, 28f, Path.Direction.CW); addCircle(4f, -26f, 38f, Path.Direction.CW); addCircle(42f, -6f, 26f, Path.Direction.CW) }
        fill(body, shape); clip(shape) { ell(foot, 14f, 40f, 96f, 22f); ell(gloss, -4f, -44f, 26f, 9f, -.3f) }
    }

    private fun Pen.bolt() {
        val s: Path.() -> Unit = { moveTo(12f, -52f); lineTo(-24f, 8f); lineTo(-3f, 8f); lineTo(-13f, 54f); lineTo(26f, -12f); lineTo(5f, -12f); lineTo(20f, -52f); close() }
        c.translate(60f, 80f); line("#ffd45c22", 34f, s); line("#ffd45c", 9f, s); fill("#ffd45c", s); line("#fff0b8", 4f) { moveTo(11f, -46f); lineTo(-14f, 0f) }
    }

    private fun Pen.balloon(one: String, two: String) {
        val skin: Path.() -> Unit = { moveTo(-10f, 44f); cubicTo(-16f, 28f, -42f, 14f, -42f, -14f); cubicTo(-42f, -40f, -23f, -58f, 0f, -58f); cubicTo(23f, -58f, 42f, -40f, 42f, -14f); cubicTo(42f, 14f, 16f, 28f, 10f, 44f); close() }
        c.translate(50f, 66f); line("#8a6f86", 1.8f) { moveTo(-8f, 43f); lineTo(-6f, 60f); moveTo(8f, 43f); lineTo(6f, 60f) }; box("#a9785f", -8f, 58f, 16f, 13f, 4f)
        fill(one, skin); clip(skin) { ell(two, 0f, -10f, 27f, 62f); ell(one, 0f, -10f, 12f, 60f); ell("#ffffff55", -20f, -34f, 8f, 15f, .5f) }
    }

    private fun Pen.tree() {
        c.translate(40f, 96f)
        for (i in 0..2) {
            val up = -92f + i * 22; fill("#9dbfd9") { moveTo(0f, up); lineTo(-17f - i * 7, -52f + i * 24); lineTo(17f + i * 7, -52f + i * 24); close() }
            fill("#f5faff") { moveTo(0f, up); lineTo(-10f, up + 22); lineTo(-3f, up + 18); lineTo(3f, up + 23); lineTo(10f, up + 20); close() }
        }
    }

    /** What's in a drawn sky, from the back forward. */
    fun drawn(air: Air): List<Piece> = Set().apply {
        when (air) {
            Air.CLEAR -> {
                art("sun", 1162f, -44f, 352f, 352f, turn = .05f) {
                    c.translate(176f, 176f); ell("#fff3c455", 0f, 0f, 176f, 176f); fill("#ffe08a") { round(108f, 200) { a -> 1 - .13f * (.5f - .5f * cos(12 * a)) } }
                    ell("#ffcb45", 0f, 0f, 68f, 68f); ell("#ffde80", -16f, -21f, 33f, 24f, -.6f)
                }
                puffs(3f, "#ffffffcc", "#e6f1fbcc", 742f, 214f, .62f, 1130f, 392f, .7f, 396f, 470f, .66f)
                puffs(6f, "#ffffff", "#e2effb", 960f, 166f, .96f, 262f, 352f, 1.12f, 1452f, 470f, 1.06f, 806f, 566f, 1f)
                puffs(10f, "#fffffe", "#dcebfa", 570f, 300f, .78f, 1236f, 646f, 1.34f, 150f, 676f, 1.4f, 690f, 806f, 1.62f, 1540f, 800f, 1.2f)
            }
            Air.SUNRISE -> {
                art("sun", 922f, 426f, 452f, 452f) {
                    c.translate(226f, 226f); ell("#fff3cf3d", 0f, 0f, 226f, 226f); ell("#fff0c25c", 0f, 0f, 160f, 160f); ell("#ffeab080", 0f, 0f, 107f, 107f); ell("#ffdf92", 0f, 0f, 64f, 64f); ell("#ffeab5", -13f, -20f, 33f, 22f, -.5f)
                }
                puffs(3f, "#f4efff", "#dcd9fb", 720f, 176f, .56f, 1380f, 118f, .5f); puffs(4f, "#fff3f2", "#f3d9ec", 420f, 330f, .62f, 1470f, 372f, .7f)
                hill("h0", 600f, 300f, false, "#c9c9f6", 668f) { cubicTo(110f, 612f, 210f, 660f, 300f, 676f); cubicTo(380f, 690f, 430f, 636f, 491f, 648f) }
                fun balloon(i: Int, x: Float, y: Float, k: Float, a: String, b: String) = art("balloon$i", x - 50 * k, y - 66 * k, 100 * k, 140 * k, drift = 2.2f - i * .5f, float = 7f + i * 2) { c.sized(k, k); balloon(a, b) }
                balloon(0, 1000f, 226f, .96f, "#ff9d90", "#fff1dc"); balloon(1, 1272f, 330f, .58f, "#8f9ff0", "#fdeef4"); balloon(2, 560f, 420f, .44f, "#f0b46f", "#fff4dd")
                puffs(6f, "#fff6f4", "#f6d9e8", 236f, 276f, .92f, 806f, 500f, .84f, 1546f, 520f, .9f)
                art("mist", -80f, 690f, 1840f, 66f, sway = 18f) { box("#f1eafcb8", 0f, 4f, 560f, 34f, 17f); box("#f1eafcb8", 720f, 30f, 760f, 34f, 17f); box("#f1eafcb8", 1380f, 0f, 460f, 34f, 17f) }
                hill("h1", 660f, 240f, true, "#adb4f0", 752f) { cubicTo(90f, 690f, 190f, 720f, 280f, 762f); cubicTo(360f, 796f, 420f, 716f, 491f, 726f) }
                art("mist2", 300f, 774f, 1400f, 44f, sway = -22f) { box("#f4eefdb0", 0f, 12f, 520f, 30f, 15f); box("#f4eefdb0", 760f, 0f, 640f, 30f, 15f) }
                hill("h2", 740f, 170f, false, "#929de2", 826f) { cubicTo(120f, 812f, 190f, 762f, 280f, 784f); cubicTo(370f, 808f, 430f, 826f, 491f, 804f) }
            }
            Air.SUNSET -> {
                art("sun", 770f, 50f, 760f, 760f) {
                    c.translate(130f, 50f); fill(glowOf(250f, 330f, 380f, 0f to "#fff0d0cc", .45f to "#ffe1bd77", 1f to "#ffd2b000")) { addRect(-130f, -50f, 630f, 710f, Path.Direction.CW) }
                    clip({ var y = 226f; for ((i, h) in floatArrayOf(124f, 16f, 14f, 12f, 10f, 8f).withIndex()) { addRect(130f, y, 370f, y + h, Path.Direction.CW); y += h + 5f + i * 1.8f } }) { ell("#ff9d6b", 250f, 330f, 100f, 100f); ell("#ffb98a", 221f, 299f, 52f, 40f, -.5f); ell("#ff8259", 271f, 404f, 84f, 41f) }
                }
                puffs(3f, "#ffdccaaa", "#ffc4aeaa", 706f, 236f, .56f, 1500f, 330f, .66f, gloss = "#ffffff33"); puffs(6f, "#ffe9dc", "#ffc7b4", 330f, 330f, 1f, 980f, 166f, .8f, 1430f, 150f, .94f, 640f, 474f, .74f)
                hill("h0", 560f, 340f, false, "#f7b8a4", 640f) { cubicTo(130f, 560f, 220f, 690f, 340f, 610f); quadTo(430f, 560f, 491f, 620f) }
                hill("h1", 620f, 280f, true, "#f0a69e", 706f) { cubicTo(90f, 660f, 190f, 742f, 300f, 676f); quadTo(400f, 624f, 491f, 684f) }
                hill("h2", 680f, 220f, false, "#e894a0", 770f) { cubicTo(120f, 710f, 260f, 800f, 360f, 730f); quadTo(440f, 690f, 491f, 740f) }
                hill("h3", 760f, 140f, true, "#d47d93", 828f) { cubicTo(140f, 778f, 250f, 852f, 380f, 792f); quadTo(450f, 766f, 491f, 796f) }
                val birds = floatArrayOf(1236f, 268f, 1.1f, 1278f, 242f, .78f, 1200f, 292f, .66f, 560f, 380f, .6f)
                for (i in 0..3) { val k = birds[i * 3 + 2]; art("bird", birds[i * 3] - 16 * k, birds[i * 3 + 1] - 14 * k, 32 * k, 20 * k, drift = -9f - i, float = 5f) { c.translate(16f, 14f); line("#a8566a", 2.6f) { moveTo(-13f, -5f); quadTo(-6f, -11f, 0f, 0f); quadTo(6f, -11f, 13f, -5f) } } }
            }
            Air.CLOUDY -> {
                puffs(3f, "#e9eef5", "#d7e0eb", 700f, 96f, 1.2f, 1080f, 66f, 1.5f, 1500f, 110f, 1.3f, 340f, 300f, 1.2f, 860f, 330f, 1.05f, 1320f, 360f, 1.25f, 120f, 540f, 1.2f, 640f, 560f, 1.1f, 1120f, 590f, 1.2f, 1560f, 600f, 1.1f)
                puffs(6f, "#f4f7fa", "#dde5ee", 900f, 172f, 1.36f, 170f, 368f, 1.3f, 1470f, 256f, 1.4f, 560f, 412f, 1.16f, 1060f, 470f, 1.3f, 380f, 690f, 1.4f, 1330f, 700f, 1.36f)
                puffs(10f, "#ffffff", "#dbe4ee", 1190f, 250f, 1.1f, 700f, 640f, 1.44f, 110f, 806f, 1.6f, 1000f, 830f, 1.5f, 1560f, 822f, 1.66f)
            }
            Air.RAIN -> {
                puffs(5f, "#33425a", "#2a384e", 60f, 64f, 1.7f, 396f, 44f, 1.9f, 760f, 66f, 1.6f, 1090f, 42f, 1.95f, 1420f, 62f, 1.7f, 1680f, 48f, 1.8f, gloss = "#ffffff12")
                puffs(10f, "#465873", "#384963", 236f, 96f, 1.35f, 930f, 98f, 1.6f, 1540f, 90f, 1.4f, gloss = "#ffffff12")
            }
            Air.STORM -> {
                puffs(6f, "#2e315c", "#272a50", 90f, 56f, 2f, 470f, 40f, 2.2f, 860f, 60f, 1.9f, 1220f, 38f, 2.2f, 1600f, 56f, 2f, gloss = "#ffffff10"); puffs(12f, "#454982", "#383c6e", 300f, 74f, 1.6f, 1080f, 84f, 1.8f, gloss = "#ffffff12")
                puffs(9f, "#383c6e", "#303460", 1500f, 520f, 1.2f, 250f, 560f, 1f, gloss = "#ffffff10"); puffs(15f, "#5d61a4", "#4b4f8c", 780f, 110f, 1.36f, 1400f, 128f, 1.24f, gloss = "#ffffff18"); puffs(10f, "#4b4f8c", "#3f4378", 560f, 736f, 1.34f, 1180f, 800f, 1.5f, 60f, 812f, 1.2f, gloss = "#ffffff12")
                val at = floatArrayOf(1206f, 262f, 1.5f, .1f, 716f, 300f, .9f, -.14f, 1420f, 610f, 1.1f, .16f)
                for (i in 0..2) { val k = at[i * 4 + 2]; art("bolt", at[i * 4] - 60 * k, at[i * 4 + 1] - 80 * k, 120 * k, 160 * k, lean = at[i * 4 + 3], bolt = i) { bolt() } }
            }
            Air.SNOW -> {
                hill("h0", 600f, 300f, false, "#dbe8f6", 690f) { cubicTo(140f, 610f, 300f, 740f, 491f, 640f) }
                val trees = floatArrayOf(150f, 684f, 1.2f, 206f, 690f, .84f, 96f, 694f, .8f, 640f, 712f, .7f, 690f, 714f, .94f, 1228f, 698f, 1f, 1290f, 694f, 1.36f, 1350f, 690f, .92f, 1530f, 678f, .8f)
                for (i in trees.indices step 3) { val k = trees[i + 2]; art("tree", trees[i] - 40 * k, trees[i + 1] - 96 * k, 80 * k, 100 * k) { tree() } }
                hill("h1", 680f, 220f, true, "#eef5fd", 762f) { cubicTo(130f, 800f, 300f, 690f, 491f, 736f) }; hill("h2", 740f, 170f, false, "#ffffff", 800f) { cubicTo(160f, 740f, 330f, 850f, 491f, 760f) }
            }
            Air.NIGHT, Air.SNOWY_NIGHT -> {
                art("stars", 0f, 0f, WIDE, TALL) {
                    for (layer in 0..1) { val r = Rng(55 + layer); repeat(if (layer == 1) 86 else 380) { val q = if (layer == 1) r.of(1.4f, 2.4f) else r.of(.6f, 1.4f); val x = r.to(WIDE); ell(if (layer == 1) "#ffffffee" else "#ffffff99", x, r.to(TALL * .86f), q, q) } }
                    val big = floatArrayOf(300f, 236f, 9f, 700f, 170f, 7f, 980f, 330f, 9f, 1500f, 420f, 8f, 520f, 520f, 6f, 1180f, 560f, 7f, 140f, 470f, 7f)
                    for (i in big.indices step 3) { val q = big[i + 2]; at(big[i], big[i + 1]) { fill("#fff3c9") { moveTo(0f, -q); quadTo(0f, 0f, q, 0f); quadTo(0f, 0f, 0f, q); quadTo(0f, 0f, -q, 0f); quadTo(0f, 0f, 0f, -q) } } }
                }
                art("moon", 1198f, 14f, 256f, 256f) { c.translate(128f, 128f); ell("#fff3c91c", 0f, 0f, 128f, 128f); fill("#ffeab0") { addCircle(0f, 0f, 64f, Path.Direction.CW); op(Path().apply { addCircle(30f, -20f, 57f, Path.Direction.CW) }, Path.Op.DIFFERENCE) } }
                puffs(5f, "#33305e", "#2a2750", 200f, 650f, 1.4f, 1180f, 690f, 1.24f, gloss = "#ffffff12"); puffs(8f, "#3b3669", "#2f2b58", 620f, 782f, 1.66f, 1500f, 796f, 1.5f, 930f, 246f, .7f, 1450f, 356f, .6f, gloss = "#ffffff12")
            }
        }
    }.pieces

    /**
     * The drawn daytime skies in a dark look. It's the same drawing in deep colors
     * of its own, with the sun still shining: a day that's only turned down goes gray
     * and brown.
     */
    fun deep(air: Air): Map<String, String> = DEEP[air].orEmpty()

    private val DEEP: Map<Air, Map<String, String>> = mapOf(
        Air.CLEAR to mapOf(
            "#a9d5ff" to "#0b2348", "#e3f2ff" to "#15407a", "#fbfdff" to "#2a66a6",
            "#fff3c455" to "#ffd98a1f", "#ffe08a" to "#ffd36b", "#ffcb45" to "#ffbb33", "#ffde80" to "#ffd987",
            "#ffffffcc" to "#2a5690cc", "#e6f1fbcc" to "#234c83cc", "#ffffff" to "#33649f", "#e2effb" to "#2a5890", "#fffffe" to "#4377b3", "#dcebfa" to "#3768a4", "#ffffff66" to "#ffffff24"
        ),
        Air.SUNRISE to mapOf(
            "#a9c0ff" to "#14163c", "#e9d8f7" to "#3b2c66", "#ffe3cf" to "#94506f",
            "#fff3cf3d" to "#ffb98a1c", "#fff0c25c" to "#ffb07e2b", "#ffeab080" to "#ffab7547", "#ffdf92" to "#ffc27e", "#ffeab5" to "#ffd9a6",
            "#f4efff" to "#3f3770", "#dcd9fb" to "#352f64", "#fff3f2" to "#5a4479", "#f3d9ec" to "#4b3a6e", "#fff6f4" to "#6c4c7c", "#f6d9e8" to "#5a4071", "#ffffff66" to "#ffffff24",
            "#c9c9f6" to "#3a3672", "#adb4f0" to "#2b2b61", "#929de2" to "#1f214f", "#f1eafcb8" to "#b9a8e01f", "#f4eefdb0" to "#b9a8e01a",
            "#ff9d90" to "#e8796d", "#fff1dc" to "#f0d8bd", "#8f9ff0" to "#6a79d8", "#fdeef4" to "#dccfe6", "#f0b46f" to "#d99a55", "#fff4dd" to "#ecd6b2", "#8a6f86" to "#b49ab0", "#a9785f" to "#8a5f4c", "#ffffff55" to "#ffffff3a"
        ),
        Air.SUNSET to mapOf(
            "#ffc39a" to "#241640", "#ffdcc8" to "#6a2b55", "#fff1ea" to "#c25a48",
            "#fff0d0cc" to "#ff9a5e8c", "#ffe1bd77" to "#ff7d5247", "#ffd2b000" to "#ff6a5000", "#ff9d6b" to "#ff9a5c", "#ffb98a" to "#ffbd86", "#ff8259" to "#ff6f4a",
            "#ffdccaaa" to "#6b3560aa", "#ffc4aeaa" to "#5a2c56aa", "#ffffff33" to "#ffffff14", "#ffe9dc" to "#8a4263", "#ffc7b4" to "#73375b", "#ffffff66" to "#ffffff24",
            "#f7b8a4" to "#6e2c50", "#f0a69e" to "#562245", "#e894a0" to "#401a3a", "#d47d93" to "#2c132e", "#a8566a" to "#2b1230"
        ),
        Air.CLOUDY to mapOf(
            "#cdd8e6" to "#172130", "#e3e9f1" to "#212e42", "#f5f7fa" to "#2e3e57",
            "#e9eef5" to "#26344a", "#d7e0eb" to "#212d41", "#f4f7fa" to "#32435d", "#dde5ee" to "#2a3a52", "#ffffff" to "#3f5373", "#dbe4ee" to "#354865", "#ffffff66" to "#ffffff14"
        ),
        Air.SNOW to mapOf(
            "#c9dcf2" to "#16243f", "#e4eefa" to "#24395d", "#ffffff" to "#4e6f9f",
            "#dbe8f6" to "#2f4a74", "#eef5fd" to "#3d5b89", "#9dbfd9" to "#23406a", "#f5faff" to "#86a6cf"
        )
    )

    /** What's in a realistic one: pictures, each so wide, its height a share of that. [dusk]: in a dark look, where the sun is given back what's taken from the rest. */
    fun real(air: Air, dusk: Boolean): List<Piece> {
        val out = ArrayList<Piece>()
        fun add(name: String, x: Float, y: Float, w: Float, tall: Float, alpha: Float = 1f, flip: Boolean = false, drift: Float = 0f, sway: Float = 0f, lit: Boolean = false) { out += Piece("wx_$name", x, y, w, w * tall, alpha, flip, drift, sway, lit = lit) }
        when (air) {
            Air.CLEAR -> {
                add("sky_clear", -20f, -176f, 1704f, 1.8145f)
                if (dusk) out += Piece("glare", SUN_X - 420f, SUN_Y - 420f, 840f, 840f, draw = { fill(glowOf(420f, 420f, 420f, 0f to "#fffaf0ff", .075f to "#fff1ccfa", .125f to "#ffdc92c4", .22f to "#ffc56482", .38f to "#ffb04a45", .64f to "#ffa23a1a", 1f to "#ffa23a00")) { addRect(0f, 0f, 840f, 840f, Path.Direction.CW) } })
                add("sun3", 690f, 236f, 330f, .2062f, .85f, drift = 3f); add("sun2", 420f, 392f, 330f, .3173f, .9f, drift = 3.6f); add("sun2", 1236f, 520f, 300f, .3173f, .9f, true, 3.4f)
                add("sun1", 820f, 372f, 390f, .525f, drift = 6f); add("sun2", 40f, 560f, 430f, .3173f, drift = 6.4f); add("sun0", -120f, 236f, 470f, .5721f, drift = 9f); add("sun0", 1080f, 620f, 590f, .5721f, 1f, true, 10f); add("sun1", 470f, 706f, 480f, .525f, 1f, true, 10.6f)
            }
            Air.SUNRISE -> {
                add("sky_dawn", -20f, 0f, 1704f, 893f / 1704); add("dawnsun", 936f, 340f, 420f, 1f); add("dawn3", 690f, 116f, 520f, .2197f, .9f, drift = 3f); add("dawn3", 120f, 300f, 430f, .2197f, .85f, true, 3.4f); add("dawn2", 700f, 430f, 190f, .5152f, .95f, drift = 4f)
                add("ridge0", -60f, 648f, 1790f, .115f); add("dawn4", -120f, 676f, 1060f, .13f, .8f, sway = 14f); add("dawn4", 780f, 690f, 1060f, .13f, .8f, true, sway = -14f); add("dawn1", 1180f, 214f, 400f, .4938f, drift = 6f); add("dawn2", 130f, 470f, 260f, .5152f, 1f, true, 6.6f)
                add("ridge1", -60f, 716f, 1790f, .11f, 1f, true); add("dawn0", -110f, 196f, 520f, .4909f, drift = 9f); add("ridge2", -70f, 778f, 1810f, .115f)
            }
            Air.SUNSET -> {
                add("sky_gold", -20f, 0f, 1704f, 1290f / 1704); add("goldsun", 1000f, 356f, 330f, .9722f); add("gold0", 60f, 250f, 700f, .0955f, drift = 3f); add("gold3", 900f, 196f, 600f, .0896f, drift = 3.4f); add("gold3", 1180f, 520f, 420f, .0896f, 1f, true, 3.8f); add("hill0", -40f, 636f, 1744f, .16f)
                add("gold1", 1210f, 268f, 430f, .263f, drift = 6f); add("gold2", 360f, 420f, 470f, .1565f, drift = 6.6f); add("gold1", -70f, 470f, 330f, .263f, 1f, true, 7f); add("hill1", -50f, 634f, 1764f, .155f); add("bird0", 936f, 330f, 36f, .6167f, drift = -9f); add("bird1", 896f, 356f, 28f, .6167f, drift = -9f); add("bird2", 866f, 340f, 23f, .6167f, drift = -9f); add("hill2", -60f, 730f, 1784f, .16f, 1f, true)
            }
            Air.CLOUDY -> { add("sky_cloud", -20f, -520f, 1704f, 1.8145f); add("cloud4", 860f, 420f, 620f, .1788f, .9f, drift = 3f); add("cloud1", 1200f, 470f, 430f, .5458f, .95f, drift = 6f); add("cloud2", 150f, 560f, 440f, .3979f, .95f, drift = 6.6f); add("cloud3", 700f, 690f, 560f, .3667f, drift = 9f); add("cloud0", -150f, 690f, 520f, .5106f, drift = 10f) }
            Air.RAIN -> { add("sky_rain", -20f, -40f, 1704f, 1100f / 1704); add("rainfar", -80f, -400f, 1824f, .3768f, sway = 24f); add("rain0", -130f, -470f, 1924f, .377f, sway = -36f) }
            Air.STORM -> {
                add("sky_storm", -20f, 0f, 1704f, 893f / 1704); add("stormfar", -80f, -420f, 1824f, .4f, sway = 24f); for (i in 0..2) out += Piece("wx_bolt$i", 0f, 0f, 210f, 441f, bolt = 10 + i)
                add("storm0", -130f, -500f, 1924f, .4007f, sway = -36f); add("storm1", -130f, -500f, 1924f, .4007f, sway = -36f, lit = true)
            }
            Air.SNOW -> { add("sky_snow", -20f, 0f, 1704f, 893f / 1704); add("snowfar", 330f, 566f, 1010f, .4817f); add("snow0", -80f, 424f, 1824f, .4819f) }
            Air.NIGHT, Air.SNOWY_NIGHT -> {
                add("sky_night", -20f, 0f, 568f, 1.8145f); add("sky_night", 548f, 0f, 568f, 1.8145f, 1f, true); add("sky_night", 1116f, 0f, 568f, 1.8145f); add("moon", 1220f, 66f, 170f, 1.0571f); add("night0", 640f, 206f, 560f, .1313f, .95f, drift = 3f); add("night2", 1160f, 420f, 460f, .1083f, drift = 3.6f)
                add("night1", 90f, 330f, 400f, .2795f, drift = 6f); add("night2", 700f, 566f, 500f, .1083f, 1f, true, 6.6f); add("night0", 1000f, 716f, 700f, .1313f, drift = 9f); add("night0", -60f, 690f, 620f, .1313f, 1f, true, 9.6f)
            }
        }
        return out
    }

    /** Where the sun is in the clear sky's photo. */
    private const val SUN_X = 1345f
    private const val SUN_Y = 217f

    /** One thing that falls. */
    class Drop(var x: Float, var y: Float, val p: Float, val near: Int, val v: Float, val l: Float, val w: Float, val a: Float, val beat: Float = 1f)

    fun field(fall: Fall, real: Boolean): List<Drop> {
        val r = Rng(77); val wide = WIDE - SPARE * 2; val share = wide / 411; val out = ArrayList<Drop>()
        fun rain(n: Int, near: Int, v0: Float, v1: Float, l0: Float, l1: Float, w: Float, a: Float) = repeat((n * share).roundToInt()) { out += Drop(r.of(-30f, wide + 30), r.to(TALL), r.to(TURN), near, r.of(v0, v1), r.of(l0, l1), w, a) }
        fun snow(n: Int, near: Int, v0: Float, v1: Float, w0: Float, w1: Float, a: Float) = repeat((n * share).roundToInt()) { out += Drop(r.of(-30f, wide + 30), r.to(TALL), r.to(TURN), near, r.of(v0, v1), 0f, r.of(w0, w1), a) }
        when (fall) {
            Fall.RAIN, Fall.STORM -> if (real) { rain(66, 0, 430f, 540f, 9f, 15f, 1.1f, .26f); rain(38, 1, 640f, 780f, 18f, 28f, 1.7f, .42f); rain(15, 2, 900f, 1080f, 32f, 48f, 2.6f, .58f) } else { rain(52, 0, 230f, 280f, 12f, 12f, 1.6f, .4f); rain(34, 1, 330f, 390f, 19f, 19f, 2.3f, .6f); rain(18, 2, 450f, 520f, 27f, 27f, 3.2f, .8f) }
            Fall.SNOW -> if (real) { snow(120, 0, 13f, 22f, .9f, 1.7f, .85f); snow(52, 1, 24f, 36f, 1.7f, 3f, .95f); snow(13, 2, 42f, 58f, 4f, 8f, .72f) } else { snow(80, 0, 13f, 20f, 1.2f, 2f, 1f); snow(20, 1, 20f, 28f, 2.4f, 3.6f, .9f); snow(9, 2, 32f, 42f, 4f, 6.4f, .94f) }
            Fall.STARS -> repeat((26 * share).roundToInt()) { out += Drop(r.of(-30f, wide + 30), r.to(TALL), r.to(TURN), 0, 0f, 0f, r.of(1.1f, 2.3f), r.of(.5f, 1f), r.of(.5f, 1.5f)) }
        }
        return out
    }
}
