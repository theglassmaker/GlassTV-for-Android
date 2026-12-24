package com.glasstv.launcher

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import com.glasstv.launcher.data.Changes
import com.glasstv.launcher.data.LauncherStore
import com.glasstv.launcher.data.SoundKind
import com.glasstv.launcher.look.Hues
import com.glasstv.launcher.stage.ControlCenter
import com.glasstv.launcher.stage.Host
import com.glasstv.launcher.stage.Item
import com.glasstv.launcher.stage.Press
import com.glasstv.launcher.stage.Scene
import com.glasstv.launcher.stage.Sound
import com.glasstv.launcher.stage.StageView

/**
 * Control Center over another app, without leaving it: the app stays where it is
 * underneath, and what it plays goes on. Android lets only an accessibility service
 * put a window there, so it's the Home button's that opens this one.
 *
 * It can't see what's under it, and doesn't ask to: the glass is in that app's own
 * colors, and lets a little of it through.
 */
class Above(private val service: HomeKeyService) : Host {

    private val store = LauncherStore.get(service)
    // The service's own: that's the one that may.
    private val windows = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val hand = Handler(Looper.getMainLooper())

    private var view: StageView? = null
    private var box: Box? = null
    private var sounds: Sounds? = null
    /** There's a window, whether there's anything to be seen in it yet or not. */
    private var there = false
    private var broken = false

    /** Whether it's up, or on its way. */
    var open = false; private set

    private fun window(remote: Boolean) = LayoutParams(
        MATCH_PARENT, MATCH_PARENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS or LayoutParams.FLAG_HARDWARE_ACCELERATED or
            if (remote) 0 else LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT
    ).apply { title = "GlassTV Control Center" }

    /** Has everything ready to be drawn, in a window nobody can see. It only takes a moment, but that would be seen. */
    fun prepare(app: String?): Boolean {
        if (broken) return false; if (there) return true; hand.removeCallbacks(forget)
        val b = box ?: Box(service).also { box = it; val v = StageView(service, store, this, above = true); view = v; it.addView(v, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)); sounds = Sounds(service, store) }
        if (runCatching { windows.addView(b, window(false)) }.isFailure) { broken = true; return false }
        there = true; if (!store.loaded) store.reload(); hand.postDelayed(unwanted, 1500L)
        val scene = Scene.of(store); val hues = huesOf(app); view?.post { show(scene); back.become(hues, true); warm() }; return true
    }
    private fun huesOf(app: String?) = store.apps.firstOrNull { it.packageName == app }?.hues ?: Hues.OWN

    /** Brings it up over [app]. False if that can't be done on this TV. */
    fun show(app: String?): Boolean {
        if (open) return true; if (!prepare(app)) return false; val v = view ?: return false
        open = true; hand.removeCallbacks(unwanted); if (runCatching { windows.updateViewLayout(box, window(true)) }.isFailure) { hide(); return false }
        store.refreshAccess(); store.nowPlaying.start(); Changes.listen(changed); look()
        val scene = Scene.of(store); val hues = huesOf(app); v.post { show(scene); back.become(hues, true); over = ControlCenter(this); sound(Sound.OPEN) }
        hand.removeCallbacks(beat); hand.postDelayed(beat, 1000L); return true
    }

    fun close() { view?.post { val o = over; if (o != null) { sound(Sound.BACK); o.close() } else host.done() } }

    /** The weather may be from when GlassTV was last on the screen, which can be hours ago. */
    private var looked = 0L
    private fun look() { val now = SystemClock.elapsedRealtime(); if (!store.settings.weather || looked > 0L && now - looked < 15 * 60_000L) return; looked = now; store.refreshWeather() }

    private val changed: () -> Unit = { val next = Scene.of(store); view?.post { show(next) }; Unit }
    /** The time goes on, and so does what's playing. */
    private val beat = object : Runnable { override fun run() { view?.wake(); hand.postDelayed(this, 1000L) } }

    private val unwanted = Runnable { if (!open) hide() }
    private fun hide() {
        if (!there) return; there = false; open = false; Changes.stop(changed); hand.removeCallbacks(beat); hand.removeCallbacks(unwanted)
        if (HomeActivity.front == null) store.nowPlaying.stop()
        runCatching { windows.removeView(box) }; hand.removeCallbacks(forget); hand.postDelayed(forget, KEPT)
    }

    /** Not used for a good while: what it takes up is given back. */
    private val forget = Runnable { if (!there) end() }
    fun end() { hide(); hand.removeCallbacks(forget); view?.end(); sounds?.end(); view = null; box = null; sounds = null }

    // ------------------------------------------------------------- the remote

    private inner class Box(c: Context) : FrameLayout(c) {
        private var last = 0L
        private var armed = false
        override fun dispatchKeyEvent(e: KeyEvent): Boolean {
            // The volume, and whatever else has nothing to do with this, stays the TV's.
            val p = Remote.press(e.keyCode) ?: return false; val down = e.action == KeyEvent.ACTION_DOWN; val first = down && e.repeatCount == 0
            when {
                p.arrow -> if (down && (first || e.eventTime - last >= PACE)) { last = e.eventTime; tell(p) }
                // When it's let go, so that the app underneath never sees half of a press.
                p == Press.OK -> if (first) armed = true else if (!down) { if (armed && !e.isCanceled) tell(p); armed = false }
                else -> if (first) tell(p)
            }
            return true
        }
        private fun tell(p: Press) { view?.post { press(p) } }
    }

    // ------------------------------------------------- what the stage asks for

    override fun main(block: (LauncherStore) -> Unit) { hand.post { block(store) } }
    override fun wake() = Unit
    override fun done() { hand.post { hide() } }
    override fun failed(why: Throwable) { hand.post { broken = true; end() } }
    override fun open(i: Item) = main { i.input?.let { Leaving.input(service, it) } }
    override fun gemini() = Unit
    override fun openPlaying() = Unit
    override fun type(start: String, words: Boolean, said: (String) -> Unit, done: (String?) -> Unit) = done(null)
    override fun stopTyping() = Unit
    override fun sound(what: Sound, rate: Float, side: Float, of: SoundKind?) { sounds?.play(what, rate, side, of) }
    override fun landed(what: String) {
        val a = service.getSystemService(AccessibilityManager::class.java) ?: return
        if (a.isEnabled && a.isTouchExplorationEnabled) hand.post { @Suppress("DEPRECATION") view?.announceForAccessibility(what) }
    }

    private companion object {
        const val PACE = 95L
        const val KEPT = 10 * 60_000L
    }
}
