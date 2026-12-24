package com.glasstv.launcher.stage

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.glasstv.launcher.HomeKeyService
import com.glasstv.launcher.data.Changes
import com.glasstv.launcher.data.LauncherStore

/** The sleep timer: what's playing is paused, and the TV goes to sleep. */
object Asleep {
    private val main = Handler(Looper.getMainLooper())
    private val steps = intArrayOf(0, 15, 30, 45, 60, 90)
    @Volatile private var at = 0L
    @Volatile private var step = 0
    private var context: Context? = null
    val on: Boolean get() = step > 0

    fun left(): String = if (step == 0) "Off" else { val m = ((at - SystemClock.elapsedRealtime() + 59_999) / 60_000).toInt().coerceAtLeast(1); "$m min" }

    /** The next longer time, and off again after the longest. */
    fun next(c: Context) { context = c.applicationContext; step = (step + 1) % steps.size; main.removeCallbacks(sleep); if (step > 0) { at = SystemClock.elapsedRealtime() + steps[step] * 60_000L; main.postDelayed(sleep, steps[step] * 60_000L) }; Changes.tell() }

    private val sleep = Runnable {
        step = 0; val c = context ?: return@Runnable; val now = LauncherStore.get(c).nowPlaying; now.start(); if (now.current?.isPlaying == true) now.playPause()
        main.postDelayed({ HomeKeyService.sleep() }, 1_200); Changes.tell()
    }
}

/** Whether the TV can get to the internet. */
object Online {
    @Volatile private var last = true
    @Volatile private var asked = 0L
    fun now(c: Context): Boolean {
        val t = SystemClock.elapsedRealtime(); if (t - asked < 3_000 && asked != 0L) return last; asked = t
        last = runCatching { val cm = c.getSystemService(ConnectivityManager::class.java); cm?.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true }.getOrDefault(true); return last
    }
}
