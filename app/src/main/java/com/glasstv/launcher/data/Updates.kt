package com.glasstv.launcher.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.IntentCompat
import com.glasstv.launcher.tryStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A GlassTV on GitHub, ready to be installed. */
class Release(val version: String, val notes: String, val apk: String, val size: Long, /** What the file has to add up to, when GitHub says. */ val sha: String?)

/**
 * Newer versions of GlassTV, from its page on GitHub.
 *
 * Twice a day at most it asks GitHub for the latest release, and compares its
 * number with this one's. Nothing is downloaded until you say so. What comes in is
 * checked against the sum GitHub gives for it, and then handed to Android, which
 * checks that it was made with the same key as the GlassTV that's here. The first
 * time, Android asks whether GlassTV may install anything at all.
 */
object Updates {

    /** Where it lives on GitHub: by its number, which stays the same if its name or mine ever changes, and by its name. */
    private val HOMES = listOf("repositories/1509375226", "repos/theglassmaker/GlassTV-for-Android")

    sealed interface State {
        data object Idle : State
        data object Looking : State
        /** This is the latest. */
        data object Latest : State
        class Found(val release: Release) : State
        class Loading(val release: Release, val done: Float) : State
        /** Android wants to be told first that GlassTV may do this. */
        class Asking(val release: Release) : State
        class Installing(val release: Release) : State
        class Failed(val why: String, val release: Release?) : State
    }

    var state: State by told(State.Idle)
        private set

    /** The newer one, if there is one. */
    val newer: Release? get() = when (val s = state) { is State.Found -> s.release; is State.Loading -> s.release; is State.Asking -> s.release; is State.Installing -> s.release; is State.Failed -> s.release; else -> null }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private fun prefs(c: Context) = c.getSharedPreferences("glasstv", Context.MODE_PRIVATE)
    fun current(c: Context): String = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull() ?: "0"

    // --------------------------------------------------------------- looking

    /** Looks, if it's been long enough. When GitHub couldn't be reached, that's half an hour. */
    fun due(c: Context) { val now = System.currentTimeMillis(); if (now - prefs(c).getLong(LOOKED, 0L) > 12 * 3_600_000L && now - tried > 30 * 60_000L) look(c, false) }
    private var tried = 0L

    /** Looks now. [asked]: somebody wants to know, so a failure is said too. */
    fun look(c: Context, asked: Boolean) {
        val s = state; if (s is State.Looking || s is State.Loading || s is State.Installing) return
        val before = s; state = State.Looking; tried = System.currentTimeMillis()
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { latest(c) } }; val it = r.getOrNull(); if (r.isSuccess) prefs(c).edit().putLong(LOOKED, System.currentTimeMillis()).apply()
            val on = goesOn; goesOn = false
            state = if (r.isFailure) (if (asked) State.Failed(UNREACHABLE, null) else before) else if (it != null && isNewer(it.version, current(c))) State.Found(it) else State.Latest
            if (on && state is State.Found) install(c)
        }
    }

    /** The version to be announced: a new one, once. */
    fun news(c: Context): String? { val v = (state as? State.Found)?.release?.version ?: return null; if (prefs(c).getString(TOLD, null) == v) return null; prefs(c).edit().putString(TOLD, v).apply(); return v }

    /** The version this has just become, once. */
    fun arrived(c: Context): String? { val now = current(c); val was = prefs(c).getString(WAS, null); if (was == now) return null; prefs(c).edit().putString(WAS, now).remove(GIVEN).apply(); file(c).listFiles()?.forEach { it.delete() }; return if (was == null || !isNewer(now, was)) null else now }

    private fun latest(c: Context): Release? {
        for (home in HOMES) {
            val conn = open("https://api.github.com/$home/releases/latest", c); try {
                val code = conn.responseCode; if (code == 404) continue; if (code != 200) error("GitHub said $code")
                val o = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }); val version = o.optString("tag_name").trim().trimStart('v', 'V'); val files = o.optJSONArray("assets") ?: return null
                for (i in 0 until files.length()) { val f = files.getJSONObject(i); if (f.optString("name").endsWith(".apk", true) && version.isNotEmpty()) return Release(version, plain(o.optString("body")), f.getString("browser_download_url"), f.optLong("size"), f.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase()) }
                return null
            } finally { conn.disconnect() }
        }
        return null
    }

    private fun open(url: String, c: Context) = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 12_000; readTimeout = 30_000; instanceFollowRedirects = true; setRequestProperty("Accept", if ("api." in url) "application/vnd.github+json" else "*/*"); setRequestProperty("User-Agent", "GlassTV/${current(c)}") }

    /** What's new, without the marks it's written with on GitHub. A heading keeps one, [HEAD], to be shown as one. */
    internal fun plain(t: String): String = t.replace(Regex("<[^>]*>|!\\[[^\\]]*]\\([^)]*\\)"), "").replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1").lines().map { l -> l.trim().replace(Regex("^#+\\s*"), HEAD).replace(Regex("^[-*]\\s+"), "• ").replace("**", "").replace("`", "") }.filter { it.isNotEmpty() && it != HEAD }.joinToString("\n")
    const val HEAD = "\u0001"

    /** 1.10 is newer than 1.9, and 1.1 is the same as 1.1.0. */
    internal fun isNewer(there: String, here: String): Boolean {
        fun parts(v: String) = v.split('.', '-', '_', ' ').mapNotNull { it.takeWhile(Char::isDigit).toIntOrNull() }
        val a = parts(there); val b = parts(here); for (i in 0 until maxOf(a.size, b.size)) { val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }; if (x != y) return x > y }
        return false
    }

    // ------------------------------------------------------------ installing

    private fun file(c: Context) = File(c.cacheDir, "updates")
    private fun file(c: Context, r: Release) = File(file(c).apply { mkdirs() }, "GlassTV-${r.version}.apk")

    /** Downloads the newer one, unless it's here already, and has Android install it. */
    fun install(c: Context) {
        val r = newer ?: return; if (state is State.Loading || state is State.Installing) return
        if (!c.packageManager.canRequestPackageInstalls()) { state = State.Asking(r); return }
        scope.launch {
            state = State.Loading(r, 0f)
            val got = withContext(Dispatchers.IO) { runCatching { val f = file(c, r); if (!whole(f, r)) download(c, r, f); f } }
            val f = got.getOrNull(); if (f == null) { state = State.Failed(got.exceptionOrNull()?.message?.takeIf { it.endsWith(".") } ?: "The download didn’t finish.", r); return@launch }
            state = State.Installing(r); val given = withContext(Dispatchers.IO) { runCatching { hand(c, f) } }; if (given.isFailure) state = State.Failed("Android wouldn’t take the update.", r)
        }
    }

    /** Where Android asks whether GlassTV may install its own updates. */
    fun allow(c: Context) { prefs(c).edit().putLong(ASKED, System.currentTimeMillis()).apply(); val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); if (!c.tryStart(Intent(i).setData(Uri.parse("package:${c.packageName}")))) c.tryStart(i) || c.tryStart(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    /**
     * GlassTV is in front again. If that's from there, and it's allowed now, on with it.
     * Some TVs close an app when it's allowed something, and then it starts over: true if so.
     */
    fun back(c: Context): Boolean {
        val s = state; val asked = prefs(c).getLong(ASKED, 0L)
        // Left at Android's own question, without an answer: it can be asked again.
        if (s is State.Installing && confirming) { confirming = false; state = State.Found(s.release) }
        if (asked == 0L || !c.packageManager.canRequestPackageInstalls()) return false
        prefs(c).edit().remove(ASKED).apply(); if (s is State.Asking) { state = State.Found(s.release); install(c); return false }
        if (s !is State.Idle || System.currentTimeMillis() - asked > 15 * 60_000L) return false
        goesOn = true; look(c, true); return true
    }
    private var goesOn = false
    private var confirming = false

    private fun sum(f: File): String { val d = MessageDigest.getInstance("SHA-256"); f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }; return d.digest().joinToString("") { "%02x".format(it) } }
    private fun whole(f: File, r: Release) = f.exists() && (r.size <= 0 || f.length() == r.size) && (r.sha == null || sum(f) == r.sha)

    private fun download(c: Context, r: Release, f: File) {
        // Only ever one of them on the TV.
        f.parentFile?.listFiles()?.forEach { it.delete() }; val conn = open(r.apk, c)
        try {
            if (conn.responseCode !in 200..299) error(UNREACHABLE); val all = conn.contentLengthLong.takeIf { it > 0 } ?: r.size; var done = 0L; var said = -1
            conn.inputStream.use { i -> f.outputStream().use { o -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); done += n; val p = if (all > 0) (done * 50 / all).toInt() else 0; if (p != said) { said = p; state = State.Loading(r, p / 50f) } } } }
        } finally { conn.disconnect() }
        if (!whole(f, r)) { f.delete(); error("What came in isn’t what’s on GitHub, so it wasn’t installed.") }
    }

    /** Gives it to Android. GlassTV may replace itself without another question from Android 12 on. */
    private fun hand(c: Context, f: File) {
        val into = c.packageManager.packageInstaller; val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(c.packageName); setSize(f.length()); if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED) }
        val id = into.createSession(p); prefs(c).edit().putLong(GIVEN, System.currentTimeMillis()).apply(); confirming = false
        into.openSession(id).use { s -> s.openWrite("GlassTV", 0, f.length()).use { o -> f.inputStream().use { it.copyTo(o) }; s.fsync(o) }; s.commit(told(c, id)) }
    }

    private fun told(c: Context, id: Int): IntentSender = PendingIntent.getBroadcast(c, id, Intent(c, Installed::class.java), PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)).intentSender

    /** What Android says of it. When it goes well there's nobody left to hear it: this GlassTV is gone by then. */
    class Installed : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val r = newer
            when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> { confirming = true; val ask = IntentCompat.getParcelableExtra(i, Intent.EXTRA_INTENT, Intent::class.java); if (ask == null || !c.tryStart(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) state = State.Failed("This TV has no installer.", r) }
                PackageInstaller.STATUS_SUCCESS -> state = State.Latest
                PackageInstaller.STATUS_FAILURE_ABORTED -> { state = if (r != null) State.Found(r) else State.Idle }
                PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> { state = State.Failed("This one isn’t made for this TV.", r) }
                PackageInstaller.STATUS_FAILURE_CONFLICT -> { state = State.Failed("It was made with another key than the GlassTV on this TV. Back up, uninstall this one, and install the new one by hand.", r) }
                PackageInstaller.STATUS_FAILURE_STORAGE -> { state = State.Failed("There isn’t enough room on this TV.", r) }
                else -> { state = State.Failed("Android wouldn’t take the update.", r) }
            }
        }
    }

    /** Whether GlassTV has just been replaced by a newer one, and should come back up by itself. */
    fun reopens(c: Context): Boolean { val p = prefs(c); return System.currentTimeMillis() - p.getLong(GIVEN, 0L) < 15 * 60_000L && p.getString(WAS, null).let { it != null && it != current(c) } }

    private const val UNREACHABLE = "GitHub can’t be reached right now."
    private const val LOOKED = "updateLooked"
    private const val TOLD = "updateTold"
    private const val WAS = "versionWas"
    private const val GIVEN = "updateGiven"
    private const val ASKED = "updateAsked"
}
