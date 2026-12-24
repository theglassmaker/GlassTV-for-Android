package com.glasstv.launcher.data

import android.content.Context

/**
 * Music and podcasts: which apps are for listening, and the row of what was last
 * played in them.
 */
object Listening {

    private val labels = HashMap<String, String>()

    private fun label(context: Context, pkg: String): String = synchronized(labels) {
        labels.getOrPut(pkg) {
            runCatching {
                val pm = context.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault("").replace(" ", "")
        }
    }

    /** Known by name, whatever they tell Android they are: GlassTV's own relatives. */
    fun isOurs(context: Context, pkg: String): Boolean = pkg == "com.glasscast.app" || label(context, pkg) in OURS
    private val OURS = setOf("GlassPlay", "GlassCast", "GlassBook")

    /** Apps that only play podcasts: everything they play counts as a podcast. */
    fun isPodcastApp(context: Context, pkg: String): Boolean = pkg in PODCAST_APPS || label(context, pkg) == "GlassCast"
    private val PODCAST_APPS = setOf(
        "com.glasscast.app", "au.com.shiftyjelly.pocketcasts", "com.google.android.apps.podcasts",
        "com.bambuna.podcastaddict", "fm.castbox.audiobook.radio.podcast", "app.podcast.cosmos",
        "com.apple.android.podcasts", "fm.player", "com.podbbang.podbbang"
    )

    /** What was last played, newest first: music as albums, with the album's cover, and episodes with how far in. */
    fun row(items: List<Watched>, installed: Set<String>): List<TvProgram> =
        items.filter { it.packageName in installed }.sortedByDescending { it.updatedAt }.take(20).map { it.toProgram() }
}
