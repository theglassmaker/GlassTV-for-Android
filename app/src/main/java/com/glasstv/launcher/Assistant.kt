package com.glasstv.launcher

import android.app.Activity
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Opens the TV's assistant: Gemini, on a TV that has it, and Google Assistant on
 * one that hasn't yet.
 *
 * It takes a second or two to come up, over whatever is on the screen, and it may
 * open and close something on the way. So it's given time, and only when nothing
 * has come of it is the next way in tried. Nothing is started that Android has no
 * real answer to: a TV without one says so out loud, in a message of its own.
 */
class Assistant(private val activity: Activity, private val waiting: (Boolean) -> Unit, private val failed: () -> Unit) {

    private class Way(val id: String, val go: () -> Boolean)

    private val main = Handler(Looper.getMainLooper())
    private val prefs = activity.getSharedPreferences("glasstv", Context.MODE_PRIVATE)
    private var left: ArrayDeque<Way> = ArrayDeque()
    private var trying: Way? = null
    private var since = 0L

    /** Who would answer [i], if that's anybody real. */
    private fun answers(i: Intent): Boolean {
        val who = runCatching { activity.packageManager.resolveActivity(i, 0)?.activityInfo }.getOrNull() ?: return false
        return who.exported && who.packageName != "android" && !who.packageName.endsWith("frameworkpackagestubs")
    }

    private fun start(i: Intent): Boolean = answers(i) && activity.tryStart(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    /** How Google TV's own home screen asks for it. The number says that it's to listen. */
    private fun google() = Intent(Intent.ACTION_ASSIST).setPackage(GOOGLE).putExtra("search_type", 1)

    private fun ways() = listOf(
        Way("google") { start(google()) },
        // The way Android itself asks for it.
        Way("session") { runCatching { activity.showAssist(null) }.getOrDefault(false) },
        // Gemini's own page in Google TV's home screen, and its app.
        Way("chat") { start(chat()) },
        Way("gemini") { activity.launchPackage(GEMINI) },
        // Whatever another kind of TV has instead.
        Way("assist") { start(Intent(Intent.ACTION_ASSIST)) },
        Way("command") { start(Intent(Intent.ACTION_VOICE_COMMAND)) }
    )

    /** The assistant, listening. Asked again while it's on its way, that's the same time still. */
    fun talk() {
        if (trying != null && SystemClock.uptimeMillis() - since < TIME) return
        stop(); val known = prefs.getString(BY, null); val not = prefs.getStringSet(NOT, null).orEmpty(); heard(true); waiting(true)
        left = ArrayDeque(ways().sortedBy { if (it.id == known) 0 else if (it.id in not) 2 else 1 }); next()
    }

    /** The assistant, with [words] to answer. False if this TV has none that takes them. */
    fun ask(words: String): Boolean = start(google().putExtra("query", words)) || start(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, words))

    private fun next() {
        main.removeCallbacks(nothing); main.removeCallbacks(settled)
        val w = left.removeFirstOrNull(); trying = w; since = SystemClock.uptimeMillis()
        if (w == null) { stop(); failed(); return }
        if (w.go()) main.postDelayed(nothing, TIME) else next()
    }

    /** Nothing to be seen of it. If it has worked before, that's taken for a slow day and not for the wrong way in. */
    private val nothing = Runnable { val w = trying ?: return@Runnable; if (prefs.getString(BY, null) == w.id) stop() else next() }
    private val settled = Runnable { trying?.let { prefs.edit().putString(BY, it.id).apply() }; stop() }

    /** Something has come up over GlassTV. If it stays, it worked. */
    fun covered() { if (trying == null) return; main.removeCallbacks(settled); main.postDelayed(settled, BLINK) }
    /** GlassTV is in front again. Within a blink of leaving, something was only passing through, and there's still time for more. */
    fun back() { main.removeCallbacks(settled) }
    /** A window of the assistant's own, or its microphone: that's it. */
    fun seen() { if (trying != null) settled.run() }

    fun stop() { main.removeCallbacks(nothing); main.removeCallbacks(settled); if (trying != null || left.isNotEmpty()) waiting(false); trying = null; left.clear(); heard(false) }

    // Whether anything is recording. Android says that it is, and not what.
    private val audio = activity.getSystemService(AudioManager::class.java)
    private var hearing = false
    private val ear = object : AudioManager.AudioRecordingCallback() { override fun onRecordingConfigChanged(all: MutableList<AudioRecordingConfiguration>?) { if (!all.isNullOrEmpty()) seen() } }
    private fun heard(on: Boolean) { if (on == hearing) return; hearing = on; if (on) now = this else if (now === this) now = null; runCatching { if (on) audio?.registerAudioRecordingCallback(ear, main) else audio?.unregisterAudioRecordingCallback(ear) } }

    companion object {
        private const val BY = "geminiBy"
        private const val NOT = "geminiNot"
        private const val BLINK = 700L
        private const val TIME = 4_500L
        const val GOOGLE = "com.google.android.katniss"
        const val GEMINI = "com.google.android.apps.bard"

        /** The one that's waiting for something to come up. */
        private var now: Assistant? = null
        /** A window has opened, somewhere on the TV. */
        fun window(pkg: String?) { if (pkg == GOOGLE || pkg == GEMINI) now?.seen() }

        /** For when something opens, but it's the wrong thing: that way goes last from here on. False if there's none to put last yet. */
        fun another(c: Context): Boolean {
            val p = c.getSharedPreferences("glasstv", Context.MODE_PRIVATE); val way = p.getString(BY, null) ?: return false
            val not = p.getStringSet(NOT, null).orEmpty(); p.edit().remove(BY).putStringSet(NOT, if (not.size >= 5) setOf(way) else not + way).apply(); return true
        }

        /** What to call it: Google TV has a page for Gemini once it knows it. */
        fun name(c: Context): String = if (runCatching { c.packageManager.resolveActivity(chat(), 0) != null }.getOrDefault(false)) "Gemini" else "Google"
        private fun chat() = Intent("android.apps.tv.launcherx.GEMINI_CHAT").setPackage("com.google.android.apps.tv.launcherx")

        /** Whether there's an assistant here that takes typed words. */
        fun reads(c: Context): Boolean = runCatching { c.packageManager.resolveActivity(Intent(Intent.ACTION_ASSIST).setPackage(GOOGLE), 0) != null }.getOrDefault(false)
    }
}
