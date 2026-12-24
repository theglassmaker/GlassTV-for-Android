package com.glasstv.launcher

import android.service.dreams.DreamService
import com.glasstv.launcher.data.Changes
import com.glasstv.launcher.data.LauncherStore
import com.glasstv.launcher.data.Settings
import com.glasstv.launcher.data.Wallpapers
import com.glasstv.launcher.stage.Host
import com.glasstv.launcher.stage.Item
import com.glasstv.launcher.stage.Saver
import com.glasstv.launcher.stage.Scene
import com.glasstv.launcher.stage.StageView
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * GlassTV as Android's own screensaver: the same one Control Center starts,
 * drawn the same way. Any button wakes the TV up, which Android sees to itself.
 */
class AmbientDream : DreamService() {
    private var view: StageView? = null
    private val hand = Handler(Looper.getMainLooper())
    private val scope = MainScope()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow(); isInteractive = false; isFullscreen = true
        val store = LauncherStore.get(this); if (store.apps.isEmpty()) store.reload(); store.nowPlaying.start(); store.refreshWeather()
        val host = object : Host {
            override fun main(block: (LauncherStore) -> Unit) { hand.post { block(store) } }
            override fun wake() = Unit
            override fun open(i: Item) = Unit
            override fun gemini() = Unit
            override fun openPlaying() = Unit
            override fun type(start: String, words: Boolean, said: (String) -> Unit, done: (String?) -> Unit) = Unit
            override fun stopTyping() = Unit
            override fun landed(what: String) = Unit
        }
        val v = StageView(this, store, host); view = v; val scene = Scene.of(store); setContentView(v); v.post { show(scene); page = Saver(this, dream = true) }
        if (store.settings.behind == Settings.WALL + Wallpapers.DAILY_ID) scope.launch { val at = Wallpapers.dailyUrl(this@AmbientDream); v.post { back.today(at) } }
        hand.postDelayed(minute, 60_000 - System.currentTimeMillis() % 60_000); Changes.listen(changed)
        val after = store.settings.saverOff.minutes; if (after > 0) hand.postDelayed(off, after * 60_000L)
    }

    /** The TV goes to sleep, unless something is playing. For the TV's own time, Android sees to that. */
    private val off = object : Runnable { override fun run() { if (LauncherStore.get(this@AmbientDream).nowPlaying.current?.isPlaying == true) hand.postDelayed(this, 10 * 60_000L) else HomeKeyService.sleep() } }

    /** Another song, or other weather. */
    private val changed: () -> Unit = { val next = Scene.of(LauncherStore.get(this)); view?.post { show(next) } }
    private val minute = object : Runnable { override fun run() { view?.post { tick() }; hand.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000) } }

    override fun onDetachedFromWindow() { Changes.stop(changed); hand.removeCallbacks(minute); hand.removeCallbacks(off); scope.cancel(); view?.end(); view = null; super.onDetachedFromWindow() }
}
