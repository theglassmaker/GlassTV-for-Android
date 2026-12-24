package com.glasstv.launcher.stage

import com.glasstv.launcher.Leaving
import com.glasstv.launcher.data.HomeLayout
import com.glasstv.launcher.data.LauncherStore
import com.glasstv.launcher.data.RowKind
import com.glasstv.launcher.gl.Painter
import com.glasstv.launcher.gl.Pane
import com.glasstv.launcher.look.Face
import com.glasstv.launcher.look.Skin
import com.glasstv.launcher.look.Tone

/**
 * What comes out of something when OK is held on it: a drop of glass from under
 * it, that parts into the choices. They go back the same way.
 */
class Menu(private val s: Stage, private val n: Node, private val at: Home.Place, private val choices: List<Choice>) : Over {

    /** One of them. [more]: it leads to others, which come out as these go back. */
    class Choice(val mark: String, val text: String, val more: Boolean = false, val act: () -> Unit)

    private class Line(val c: Choice, val k: Spring, val f: Spring, var wait: Float) { var x = 0f; var y = 0f; var w = 0f; var h = 0f; var e = 0f }

    private val lines = choices.mapIndexed { i, c -> Line(c, s.motion.spring(0f, 230f, .68f), s.motion.lift(), i * .032f) }
    private val dim = s.motion.spring(0f, 200f, 1f)
    private val wide = 66 + choices.maxOf { s.type.measure(it.text, Face.BOLD, 14f) }
    private var i = 0
    private var shut = false
    private var after: () -> Unit = {}
    override val veil get() = clamp(dim.v)
    override val blur get() = if (s.back.liquid) 3.4f else 8f

    init { lines[0].f.to = 1f; dim.to = 1f }

    override fun step(dt: Float): Boolean {
        var waiting = shut
        for (l in lines) if (!shut && l.k.to == 0f) { l.wait -= dt; if (l.wait <= 0f) l.k.to = 1f; waiting = true }
        if (shut && lines.all { it.k.v < .04f }) { if (s.over === this) s.over = null; val go = after; after = {}; go() }
        return waiting
    }

    override fun draw() {
        val g = s.g; val b = s.back; val c = b.shown; val t = s.type; val right = at.cx + at.w / 2 + 16 + wide < Painter.WIDE - 20; val x1 = if (right) at.cx + at.w / 2 + 16 else at.cx - at.w / 2 - 16 - wide
        val tall = lines.size * (HIGH + GAP) - GAP; val y1 = clamp(at.cy - tall / 2, 22f, Painter.TALL - 22 - tall); val panes = ArrayList<Pane>()
        // All of one drop at first, that comes out from under the picture and parts into the choices.
        panes += Pane(at.cx - at.w / 2 + 8, at.cy - at.h / 2 + 8, at.w - 16, at.h - 16, 14f, c.container, b.firm(.6f))
        lines.forEachIndexed { i, l ->
            val k = l.k.v; val e = clamp(k); val w = lerp(30f, wide, smooth(.30f, 1f, e)) + (k - e) * 60; val h = lerp(26f, HIGH, e); val cy = lerp(at.cy, y1 + i * (HIGH + GAP) + HIGH / 2, k); val q = 2 * l.f.v; val f = clamp(l.f.v)
            l.e = k; l.w = w; l.h = h; l.y = cy - h / 2; l.x = if (right) lerp(at.cx + at.w / 2 - 34, x1, k) else lerp(at.cx - at.w / 2 + 34, x1 + wide, k) - w
            if (k > .02f) panes += Pane(l.x - q, l.y - q, w + q * 2, h + q * 2, 21 + q, Tone.mix(c.container, c.lit, f), lerp(b.firm(.62f), .96f, f), Tone.mix(c.onContainer, c.litInk, f), 20 * (1 - smooth(.62f, 1f, e)) + .01f)
        }
        val glass = s.over(if (b.skin == Skin.MATERIAL) 24f else 0f, even = true); if (dim.v < .98f || shut) g.drops(panes, glass) else for (p in 1 until panes.size) g.glass(panes[p], glass)
        s.home.shineAt(n, at, .22f, 24f); s.home.face(n, at)
        for (l in lines) { val a = smooth(.62f, .96f, l.e); val ink = Tone.mix(c.onContainer, c.litInk, clamp(l.f.v)); val cy = l.y + l.h / 2; t.mark(l.c.mark, 20f, l.x + 25, cy, ink, a); t.say(l.c.text, Face.BOLD, 14f, l.x + 43, cy + 5, ink, a) }
    }

    override fun close(after: () -> Unit) { if (shut) return; shut = true; this.after = after; dim.to = 0f; for (l in lines) { l.k.pace(420f, .95f); l.k.to = 0f }; s.wake() }

    override fun press(p: Press) {
        if (shut) return; val left = at.cx < Painter.WIDE / 2
        when {
            p.dy != 0 -> { val j = (i + p.dy).coerceIn(0, lines.size - 1); if (j != i) { lines[i].f.to = 0f; i = j; lines[i].f.to = 1f; s.landed(lines[i].c.text, at.cx, wide, HIGH) } }
            p == Press.OK -> { val c = lines[i].c; s.hear(if (c.more) Sound.OPEN else if (c.mark == "move") Sound.NONE else Sound.TAP); close(c.act) }
            p == Press.BACK || p == Press.LEFT && left || p == Press.RIGHT && !left -> { s.hear(Sound.BACK); close() }
        }
    }

    companion object {
        private const val HIGH = 42f
        private const val GAP = 7f

        /** What there is to do with whatever [n] is. */
        fun of(s: Stage, n: Node): Over? {
            val c = when (n.kind) { Kind.APP -> app(s, n); Kind.FOLDER -> folder(s, n); Kind.CARD, Kind.COVER -> show(s, n); else -> return null }
            return Menu(s, n, s.home.place(n), c)
        }

        private fun again(s: Stage, n: Node, choices: List<Choice>) { s.over = Menu(s, n, s.home.place(n), choices) }

        private fun app(s: Stage, n: Node): List<Choice> {
            val a = n.item.app!!; val pkg = a.packageName; val l = s.store.layout; val docked = l.inTopRow(pkg)
            return listOfNotNull(
                n.item.shown?.let { p -> Choice("play", s.type.short("Open ${p.title}", Face.BOLD, 14f, 240f)) { s.page = Opening(s, Item(n.item.key, Kind.CARD, p.title, hues = a.hues, app = a, program = p, art = p.landscapeArt), s.home.place(n), a.hues) } },
                if (n.line.dock || n.line.grid >= 0) Choice("move", "Move") { s.over = Carry(s, n) } else null,
                if (docked) Choice("unpin", "Take Off the Dock") { s.host.main { it.layoutStore.removeFromTopRow(pkg) } } else Choice("pin", "Put on the Dock") { s.host.main { it.layoutStore.addToTopRow(pkg) } },
                Choice("folder", "Put in a Folder", true) { again(s, n, folders(s, n)) },
                Choice("edit", "Edit Tile", true) { again(s, n, edit(s, n)) },
                Choice("hide", "Hide") { s.host.main { it.layoutStore.hide(pkg) }; s.say("Hidden. Bring it back in Settings, Home Screen", "hide") }
            )
        }

        private fun edit(s: Stage, n: Node): List<Choice> {
            val a = n.item.app!!; val pkg = a.packageName
            return listOfNotNull(
                Choice("text", "Rename") { Naming.app(s, n) },
                Choice("wall", "Change Picture") { Gallery.open(s, "A Picture for ${n.item.name}") { uri -> s.host.main { it.setBanner(pkg, uri) } } },
                if (s.store.hasCustomBanner(pkg)) Choice("again", "Use Its Own Picture") { s.host.main { it.setBanner(pkg, null) } } else null,
                Choice("info", "App Info") { s.host.main { Leaving.info(s.context, pkg) } },
                if (a.isSystem) null else Choice("bin", "Uninstall") { s.host.main { Leaving.uninstall(s.context, pkg) } }
            )
        }

        private fun folders(s: Stage, n: Node): List<Choice> {
            val pkg = n.item.app!!.packageName; val name = when (n.item.app?.category) { android.content.pm.ApplicationInfo.CATEGORY_VIDEO -> "Watch"; android.content.pm.ApplicationInfo.CATEGORY_AUDIO -> "Listen"; android.content.pm.ApplicationInfo.CATEGORY_GAME -> "Play"; else -> "Folder" }
            return s.store.layout.folders.values.take(6).map { f -> Choice("folder", f.name) { s.host.main { it.layoutStore.addToFolder(f.id, pkg) } } } + Choice("add", "New Folder") { s.host.main { it.layoutStore.newFolder(name, pkg) }; s.say("Hold OK on the folder to name it", "folder") }
        }

        private fun folder(s: Stage, n: Node): List<Choice> {
            val f = n.item.folder!!
            return listOf(
                Choice("folder", "Open") { s.over = FolderSheet(s, n) }, Choice("move", "Move") { s.over = Carry(s, n) }, Choice("text", "Rename") { Naming.folder(s, n) },
                Choice("remove", "Ungroup") { s.host.main { it.layoutStore.deleteFolder(f.id) } }
            )
        }

        private fun show(s: Stage, n: Node): List<Choice> {
            val p = n.item.program!!; val a = n.item.app; val key = p.historyKey; val name = a?.let(s.store::labelOf) ?: "its app"; val now = s.scene.now
            return listOfNotNull(
                if (n.item.playing && now?.isPlaying == true) Choice("pause", "Pause") { s.host.main { it.nowPlaying.playPause() } } else Choice("play", if (n.item.done > 0f) "Resume" else "Play") { s.launch(n) },
                if (a != null) Choice("tv", "Open $name") { s.page = Opening(s, Item(a.packageName, Kind.APP, name, hues = a.hues, app = a), s.home.place(n), a.hues) } else null,
                if (key != null) Choice("remove", "Remove") { s.host.main { it.forgetWatched(key) } } else null,
                if (a != null) Choice("hide", "Hide Shows from $name") { s.host.main { it.setSourcesEnabled(listOf(p.packageName), false) }; s.say("Hidden. Bring them back in Settings, Shows", "hide") } else null
            )
        }
    }
}

/** Picked up, and carried with the arrows: everything else makes room. OK puts it down. */
class Carry(private val s: Stage, private val n: Node) : Over {
    private val key = n.item.key
    private val dim = s.motion.spring(0f, 200f, 1f)
    private var t = 0f
    override val veil get() = 0f

    init { dim.to = 1f; n.held = .05f; s.stale = true; s.sound(Sound.LIFT) }

    private fun node() = s.home.here?.takeIf { it.item.key == key } ?: n
    override fun step(dt: Float): Boolean { t += dt; s.stale = true; return true }

    override fun draw() {
        val n = node(); val at = s.home.place(n); val c = s.back.shown; s.g.veil(0xFF000000.toInt(), (if (s.back.dark) .30f else .16f) * dim.v)
        s.home.shineAt(n, at, .22f, 24f); s.home.face(n, at)
        val k = .5f + .5f * kotlin.math.sin(t * 3.8f); val ink = if (s.back.dark) c.ink else -1; s.type.mark("left", 26f, at.cx - at.w / 2 - 15 - k * 2, at.cy, ink, dim.v); s.type.mark("right", 26f, at.cx + at.w / 2 + 15 + k * 2, at.cy, ink, dim.v)
    }

    override fun close(after: () -> Unit) { n.held = 0f; node().held = 0f; s.over = null; after() }
    override fun press(p: Press) { s.hear(if (p.arrow) Sound.NONE else Sound.DROP); if (p.arrow) { s.host.main { val was = it.layout; Arrange.step(it, key, p.dx, p.dy); s.sound(if (it.layout === was || it.layout == was) Sound.EDGE else Sound.MOVE) } } else if (p == Press.OK || p == Press.BACK || p == Press.HOLD) close() }
}

/** Moving an app, the way it's done on the home screen: along the dock or through All Apps, up onto the dock and down off it. On the main thread. */
object Arrange {
    fun step(store: LauncherStore, key: String, dx: Int, dy: Int) {
        val l = store.layout; val byPackage = store.apps.associateBy { it.packageName }; val columns = store.settings.tileSize.columns; val dock = Scene.dock(l, byPackage).map { it.first }; val at = dock.indexOf(key)
        if (at >= 0) {
            if (dx != 0) store.layoutStore.move(key, dx, dock)
            else if (dy > 0 && !l.isFolderEntry(key) && dock.size > 1 && l.rows.any { it.kind == RowKind.AllApps && it.visible }) { val grid = Scene.grid(store.apps, l).mapTo(ArrayList()) { it.packageName }; grid.remove(key); grid.add(minOf(at, columns - 1, grid.size), key); store.layoutStore.removeFromTopRow(key); save(store, grid) }
            return
        }
        val grid = Scene.grid(store.apps, l).mapTo(ArrayList()) { it.packageName }; val i = grid.indexOf(key); if (i < 0) return
        val to = when { dx != 0 -> i + dx; dy < 0 -> i - columns; i + columns < grid.size -> i + columns; i / columns < (grid.size - 1) / columns -> grid.size - 1; else -> i }
        if (to < 0 && dy < 0) { if (l.rows.any { it.kind == RowKind.TopRow && it.visible }) store.layoutStore.placeInTopRow(key, i % columns, dock); return }
        if (to == i || to !in grid.indices) return; grid.removeAt(i); grid.add(to, key); save(store, grid)
    }

    private fun save(store: LauncherStore, visible: List<String>) { val seen = visible.toHashSet(); store.layoutStore.setOrder(visible + store.layout.order.filter { it !in seen }) }
    init { check(HomeLayout.FOLDER_PREFIX.isNotEmpty()) }
}
