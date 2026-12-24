package com.glasstv.launcher

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import com.glasstv.launcher.data.LauncherStore
import com.glasstv.launcher.stage.Sound
import java.util.Random

/**
 * What the remote sounds like: short, soft and dry, more a touch than a tone.
 *
 * They start from the product sounds Google made for Material Design (CC BY 4.0;
 * see MATERIAL-SOUNDS-LICENSE.txt), changed for GlassTV. Going from one thing to
 * the next is always the same tap, a little deeper on something big and a little
 * lighter on something small, and never twice exactly the same.
 *
 * They're kept in memory, and played from a thread of their own, so neither the
 * remote nor the drawing waits for one. How loud they are is the TV's volume,
 * and Settings, Home Screen, Sounds.
 */
class Sounds(context: Context, private val store: LauncherStore) {
    private val app = context.applicationContext
    private val thread = HandlerThread("sounds", Process.THREAD_PRIORITY_AUDIO).apply { start() }
    private val hand = Handler(thread.looper)
    private var pool: SoundPool? = null
    private val ids = IntArray(Sound.entries.size)
    private var last = 0L
    private val chance = Random()

    init { if (store.settings.sounds.loud > 0f) hand.post { load() } }

    private fun load(): SoundPool? {
        pool?.let { return it }
        return runCatching {
            val how = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            SoundPool.Builder().setMaxStreams(6).setAudioAttributes(how).build().also { p -> for (s in Sound.entries) if (s.file != 0) ids[s.ordinal] = p.load(app, s.file, 1); pool = p }
        }.getOrNull()
    }

    /** Plays [what], at [rate] times its pace and pitch. [side]: from -1, all the way left, to 1. */
    fun play(what: Sound, rate: Float, side: Float) {
        val set = store.settings.sounds.loud; if (set <= 0f || what.file == 0) return
        hand.post {
            val p = load() ?: return@post; val now = SystemClock.uptimeMillis(); val again = what == Sound.MOVE && now - last < 170; if (what == Sound.MOVE) last = now
            // Quieter when an arrow's held down, and when something's playing.
            val loud = set * (if (again) .55f else 1f) * (if (store.nowPlaying.current?.isPlaying == true) .6f else 1f); val x = side.coerceIn(-1f, 1f) * .25f
            p.play(ids[what.ordinal], loud * minOf(1f, 1 - x), loud * minOf(1f, 1 + x), 1, 0, rate * (1 + (chance.nextFloat() - .5f) * .03f))
        }
    }

    fun end() { hand.post { pool?.release(); pool = null }; thread.quitSafely() }
}
