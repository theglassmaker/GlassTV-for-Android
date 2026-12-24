package com.glasstv.launcher

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import com.glasstv.launcher.data.LauncherStore
import com.glasstv.launcher.data.Loud
import com.glasstv.launcher.data.SoundKind
import com.glasstv.launcher.stage.Sound
import java.util.Random

/**
 * What the remote sounds like: short, soft and dry, more a touch than a tone.
 *
 * They start from the product sounds Google made for Material Design (CC BY 4.0;
 * see MATERIAL-SOUNDS-LICENSE.txt), changed for GlassTV. There are three kinds:
 * Droplet is Google's own, cut close, Pebble is drier and a little crisp, and
 * Velvet is deeper and softer. Going from one thing to the next is always the
 * same tap, a little deeper on something big and a little lighter on something
 * small, and never twice exactly the same.
 *
 * They're kept in memory, and played from a thread of their own, so neither the
 * remote nor the drawing waits for one. How loud they are is the TV's volume,
 * and Settings, Sounds.
 */
class Sounds(context: Context, private val store: LauncherStore) {
    private val app = context.applicationContext
    private val thread = HandlerThread("sounds", Process.THREAD_PRIORITY_AUDIO).apply { start() }
    private val hand = Handler(thread.looper)
    private var last = 0L
    private val chance = Random()

    // Only that thread touches these.
    private var pool: SoundPool? = null
    private val ids = Array(SoundKind.entries.size) { IntArray(Sound.entries.size) }
    private val ready = HashSet<Int>()

    init { if (store.settings.sounds != Loud.Off) hand.post { load() } }

    private fun load(): SoundPool? {
        pool?.let { return it }
        return runCatching {
            val how = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            SoundPool.Builder().setMaxStreams(6).setAudioAttributes(how).build().also { p ->
                pool = p; p.setOnLoadCompleteListener { _, id, wrong -> if (wrong == 0) ready += id }
                // The kind that's chosen first, since that's the one that'll be heard.
                for (k in SoundKind.entries.sortedBy { it != store.settings.soundKind }) FILES[k.ordinal].forEachIndexed { i, f -> ids[k.ordinal][i] = p.load(app, f, 1) }
            }
        }.getOrNull()
    }

    /** Plays [what], at [rate] times its pace and pitch. [side]: from -1, all the way left, to 1. [of]: in this kind, and not the one that's chosen. */
    fun play(what: Sound, rate: Float, side: Float, of: SoundKind? = null) {
        if (store.settings.sounds == Loud.Off || what == Sound.NONE) return
        hand.post {
            // Whatever else is pressed, that's the end of showing one.
            hand.removeCallbacksAndMessages(this); load(); val now = SystemClock.uptimeMillis(); val again = what == Sound.MOVE && now - last < 170; if (what == Sound.MOVE) last = now
            // Quieter when an arrow's held down.
            strike(of ?: store.settings.soundKind, what, rate, side, if (again) .55f else 1f)
        }
    }

    private fun strike(kind: SoundKind, what: Sound, rate: Float, side: Float, much: Float) {
        // Quieter as well when something's playing.
        val loud = store.settings.sounds.loud * much * (if (store.nowPlaying.current?.isPlaying == true) .6f else 1f); val x = side.coerceIn(-1f, 1f) * .25f
        pool?.play(ids[kind.ordinal][what.ordinal], loud * minOf(1f, 1 - x), loud * minOf(1f, 1 + x), 1, 0, rate * (1 + (chance.nextFloat() - .5f) * .03f))
    }

    /** What [kind] is like: two steps, and an app opening. For whoever has just chosen it, or how loud it is. */
    fun show(kind: SoundKind) {
        hand.removeCallbacksAndMessages(this)
        if (store.settings.sounds != Loud.Off) hand.postAtTime({ show(kind, 0) }, this, SystemClock.uptimeMillis())
    }

    private fun show(kind: SoundKind, tries: Int) {
        load() ?: return; val now = SystemClock.uptimeMillis()
        // If they've only just been switched on, they're still being read.
        if (SHOWN.any { ids[kind.ordinal][it.first.ordinal] !in ready }) { if (tries < 60) hand.postAtTime({ show(kind, tries + 1) }, this, now + 50); return }
        for ((what, at) in SHOWN) hand.postAtTime({ strike(kind, what, 1f, 0f, 1f) }, this, now + at)
    }

    fun end() { hand.removeCallbacksAndMessages(null); hand.post { pool?.release(); pool = null }; thread.quitSafely() }

    companion object {
        /** What's heard of a kind when it's chosen, and after how many milliseconds. */
        val SHOWN = listOf(Sound.MOVE to 0, Sound.MOVE to 150, Sound.LAUNCH to 320)

        /** Each kind, in the order of [Sound]. */
        private val FILES = arrayOf(
            intArrayOf(R.raw.droplet_move, R.raw.droplet_edge, R.raw.droplet_tap, R.raw.droplet_open, R.raw.droplet_back, R.raw.droplet_launch, R.raw.droplet_on, R.raw.droplet_off, R.raw.droplet_lift, R.raw.droplet_drop),
            intArrayOf(R.raw.pebble_move, R.raw.pebble_edge, R.raw.pebble_tap, R.raw.pebble_open, R.raw.pebble_back, R.raw.pebble_launch, R.raw.pebble_on, R.raw.pebble_off, R.raw.pebble_lift, R.raw.pebble_drop),
            intArrayOf(R.raw.velvet_move, R.raw.velvet_edge, R.raw.velvet_tap, R.raw.velvet_open, R.raw.velvet_back, R.raw.velvet_launch, R.raw.velvet_on, R.raw.velvet_off, R.raw.velvet_lift, R.raw.velvet_drop)
        )
        init { check(FILES.size == SoundKind.entries.size && FILES.all { it.size == Sound.NONE.ordinal }) }
    }
}
