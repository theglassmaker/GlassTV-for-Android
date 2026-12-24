package com.glasstv.launcher.gl

import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.GLES30
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** A picture on the graphics chip. */
class Tex internal constructor(internal val id: Int, val w: Int, val h: Int)

/** Somewhere to draw that isn't the screen, to be drawn from afterwards. */
class Frame internal constructor(internal val fbo: Int, val tex: Tex) {
    val w get() = tex.w
    val h get() = tex.h
}

/** One sheet of glass: where it is, and what color. [ink] is what's written on it, which it stays readable for. */
class Pane(
    @JvmField var x: Float, @JvmField var y: Float, @JvmField var w: Float, @JvmField var h: Float, @JvmField var r: Float,
    @JvmField var color: Int, @JvmField var strength: Float, @JvmField var ink: Int = 0,
    /** How readily it runs into the next one, in dp. */
    @JvmField var pull: Float = 0f
)

/** What the glass is made of, and what's behind it. */
class Glass(
    @JvmField val sharp: Tex, @JvmField val soft: Tex, @JvmField val clear: Boolean, @JvmField val bend: Float,
    /** A light along two of its edges, or [even]ly all round, and how dark the page is under it. */
    @JvmField val rim: Float, @JvmField val even: Float, @JvmField val shade: Float, @JvmField val ground: Int,
    /** How far in from its edge it bends at most, in dp. */
    @JvmField val bevel: Float = 22f
)

/**
 * Draws on the graphics chip: pictures, words, flat pieces and glass, all in dp
 * with 0, 0 at the top left. Made for a TV's small chip: the screen is painted
 * once a frame from the back forward, never read back in the middle of one, and
 * whatever can be made ready beforehand is.
 *
 * Everything here belongs to the thread the drawing happens on.
 */
class Painter {

    /** How many pixels a dp is. */
    var scale = 2f
        private set

    /** What "the screen" is: 0, except when a picture of it is being made. */
    var screen = 0
    private var wide = 1920
    private var tall = 1080

    /** Pixels to a dp where it's drawing now, and which way up that is. */
    private var px = 2f
    private var up = -1f
    private var high = 1080

    // ---------------------------------------------------------------- shaders

    private var inUse: Program? = null

    private inner class Program(fragment: String, vertex: String = Shaders.VERTEX) {
        val id: Int = GLES30.glCreateProgram()
        private val at = HashMap<String, Int>()

        init {
            val v = compile(GLES30.GL_VERTEX_SHADER, vertex)
            val f = compile(GLES30.GL_FRAGMENT_SHADER, fragment)
            GLES30.glAttachShader(id, v); GLES30.glAttachShader(id, f)
            GLES30.glBindAttribLocation(id, 0, "a"); GLES30.glBindAttribLocation(id, 1, "q"); GLES30.glBindAttribLocation(id, 2, "r")
            GLES30.glLinkProgram(id)
            val ok = IntArray(1); GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, ok, 0)
            check(ok[0] != 0) { "shader: " + GLES30.glGetProgramInfoLog(id) }
            GLES30.glDeleteShader(v); GLES30.glDeleteShader(f)
        }

        private fun compile(kind: Int, source: String): Int {
            val s = GLES30.glCreateShader(kind); GLES30.glShaderSource(s, source); GLES30.glCompileShader(s)
            val ok = IntArray(1); GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "shader: " + GLES30.glGetShaderInfoLog(s) }
            return s
        }

        fun use(): Program { if (inUse !== this) { GLES30.glUseProgram(id); inUse = this }; return this }
        private fun at(name: String): Int = at[name] ?: GLES30.glGetUniformLocation(id, name).also { at[name] = it }
        fun set(name: String, a: Float) = GLES30.glUniform1f(at(name), a)
        fun set(name: String, a: Float, b: Float) = GLES30.glUniform2f(at(name), a, b)
        fun set(name: String, a: Float, b: Float, c: Float) = GLES30.glUniform3f(at(name), a, b, c)
        fun set(name: String, a: Float, b: Float, c: Float, d: Float) = GLES30.glUniform4f(at(name), a, b, c, d)
        fun int(name: String, a: Int) = GLES30.glUniform1i(at(name), a)
        fun four(name: String, v: FloatArray, n: Int) = GLES30.glUniform4fv(at(name), n, v, 0)
        fun color(name: String, c: Int) = set(name, red(c), green(c), blue(c))
        fun fill(name: String, c: Int, a: Float) = set(name, red(c), green(c), blue(c), a)
        /** The same color, already as see-through as it's going to be. */
        fun ink(name: String, c: Int, a: Float) = set(name, red(c) * a, green(c) * a, blue(c) * a, a)
        fun tex(name: String, unit: Int, t: Tex) { bind(unit, t.id); int(name, unit) }

        /** Draws it: [x], [y], [w], [h] on the screen, showing that part of its picture. */
        fun go(x: Float, y: Float, w: Float, h: Float, u: Float = 0f, v: Float = 0f, uw: Float = 1f, vh: Float = 1f, spin: Float = 0f) {
            set("rect", x, y, w, h); set("part", u, v, uw, vh); set("view", 2f / WIDE, 2f / TALL, up); set("spin", spin)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
    }

    private val picture = Program(Shaders.PICTURE)
    private val word = Program(Shaders.WORD)
    private val copy = Program(Shaders.COPY)
    private val tile = Program(Shaders.TILE)
    private val ground = Program(Shaders.GROUND)
    private val melt = Program(Shaders.MELT)
    private val ramp = Program(Shaders.RAMP)
    private val veil = Program(Shaders.VEIL)
    private val glow = Program(Shaders.GLOW)
    private val shrink = Program(Shaders.SHRINK)
    private val blur = Program(Shaders.BLUR)
    private val piece = Program(Shaders.PIECE)
    private val glass = Program(Shaders.GLASS)
    private val drops = Program(Shaders.DROPS)
    private val fall by lazy(LazyThreadSafetyMode.NONE) { Program(Shaders.FALL_F, Shaders.FALL_V) }

    // --------------------------------------------------------------- the chip

    private val quad: Int
    private var falling = 0
    private val bound = IntArray(4)
    private var unit = 0

    init {
        val b = IntArray(1); GLES30.glGenBuffers(1, b, 0); quad = b[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quad)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, 32, floats(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)), GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0); GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST); GLES30.glDisable(GLES30.GL_DITHER)
        GLES30.glEnable(GLES30.GL_BLEND); GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
    }

    private fun floats(v: FloatArray): FloatBuffer = ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(v); position(0) }

    private fun bind(u: Int, id: Int) {
        if (bound[u] == id) return
        if (unit != u) { GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + u); unit = u }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id); bound[u] = id
    }

    private fun solid(on: Boolean) = if (on) GLES30.glDisable(GLES30.GL_BLEND) else GLES30.glEnable(GLES30.GL_BLEND)

    // --------------------------------------------------------------- pictures

    private fun params(mips: Boolean) {
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, if (mips) GLES30.GL_LINEAR_MIPMAP_LINEAR else GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
    }

    private fun first() { if (unit != 0) { GLES30.glActiveTexture(GLES30.GL_TEXTURE0); unit = 0 } }
    private fun fresh(): Int { val a = IntArray(1); GLES30.glGenTextures(1, a, 0); return a[0] }

    /** Puts [b] on the chip. [mips]: it's also drawn a lot smaller than it is. */
    fun upload(b: Bitmap, mips: Boolean = false): Tex {
        val id = fresh(); bind(0, id); first()
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, b, 0); params(mips); if (mips) GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        return Tex(id, b.width, b.height)
    }

    /** Room on the chip for a picture that comes a strip at a time ([strip]), so a big one never holds a frame up. */
    fun room(w: Int, h: Int): Tex { val id = fresh(); bind(0, id); first(); GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null); params(false); return Tex(id, w, h) }
    fun strip(t: Tex, y: Int, b: Bitmap) { bind(0, t.id); first(); GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, y, b) }
    fun finish(t: Tex) { bind(0, t.id); first(); params(true); GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D) }

    fun forget(t: Tex) { for (i in bound.indices) if (bound[i] == t.id) bound[i] = 0; GLES30.glDeleteTextures(1, intArrayOf(t.id), 0) }

    fun frame(w: Int, h: Int): Frame {
        val id = fresh(); bind(0, id); first()
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null); params(false)
        val f = IntArray(1); GLES30.glGenFramebuffers(1, f, 0); GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, f[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, id, 0)
        return Frame(f[0], Tex(id, w, h))
    }

    fun forget(f: Frame) { GLES30.glDeleteFramebuffers(1, intArrayOf(f.fbo), 0); forget(f.tex) }

    /** Makes the smaller versions of what was just drawn in [f], for drawing it small. */
    fun smaller(f: Frame) { bind(0, f.tex.id); first(); params(true); GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D) }

    /** How big the screen is, in pixels. */
    fun size(w: Int, h: Int) { wide = w; tall = h; scale = w / WIDE }

    /** Draws in [f] from here on, or on the screen. Either is all painted over, so what was there isn't fetched first. */
    fun into(f: Frame?, keep: Boolean = false) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, f?.fbo ?: screen)
        val w = f?.w ?: wide; val h = f?.h ?: tall
        GLES30.glViewport(0, 0, w, h); px = w / WIDE; high = h; up = if (f != null) 1f else -1f
        if (!keep) { GLES30.glClearColor(0f, 0f, 0f, 0f); GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT) }
    }

    // ---------------------------------------------------------------- drawing

    /** Of what [draw] draws, only what's inside [x], [y], [w], [h] is there. */
    fun within(x: Float, y: Float, w: Float, h: Float, draw: () -> Unit) {
        val top = if (up > 0) y * px else high - (y + h) * px
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST); GLES30.glScissor((x * px).toInt(), top.toInt(), max(0f, w * px).toInt(), max(0f, h * px).toInt())
        draw(); GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
    }

    /** All of [t], over everything. [shade]: how much of its light is left. */
    fun whole(t: Tex, shade: Float = 1f) { solid(true); val p = copy.use(); p.tex("tex", 0, t); p.set("shade", shade); p.go(0f, 0f, WIDE, TALL); solid(false) }

    fun fade(t: Tex, alpha: Float) { if (alpha <= .003f) return; val p = picture.use(); p.tex("tex", 0, t); p.set("alpha", alpha); p.go(0f, 0f, WIDE, TALL) }

    fun pic(t: Tex, x: Float, y: Float, w: Float, h: Float, alpha: Float = 1f, flip: Boolean = false, spin: Float = 0f) {
        if (alpha <= .003f) return
        val p = picture.use(); p.tex("tex", 0, t); p.set("alpha", alpha); if (flip) p.go(x, y, w, h, 1f, 0f, -1f, 1f, spin) else p.go(x, y, w, h, spin = spin)
    }

    /** The same, with nothing seen through it. */
    fun back(t: Tex, x: Float, y: Float, w: Float, h: Float, flip: Boolean = false) { solid(true); pic(t, x, y, w, h, 1f, flip); solid(false) }

    fun word(t: Tex, x: Float, y: Float, w: Float, h: Float, ink: Int, alpha: Float = 1f) {
        if (alpha <= .003f) return
        val p = word.use(); p.tex("tex", 0, t); p.ink("ink", ink, alpha); p.go(x, y, w, h)
    }

    /**
     * A picture with round corners. What doesn't fit is cut from it, evenly, or
     * [at] of the way along. [cookie]: how much of a cookie its edge is.
     */
    fun tile(
        t: Tex, x: Float, y: Float, w: Float, h: Float, r: Float, alpha: Float = 1f, cookie: Float = 0f, turn: Float = 0f,
        clipL: Float = 0f, clipR: Float = 0f, clip: Float = 0f, at: Float = .5f, down: Float = .5f, small: Boolean = false, used: Float = 1f, usedH: Float = 1f
    ) {
        if (alpha <= .003f) return
        val p = tile.use(); p.tex("tex", 0, t); p.set("box", x + w / 2, y + h / 2, w / 2, h / 2); p.set("shape", min(r, min(w, h) / 2), cookie, turn, alpha)
        p.set("clip", clipL, clipR, clip, 0f); p.set("px", px); p.set("bias", if (small) -.4f else -4f)
        val tw = t.w * used; val th = t.h * usedH; val k = max(w / tw, h / th); val uw = w / (tw * k); val vh = h / (th * k)
        p.go(x, y, w, h, (1 - uw) * at * used, (1 - vh) * down * usedH, uw * used, vh * usedH)
    }

    fun ground(wash: Int, foot: Int, spot: Int, much: Float, turn: Float) {
        solid(true); val p = ground.use(); p.color("wash", wash); p.color("ground", foot); p.color("spot", spot); p.set("much", much); p.set("turn", turn); p.set("px", px); p.go(0f, 0f, WIDE, TALL); solid(false)
    }

    /** A show's picture, melting into what's under it. */
    fun melt(t: Tex, x: Float, y: Float, w: Float, h: Float, alpha: Float) {
        if (alpha <= .003f) return
        val p = melt.use(); p.tex("tex", 0, t); p.set("alpha", alpha)
        val k = max(w / t.w, h / t.h); val uw = w / (t.w * k); val vh = h / (t.h * k); p.go(x, y, w, h, (1 - uw) / 2, (1 - vh) * .3f, uw, vh)
    }

    fun ramp(top: Int, middle: Int, foot: Int) { solid(true); val p = ramp.use(); p.color("c0", top); p.color("c1", middle); p.color("c2", foot); p.go(0f, 0f, WIDE, TALL); solid(false) }

    fun veil(color: Int, alpha: Float) { if (alpha <= .003f) return; val p = veil.use(); p.ink("fill", color, alpha); p.go(0f, 0f, WIDE, TALL) }

    /** The least of a glow round what the remote is on: soft, and gone within [reach]. [full]: under it as well, as a shade. */
    fun glow(x: Float, y: Float, w: Float, h: Float, r: Float, color: Int, alpha: Float, reach: Float, full: Boolean = false) {
        if (alpha <= .004f) return
        val p = glow.use(); val m = reach * 1.7f; p.set("box", x + w / 2, y + h / 2, w / 2, h / 2); p.set("rad", min(r, min(w, h) / 2)); p.set("reach", reach); p.set("full", if (full) 1f else 0f); p.ink("fill", color, alpha); p.go(x - m, y - m, w + m * 2, h + m * 2)
    }

    /** A flat piece: a button, a card. [light]: how much of an edge it has. [lift]: how much of a shadow. */
    fun piece(x: Float, y: Float, w: Float, h: Float, r: Float, color: Int, fill: Float = 1f, alpha: Float = 1f, light: Float = 0f, lift: Float = 0f, night: Boolean = true) {
        if (alpha <= .003f || fill <= .003f || w <= 0f || h <= 0f) return
        val p = piece.use(); p.set("box", x + w / 2, y + h / 2, w / 2, h / 2); p.fill("fill", color, fill); p.set("how", min(r, min(w, h) / 2), light, lift, alpha); p.set("px", px); p.set("night", if (night) 1f else 0f)
        val m = if (lift > 0f) 14f else 1f; p.go(x - m, y - m, w + m * 2, h + m * 2)
    }

    // ------------------------------------------------------------------ glass

    /** Least and most light the glass may have for [ink] to be read on it. */
    private fun room(ink: Int, out: FloatArray) {
        out[0] = 0f; out[1] = 1f; if (ink == 0) return
        fun lin(v: Float) = if (v <= .04045f) v / 12.92f else ((v + .055f) / 1.055f).pow(2.4f)
        val l = .2126f * lin(red(ink)) + .7152f * lin(green(ink)) + .0722f * lin(blue(ink))
        if (l < .4f) out[0] = (4.7f * (l + .05f) - .05f).coerceIn(0f, 1f).pow(1f / 2.2f) else out[1] = ((l + .05f) / 4.7f - .05f).coerceIn(0f, 1f).pow(1f / 2.2f)
    }

    private val kept = FloatArray(2)

    private fun Program.made(g: Glass, short: Float, alpha: Float) {
        tex("sharp", 0, g.sharp); tex("soft", 1, g.soft); set("body", min(g.bevel, max(5f, short * .8f)), g.bend * min(1.15f, short / 28f), if (g.clear) 1f else 0f)
        set("edge", g.rim, g.even, g.shade); color("ground", g.ground); set("per", 1f / WIDE, 1f / TALL); set("px", px); set("alpha", alpha)
    }

    /** A sheet of glass over what's in [g]. */
    fun glass(a: Pane, g: Glass, alpha: Float = 1f) {
        if (alpha <= .003f || a.w < 1f || a.h < 1f) return
        val p = glass.use(); p.made(g, min(a.w, a.h) / 2, alpha); room(a.ink, kept)
        p.set("box", a.x + a.w / 2, a.y + a.h / 2, a.w / 2, a.h / 2); p.set("rad", min(a.r, min(a.w, a.h) / 2)); p.fill("tint", a.color, a.strength); p.set("keep", kept[0], kept[1])
        val m = 17f; p.go(a.x - m, a.y - m, a.w + m * 2, a.h + m * 2)
    }

    private val boxes = FloatArray(Shaders.MOST * 4); private val tints = FloatArray(Shaders.MOST * 4); private val keeps = FloatArray(Shaders.MOST * 4)

    /** Several, as one body wherever they're near enough to run together. Those that aren't are drawn on their own, which is a good deal cheaper. */
    fun drops(all: List<Pane>, g: Glass, alpha: Float = 1f) {
        val left = ArrayList(all.filter { it.w >= 1f && it.h >= 1f })
        while (left.isNotEmpty()) {
            val body = arrayListOf(left.removeAt(0)); var i = 0
            while (i < body.size) { val a = body[i++]; val it = left.iterator(); while (it.hasNext()) { val b = it.next(); if (near(a, b)) { body += b; it.remove() } } }
            if (body.size == 1) glass(body[0], g, alpha) else together(all.filter { it in body }, g, alpha)
        }
    }

    private fun near(a: Pane, b: Pane): Boolean { val m = max(a.pull, b.pull) + 1f; return a.x - m < b.x + b.w && b.x - m < a.x + a.w && a.y - m < b.y + b.h && b.y - m < a.y + a.h }

    private fun together(body: List<Pane>, g: Glass, alpha: Float) {
        var l = 1e9f; var t = 1e9f; var r = -1e9f; var b = -1e9f; var short = 1e9f; val n = min(body.size, Shaders.MOST)
        for (i in 0 until n) {
            val a = body[i]; val k = i * 4; room(a.ink, kept)
            boxes[k] = a.x + a.w / 2; boxes[k + 1] = a.y + a.h / 2; boxes[k + 2] = a.w / 2; boxes[k + 3] = a.h / 2
            tints[k] = red(a.color); tints[k + 1] = green(a.color); tints[k + 2] = blue(a.color); tints[k + 3] = a.strength
            keeps[k] = kept[0]; keeps[k + 1] = kept[1]; keeps[k + 2] = a.pull; keeps[k + 3] = min(a.r, min(a.w, a.h) / 2)
            l = min(l, a.x); t = min(t, a.y); r = max(r, a.x + a.w); b = max(b, a.y + a.h); short = min(short, min(a.w, a.h) / 2)
        }
        val p = drops.use(); p.made(g, short, alpha); p.four("box[0]", boxes, n); p.four("tint[0]", tints, n); p.four("keep[0]", keeps, n); p.int("count", n)
        val m = 18f; p.go(l - m, t - m, r - l + m * 2, b - t + m * 2)
    }

    /** [from], small, in [to], blurred by [dp]. [with]: anything else that belongs in it. [spare] is written over. */
    inline fun soften(from: Tex, to: Frame, spare: Frame, dp: Float, with: () -> Unit = {}) { small(from, to); with(); soft(to, spare, dp) }

    /** What's in [f], blurred by [dp]. [spare] is written over. */
    fun blur(f: Frame, spare: Frame, dp: Float) = soft(f, spare, dp)

    @PublishedApi internal fun small(from: Tex, to: Frame) {
        into(to); solid(true); val p = shrink.use(); p.tex("tex", 0, from); p.set("way", .5f / to.w * .5f, .5f / to.h * .5f); p.go(0f, 0f, WIDE, TALL); solid(false)
    }

    @PublishedApi internal fun soft(f: Frame, spare: Frame, dp: Float) {
        val sigma = max(.5f, dp * f.w / WIDE); solid(true)
        into(spare); var p = blur.use(); p.tex("tex", 0, f.tex); p.set("way", 1f / f.w, 0f); p.set("sigma", sigma); p.go(0f, 0f, WIDE, TALL)
        into(f); p = blur.use(); p.tex("tex", 0, spare.tex); p.set("way", 0f, 1f / f.h); p.set("sigma", sigma); p.go(0f, 0f, WIDE, TALL); solid(false)
    }

    // ------------------------------------------------------------- what falls

    /** [count] drops or flakes out of [data], eight numbers to each: x, y, length, width, strength, lean, 1 if it's round, nothing. */
    fun fall(data: FloatBuffer, count: Int, unit: Float, top: Int, topA: Float, foot: Int, footA: Float) {
        if (count == 0) return
        if (falling == 0) { val b = IntArray(1); GLES30.glGenBuffers(1, b, 0); falling = b[0] }
        val p = fall.use(); GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, falling); data.position(0); GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, count * 32, data, GLES30.GL_STREAM_DRAW)
        for (i in 1..2) { GLES30.glEnableVertexAttribArray(i); GLES30.glVertexAttribPointer(i, 4, GLES30.GL_FLOAT, false, 32, (i - 1) * 16); GLES30.glVertexAttribDivisor(i, 1) }
        p.set("view", 2f / WIDE, 2f / TALL, up); p.set("unit", unit); p.fill("top", top, topA); p.fill("foot", foot, footA)
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, count)
        GLES30.glDisableVertexAttribArray(1); GLES30.glDisableVertexAttribArray(2); GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quad)
    }

    companion object {
        const val WIDE = 960f
        const val TALL = 540f

        fun red(c: Int) = Color.red(c) / 255f
        fun green(c: Int) = Color.green(c) / 255f
        fun blue(c: Int) = Color.blue(c) / 255f

        /** Rounded up to whole pixels at [scale]. */
        fun pixels(dp: Float, scale: Float) = max(1, ceil(dp * scale).toInt())
    }
}
