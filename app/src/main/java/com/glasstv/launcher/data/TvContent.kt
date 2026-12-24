package com.glasstv.launcher.data

import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import androidx.core.content.ContextCompat

/**
 * One thing an app has put on the TV's home screen: a featured item from its
 * preview channel, or a Watch Next entry (something you're part way through,
 * the next episode, something new).
 */
data class TvProgram(
    val id: Long,
    val packageName: String,
    val title: String,
    /** "S2 · E4 · Episode title", or null. */
    val subtitle: String?,
    val description: String?,
    /** The widest art it offers: a 16:9 thumbnail or poster when there is one. */
    val landscapeArt: String?,
    /** A portrait poster, when that's all it has (or in addition). */
    val portraitArt: String?,
    /** What opens it: an intent: URI in the app's own scheme. */
    val intentUri: String?,
    /** 0..1, or null when it isn't something you're part way through. */
    val progress: Float?,
    val remainingMillis: Long?,
    val lastEngaged: Long,
    val weight: Int,
    /** Set for something GlassTV saw play (WatchHistory), so it can be removed from the row. */
    val historyKey: String? = null,
    /** Album, podcast or app art that's square: shown whole beside the title, not cropped to 16:9. */
    val squareArt: Boolean = false
)

/**
 * Reads what apps have published to Android's TV provider.
 *
 * The provider only shows another app's rows to a caller holding
 * READ_TV_LISTINGS (or a system launcher's permission), and refuses any
 * selection from a caller like us, so everything is read whole and sorted
 * here. A TV without the provider, or without the permission granted,
 * simply gives empty lists.
 *
 * Columns are read by name: they're the provider's stable SQL names.
 */
object TvContent {

    const val PERMISSION = "android.permission.READ_TV_LISTINGS"
    /** The older name some Android TV builds still check. */
    const val PERMISSION_EPG = "com.android.providers.tv.permission.READ_EPG_DATA"

    private const val MAX_WATCH_NEXT = 20

    private val WATCH_NEXT: Uri = Uri.parse("content://android.media.tv/watch_next_program")
    private val PREVIEW: Uri = Uri.parse("content://android.media.tv/preview_program")

    // TvContract aspect ratios: 0 16:9, 1 3:2, 2 4:3, 3 1:1, 4 2:3, 5 movie poster.
    private fun isLandscape(ratio: Int?) = ratio == null || ratio in 0..2

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, PERMISSION_EPG) == PackageManager.PERMISSION_GRANTED

    /** Everything apps have put in Watch Next, most recently touched first, once each. */
    fun watchNext(context: Context, installed: Set<String>): List<TvProgram> =
        read(context, WATCH_NEXT, installed)
            .sortedByDescending { it.lastEngaged }
            .distinctBy { it.packageName + "|" + it.title }

    /**
     * The Continue Watching row from [all] of Watch Next: most recent first,
     * at most six from any one app so a single busy app can't push the rest
     * out, and the ones in Sources always keep their latest two even when the row is full.
     */
    fun continueWatching(all: List<TvProgram>): List<TvProgram> {
        val perApp = HashMap<String, Int>()
        val fair = all.filter { p -> (perApp.merge(p.packageName, 1) { a, b -> a + b } ?: 1) <= 6 }
        val row = fair.take(MAX_WATCH_NEXT).toMutableList()
        for (source in Sources.pinned) {
            val have = row.count { it.packageName in source.packages }
            if (have >= 2) continue
            fair.filter { it.packageName in source.packages && it !in row }
                .take(2 - have)
                .forEach { row += it }
        }
        return row.sortedByDescending { it.lastEngaged }
    }

    /**
     * One row of featured shows across every app: each app's top items in
     * turn (one from each, then the second from each…), so no single app
     * fills the row. The named sources go first in every round, and
     * anything already in Continue Watching is left out so the two rows
     * never repeat each other (some apps share the same shows both ways).
     */
    fun featured(
        previews: Map<String, List<TvProgram>>,
        watching: List<TvProgram> = emptyList(),
        max: Int = 24
    ): List<TvProgram> {
        val seen = watching.mapTo(HashSet()) { it.packageName + "|" + it.title }
        val lists = previews.entries
            .sortedBy { Sources.rankOf(it.key) }
            .map { (_, list) -> list.filter { (it.packageName + "|" + it.title) !in seen } }
            .filter { it.isNotEmpty() }
        val out = ArrayList<TvProgram>()
        var round = 0
        while (out.size < max && lists.any { round < it.size }) {
            for (list in lists) {
                if (round < list.size && out.size < max) out += list[round]
            }
            round++
        }
        return out
    }

    /** Featured items per app, heaviest first, at most eight each. */
    fun previews(context: Context, installed: Set<String>): Map<String, List<TvProgram>> =
        read(context, PREVIEW, installed, browsableOnly = true)
            .groupBy { it.packageName }
            .mapValues { (_, list) -> list.sortedByDescending { it.weight }.take(8) }

    /**
     * What the provider last said, for Settings, Shows: how many rows each
     * table gave (before filtering), or why it gave none.
     */
    @Volatile var lastReport: String = "Not read yet"
        private set
    private val reports = HashMap<String, String>()

    private fun report(table: String, text: String) {
        synchronized(reports) {
            reports[table] = text
            lastReport = reports.entries.sortedBy { it.key }.joinToString("  ·  ") { "${it.key}: ${it.value}" }
        }
    }

    private fun read(
        context: Context,
        uri: Uri,
        installed: Set<String>,
        browsableOnly: Boolean = false
    ): List<TvProgram> {
        val table = if (uri == WATCH_NEXT) "Watch Next" else "Channels"
        var failure: String? = null
        val cursor: Cursor? = try {
            context.contentResolver.query(uri, null, null, null, null)
        } catch (e: Exception) {
            failure = e.javaClass.simpleName + (e.message?.let { ": " + it.take(80) } ?: "")
            null
        }
        if (cursor == null) {
            report(table, failure ?: if (hasPermission(context)) "no TV provider" else "no permission")
            return emptyList()
        }
        report(table, "${cursor.count} rows")

        val out = ArrayList<TvProgram>()
        cursor.use { c ->
            val col = Columns(c)
            while (c.moveToNext()) {
                val pkg = col.string(c, "package_name") ?: continue
                if (pkg !in installed) continue
                if (browsableOnly && col.int(c, "browsable") == 0) continue
                val title = col.string(c, "title")?.takeIf { it.isNotBlank() } ?: continue

                val poster = col.string(c, "poster_art_uri")
                val posterRatio = col.int(c, "poster_art_aspect_ratio")
                val thumb = col.string(c, "thumbnail_uri")
                val thumbRatio = col.int(c, "thumbnail_aspect_ratio")
                val landscape = when {
                    thumb != null && isLandscape(thumbRatio) -> thumb
                    poster != null && isLandscape(posterRatio) -> poster
                    else -> null
                }
                val portrait = when {
                    poster != null && !isLandscape(posterRatio) -> poster
                    thumb != null && !isLandscape(thumbRatio) -> thumb
                    else -> null
                }

                val season = col.string(c, "season_display_number")
                val episode = col.string(c, "episode_display_number")
                val episodeTitle = col.string(c, "episode_title")
                val subtitle = listOfNotNull(
                    season?.takeIf { it.isNotBlank() }?.let { "S$it" },
                    episode?.takeIf { it.isNotBlank() }?.let { "E$it" },
                    episodeTitle?.takeIf { it.isNotBlank() }
                ).joinToString(" · ").ifEmpty { null }

                val position = col.long(c, "last_playback_position_millis") ?: 0L
                val duration = col.long(c, "duration_millis") ?: 0L
                val progress = if (position > 0L && duration > 0L) {
                    (position.toFloat() / duration).coerceIn(0f, 1f)
                } else {
                    null
                }

                out += TvProgram(
                    id = col.long(c, "_id") ?: 0L,
                    packageName = pkg,
                    title = title,
                    subtitle = subtitle,
                    description = col.string(c, "short_description")?.takeIf { it.isNotBlank() },
                    landscapeArt = landscape,
                    portraitArt = portrait,
                    intentUri = col.string(c, "intent_uri"),
                    progress = progress,
                    remainingMillis = if (progress != null) (duration - position).coerceAtLeast(0L) else null,
                    lastEngaged = col.long(c, "last_engagement_time_utc_millis") ?: 0L,
                    weight = col.int(c, "weight") ?: 0
                )
            }
        }
        return out
    }

    /** Column lookup that tolerates a column a given TV doesn't have. */
    private class Columns(cursor: Cursor) {
        private val index = HashMap<String, Int>()

        init {
            for (i in 0 until cursor.columnCount) index[cursor.getColumnName(i)] = i
        }

        fun string(c: Cursor, name: String): String? {
            val i = index[name] ?: return null
            return if (c.isNull(i)) null else runCatching { c.getString(i) }.getOrNull()
        }

        fun long(c: Cursor, name: String): Long? {
            val i = index[name] ?: return null
            return if (c.isNull(i)) null else runCatching { c.getLong(i) }.getOrNull()
        }

        fun int(c: Cursor, name: String): Int? {
            val i = index[name] ?: return null
            return if (c.isNull(i)) null else runCatching { c.getInt(i) }.getOrNull()
        }
    }
}

/** "24 min left", "1 hr 5 min left". */
fun remainingLabel(millis: Long): String {
    val minutes = ((millis + 59_999L) / 60_000L).toInt()
    return when {
        minutes < 1 -> "Almost done"
        minutes < 60 -> "$minutes min left"
        minutes % 60 == 0 -> "${minutes / 60} hr left"
        else -> "${minutes / 60} hr ${minutes % 60} min left"
    }
}
