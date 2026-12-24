package com.glasstv.launcher.stage

import android.content.pm.ApplicationInfo
import com.glasstv.launcher.data.Folder
import com.glasstv.launcher.data.Forecast
import com.glasstv.launcher.data.HomeLayout
import com.glasstv.launcher.data.LauncherStore
import com.glasstv.launcher.data.Playing
import com.glasstv.launcher.data.RowKind
import com.glasstv.launcher.data.TvApp
import com.glasstv.launcher.data.TvInput
import com.glasstv.launcher.data.TvProgram
import com.glasstv.launcher.data.remainingLabel
import com.glasstv.launcher.look.Hues

/** What something on the home screen is, which is also how it's drawn. */
enum class Kind { APP, FOLDER, INPUT, CARD, COVER, PILL }

/** One thing the remote can be on. It never changes: a change makes a new one, and [key] says it's the same thing still. */
class Item(
    val key: String, val kind: Kind, val name: String, val line: String = "",
    /** Its colors, as far as they're known without its picture. */
    val hues: Hues = Hues.OWN,
    val app: TvApp? = null, val program: TvProgram? = null, val input: TvInput? = null, val folder: Folder? = null, val inside: List<TvApp> = emptyList(),
    /** The address of its picture, how much of it has been watched, and whether it's what's playing. */
    val art: String? = null, val done: Float = -1f, val playing: Boolean = false,
    /** What's said above the dock while the remote is on it: a small line, a big one and one under it, and the picture behind them. */
    val over: String? = null, val title: String = name, val about: String = "", val behind: String? = null,
    /** The show that is, when it's an app that's showing one off. */
    val shown: TvProgram? = null
)

/** Things side by side. [grid]: which line of All Apps it is, or -1. */
class Row(val id: String, val title: String?, val items: List<Item>, val grid: Int = -1) { val dock get() = id == DOCK; companion object { const val DOCK = "dock" } }

/** Everything on the home screen, as it is right now. Made on the main thread, and shown on the stage's. */
class Scene(val rows: List<Row>, val now: Playing?, val forecast: Forecast?, val columns: Int, val apps: Map<String, TvApp>) {

    companion object {
        fun of(store: LauncherStore): Scene {
            val l = store.layout; val apps = store.apps; val byPackage = apps.associateBy { it.packageName }; val now = store.nowPlaying.current; val columns = store.settings.tileSize.columns
            val rows = ArrayList<Row>()
            for (row in l.rows) {
                if (!row.visible) continue
                when (row.kind) {
                    RowKind.TopRow -> rows.add(0, Row(Row.DOCK, null, dock(l, byPackage).map { tile(store, it.first, it.second, it.third, byPackage) }))
                    RowKind.ContinueWatching -> cards(store, "watching", row.kind.label, store.watchNext, byPackage, now)?.let { rows += it }
                    RowKind.Featured -> cards(store, "featured", row.kind.label, store.featured, byPackage, now)?.let { rows += it }
                    RowKind.Family -> store.familyRows.forEach { f -> cards(store, "f:" + f.key, f.title, f.items, byPackage, now)?.let { rows += it } }
                    RowKind.Listening -> store.listeningRows().forEach { f -> cards(store, "l:" + f.key, f.title, f.items, byPackage, now)?.let { rows += it } }
                    RowKind.Inputs -> if (store.inputs.isNotEmpty()) rows += Row("inputs", row.kind.label, store.inputs.map { Item("in:" + it.id, Kind.INPUT, it.label, it.kind, input = it) })
                    RowKind.Video, RowKind.Music, RowKind.Games -> { val c = categoryOf(row.kind); val list = ordered(apps, l).filter { it.category == c }; if (list.isNotEmpty()) rows += Row(row.kind.name, row.kind.label, list.map { app(store, it, row.kind.name + ":") }) }
                    RowKind.AllApps -> grid(apps, l).chunked(columns).forEachIndexed { i, line -> rows += Row("all$i", if (i == 0) row.kind.label else null, line.map { app(store, it, "") }, i) }
                }
            }
            return Scene(rows.filter { it.items.isNotEmpty() }, now, store.forecast, columns, byPackage)
        }

        // ------------------------------------------------- what's where

        fun categoryOf(kind: RowKind) = when (kind) { RowKind.Video -> ApplicationInfo.CATEGORY_VIDEO; RowKind.Music -> ApplicationInfo.CATEGORY_AUDIO; else -> ApplicationInfo.CATEGORY_GAME }

        /** Every app in your order: A to Z until you move something, then the order you made, with apps installed since at the end. */
        fun ordered(apps: List<TvApp>, l: HomeLayout): List<TvApp> {
            val alpha = apps.filter { it.packageName !in l.hidden }.sortedBy { (l.renamed[it.packageName] ?: it.label).lowercase() }
            if (l.order.isEmpty()) return alpha
            val rank = HashMap<String, Int>(); l.order.forEachIndexed { i, p -> rank[p] = i }
            val (known, fresh) = alpha.partition { it.packageName in rank }
            return known.sortedBy { rank[it.packageName] } + fresh
        }

        private fun docked(l: HomeLayout, pkg: String) = pkg in l.topRow || l.folders.values.any { f -> pkg in f.apps && (HomeLayout.FOLDER_PREFIX + f.id) in l.topRow }

        /** All Apps: without the dock's, while the dock is showing. An app is in one place. */
        fun grid(apps: List<TvApp>, l: HomeLayout): List<TvApp> { val all = ordered(apps, l); return if (l.rows.any { it.kind == RowKind.TopRow && it.visible }) all.filterNot { docked(l, it.packageName) } else all }

        /** The dock: each entry, with its app or its folder. */
        fun dock(l: HomeLayout, byPackage: Map<String, TvApp>): List<Triple<String, TvApp?, Folder?>> = l.topRow.mapNotNull { e ->
            val f = l.folderOf(e)
            when { f != null -> Triple(e, null, f); l.isFolderEntry(e) -> null; else -> byPackage[e]?.takeIf { it.packageName !in l.hidden }?.let { Triple(e, it, null) } }
        }

        // ------------------------------------------------- what each one is

        private fun tile(store: LauncherStore, entry: String, app: TvApp?, folder: Folder?, byPackage: Map<String, TvApp>): Item {
            if (folder != null) { val inside = folder.apps.mapNotNull { byPackage[it] }.filter { it.packageName !in store.layout.hidden }; return Item(entry, Kind.FOLDER, folder.name, hues = inside.firstOrNull()?.hues ?: Hues.OWN, folder = folder, inside = inside, over = "Folder", about = if (inside.size == 1) "1 app" else "${inside.size} apps") }
            val a = app!!; val label = store.labelOf(a)
            // What the app is showing off, or else what you were last watching in it.
            val p = store.previews[a.packageName]?.firstOrNull { it.landscapeArt != null } ?: store.watchNext.firstOrNull { it.packageName == a.packageName && it.landscapeArt != null && !it.squareArt } ?: store.previews[a.packageName]?.firstOrNull()
            return if (p == null || !store.settings.previews) app(store, a, "") else Item(entry, Kind.APP, label, hues = a.hues, app = a, over = label, title = p.title, about = lineOf(p, null), behind = p.landscapeArt, shown = p)
        }

        fun app(store: LauncherStore, a: TvApp, before: String) = Item(before + a.packageName, Kind.APP, store.labelOf(a), hues = a.hues, app = a)

        private fun cards(store: LauncherStore, id: String, title: String, programs: List<TvProgram>, byPackage: Map<String, TvApp>, now: Playing?): Row? {
            val items = programs.filter { it.packageName !in store.layout.hidden && it.packageName in byPackage }.map { p ->
                val a = byPackage[p.packageName]; val square = p.squareArt || p.landscapeArt == null && p.portraitArt != null && id[1] == ':'
                val on = now != null && now.packageName == p.packageName && (now.title.equals(p.title, true) || now.artist.equals(p.title, true) || now.title.equals(p.subtitle, true))
                val name = a?.let(store::labelOf)
                Item("$id/${p.packageName}/${p.title}", if (square) Kind.COVER else Kind.CARD, p.title, lineOf(p, name), a?.hues ?: Hues.OWN, a, p, art = if (square) p.portraitArt ?: p.landscapeArt else p.landscapeArt ?: p.portraitArt, done = p.progress ?: -1f, playing = on,
                    over = name, about = lineOf(p, null), behind = p.landscapeArt.takeIf { !square && store.settings.previews })
            }.distinctBy { it.key }
            return if (items.isEmpty()) null else Row(id, title, items)
        }

        /** A show that isn't on the home screen right now, as a card. */
        fun show(store: LauncherStore, p: TvProgram, a: TvApp?, before: String): Item { val name = a?.let(store::labelOf); return Item("$before/${p.packageName}/${p.title}", if (p.squareArt || p.landscapeArt == null && p.portraitArt != null) Kind.COVER else Kind.CARD, p.title, lineOf(p, name), a?.hues ?: Hues.OWN, a, p, art = p.landscapeArt ?: p.portraitArt, done = p.progress ?: -1f, over = name) }

        private val NUMBERED = Regex("^(S\\d+)?\\s*·?\\s*(E\\d+)?")

        /** One line about it: which episode, or whose it is, and how much is left. */
        fun lineOf(p: TvProgram, app: String?): String {
            val number = p.subtitle?.let { NUMBERED.find(it)?.value }?.replace(" · ", " ")?.trim()?.takeIf { it.isNotEmpty() }
            val left = p.remainingMillis?.let(::remainingLabel)
            val first = number ?: if (p.squareArt || app == null) p.subtitle else app
            return listOfNotNull(first?.replace(" · ", ", "), left).joinToString(", ").ifEmpty { app ?: "" }
        }
    }
}
