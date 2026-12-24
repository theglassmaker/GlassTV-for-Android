package com.glasstv.launcher

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import com.glasstv.launcher.data.LauncherStore
import com.glasstv.launcher.data.Updates

/**
 * Keeps the Home button on GlassTV.
 *
 * Google TV has no setting for choosing a launcher, so a launcher of your own
 * has to catch Home itself: an accessibility service, switched on by hand in
 * Settings, Accessibility.
 *
 * Two ways in, because TVs differ:
 *  1. The Home key itself, when the system lets an accessibility service filter
 *     it. A press goes to GlassTV and a hold opens its Control Center, over
 *     whatever app is in front (Above.kt), and the key is swallowed, so the stock
 *     home screen never shows at all.
 *  2. If the key slips past, the moment the stock launcher's own home activity
 *     comes up, GlassTV is brought back over it. Only its *home* activity,
 *     matched by class name, so Google TV's settings panel and other system
 *     windows from the same package still open normally.
 *
 * Neither reads anything on screen: no window content is requested.
 *
 * Another button can be made to open Control Center as well (Settings, This TV),
 * like the star on Google TV's remotes. Then that one stops here too.
 *
 * It's also what opens GlassTV by itself, when the TV has started or woken up:
 * Android lets nothing else do that from the background.
 */
class HomeKeyService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var down = false
    private var held = false
    private val hold = Runnable { if (down) { held = true; control() } }
    /** On the way to being a hold: Control Center is made ready, so it's there when it is one. */
    private val soon = Runnable { if (down && HomeActivity.front == null && settings.aboveApps && settings.onboarded) above.prepare(inFront) }

    private val above by lazy { Above(this) }
    /** The app that's in front, for its colors. */
    private var inFront: String? = null
    /** GlassTV's own screen is the last that came up. */
    private var ours = false

    /** Control Center, or away with it: over GlassTV's own screen if that's what's in front, and otherwise over the app that is. */
    private fun control() {
        val home = HomeActivity.front
        if (above.open) above.close() else if (home != null) home.control() else if (!settings.onboarded || !settings.aboveApps || !above.show(inFront)) go(controlCenter = true)
    }

    override fun onServiceConnected() {
        running = this
        if (!listening) { listening = true; ContextCompat.registerReceiver(this, screen, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }, ContextCompat.RECEIVER_EXPORTED) }
        started()
    }

    override fun onDestroy() { above.end(); if (running === this) running = null; if (listening) { listening = false; runCatching { unregisterReceiver(screen) } }; super.onDestroy() }

    // ------------------------------------------------------- opening by itself

    private val settings get() = LauncherStore.get(this).settings
    private var listening = false

    /** The TV has only just started: GlassTV opens, once for each time it does. */
    private fun started() {
        if (Updates.reopens(this)) return go(start = true)
        if (SystemClock.elapsedRealtime() > JUST_STARTED || !settings.openAtStart || !settings.onboarded) return
        val prefs = getSharedPreferences("glasstv", Context.MODE_PRIVATE); val boot = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, 0)
        if (prefs.getInt(OPENED_FOR, -1) == boot) return
        prefs.edit().putInt(OPENED_FOR, boot).apply(); go(start = true)
    }

    private var slept = 0L
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i?.action == Intent.ACTION_SCREEN_OFF) { slept = SystemClock.elapsedRealtime(); return }
            // Off and on again in no time is a TV that changed its picture, not one that was asleep.
            if (i?.action == Intent.ACTION_SCREEN_ON && settings.openOnWake && settings.onboarded && slept > 0L && SystemClock.elapsedRealtime() - slept > 8_000L) go(start = true)
        }
    }

    /** What was pressed to be chosen, until it's let go. */
    private var chosen = 0

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode; val first = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
        val waiting = learn
        if (waiting != null && first && !Remote.needed(code)) { learn = null; chosen = code; waiting(code); return true }
        if (code == chosen) { if (event.action == KeyEvent.ACTION_UP) chosen = 0; return true }
        if (code != KeyEvent.KEYCODE_HOME) { if (code != settings.controlKey || code == 0) return false; if (first) control(); return true }
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (!down) { down = true; held = false; handler.postDelayed(soon, SOON); handler.postDelayed(hold, HOLD) }
            KeyEvent.ACTION_UP -> {
                handler.removeCallbacks(hold); handler.removeCallbacks(soon)
                // A hold has already opened Control Center; letting go does nothing more.
                val pressed = !held && !event.isCanceled
                down = false; held = false
                if (pressed) { if (above.open) above.close(); go() }
            }
        }
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val app = event.packageName?.toString(); Assistant.window(app)
        if (app != null && app != packageName && LauncherStore.get(this).apps.any { it.packageName == app }) inFront = app
        if (app !in STOCK_HOMES) { ours = app == packageName && HomeActivity.front != null; return }
        val cls = event.className?.toString().orEmpty()
        if (cls.endsWith("HomeActivity") || cls.endsWith(".MainActivity") || cls.endsWith("LauncherActivity")) go(start = ours && HomeActivity.front == null)
    }

    override fun onInterrupt() { handler.removeCallbacks(hold); handler.removeCallbacks(soon); down = false; held = false }

    /** Brings GlassTV up where you left off, or at the [start] of its home screen if that's what you were on already. */
    private fun go(controlCenter: Boolean = false, start: Boolean = HomeActivity.front != null) {
        val intent = Intent(this, HomeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(HomeActivity.EXTRA_HOME_KEY, true)
            .putExtra(HomeActivity.EXTRA_CONTROL_CENTER, controlCenter)
            .putExtra(HomeActivity.EXTRA_START, start)
        runCatching { startActivity(intent) }
    }

    companion object {
        private const val HOLD = 500L
        private const val SOON = 230L
        private const val JUST_STARTED = 5 * 60_000L
        private const val OPENED_FOR = "openedFor"
        private var running: HomeKeyService? = null

        /** Is told the next button that's pressed, which then does nothing else. For choosing one (ButtonSheet.kt). */
        @Volatile var learn: ((Int) -> Unit)? = null

        /** Puts the TV to sleep, which is something only a service like this one may ask. False when it isn't on. */
        fun sleep(): Boolean = Build.VERSION.SDK_INT >= 28 && running?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true

        /** The stock home screens of Google TV, Android TV and Fire TV. */
        private val STOCK_HOMES = setOf(
            "com.google.android.apps.tv.launcherx",
            "com.google.android.tvlauncher",
            "com.google.android.leanbacklauncher",
            "com.amazon.tv.launcher"
        )
    }
}
