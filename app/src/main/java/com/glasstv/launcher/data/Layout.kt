package com.glasstv.launcher.data

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** A folder on the Top Row: a name and the apps in it, in order. */
data class Folder(val id: String, val name: String, val apps: List<String>)

/** One row the person can show, hide and reorder. */
data class RowSpec(val kind: RowKind, val visible: Boolean)

/**
 * Everything about how the home screen is arranged, as one value that never
 * changes: the dock (apps and folders), the folders, hidden apps, renamed apps,
 * locked apps and the rows. Every change makes a new one.
 *
 * Saved as one JSON document. A Top Row entry is a package name, or
 * "folder:<id>" for a folder.
 *
 * [order] is the order of every app in All Apps once you've moved one (the
 * way: pick it up, move it, put it down). Until then it's A to Z,
 * and an app installed later joins at the end.
 */
data class HomeLayout(
    val topRow: List<String> = emptyList(),
    val topRowChosen: Boolean = false,
    val folders: Map<String, Folder> = emptyMap(),
    val hidden: Set<String> = emptySet(),
    val renamed: Map<String, String> = emptyMap(),
    val locked: Set<String> = emptySet(),
    val pinHash: String? = null,
    val rows: List<RowSpec> = DEFAULT_ROWS,
    /** All Apps in the order you've arranged them; empty means A to Z. Apps not in it go at the end. */
    val order: List<String> = emptyList()
) {
    fun isFolderEntry(entry: String) = entry.startsWith(FOLDER_PREFIX)
    fun folderOf(entry: String): Folder? = if (isFolderEntry(entry)) folders[entry.removePrefix(FOLDER_PREFIX)] else null
    fun inTopRow(pkg: String) = pkg in topRow
    companion object {
        const val FOLDER_PREFIX = "folder:"

        val DEFAULT_ROWS = listOf(
            RowSpec(RowKind.TopRow, true),
            RowSpec(RowKind.ContinueWatching, true),
            RowSpec(RowKind.Listening, true),
            RowSpec(RowKind.Featured, true),
            RowSpec(RowKind.Family, true),
            RowSpec(RowKind.Inputs, true),
            RowSpec(RowKind.Video, false),
            RowSpec(RowKind.Music, false),
            RowSpec(RowKind.Games, false),
            RowSpec(RowKind.AllApps, true)
        )
    }
}

/** Holds the layout and saves every change. */
class LayoutStore(private val prefs: SharedPreferences) {

    var layout: HomeLayout by told(load())
        private set

    private fun update(change: (HomeLayout) -> HomeLayout) {
        val next = change(layout)
        if (next == layout) return
        layout = next
        prefs.edit().putString(KEY, encode(next)).apply()
    }

    // ------------------------------------------------------------ Top Row

    fun seedTopRow(pkgs: List<String>) = update { it.copy(topRow = pkgs, topRowChosen = true) }

    fun addToTopRow(pkg: String) = update {
        if (pkg in it.topRow) it else it.copy(topRow = it.topRow + pkg, topRowChosen = true)
    }

    fun removeFromTopRow(entry: String) = update { it.copy(topRow = it.topRow - entry, topRowChosen = true) }

    /**
     * Swaps [entry] with its visible neighbour, so an uninstalled or hidden
     * app sitting between them in the saved list never makes a press do
     * nothing. Returns the entry's new visible index.
     */
    fun move(entry: String, delta: Int, visible: List<String>): Int {
        val from = visible.indexOf(entry)
        val to = from + delta
        if (from < 0 || to !in visible.indices) return from
        update {
            val list = it.topRow.toMutableList()
            val a = list.indexOf(visible[from])
            val b = list.indexOf(visible[to])
            if (a < 0 || b < 0) return@update it
            list[a] = visible[to]
            list[b] = visible[from]
            it.copy(topRow = list, topRowChosen = true)
        }
        return to
    }

    /**
     * Puts [pkg] on the Top Row just before whatever is at [at] in [visible] (the
     * Top Row as shown), or at the end. Out of any folder first: an app is in one
     * place on the Top Row.
     */
    fun placeInTopRow(pkg: String, at: Int, visible: List<String>) = update {
        val folders = it.folders.mapValues { (_, f) -> if (pkg in f.apps) f.copy(apps = f.apps - pkg) else f }
        val emptied = folders.filterValues { f -> f.apps.isEmpty() }.keys
        val list = it.topRow.filterNot { e -> e == pkg || e.removePrefix(HomeLayout.FOLDER_PREFIX) in emptied && it.isFolderEntry(e) }.toMutableList()
        val anchor = visible.filter { e -> e != pkg }.getOrNull(at)
        val i = anchor?.let { a -> list.indexOf(a) }?.takeIf { x -> x >= 0 } ?: list.size
        list.add(i, pkg)
        it.copy(topRow = list, folders = folders - emptied, topRowChosen = true)
    }

    // ------------------------------------------------------------ All Apps order

    fun setOrder(order: List<String>) = update { it.copy(order = order) }

    /** Back to A to Z. */
    fun resetOrder() = update { it.copy(order = emptyList()) }

    // ------------------------------------------------------------ folders

    /** Makes a folder from [pkg], in the app's place on the Top Row (or at its end). Returns its id. */
    fun newFolder(name: String, pkg: String): String {
        val id = System.currentTimeMillis().toString(36)
        update {
            val entry = HomeLayout.FOLDER_PREFIX + id
            val folders = removeFromAllFolders(it.folders, pkg) + (id to Folder(id, name, listOf(pkg)))
            val index = it.topRow.indexOf(pkg)
            val row = if (index >= 0) {
                it.topRow.toMutableList().also { list -> list[index] = entry }
            } else {
                it.topRow + entry
            }
            it.copy(folders = folders, topRow = row, topRowChosen = true)
        }
        return id
    }

    fun addToFolder(folderId: String, pkg: String) = update {
        val folder = it.folders[folderId] ?: return@update it
        if (pkg in folder.apps) return@update it
        val folders = removeFromAllFolders(it.folders, pkg) + (folderId to folder.copy(apps = folder.apps + pkg))
        it.copy(folders = folders, topRow = it.topRow - pkg, topRowChosen = true)
    }

    /** Takes [pkg] out of its folder and puts it on the Top Row right after the folder. */
    fun removeFromFolder(folderId: String, pkg: String) = update {
        val folder = it.folders[folderId] ?: return@update it
        val entry = HomeLayout.FOLDER_PREFIX + folderId
        val row = it.topRow.toMutableList()
        val at = row.indexOf(entry)
        if (pkg !in row) row.add(if (at >= 0) at + 1 else row.size, pkg)
        val left = folder.apps - pkg
        if (left.isEmpty()) {
            // The last app out takes the folder with it.
            row.remove(entry)
            it.copy(folders = it.folders - folderId, topRow = row)
        } else {
            it.copy(folders = it.folders + (folderId to folder.copy(apps = left)), topRow = row)
        }
    }

    fun renameFolder(folderId: String, name: String) = update {
        val folder = it.folders[folderId] ?: return@update it
        it.copy(folders = it.folders + (folderId to folder.copy(name = name.ifBlank { folder.name })))
    }

    /** Every folder gone from the row (used when the Top Row is reset). */
    fun clearFolders() = update { it.copy(folders = emptyMap(), topRow = it.topRow.filterNot { e -> it.isFolderEntry(e) }) }

    /** Deletes the folder; its apps go back onto the Top Row where it was. */
    fun deleteFolder(folderId: String) = update {
        val folder = it.folders[folderId] ?: return@update it
        val entry = HomeLayout.FOLDER_PREFIX + folderId
        val row = it.topRow.toMutableList()
        val at = row.indexOf(entry)
        if (at >= 0) {
            row.removeAt(at)
            row.addAll(at, folder.apps.filter { pkg -> pkg !in row })
        }
        it.copy(folders = it.folders - folderId, topRow = row)
    }

    private fun removeFromAllFolders(folders: Map<String, Folder>, pkg: String): Map<String, Folder> =
        folders.mapValues { (_, f) -> if (pkg in f.apps) f.copy(apps = f.apps - pkg) else f }

    // ------------------------------------------------------------ apps

    fun hide(pkg: String) = update { it.copy(hidden = it.hidden + pkg) }
    fun unhide(pkg: String) = update { it.copy(hidden = it.hidden - pkg) }

    fun rename(pkg: String, label: String?) = update {
        if (label.isNullOrBlank()) it.copy(renamed = it.renamed - pkg) else it.copy(renamed = it.renamed + (pkg to label.trim()))
    }


    // ------------------------------------------------------------ PIN

    fun hasPin() = layout.pinHash != null
    fun checkPin(pin: String) = layout.pinHash == hash(pin)
    fun setPin(pin: String?) = update { it.copy(pinHash = pin?.let { p -> hash(p) }) }


    // ------------------------------------------------------------ rows

    fun setRowVisible(kind: RowKind, visible: Boolean) = update {
        it.copy(rows = it.rows.map { r -> if (r.kind == kind) r.copy(visible = visible) else r })
    }

    fun moveRow(kind: RowKind, delta: Int) = update {
        val list = it.rows.toMutableList()
        val from = list.indexOfFirst { r -> r.kind == kind }
        val to = from + delta
        if (from < 0 || to !in list.indices) return@update it
        val r = list.removeAt(from)
        list.add(to, r)
        it.copy(rows = list)
    }

    fun resetRows() = update { it.copy(rows = HomeLayout.DEFAULT_ROWS) }

    /** Read again from disk: after a backup is restored. */
    fun reload() {
        layout = load()
    }

    // ------------------------------------------------------------ storage

    private fun load(): HomeLayout {
        val text = prefs.getString(KEY, null)
        if (text != null) return runCatching { decode(text) }.getOrDefault(HomeLayout())
        // 0.1 and 0.2 kept the Top Row and hidden apps under their own keys.
        val legacyRow = prefs.getString("favourites", null)?.split(',')?.filter { it.isNotBlank() }
        val legacyHidden = prefs.getStringSet("hidden", null)?.toSet()
        return HomeLayout(
            topRow = legacyRow.orEmpty(),
            topRowChosen = legacyRow != null,
            hidden = legacyHidden.orEmpty()
        )
    }

    private fun encode(l: HomeLayout): String = JSONObject().apply {
        put("v", 1)
        put("topRow", JSONArray(l.topRow))
        put("topRowChosen", l.topRowChosen)
        put("folders", JSONArray().apply {
            l.folders.values.forEach { f ->
                put(JSONObject().put("id", f.id).put("name", f.name).put("apps", JSONArray(f.apps)))
            }
        })
        put("hidden", JSONArray(l.hidden.toList()))
        put("renamed", JSONObject().apply { l.renamed.forEach { (k, v) -> put(k, v) } })
        put("locked", JSONArray(l.locked.toList()))
        if (l.pinHash != null) put("pin", l.pinHash)
        put("rows", JSONArray().apply {
            l.rows.forEach { r -> put(JSONObject().put("kind", r.kind.name).put("visible", r.visible)) }
        })
        if (l.order.isNotEmpty()) put("order", JSONArray(l.order))
    }.toString()

    private fun decode(text: String): HomeLayout {
        val o = JSONObject(text)
        fun strings(name: String): List<String> {
            val a = o.optJSONArray(name) ?: return emptyList()
            return (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotEmpty() } }
        }
        val folders = LinkedHashMap<String, Folder>()
        o.optJSONArray("folders")?.let { a ->
            for (i in 0 until a.length()) {
                val f = a.optJSONObject(i) ?: continue
                val id = f.optString("id")
                if (id.isEmpty()) continue
                val apps = f.optJSONArray("apps")
                val list = if (apps == null) emptyList() else (0 until apps.length()).map { apps.optString(it) }.filter { it.isNotEmpty() }
                folders[id] = Folder(id, f.optString("name", "Folder"), list)
            }
        }
        val renamed = HashMap<String, String>()
        o.optJSONObject("renamed")?.let { r -> r.keys().forEach { k -> renamed[k] = r.optString(k) } }
        // Rows: the saved order, then any kind added since, hidden, at the end.
        val saved = ArrayList<RowSpec>()
        o.optJSONArray("rows")?.let { a ->
            for (i in 0 until a.length()) {
                val r = a.optJSONObject(i) ?: continue
                val kind = RowKind.entries.firstOrNull { it.name == r.optString("kind") } ?: continue
                if (saved.none { it.kind == kind }) saved += RowSpec(kind, r.optBoolean("visible", true))
            }
        }
        RowKind.entries.forEach { k ->
            if (saved.none { it.kind == k }) {
                // New rows arrive switched on, where they belong: the Glass family (0.5) after
                // Featured, music and podcasts (0.9) right under Continue Watching. Anything
                // else added later starts hidden, at the end.
                when (k) {
                    RowKind.Family -> {
                        val at = saved.indexOfFirst { it.kind == RowKind.Featured }.let { if (it < 0) saved.size else it + 1 }
                        saved.add(at, RowSpec(k, true))
                    }
                    RowKind.Listening -> {
                        val at = saved.indexOfFirst { it.kind == RowKind.ContinueWatching }.let { if (it < 0) saved.size else it + 1 }
                        saved.add(at, RowSpec(k, true))
                    }
                    else -> saved += RowSpec(k, false)
                }
            }
        }
        return HomeLayout(
            topRow = strings("topRow"),
            topRowChosen = o.optBoolean("topRowChosen", true),
            folders = folders,
            hidden = strings("hidden").toSet(),
            renamed = renamed,
            locked = strings("locked").toSet(),
            pinHash = o.optString("pin").takeIf { it.isNotEmpty() },
            rows = if (o.has("rows")) saved else HomeLayout.DEFAULT_ROWS,
            order = strings("order")
        )
    }

    private fun hash(pin: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(("glasstv:" + pin).toByteArray())
        return digest.joinToString("") { b -> "%02x".format(b) }
    }

    private companion object {
        const val KEY = "layout"
    }
}
