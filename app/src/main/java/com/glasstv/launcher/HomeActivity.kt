package com.glasstv.launcher

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.glasstv.launcher.data.AmbientSource
import com.glasstv.launcher.data.Changes
import com.glasstv.launcher.data.CrashLog
import com.glasstv.launcher.data.LauncherStore
import com.glasstv.launcher.data.LocalPictures
import com.glasstv.launcher.data.SaverAfter
import com.glasstv.launcher.data.Settings
import com.glasstv.launcher.data.SoundKind
import com.glasstv.launcher.data.TvContent
import com.glasstv.launcher.data.Updates
import com.glasstv.launcher.data.Wallpapers
import com.glasstv.launcher.stage.ControlCenter
import com.glasstv.launcher.stage.CrashSheet
import com.glasstv.launcher.stage.Gallery
import com.glasstv.launcher.stage.Host
import com.glasstv.launcher.stage.Item
import com.glasstv.launcher.stage.Kind
import com.glasstv.launcher.stage.Opening
import com.glasstv.launcher.stage.PinSheet
import com.glasstv.launcher.stage.Press
import com.glasstv.launcher.stage.Saver
import com.glasstv.launcher.stage.Scene
import com.glasstv.launcher.stage.Search
import com.glasstv.launcher.stage.SettingsPage
import com.glasstv.launcher.stage.Sound
import com.glasstv.launcher.stage.StageView
import com.glasstv.launcher.stage.Typing
import com.glasstv.launcher.stage.UpdateSheet
import com.glasstv.launcher.stage.Welcome
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * GlassTV's one screen: the stage, and what goes between it and the TV.
 *
 * singleTask with stateNotNeeded, the usual launcher setup: there's only ever
 * one, it comes back to the front instead of stacking, and Android may throw it
 * away in the background without asking first.
 */
class HomeActivity : Activity(), Host {

    private lateinit var store: LauncherStore
    private lateinit var view: StageView
    private lateinit var typing: Typing
    private lateinit var sounds: Sounds
    private val hand = Handler(Looper.getMainLooper())
    private val scope = MainScope()
    private val assistant by lazy { Assistant(this, { on -> view.post { asking = on } }) { view.post { say("It didn’t open. Try the button on your remote", "spark") } } }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply { systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; hide(WindowInsetsCompat.Type.systemBars()) }
        store = LauncherStore.get(this); store.refreshAccess(); sounds = Sounds(this, store)
        view = StageView(this, store, this); typing = Typing(this)
        setContentView(FrameLayout(this).apply { addView(typing.field, FrameLayout.LayoutParams(1, 1)); addView(view, FrameLayout.LayoutParams(-1, -1)) })
        // The theme's black is only for the launch. After that the stage covers every pixel itself.
        window.setBackgroundDrawable(null)
        Leaving.askPictures = { requestPermissions(arrayOf(LocalPictures.permission), PICTURES) }
        Leaving.askShows = { askShows() }
        if (!store.settings.onboarded) view.post { page = Welcome(this) }
        CrashLog.pending(this)?.let { view.post { over = CrashSheet(this, it) } }
        if (intent?.getBooleanExtra(EXTRA_CONTROL_CENTER, false) == true) view.post { over = ControlCenter(this) }
        goTo(intent)
        // Android may have thrown it away while an app was in front. It goes on from where it was left, all the same.
        if (intent != null && !intent.getBooleanExtra(EXTRA_START, !intent.hasCategory(Intent.CATEGORY_HOME))) store.place?.let { at -> view.post { home.onward = at } }
        Changes.listen(changed)
        Updates.arrived(this)?.let { v -> view.post { say("This is GlassTV $v now", "check") } }
    }

    override fun onDestroy() { if (front === this) front = null; Changes.stop(changed); Leaving.askPictures = null; Leaving.askShows = null; scope.cancel(); view.end(); sounds.end(); super.onDestroy() }

    // ---------------------------------------------------------- what's on it

    private val changed: () -> Unit = {
        if (store.loaded) { val next = Scene.of(store); view.post { show(next) } }; view.fit(); if (after != store.settings.saverAfter) touched()
        if (store.settings.behind == Settings.WALL + Wallpapers.DAILY_ID) scope.launch { val at = Wallpapers.dailyUrl(this@HomeActivity); view.post { back.today(at) } }
        if (weatherFor != wanted()) lookOutside()
        Updates.news(this)?.let { v -> view.post { say("GlassTV $v is here. It’s in Control Center", "update") } }
    }

    /** Asks about the weather now, and every half hour for as long as this is on screen. */
    private var weatherFor: String? = null
    private fun wanted(): String? = if (!store.settings.weather && store.settings.behind != Settings.LIVE && !store.settings.saverWeather && store.settings.ambientSource != AmbientSource.Weather) null else "${store.settings.tempUnit} ${store.settings.weatherCity?.label}"
    private val outside = Runnable { lookOutside() }
    private fun lookOutside() { hand.removeCallbacks(outside); weatherFor = wanted(); if (weatherFor == null) return; store.refreshWeather(); hand.postDelayed(outside, 30 * 60_000L) }

    // --------------------------------------------------------- coming and going

    private val time = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) = view.post { tick() } }
    private val apps = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) = store.reload() }
    private var listening = false

    override fun onStart() {
        super.onStart(); if (listening) return; listening = true
        ContextCompat.registerReceiver(this, time, IntentFilter(Intent.ACTION_TIME_TICK).apply { addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED) }, ContextCompat.RECEIVER_EXPORTED)
        ContextCompat.registerReceiver(this, apps, IntentFilter().apply { addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED); addAction(Intent.ACTION_PACKAGE_CHANGED); addAction(Intent.ACTION_PACKAGE_REPLACED); addDataScheme("package") }, ContextCompat.RECEIVER_EXPORTED)
        lookOutside(); view.post { tick() }; if (store.settings.updates && store.settings.onboarded) Updates.due(this)
    }

    override fun onResume() {
        super.onResume()
        store.refreshAccess(); store.nowPlaying.start(); if (Updates.back(this)) view.post { if (page == null && over == null) over = UpdateSheet(this) }; front = this; touched(); assistant.back()
        // Android is fading it in right now, and the TV has enough to do with that: the apps and shows are gone through once it's there.
        if (store.loaded) hand.postDelayed(again, 500L) else again.run()
        // What was in front never covered all of it, so what was opening is still there.
        val away = away(); view.post { if (away) (page as? Opening)?.gone() }
        // Gone and back in no time: either the app is still on its way, or it closed as soon as it opened.
        if (!away) { hand.removeCallbacks(stuck); hand.postDelayed(stuck, 4000L) }
        // On a TV, ask once for the shows other apps publish. Never again on its own. First-time setup asks there instead.
        if (packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) && store.settings.onboarded && !store.askedForTvAccess && !TvContent.hasPermission(this)) askShows()
    }

    /** Cheap when nothing changed: banners are kept by update time. Shows and Continue Watching are read again every time you come home. */
    private val again = Runnable { store.reload() }

    private var left = 0L
    /** Whether something else has been in front since, and not only for a blink. */
    private fun away() = left > 0L && SystemClock.uptimeMillis() - left > 250
    override fun onPause() { left = SystemClock.uptimeMillis(); if (front === this) front = null; hand.removeCallbacks(again); hand.removeCallbacks(stuck); hand.removeCallbacks(rest); assistant.covered(); super.onPause() }
    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) assistant.back() else assistant.covered() }

    override fun onStop() {
        store.nowPlaying.stop(); hand.removeCallbacks(outside); hand.removeCallbacks(off); weatherFor = null; typing.stop(); view.post { if (page is Saver) press(Press.HOME) }
        if (listening) { listening = false; runCatching { unregisterReceiver(time) }; runCatching { unregisterReceiver(apps) } }
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val control = intent.getBooleanExtra(EXTRA_CONTROL_CENTER, false); val away = away(); val start = intent.getBooleanExtra(EXTRA_START, !away); typing.stop()
        view.post { homeKey(control, away, start) }; goTo(intent)
    }

    /** Straight to one of its pages, when that's what was asked for from somewhere else. */
    private fun goTo(i: Intent?) {
        val to = i?.getStringExtra(EXTRA_GO) ?: return; i.removeExtra(EXTRA_GO); if (!store.settings.onboarded) return
        view.post { when (to) { SETTINGS -> SettingsPage.open(this); SAVER -> page = Saver(this); SEARCH -> page = Search(this) } }
    }

    /** Control Center, or away with it, from the Home button's service while this is what's on the screen. */
    fun control() { touched(); typing.stop(); view.post { if (page is Saver) press(Press.HOME) else homeKey(held = true, away = false) } }

    // ---------------------------------------- when nobody has pressed anything

    private var after: SaverAfter? = null
    private var pressed = SystemClock.uptimeMillis()

    /** A button was pressed, or GlassTV has come to the front: the screensaver's wait starts over. */
    private fun touched() {
        pressed = SystemClock.uptimeMillis(); hand.removeCallbacks(rest); after = store.settings.saverAfter; stayOn()
        val m = store.settings.saverAfter.minutes; if (front === this && m > 0) hand.postDelayed(rest, m * 60_000L)
    }

    private val rest = Runnable {
        // Something of the TV's own is over GlassTV, or somebody is typing: not now.
        if (!hasWindowFocus() || typing.on) touched() else view.post { if (page !is Saver && page !is Opening && page !is Welcome) { dissolve(); over = null; page = Saver(this, before = page) } }
    }

    /** While GlassTV sees to the screensaver, the TV's own mustn't start first. */
    private var saving = false
    private fun stayOn() { val on = saving || front === this && store.settings.saverAfter.minutes > 0; if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

    override fun awake(on: Boolean) { hand.post {
        saving = on; stayOn(); hand.removeCallbacks(off); if (!on) return@post
        val m = store.settings.saverOff.minutes; val wait = if (m > 0) m * 60_000L else if (m < 0) TvSaver.sleepsAfter(this) - (SystemClock.uptimeMillis() - pressed) else 0L
        if (m != 0 && (m > 0 || TvSaver.sleepsAfter(this) > 0)) hand.postDelayed(off, wait.coerceAtLeast(60_000L))
    } }

    /** Long enough: the TV goes to sleep, unless something is playing. */
    private val off: Runnable = object : Runnable {
        override fun run() {
            if (store.nowPlaying.current?.isPlaying == true) { hand.postDelayed(this, 10 * 60_000L); return }
            // Only the Home button's service may do that. Without it, it's left to the TV.
            if (!HomeKeyService.sleep()) { saving = false; window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }
    }

    /** A launcher never closes on Back. */
    @Deprecated("Deprecated in Java") override fun onBackPressed() = Unit

    // ------------------------------------------------------------ the remote

    private var held = false
    private val hold = Runnable { held = true; view.post { press(Press.HOLD) } }
    private var lastStep = 0L

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) touched()
        if (typing.on && e.keyCode !in arrayOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE)) { val arrow = e.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER; if (!arrow) return super.dispatchKeyEvent(e); typing.stop() }
        val down = e.action == KeyEvent.ACTION_DOWN; val first = down && e.repeatCount == 0
        if (plain) { if (first && e.keyCode in intArrayOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER)) Leaving.settings(this); return true }
        if (e.keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) { if (first) view.post { (over as? PinSheet)?.key("${e.keyCode - KeyEvent.KEYCODE_0}") }; return true }
        val p = Remote.press(e.keyCode) ?: return super.dispatchKeyEvent(e)
        when {
            // Held down, an arrow goes on at a pace that can be followed.
            p.arrow -> if (down && (first || e.eventTime - lastStep >= PACE)) { lastStep = e.eventTime; view.post { press(p) } }
            p == Press.OK -> if (first) { held = false; hand.postDelayed(hold, HOLD) } else if (down) { if (e.isLongPress && !held) { hand.removeCallbacks(hold); hold.run() } } else { hand.removeCallbacks(hold); if (!held && !e.isCanceled) view.post { press(Press.OK) }; held = false }
            else -> if (first) view.post { press(p) }
        }
        return true
    }

    // ---------------------------------------------------- what the stage asks for

    override fun main(block: (LauncherStore) -> Unit) { hand.post { block(store) } }
    override fun wake() = Unit

    override fun open(i: Item) = main {
        val program = i.program; val input = i.input; val app = i.app
        val went = when { input != null -> Leaving.input(this, input); program != null -> openProgram(program, app); app != null -> launchApp(app); else -> false }
        hand.removeCallbacks(stuck)
        opening = i.name; if (went) hand.postDelayed(stuck, 6000L) else view.post { (page as? Opening)?.back(); say("Couldn’t open ${i.name}", "info") }
    }

    /** Still here a good while after an app was started: it isn't coming. */
    private val stuck = Runnable { val name = opening; view.post { (page as? Opening)?.let { it.back(); say("Couldn’t open $name", "info") } } }
    private var opening = ""

    override fun sound(what: Sound, rate: Float, side: Float, of: SoundKind?) = sounds.play(what, rate, side, of)
    override fun preview(of: SoundKind) = sounds.show(of)
    override fun gemini() = main { assistant.talk() }
    override fun openPlaying() = main { store.nowPlaying.current?.let { launchPackage(it.packageName) } }
    override fun type(start: String, words: Boolean, said: (String) -> Unit, done: (String?) -> Unit) { hand.post { typing.start(start, words, { t -> view.post { said(t) } }, { t -> view.post { done(t) } }) } }
    override fun stopTyping() { hand.post { typing.stop() } }

    /** Nothing can be drawn: said in plain Android, with a way out that isn't this home screen. */
    override fun failed(why: Throwable) {
        hand.post {
            if (plain) return@post; plain = true
            setContentView(android.widget.TextView(this).apply {
                setPadding(96, 72, 96, 72); setTextColor(-1); textSize = 16f; setBackgroundColor(0xFF000000.toInt())
                text = "GlassTV can’t draw on this TV.\n\nA photo of this is all that’s needed to fix it:\n\n${(why.message ?: why.toString()).take(900)}\n\n${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}\n\nPress OK for the TV’s own settings."
            })
        }
    }
    private var plain = false

    override fun landed(what: String) {
        val a = getSystemService(AccessibilityManager::class.java) ?: return
        if (a.isEnabled && a.isTouchExplorationEnabled) hand.post { @Suppress("DEPRECATION") view.announceForAccessibility(what) }
    }

    // -------------------------------------------------------------- permission

    private fun askShows() {
        if (TvContent.hasPermission(this)) return
        store.askedForTvAccess = true; asked = SystemClock.uptimeMillis()
        runCatching { requestPermissions(arrayOf(TvContent.PERMISSION, TvContent.PERMISSION_EPG), SHOWS) }.onFailure { Leaving.info(this, packageName) }
    }
    private var asked = 0L

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == PICTURES) view.post { (page as? Gallery)?.again() }
        if (code == SHOWS) {
            store.refreshAccess(); store.reload()
            // Refused for good earlier: Android answers for you without asking, so the switch is on the app's own page.
            if (!TvContent.hasPermission(this) && SystemClock.uptimeMillis() - asked < 400 && store.settings.onboarded) Leaving.info(this, packageName)
        }
    }

    companion object {
        const val EXTRA_HOME_KEY = "com.glasstv.launcher.HOME_KEY"
        const val EXTRA_CONTROL_CENTER = "com.glasstv.launcher.CONTROL_CENTER"
        /** At the start of the home screen, or where you left off. */
        const val EXTRA_START = "com.glasstv.launcher.START"
        /** Which page to open: one of the three below. */
        const val EXTRA_GO = "com.glasstv.launcher.GO"
        const val SETTINGS = "settings"
        const val SAVER = "saver"
        const val SEARCH = "search"

        /** The one that's on the screen and has the remote, if it does. */
        var front: HomeActivity? = null
            private set

        /** Brings GlassTV up at one of its pages, from wherever this is. */
        fun open(c: Context, page: String) = c.tryStart(Intent(c, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(EXTRA_GO, page))
        private const val PICTURES = 7
        private const val SHOWS = 8
        private const val HOLD = 430L
        private const val PACE = 95L
        init { check(View.VISIBLE == 0) }
    }
}
