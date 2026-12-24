package com.glasstv.launcher

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * Which screensaver this TV has, and when it starts. Google TV has no page for
 * choosing one, so GlassTV makes itself it, for every app and not only its own
 * screen. Android asks for a computer to have allowed that, once ([COMMAND]).
 */
object TvSaver {
    private const val PERMISSION = "android.permission.WRITE_SECURE_SETTINGS"
    const val COMMAND = "adb shell pm grant com.glasstv.launcher $PERMISSION"

    // Android's own names for them. They aren't in its public list.
    private const val WHICH = "screensaver_components"
    private const val ENABLED = "screensaver_enabled"
    private const val ON_SLEEP = "screensaver_activate_on_sleep"
    private const val SLEEP = "sleep_timeout"
    /** What there was before, to be put back. */
    private const val BEFORE = "saverBefore"

    fun allowed(c: Context) = c.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    private fun ours(c: Context) = ComponentName(c, AmbientDream::class.java)
    private fun read(c: Context, key: String): String? = runCatching { Settings.Secure.getString(c.contentResolver, key) }.getOrNull()

    /** Whether GlassTV's is the one that starts in every app. */
    fun on(c: Context): Boolean = read(c, ENABLED) != "0" && read(c, WHICH).orEmpty().split(',').any { ComponentName.unflattenFromString(it) == ours(c) }

    /** Makes it GlassTV's, or whatever it was before again. False when Android won't have it. */
    fun set(c: Context, on: Boolean, minutes: Int): Boolean = runCatching {
        val r = c.contentResolver; val prefs = c.getSharedPreferences("glasstv", Context.MODE_PRIVATE)
        if (on) {
            if (!on(c)) prefs.edit().putString(BEFORE, listOf(read(c, WHICH).orEmpty(), read(c, ENABLED) ?: "1", Settings.System.getInt(r, Settings.System.SCREEN_OFF_TIMEOUT, 0).toString()).joinToString("|")).apply()
            Settings.Secure.putString(r, WHICH, ours(c).flattenToString()); Settings.Secure.putInt(r, ENABLED, 1); Settings.Secure.putInt(r, ON_SLEEP, 1); starts(c, minutes)
        } else {
            val was = prefs.getString(BEFORE, null)?.split('|'); Settings.Secure.putString(r, WHICH, was?.getOrNull(0)?.ifEmpty { null }); Settings.Secure.putString(r, ENABLED, was?.getOrNull(1) ?: "1")
            was?.getOrNull(2)?.toIntOrNull()?.takeIf { it > 0 }?.let { Settings.System.putInt(r, Settings.System.SCREEN_OFF_TIMEOUT, it) }; prefs.edit().remove(BEFORE).apply()
        }
        on(c) == on
    }.getOrDefault(false)

    /** After how many minutes it starts, in other apps too. */
    fun starts(c: Context, minutes: Int) { if (minutes > 0) runCatching { Settings.System.putInt(c.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, minutes * 60_000) } }

    /** After how long without a button the TV goes to sleep, by its own settings. 0: never, or it won't say. */
    fun sleepsAfter(c: Context): Long = read(c, SLEEP)?.toLongOrNull()?.takeIf { it > 0 } ?: 0L
}
