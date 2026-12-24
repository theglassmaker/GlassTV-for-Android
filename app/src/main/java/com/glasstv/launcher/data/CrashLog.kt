package com.glasstv.launcher.data

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * When GlassTV crashes, what went wrong is written to a file before the
 * app closes, and shown the next time it opens (and in Settings, About),
 * so it can be photographed off the screen instead of needing a computer.
 *
 * Two crashes within three minutes count as a loop: the notice then offers
 * to clear what's been watched and played, the likeliest cause of a crash
 * that comes back every time.
 */
object CrashLog {

    data class Report(val at: Long, val text: String, val inALoop: Boolean) {
        /** The error and where it happened in GlassTV's own code, short enough to read on a TV. */
        val summary: String
            get() {
                val lines = text.lines()
                val head = lines.firstOrNull().orEmpty()
                val ours = lines.filter { "com.glasstv" in it }.take(8)
                val causes = lines.filter { it.startsWith("Caused by") }.take(2)
                return (listOf(head) + causes + ours).distinct().joinToString("\n")
            }
        val time: String get() = SimpleDateFormat("MMM d, h:mm:ss a", Locale.getDefault()).format(Date(at))
    }

    private const val FILE = "last-crash.txt"
    private const val SEEN = "last-crash.seen"

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is Handler) return
        Thread.setDefaultUncaughtExceptionHandler(Handler(app, previous))
    }

    private class Handler(val context: Context, val previous: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, error: Throwable) {
            write(context, error, thread.name)
            previous?.uncaughtException(thread, error)
        }
    }

    /** Writes [error] down, for the next time GlassTV opens. */
    fun write(context: Context, error: Throwable, thread: String) {
        runCatching {
            val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
            val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
            val f = File(context.filesDir, FILE)
            val before = if (f.exists()) f.lastModified() else 0L
            val now = System.currentTimeMillis()
            val loop = now - before < 3 * 60_000L
            f.writeText(
                "at=$now\nloop=$loop\nversion=$version\ndevice=${Build.MODEL} Android ${Build.VERSION.RELEASE}\nthread=$thread\n---\n" + trace.take(16_000)
            )
            File(context.filesDir, SEEN).delete()
        }
    }

    /** The last crash, if it hasn't been dismissed yet. */
    fun pending(context: Context): Report? = if (File(context.filesDir, SEEN).exists()) null else last(context)

    /** The last crash, dismissed or not (Settings, About). */
    fun last(context: Context): Report? = runCatching {
        val f = File(context.filesDir, FILE)
        if (!f.exists()) return null
        val raw = f.readText()
        val head = raw.substringBefore("\n---\n")
        val body = raw.substringAfter("\n---\n", "")
        val fields = head.lines().mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        Report(fields["at"]?.toLongOrNull() ?: f.lastModified(), body, fields["loop"] == "true")
    }.getOrNull()

    fun dismiss(context: Context) {
        runCatching { File(context.filesDir, SEEN).writeText("1") }
    }
}
