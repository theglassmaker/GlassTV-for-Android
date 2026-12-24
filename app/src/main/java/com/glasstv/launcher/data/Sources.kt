package com.glasstv.launcher.data

/**
 * An app GlassTV reads shows from: whatever it shares with Android TV's home
 * screen (its Continue Watching entries and its own channel).
 *
 * The ones listed here come first everywhere: they lead Featured, always keep a
 * place in Continue Watching however busy other apps are, and are first in
 * Settings, Shows. Any other app that shares shows is used too, after them,
 * unless it's switched off there.
 */
class ShowSource(/** Every package it ships as. */ val packages: List<String>)

object Sources {

    val YouTube = ShowSource(listOf("com.google.android.youtube.tv", "com.google.android.youtube.tvunplugged", "com.google.android.youtube.tvkids", "com.amazon.firetv.youtube"))

    /** In the order they're shown and favored. */
    val pinned = listOf(
        YouTube,
        ShowSource(listOf("com.nuvio.tv", "com.nuvio.app")),
        ShowSource(listOf("com.apple.atve.androidtv.appletv", "com.apple.atve.amazon.appletv")),
        ShowSource(listOf("com.coupang.mobile.play"))
    )

    private val rank: Map<String, Int> = buildMap { pinned.forEachIndexed { i, s -> s.packages.forEach { put(it, i) } } }

    fun isPinned(pkg: String) = pkg in rank

    /** The ones above in their order; after them, everyone else. */
    fun rankOf(pkg: String): Int = rank[pkg] ?: pinned.size
}
