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
 *     it. A press goes to GlassTV and a hold opens its Control Center, and the
 *     key is swallowed, so the stock home screen never shows at all.
 *  2. If the key slips past, the moment the stock launcher's own home activity
 *     comes up, GlassTV is brought back over it. Only its *home* activity,
 *     matched by class name, so Google TV's settings panel and other system
 *     windows from the same package still open normally.
 *
 * Neither reads anything on screen: no window content is requested.
 *
 * It's also what opens GlassTV by itself, when the TV has started or woken up:
 * Android lets nothing else do that from the background.
 */
class HomeKeyService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var down = false
    private var held = false
    private val hold = Runnable { if (down) { held = true; go(controlCenter = true) } }

    override fun onServiceConnected() {
        running = this
        if (!listening) { listening = true; ContextCompat.registerReceiver(this, screen, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }, ContextCompat.RECEIVER_EXPORTED) }
        started()
    }

    override fun onDestroy() { if (running === this) running = null; if (listening) { listening = false; runCatching { unregisterReceiver(screen) } }; super.onDestroy() }

    // ------------------------------------------------------- opening by itself

    private val settings get() = LauncherStore.get(this).settings
    private var listening = false

    /** The TV has only just started: GlassTV opens, once for each time it does. */
    private fun started() {
        if (Updates.reopens(this)) return go()
        if (SystemClock.elapsedRealtime() > JUST_STARTED || !settings.openAtStart || !settings.onboarded) return
        val prefs = getSharedPreferences("glasstv", Context.MODE_PRIVATE); val boot = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, 0)
        if (prefs.getInt(OPENED_FOR, -1) == boot) return
        prefs.edit().putInt(OPENED_FOR, boot).apply(); go()
    }

    private var slept = 0L
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i?.action == Intent.ACTION_SCREEN_OFF) { slept = SystemClock.elapsedRealtime(); return }
            // Off and on again in no time is a TV that changed its picture, not one that was asleep.
            if (i?.action == Intent.ACTION_SCREEN_ON && settings.openOnWake && settings.onboarded && slept > 0L && SystemClock.elapsedRealtime() - slept > 8_000L) go()
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_HOME) return false
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (!down) { down = true; held = false; handler.postDelayed(hold, HOLD) }
            KeyEvent.ACTION_UP -> {
                handler.removeCallbacks(hold)
                // A hold has already opened Control Center; letting go does nothing more.
                val pressed = !held && !event.isCanceled
                down = false; held = false
                if (pressed) go()
            }
        }
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        Assistant.window(event.packageName?.toString())
        if (event.packageName?.toString() !in STOCK_HOMES) return
        val cls = event.className?.toString().orEmpty()
        if (cls.endsWith("HomeActivity") || cls.endsWith(".MainActivity") || cls.endsWith("LauncherActivity")) go()
    }

    override fun onInterrupt() { handler.removeCallbacks(hold); down = false; held = false }

    private fun go(controlCenter: Boolean = false) {
        val intent = Intent(this, HomeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(HomeActivity.EXTRA_HOME_KEY, true)
            .putExtra(HomeActivity.EXTRA_CONTROL_CENTER, controlCenter)
        runCatching { startActivity(intent) }
    }

    companion object {
        private const val HOLD = 500L
        private const val JUST_STARTED = 5 * 60_000L
        private const val OPENED_FOR = "openedFor"
        private var running: HomeKeyService? = null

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
