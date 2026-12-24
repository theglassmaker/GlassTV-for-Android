package com.glasstv.launcher.stage

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.glasstv.launcher.data.LauncherStore
import com.glasstv.launcher.data.Sharp
import com.glasstv.launcher.gl.Screen
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * The window the stage is on, and the thread that draws it: in step with the
 * screen while something moves, every other frame while only the weather does,
 * and not at all when nothing is.
 *
 * [above]: it's over another app, which can be seen where nothing's drawn.
 */
class StageView(context: Context, private val store: LauncherStore, host: Host, private val above: Boolean = false) : SurfaceView(context), SurfaceHolder.Callback2 {

    private val thread = HandlerThread("stage", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private val helpers = Executors.newFixedThreadPool(2) { r -> Thread { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND + 1); r.run() }.apply { name = "helper"; isDaemon = true } }
    val stage = Stage(context, store, object : Host by host { override fun wake() = this@StageView.wake(); override fun wakeIn(seconds: Float) { handler.postDelayed({ go() }, (seconds * 1000).toLong()) } }, helpers, above)
    private val screen = Screen(clear = above)

    init {
        holder.addCallback(this); holder.setFormat(if (above) PixelFormat.TRANSLUCENT else PixelFormat.RGBX_8888); if (above) setZOrderOnTop(true); isFocusable = false; fit()
    }

    private var across = 0

    /**
     * Draws as sharply as Settings says, or on Auto as this TV has been found to
     * keep up with. The screen stretches it, which costs nothing. More than 1080p
     * is never worth it: nobody sees it from a sofa, and it's four times the work.
     */
    fun fit() {
        val m = context.resources.displayMetrics; val s = store.settings; val w = (if (s.sharp == Sharp.Auto) s.managed else s.sharp).wide.coerceAtMost(m.widthPixels)
        if (w == across) return; across = w; if (w == m.widthPixels) holder.setSizeFromLayout() else holder.setFixedSize(w, w * m.heightPixels / m.widthPixels)
    }

    private val strain = Strain(1000f / (context.resources.displayMetrics.let { runCatching { @Suppress("DEPRECATION") (context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.refreshRate }.getOrDefault(60f) }.coerceIn(20f, 240f)))
    private var worked = 0L

    /** A step down from here, if it's up to GlassTV and there is one. */
    private fun ease() = post(Runnable {
        val s = store.settings; if (s.sharp != Sharp.Auto || above) return@Runnable
        val next = when (s.managed) { Sharp.Full -> Sharp.Less; Sharp.Less -> Sharp.Least; else -> return@Runnable }; s.managed = next; fit()
    })

    /** What was asked for before there was a screen to do it on. */
    private val early = ArrayList<Stage.() -> Unit>()

    /** Has [block] done where the drawing is, before the next frame. */
    fun post(block: Stage.() -> Unit) { handler.post { if (stage.ready) { stage.block(); go() } else early += block } }

    // ----------------------------------------------------------------- frames

    private val asked = AtomicBoolean()
    private var going = false
    private var again = false
    private var last = 0L
    private var pace = Stage.Pace.REST
    private var skipped = 0

    /** There's something to draw. */
    fun wake() { if (asked.compareAndSet(false, true)) handler.post { asked.set(false); go() } }

    private fun go() { again = true; if (going || !screen.ready) return; going = true; last = 0L; Choreographer.getInstance().postFrameCallback(frame) }

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(now: Long) {
            if (!screen.ready) { going = false; return }
            if (pace == Stage.Pace.SLOW && !again && skipped < 1) { skipped++; Choreographer.getInstance().postFrameCallback(this); return }
            skipped = 0; again = false; val dt = if (last == 0L) 1 / 60f else ((now - last) / 1e9f).coerceIn(.001f, .05f); val was = last; last = now; val t0 = System.nanoTime(); val c0 = android.os.Debug.threadCpuTimeNanos(); val full = pace == Stage.Pace.FULL
            if (was != 0L && full && strain.frame((now - was) / 1e6f, worked / 1e6f)) ease()
            pace = stage.step(dt); stage.draw(); if (Meter.on) meter(if (was == 0L) 0L else now - was, System.nanoTime() - t0)
            if (!screen.show()) { going = false; surface?.let { open(it, wide, tall) }; return }; worked = android.os.Debug.threadCpuTimeNanos() - c0; there()
            if (pace != Stage.Pace.REST || again) Choreographer.getInstance().postFrameCallback(this) else going = false
        }
    }

    private val gaps = FloatArray(60); private val works = FloatArray(60); private var n = 0; private var said = ""
    /** The middle one of the last sixty frames, and how long drawing it took. */
    private fun meter(gap: Long, work: Long) {
        if (gap in 1..99_000_000) { gaps[n % 60] = gap / 1e6f; works[n % 60] = work / 1e6f; n++ }
        if (n >= 60 && n % 15 == 0) { val g = gaps.sorted(); val w = works.sorted(); said = "${(1000 / g[30]).roundToInt()} a second, slowest ${g[58].roundToInt()} ms, ${(w[30] * 10).roundToInt() / 10f} ms to draw, ${tall}p" }
        stage.type.say(said, com.glasstv.launcher.look.Face.BOLD, 11f, 58f, 530f, stage.back.shown.ink)
    }

    // ------------------------------------------------------------- the window

    private var surface: android.view.Surface? = null
    private var wide = 0
    private var tall = 0

    private fun open(s: android.view.Surface, w: Int, h: Int) {
        runCatching { surface = s; wide = w; tall = h; if (screen.open(s)) stage.start(w, h) else stage.size(w, h); val all = early.toList(); early.clear(); all.forEach { stage.it() }; if (!stage.seen) strain.rest(); stage.arrive(); go() }.onFailure { android.util.Log.e("GlassTV", "The screen couldn't be opened", it); com.glasstv.launcher.data.CrashLog.write(context, it, "stage"); stage.host.failed(it); there() }
    }

    /**
     * Android asks for the first frame, and waits for it before it shows the window.
     * Without that, it'd start to fade in a home screen that isn't there yet.
     */
    private val waiting = ArrayList<Runnable>()
    private fun there() { if (waiting.isEmpty()) return; val all = waiting.toList(); waiting.clear(); all.forEach { it.run() } }
    override fun surfaceRedrawNeeded(h: SurfaceHolder) = Unit
    override fun surfaceRedrawNeededAsync(h: SurfaceHolder, drawingFinished: Runnable) { if (!handler.post { if (screen.ready) { waiting += drawingFinished; go() } else drawingFinished.run() }) drawingFinished.run() }

    override fun surfaceCreated(h: SurfaceHolder) = Unit
    override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, t: Int) { handler.post { if (h.surface.isValid) open(h.surface, w, t) } }
    /** Android takes the window back as soon as this returns, so it waits until nobody's drawing on it. */
    override fun surfaceDestroyed(h: SurfaceHolder) { val done = CountDownLatch(1); handler.post { surface = null; screen.close(); done.countDown(); there(); if (stage.ready) stage.leave() }; done.await(800, TimeUnit.MILLISECONDS) }

    /** The end of it. */
    fun end() { handler.post { screen.end(); thread.quitSafely() }; helpers.shutdown() }
}
