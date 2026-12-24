package com.glasstv.launcher.data

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.text.Normalizer

/** An app that can be handed words to look for, and how. */
class Taker(val packageName: String, private val make: (String) -> Intent) {
    /** What to open to find [words] there, as an address. */
    fun find(words: String): String = make(words).toUri(Intent.URI_INTENT_SCHEME)
}

/**
 * Looking for something: how well a name fits what was typed, and which apps can
 * be asked to look further.
 */
object Finding {

    /**
     * The apps on this TV that say they take a search. One kind doesn't say so, but
     * has a page on the web for it, and opens those itself.
     */
    fun takers(context: Context, apps: List<TvApp>): List<Taker> {
        val pm = context.packageManager; val here = apps.mapTo(HashSet()) { it.packageName }; val out = LinkedHashMap<String, Taker>()
        val say = runCatching { pm.queryIntentActivities(Intent(Intent.ACTION_SEARCH), 0) }.getOrDefault(emptyList())
        for (r in say) {
            val a = r.activityInfo ?: continue; if (!a.exported || a.permission != null || a.packageName !in here || a.packageName in NOT) continue
            out.getOrPut(a.packageName) { Taker(a.packageName) { w -> Intent(Intent.ACTION_SEARCH).setClassName(a.packageName, a.name).putExtra(SearchManager.QUERY, w) } }
        }
        for (p in Sources.YouTube.packages) if (p in here && p !in out) {
            fun page(w: String) = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(w))).setPackage(p)
            if (runCatching { pm.resolveActivity(page("a"), 0) }.getOrNull() != null) out[p] = Taker(p, ::page)
        }
        if (STORE in here) out[STORE] = Taker(STORE) { w -> Intent(Intent.ACTION_VIEW, Uri.parse("market://search?c=apps&q=" + Uri.encode(w))).setPackage(STORE) }
        return out.values.sortedBy { t -> Sources.rankOf(t.packageName) * 1000 + apps.indexOfFirst { it.packageName == t.packageName } }
    }

    private const val STORE = "com.android.vending"
    /** These take a search only for themselves. */
    private val NOT = setOf("com.android.settings", "com.android.tv.settings", "com.google.android.katniss", "com.google.android.tv.settings")

    /** [t] with nothing in it that isn't heard: no accents, no capitals. Korean comes apart into its letters, so half a syllable finds it too. */
    fun plain(t: String): String = Normalizer.normalize(t, Normalizer.Form.NFKD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }.lowercase().replace(APOSTROPHES, "").trim()
    private val APOSTROPHES = Regex("['’‘`]")

    /** How well [name] fits [words] (both [plain]): 0 not at all, 3 when it starts with them. */
    fun fits(name: String, words: String): Int {
        if (words.isEmpty() || name.isEmpty()) return 0
        if (name.startsWith(words)) return 3
        if (name.contains(" $words")) return 2
        return if (words.split(' ').filter { it.isNotEmpty() }.all { it in name }) 1 else 0
    }
}
