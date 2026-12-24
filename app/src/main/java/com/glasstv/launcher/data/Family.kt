package com.glasstv.launcher.data

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri

/**
 * The Glass family's sharing contract, v1: how an app hands GlassTV rows of
 * its own. It's written down for other apps in GLASS-FAMILY.md.
 *
 * An app that takes part declares a read-only ContentProvider with this
 * intent-filter action, at the authority "<its package>.glassfamily":
 *
 *     <provider
 *         android:name=".family.GlassFamilyProvider"
 *         android:authorities="${applicationId}.glassfamily"
 *         android:exported="true">
 *         <intent-filter>
 *             <action android:name="com.glassfamily.action.SHARE" />
 *         </intent-filter>
 *     </provider>
 *
 * and answers a query on content://<authority>/items with one cursor row
 * per item, in these columns. Items with the same [ROW] make one row on the
 * TV, titled with it, rows ordered by [ROW_ORDER], items in cursor order.
 * The same constants are in the GlassFamily.kt each app copies in.
 */
object GlassFamily {
    const val ACTION_SHARE = "com.glassfamily.action.SHARE"
    const val PATH_ITEMS = "items"
    const val VERSION = 1

    /** The row's title: "Continue Listening", "Recently Played", "New Episodes"… */
    const val ROW = "row"
    /** Where the row goes among the app's rows, lowest first. */
    const val ROW_ORDER = "row_order"
    const val ID = "id"
    const val TITLE = "title"
    const val SUBTITLE = "subtitle"
    /** An https URL (or a content URI the app has made readable). */
    const val ART = "art"
    /** "square" (albums, podcasts), "wide" (16:9) or "poster" (2:3). */
    const val SHAPE = "shape"
    /** Intent.toUri(Intent.URI_INTENT_SCHEME): what OK opens, explicit to the app's own activity. */
    const val INTENT = "intent"
    /** 0..1, or null when it isn't something part way through. */
    const val PROGRESS = "progress"
    const val REMAINING_MS = "remaining_ms"
    const val UPDATED_AT = "updated_at"

    val COLUMNS = arrayOf(ROW, ROW_ORDER, ID, TITLE, SUBTITLE, ART, SHAPE, INTENT, PROGRESS, REMAINING_MS, UPDATED_AT)
}

/** One row a family app gave the TV. */
data class FamilyRow(
    val key: String,
    val packageName: String,
    val title: String,
    val items: List<TvProgram>,
    /** True when the app shared it; false when GlassTV built it from what played. */
    val shared: Boolean
)

/**
 * Finding the family and reading what it shares.
 *
 * Family means apps that answer the contract above, plus, until they do,
 * the family's own audio apps, by name: for
 * those GlassTV builds Recently Played or Continue Listening itself, from
 * what it saw play (ListenHistory).
 */
object Family {

    /** The family's audio apps, by the names they go by. */
    private val AUDIO_NAMES = setOf("GlassPlay", "GlassCast", "GlassBook")
    private val KNOWN_AUDIO = setOf("com.glasscast.app")

    private val labels = HashMap<String, String>()

    private fun label(context: Context, pkg: String): String = synchronized(labels) {
        labels.getOrPut(pkg) {
            runCatching {
                val pm = context.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault("")
        }
    }

    fun isAudioFamily(context: Context, pkg: String): Boolean =
        pkg in KNOWN_AUDIO || label(context, pkg).replace(" ", "") in AUDIO_NAMES

    /** Apps that only play podcasts: everything they play counts as a podcast. */
    fun isPodcastApp(context: Context, pkg: String): Boolean =
        pkg in PODCAST_APPS || label(context, pkg).replace(" ", "") == "GlassCast"

    private val PODCAST_APPS = setOf(
        "com.glasscast.app", "au.com.shiftyjelly.pocketcasts", "com.google.android.apps.podcasts",
        "com.bambuna.podcastaddict", "fm.castbox.audiobook.radio.podcast", "app.podcast.cosmos",
        "com.apple.android.podcasts", "fm.player", "com.podbbang.podbbang"
    )

    /** Apps answering the contract: package to authority. */
    fun sharers(context: Context): Map<String, String> = runCatching {
        context.packageManager.queryIntentContentProviders(Intent(GlassFamily.ACTION_SHARE), 0)
            .mapNotNull { r -> r.providerInfo?.let { it.packageName to it.authority.substringBefore(';') } }
            .filter { it.first != context.packageName }
            .toMap()
    }.getOrDefault(emptyMap())

    /** Everything every sharing app offers, as rows. Off the main thread. */
    fun read(context: Context, installed: Set<String>): List<FamilyRow> {
        val out = ArrayList<FamilyRow>()
        for ((pkg, authority) in sharers(context)) {
            if (pkg !in installed) continue
            val uri = Uri.parse("content://$authority/${GlassFamily.PATH_ITEMS}")
            val cursor: Cursor = runCatching { context.contentResolver.query(uri, null, null, null, null) }.getOrNull() ?: continue
            val rows = LinkedHashMap<String, Pair<Int, ArrayList<TvProgram>>>()
            cursor.use { c ->
                fun col(name: String) = c.getColumnIndex(name)
                val iRow = col(GlassFamily.ROW); val iOrder = col(GlassFamily.ROW_ORDER); val iId = col(GlassFamily.ID)
                val iTitle = col(GlassFamily.TITLE); val iSub = col(GlassFamily.SUBTITLE); val iArt = col(GlassFamily.ART)
                val iShape = col(GlassFamily.SHAPE); val iIntent = col(GlassFamily.INTENT); val iProg = col(GlassFamily.PROGRESS)
                val iRem = col(GlassFamily.REMAINING_MS); val iUpd = col(GlassFamily.UPDATED_AT)
                fun str(i: Int) = if (i < 0 || c.isNull(i)) null else c.getString(i)?.takeIf { it.isNotBlank() }
                while (c.moveToNext()) {
                    val row = str(iRow) ?: continue
                    val title = str(iTitle) ?: continue
                    val shape = str(iShape) ?: "square"
                    val art = str(iArt)
                    val program = TvProgram(
                        id = -abs64(pkg + (str(iId) ?: title)),
                        packageName = pkg,
                        title = title,
                        subtitle = str(iSub),
                        description = null,
                        landscapeArt = if (shape == "wide") art else null,
                        portraitArt = if (shape != "wide") art else null,
                        intentUri = str(iIntent),
                        progress = if (iProg < 0 || c.isNull(iProg)) null else c.getFloat(iProg).coerceIn(0f, 1f),
                        remainingMillis = if (iRem < 0 || c.isNull(iRem)) null else c.getLong(iRem),
                        lastEngaged = if (iUpd < 0 || c.isNull(iUpd)) 0L else c.getLong(iUpd),
                        weight = 0,
                        squareArt = shape == "square"
                    )
                    val order = if (iOrder < 0 || c.isNull(iOrder)) rows.size else c.getInt(iOrder)
                    rows.getOrPut(row) { order to ArrayList() }.second += program
                }
            }
            rows.entries.sortedBy { it.value.first }.forEach { (title, v) ->
                if (v.second.isNotEmpty()) out += FamilyRow("$pkg|$title", pkg, title, v.second.take(20), shared = true)
            }
        }
        return out
    }

    /**
     * Music and podcasts from what GlassTV saw play, in any audio app that
     * doesn't share its own rows (or not yet): one Recently Played row,
     * or a Music row and a Podcasts row. Newest first; music as albums, with
     * the album cover; episodes with how far in.
     */
    fun listeningRows(
        items: List<Watched>,
        sharing: Set<String>,
        installed: Set<String>,
        hidden: Set<String>,
        together: Boolean,
        isPodcast: (Watched) -> Boolean
    ): List<FamilyRow> {
        val list = items
            .filter { it.packageName !in sharing && it.packageName in installed && it.packageName !in hidden }
            .sortedByDescending { it.updatedAt }
        if (list.isEmpty()) return emptyList()
        if (together) {
            return listOf(FamilyRow("listen|all", list.first().packageName, "Recently Played", list.take(20).map { it.toProgram() }, shared = false))
        }
        val (podcasts, music) = list.partition(isPodcast)
        return listOfNotNull(
            music.takeIf { it.isNotEmpty() }?.let { FamilyRow("listen|music", it.first().packageName, "Music", it.take(20).map { w -> w.toProgram() }, shared = false) },
            podcasts.takeIf { it.isNotEmpty() }?.let { FamilyRow("listen|podcasts", it.first().packageName, "Podcasts", it.take(20).map { w -> w.toProgram() }, shared = false) }
        )
    }

    private fun abs64(s: String): Long = (s.hashCode().toLong() and 0x7fffffffL) + 1
}
