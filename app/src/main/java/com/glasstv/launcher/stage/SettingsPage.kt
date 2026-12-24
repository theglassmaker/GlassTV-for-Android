package com.glasstv.launcher.stage

import com.glasstv.launcher.Assistant
import com.glasstv.launcher.Leaving
import com.glasstv.launcher.Remote
import com.glasstv.launcher.R
import com.glasstv.launcher.TvSaver
import com.glasstv.launcher.data.AmbientSource
import com.glasstv.launcher.data.Appearance
import com.glasstv.launcher.data.Changes
import com.glasstv.launcher.data.ClockStyle
import com.glasstv.launcher.data.CrashLog
import com.glasstv.launcher.data.Dim
import com.glasstv.launcher.data.Finish
import com.glasstv.launcher.data.Glow
import com.glasstv.launcher.data.Look
import com.glasstv.launcher.data.LauncherStore
import com.glasstv.launcher.data.LocalPictures
import com.glasstv.launcher.data.Loud
import com.glasstv.launcher.data.Names
import com.glasstv.launcher.data.RowKind
import com.glasstv.launcher.data.SaverAfter
import com.glasstv.launcher.data.SaverClock
import com.glasstv.launcher.data.SaverEvery
import com.glasstv.launcher.data.SaverOff
import com.glasstv.launcher.data.SaverPlace
import com.glasstv.launcher.data.Settings
import com.glasstv.launcher.data.Sharp
import com.glasstv.launcher.data.SoundKind
import com.glasstv.launcher.data.Sources
import com.glasstv.launcher.data.TempUnit
import com.glasstv.launcher.data.TileSize
import com.glasstv.launcher.data.Updates
import com.glasstv.launcher.data.Wallpapers
import com.glasstv.launcher.gl.Frame
import com.glasstv.launcher.gl.Painter
import com.glasstv.launcher.gl.Tex
import com.glasstv.launcher.look.Face
import com.glasstv.launcher.look.Skin
import com.glasstv.launcher.look.Tone
import com.glasstv.launcher.look.Type
import com.glasstv.launcher.sky.Air
import kotlin.math.max

/** Settings: the sections down the left, and what's in one on the right. Whatever's changed is changed at once, behind it. */
class SettingsPage private constructor(private val s: Stage, open: String) : Page {

    private class Section(id: String, name: String, mark: String, val color: Int, y: Float, m: Motion) : Spot(id, 46f, y, 216f, 42f, m, 21f, mark, name)

    private enum class Look2 { TILE, SMALL, OPTION, SWITCH, GO, ROW }
    private class Entry(id: String, val kind: Look2, x: Float, y: Float, w: Float, h: Float, m: Motion, mark: String = "", name: String = "", on: () -> Boolean = NEVER, act: () -> Unit = {}, val color: Int = 0, val state: () -> String = { "" }, val pic: () -> Tex? = { null }, val app: com.glasstv.launcher.data.TvApp? = null, val row: RowKind? = null) : Spot(id, x, y, w, h, m, 18f, mark, name, on, act) {
        /** How far it still is from its place, after rows have changed theirs. */
        val lag = m.spring(0f, 300f, .78f)
    }
    /** What's written between them. */
    private class Words(val text: String, val y: Float, val head: Boolean, val row: Boolean = false, val mark: String = "", val color: Int = 0)

    private val m = s.motion
    private val sections = listOf(
        Triple("look", "Appearance", "palette" to 0xFF2F7BF6), Triple("back", "Background", "wall" to 0xFF35B56A), Triple("home", "Home Screen", "widgets" to 0xFFF08A2C), Triple("shows", "Shows", "watch" to 0xFFE5484D),
        Triple("clock", "Clock and Weather", "clock" to 0xFF1FA3C0), Triple("saver", "Screensaver", "saver" to 0xFF9B4ED0), Triple("sounds", "Sounds", "sound" to 0xFFE0559A), Triple("tv", "This TV", "tv" to 0xFF5E6AD2), Triple("about", "About", "info" to 0xFF8B8B94)
    ).mapIndexed { i, (id, name, k) -> Section(id, name, k.first, k.second.toInt(), 86f + i * 47, m) }

    private var tab: Section = sections.first { it.id == open }
    private var here: Spot = tab
    private var items: List<Entry> = emptyList()
    private var words: List<Words> = emptyList()
    private var foot = 0f
    private val sy = m.spring(0f, 200f, 1f)
    private val stills = Stills(s)
    private var carrying: RowKind? = null
    override val sky get() = true

    init { build(); tab.f.jump(1f); s.changed = { if (s.page === this) build() } }

    // ---------------------------------------------------------- what's in it

    private fun set(change: (LauncherStore) -> Unit): () -> Unit = { s.host.main(change) }

    private fun build() {
        val out = ArrayList<Entry>(); val said = ArrayList<Words>(); var y = 86f; val set = s.set; val store = s.store
        fun head(t: String) { if (y > 90f) y += 16; said += Words(t, y + 13, true); y += 30 }
        fun note(t: String) { if (out.isNotEmpty()) y += 6; for (l in s.type.wrap(t, Face.MID, 12.5f, WD - 12, 6)) { said += Words(l, y + 12, false); y += 18 }; y += 10 }
        fun <T> seg(id: String, name: String, mark: String, color: Long, now: () -> T, options: List<Pair<T, String>>, to: (LauncherStore, T) -> Unit) {
            said += Words(name, y, false, true, mark, color.toInt()); var x = L + WD - 12
            for ((v, text) in options.reversed()) { val w = 30 + s.type.measure(text, Face.BOLD, 13f); x -= w; out += Entry("$id:$v", Look2.OPTION, x, y + 10, w, 36f, m, name = text, on = { now() == v }, act = set { to(it, v) }); x -= 6 }; y += 59
        }
        fun switch(id: String, name: String, mark: String, color: Long, on: () -> Boolean, app: com.glasstv.launcher.data.TvApp? = null, state: () -> String = { "" }, to: (LauncherStore, Boolean) -> Unit) { out += Entry(id, Look2.SWITCH, L, y, WD, 56f, m, mark, name, on, set { to(it, !on()) }, color.toInt(), state, app = app); y += 59 }
        fun go(id: String, name: String, mark: String, color: Long, state: () -> String = { "" }, app: com.glasstv.launcher.data.TvApp? = null, act: () -> Unit) { out += Entry(id, Look2.GO, L, y, WD, 56f, m, mark, name, act = act, color = color.toInt(), state = state, app = app); y += 59 }
        fun small(i: Int, id: String, name: String, pic: () -> Tex?, on: () -> Boolean = { set.behind == id }, act: () -> Unit = set { it.settings.behind = id }, mark: String = "") { out += Entry("b:$id", Look2.SMALL, L + (i % 4) * 153f, y + (i / 4) * 113, 141f, 79f, m, mark, name, on, act, pic = pic) }

        when (tab.id) {
            "look" -> {
                Look.entries.forEachIndexed { i, l -> out += Entry("l:$l", Look2.TILE, L + i * 206f, y, 188f, 106f, m, name = l.label, on = { set.look == l }, act = set { it.settings.look = l }, pic = { stills.look(l) }) }; y += 154
                if (set.look == Look.Glass) seg("finish", "Glass", "drop", 0xFF2F7BF6, { set.finish }, Finish.entries.map { it to it.label }) { t, v -> t.settings.finish = v }
                seg("mode", "Theme", "auto", 0xFF5E5CE6, { set.appearance }, Appearance.entries.map { it to it.label }) { t, v -> t.settings.appearance = v }
                seg("glow", "Glow Around What’s Selected", "light", 0xFFF0B429, { set.glow }, Glow.entries.map { it to it.label }) { t, v -> t.settings.glow = v }
                switch("calm", "Less Motion", "calm", 0xFF35B56A, { set.lessMotion }) { t, v -> t.settings.lessMotion = v }
            }
            "back" -> {
                small(0, Settings.SHOWS, "Show Colors", { stills.colors() }); small(1, Settings.LIVE, "Live Weather", { stills.sky(Outside.air(s.scene.forecast)) }); y += 123
                seg("real", "Weather Style", "partly", 0xFF2F9FE0, { set.realSky }, listOf(false to "Material", true to "Realistic")) { t, v -> t.settings.realSky = v }
                head("One Kind of Weather"); Air.PICKED.forEachIndexed { i, a -> small(i, a.name, a.label, { stills.sky(a) }) }; y += ((Air.PICKED.size + 3) / 4) * 113 - 4
                head("Pictures"); if (s.back.wall != null) seg("dim", "Dim It", "dark", 0xFF5E6AD2, { set.dim }, Dim.entries.map { it to it.label }) { t, v -> t.settings.dim = v }
                val all = Wallpapers.all.filter { it.id != Wallpapers.CUSTOM_ID || Wallpapers.customFile(s.context).exists() }; val d = s.back.dark
                all.forEachIndexed { i, w -> small(i, Settings.WALL + w.id, w.name, { (Wallpapers.uriFor(s.context, w, d) ?: today)?.let { s.pictures.at(it, 300).tex } }) }; y += ((all.size + 3) / 4) * 113 - 2
                go("own", "Use a Picture of Your Own", "add", 0xFF35B56A) { Gallery.open(s, "A Picture for the Background") { uri -> s.host.main { it.setCustomWallpaper(uri) } } }
            }
            "home" -> {
                note("OK shows a row or hides it. Hold OK to move one, and press it again to put it down.")
                for (r in shown()) { out += Entry("r:${r.kind}", Look2.ROW, L, y, WD, 48f, m, MARKS[r.kind.ordinal], r.kind.label, { store.layout.rows.firstOrNull { it.kind == r.kind }?.visible == true }, set { it.layoutStore.setRowVisible(r.kind, !r.visible) }, COLORS[r.kind.ordinal % COLORS.size].toInt(), { emptyWhy(r.kind) }, row = r.kind); y += 51 }; y += 14
                seg("size", "App Size", "apps", 0xFF2F7BF6, { set.tileSize }, TileSize.entries.map { it to it.label }) { t, v -> t.settings.tileSize = v }
                seg("names", "App Names", "text", 0xFF5E5CE6, { set.names }, Names.entries.map { it to it.label }) { t, v -> t.settings.names = v }
                switch("previews", "Previews Above the Dock", "saver", 0xFFF08A2C, { set.previews }) { t, v -> t.settings.previews = v }
                val hidden = s.scene.apps.values.filter { it.packageName in store.layout.hidden }.sortedBy { store.labelOf(it).lowercase() }; if (hidden.isNotEmpty()) { head("Hidden Apps"); for (a in hidden) go("h:${a.packageName}", store.labelOf(a), "", 0, { "Show it again" }, a, set { it.layoutStore.unhide(a.packageName) }) }
                head("Start Over"); if (store.layout.order.isNotEmpty()) go("sort", "Sort All Apps A to Z", "sort", 0xFF8B8B94, act = set { it.layoutStore.resetOrder() }); go("dock", "Reset the Dock", "again", 0xFF8B8B94, act = set { it.resetTopRow() }); go("rows", "Reset the Rows", "again", 0xFF8B8B94, act = set { it.layoutStore.resetRows() })
            }
            "shows" -> {
                if (!store.tvAccess) go("access", "Let GlassTV See Your Shows", "watch", 0xFFE5484D, { "Android asks once" }) { s.host.main { Leaving.askShows?.invoke() } }
                switch("remember", "Remember What I Watch and Play", "resume", 0xFF2F7BF6, { set.rememberWatching }, state = { if (store.mediaAccess) "It stays on this TV" else "Needs notification access, in This TV" }) { t, v -> t.setRememberWatching(v) }
                if (set.rememberWatching) go("forget", "Forget It All", "bin", 0xFFE5484D, act = { s.host.main { it.clearWatched() }; s.say("Forgotten", "check") })
                head("Apps"); val sharing = store.sharing
                val named = Sources.pinned.mapNotNull { q -> q.packages.firstNotNullOfOrNull { s.scene.apps[it] }?.let { it to q.packages } }; val others = s.scene.apps.values.filter { a -> !Sources.isPinned(a.packageName) && ((sharing[a.packageName] ?: 0) > 0 || a.packageName in set.disabledSources) }.sortedBy { store.labelOf(it).lowercase() }.map { it to listOf(it.packageName) }
                for ((a, all) in named + others) { val n = all.sumOf { sharing[it] ?: 0 }; switch("s:${a.packageName}", store.labelOf(a), "", 0, { all.none { it in set.disabledSources } }, a, { if (n == 0) "Nothing yet" else if (n == 1) "1 show" else "$n shows" }) { t, v -> t.setSourcesEnabled(all, v) } }
                if (named.isEmpty() && others.isEmpty()) note("No app has shared a show yet, and nothing has played.")
                note("GlassTV reads what apps share with Android TV, and remembers what plays in the rest. It never signs in to anything.")
            }
            "clock" -> {
                seg("clock", "Clock", "clock", 0xFF1FA3C0, { set.clock }, ClockStyle.entries.map { it to it.label }) { t, v -> t.settings.clock = v }
                switch("date", "Date", "calendar", 0xFFE5484D, { set.showDate }) { t, v -> t.settings.showDate = v }
                switch("weather", "Weather", "partly", 0xFF2F9FE0, { set.weather }) { t, v -> t.settings.weather = v; if (v) t.refreshWeather() }
                go("city", "City", "place", 0xFF35B56A, { set.weatherCity?.name ?: s.scene.forecast?.now?.place?.let { "$it, from this TV’s address" } ?: "From this TV’s address" }) { CitySheet.open(s) }
                seg("unit", "Degrees", "heat", 0xFFF08A2C, { set.tempUnit }, TempUnit.entries.map { it to it.label }) { t, v -> t.settings.tempUnit = v; t.refreshWeather() }
                head("Next to the Clock")
                switch("playing", "What’s Playing", "note", 0xFFB05CE8, { set.nowPlayingPill }) { t, v -> t.settings.nowPlayingPill = v }
                switch("gemini", "Gemini", "spark", 0xFF3F7CF8, { set.searchButton }) { t, v -> t.settings.searchButton = v }
                if (set.searchButton) go("other", "Open Gemini Another Way", "again", 0xFF3F7CF8, { "If it opens something else" }) { val c = s.context; s.say(if (Assistant.another(c)) "It’ll try the next way" else "Press the Gemini button first", "spark") }
                switch("search", "Search", "search", 0xFF8B8B94, { set.typeButton }) { t, v -> t.settings.typeButton = v }
                note("The weather comes from Open-Meteo, which is told a city and nothing else.")
            }
            "saver" -> {
                val c = s.context; val may = TvSaver.allowed(c); val every = TvSaver.on(c)
                go("start", "Start It Now", "play", 0xFF9B4ED0) { val here = s.page; s.dissolve(); s.page = Saver(s, before = here) }
                seg("after", "Start by Itself After", "clock", 0xFF1FA3C0, { set.saverAfter }, SaverAfter.entries.map { it to it.label }) { t, v -> t.settings.saverAfter = v; if (every) TvSaver.starts(c, v.minutes) }
                switch("every", "In Every App", "tv", 0xFF5E6AD2, { every }, state = { if (may || every) "" else "Needs a computer, once" }) { _, v -> if (!may) s.say("Run the command below on a computer first", "info") else { if (!TvSaver.set(c, v, set.saverAfter.minutes)) s.say("This TV doesn’t let it", "info"); Changes.tell() } }
                if (!may && !every) note("On GlassTV’s own screen it starts either way. To have it over other apps too, run this once and come back: ${TvSaver.COMMAND}")
                seg("off", "Then Turn the TV Off", "sleep", 0xFF5E5CE6, { set.saverOff }, SaverOff.entries.map { it to it.label }) { t, v -> t.settings.saverOff = v }
                head("What It Shows"); val all = Wallpapers.byId("glass_petals"); val sources = AmbientSource.entries
                sources.forEachIndexed { i, a -> small(i, "s:$a", a.label, { when (a) {
                    AmbientSource.Home -> s.back.air?.let(stills::sky) ?: s.back.wallAt()?.let { s.pictures.at(it, 300).tex } ?: stills.colors(); AmbientSource.Weather -> stills.sky(Outside.air(s.scene.forecast)); AmbientSource.Wallpapers -> Wallpapers.uriFor(c, all, true)?.let { s.pictures.at(it, 300).tex }
                    AmbientSource.Shows -> show()?.let { s.pictures.at(it, 300).tex }; AmbientSource.Photos -> photo()?.let { s.pictures.at(it, 300).tex }; AmbientSource.Clock -> stills.clock()
                } }, { set.ambientSource == a }, { if (a == AmbientSource.Photos && !LocalPictures.hasPermission(c)) { looked = false; s.host.main { Leaving.askPictures?.invoke() } }; s.host.main { it.settings.ambientSource = a } }, "wall") }; y += ((sources.size + 3) / 4) * 113 - 2
                val slides = set.ambientSource == AmbientSource.Wallpapers || set.ambientSource == AmbientSource.Shows || set.ambientSource == AmbientSource.Photos || set.ambientSource == AmbientSource.Home && s.back.air == null
                if (slides && s.back.wallAt().let { set.ambientSource != AmbientSource.Home || it == null }) seg("change", "A New Picture Every", "again", 0xFF35B56A, { set.saverEvery }, SaverEvery.entries.map { it to it.label }) { t, v -> t.settings.saverEvery = v }
                if (slides) switch("zoom", "Slow Zoom", "speed", 0xFF2F7BF6, { set.saverZoom }) { t, v -> t.settings.saverZoom = v }
                if (set.ambientSource != AmbientSource.Clock) seg("sdim", "Dim It", "dark", 0xFF5E6AD2, { set.saverDim }, Dim.entries.map { it to it.label }) { t, v -> t.settings.saverDim = v }
                head("What It Says"); seg("sclock", "Clock", "clock", 0xFF1FA3C0, { set.saverClock }, SaverClock.entries.map { it to it.label }) { t, v -> t.settings.saverClock = v }
                if (set.ambientSource != AmbientSource.Clock) seg("where", "Where", "move", 0xFF3F9A86, { set.saverPlace }, SaverPlace.entries.map { it to it.label }) { t, v -> t.settings.saverPlace = v }
                switch("sdate", "Date", "calendar", 0xFFE5484D, { set.saverDate }) { t, v -> t.settings.saverDate = v }
                switch("sweather", "Weather", "partly", 0xFF2F9FE0, { set.saverWeather }) { t, v -> t.settings.saverWeather = v }
                switch("splaying", "What’s Playing", "note", 0xFFB05CE8, { set.saverPlaying }) { t, v -> t.settings.saverPlaying = v }
                if (set.ambientSource == AmbientSource.Shows || set.ambientSource == AmbientSource.Home && s.back.shows) switch("sname", "What the Picture Is From", "text", 0xFF5E5CE6, { set.saverName }) { t, v -> t.settings.saverName = v }
                note("Any button ends it. “As Usual” leaves turning off to the TV’s own settings. While something plays, the TV stays on.")
            }
            "sounds" -> {
                // Choosing one is asking to hear it, so that switches them on as well.
                SoundKind.entries.forEachIndexed { i, k -> out += Entry("k:$k", Look2.TILE, L + i * 206f, y, 188f, 106f, m, name = k.label, on = { set.soundKind == k && set.sounds != Loud.Off }, act = set { it.settings.soundKind = k; if (it.settings.sounds == Loud.Off) it.settings.sounds = Loud.Medium; s.host.preview(k) }, pic = { s.pictures.at("android.resource://${s.context.packageName}/${HEARD[i]}", 420).tex }) }; y += 154
                seg("loud", "Volume", "sound", 0xFFE0559A, { set.sounds }, Loud.entries.map { it to it.label }) { t, v -> t.settings.sounds = v; s.host.preview(t.settings.soundKind) }
                note("Press OK to hear one. They follow the TV’s volume, and get quieter while something plays.")
            }
            "tv" -> {
                go("home", "Home Button", "home", 0xFF2F7BF6, { if (store.homeReady) "On" else "Set it up" }) { if (!store.homeReady) s.host.main { Leaving.accessibility(s.context) } else s.say("Home already opens GlassTV", "check") }
                go("media", "What’s Playing", "note", 0xFFB05CE8, { if (store.mediaAccess) "Allowed" else "Allow it" }) { s.host.main { Leaving.media(s.context) } }
                go("access", "Your Shows", "watch", 0xFFE5484D, { if (store.tvAccess) "Allowed" else "Allow it" }) { if (!store.tvAccess) s.host.main { Leaving.askShows?.invoke() } else s.say("Already allowed", "check") }
                if (!store.homeReady && Leaving.blocked(s.context)) note(Leaving.BLOCKED)
                head("Control Center"); val service = { if (store.serviceOn) "" else "Needs the Home button" }
                switch("above", "Open It over Any App", "widgets", 0xFF5E5CE6, { set.aboveApps }, state = service) { t, v -> t.settings.aboveApps = v }
                go("button", "Another Button for It", "remote", 0xFF3F9A86, { if (!store.serviceOn) service() else if (set.controlKey == 0) "Only Home" else Remote.name(set.controlKey) }) { if (store.serviceOn) s.over = ButtonSheet(s) else s.host.main { Leaving.accessibility(s.context) } }
                note("Hold Home in an app, and it comes up over that app, while what’s playing goes on.")
                head("Open GlassTV"); val need = { if (store.homeReady) "" else "Needs the Home button" }
                switch("boot", "When the TV Starts", "tv", 0xFF35B56A, { set.openAtStart }, state = need) { t, v -> t.settings.openAtStart = v }
                switch("wake", "When the TV Wakes Up", "light", 0xFFF0B429, { set.openOnWake }, state = need) { t, v -> t.settings.openOnWake = v }
                head("Backup"); go("backup", "Back Up Now", "backup", 0xFF35B56A, { "Saved as a picture" }) { s.say("Backing up", "backup"); s.host.main { t -> Leaving.backUp(t) { where -> s.say(if (where != null) "Saved in Pictures" else "Couldn’t save it. Is there room?", if (where != null) "check" else "info") } } }
                go("restore", "Restore a Backup", "resume", 0xFF5E6AD2) { Gallery.backups(s) { uri -> s.host.main { t -> Leaving.restore(t, uri) { ok -> s.say(if (ok) "Everything’s back" else "That file can’t be read", if (ok) "check" else "info") } } } }
                head("Drawing"); seg("sharp", "Sharpness", "display", 0xFF1FA3C0, { set.sharp }, Sharp.entries.map { it to it.label }) { t, v -> if (v == Sharp.Auto) t.settings.managed = Sharp.Full; t.settings.sharp = v }
                switch("meter", "Show How Fast It’s Drawing", "speed", 0xFF35B56A, { Meter.on }) { _, v -> Meter.on = v; s.wake() }
                note("Auto starts at 1080p, and draws a little softer if this TV can’t keep up.")
                head("More"); switch("lock", "Ask for a PIN to Open Settings", "lock", 0xFFF08A2C, { set.lockSettings }) { _, _ -> lock() }
                go("find", "Refresh Apps", "apps", 0xFF8B8B94) { s.host.main { it.reload() }; s.say("Refreshing", "apps") }; go("again", "Run Setup Again", "spark", 0xFF3F7CF8) { s.dissolve(); s.page = Welcome(s) }; go("android", "Android TV Settings", "settings", 0xFF8B8B94) { s.host.main { Leaving.settings(s.context) } }
            }
            else -> {
                y += 96; go("update", "Updates", "update", 0xFF35B56A, { when (val u = Updates.state) { is Updates.State.Looking -> "Looking"; is Updates.State.Latest -> "This is the latest"; is Updates.State.Failed -> if (u.release == null) "Can’t reach GitHub" else "GlassTV ${u.release.version} is here"; is Updates.State.Idle -> "Look now"; else -> "GlassTV ${Updates.newer?.version} is here" } }) { if (Updates.newer != null) s.over = UpdateSheet(s) else s.host.main { Updates.look(it.context, true) } }
                switch("updates", "Look for Updates by Itself", "again", 0xFF2F7BF6, { set.updates }) { t, v -> t.settings.updates = v }
                go("x", "The Glass Maker on X", "x", 0xFF1A1A1E, { "@thegIassmaker" }) { s.over = LinkSheet(s, LinkSheet.Link.X) }
                go("coffee", "Buy Me a Coffee", "coffee", 0xFFF0B429, { "buymeacoffee.com/theglassmaker" }) { s.over = LinkSheet(s, LinkSheet.Link.COFFEE) }
                CrashLog.last(s.context)?.let { head("Last Problem"); note("${it.time}. A photo of this is all that’s needed to fix it."); it.summary.lines().take(9).forEach { l -> note(l.trim().take(150)) } }
                head("Thanks To"); note("Google Sans, Figtree and Newsreader, under the SIL Open Font License, and Material Symbols, under Apache 2.0. The sounds are made from Google’s Material Design product sounds, under CC BY 4.0. Weather from Open-Meteo. The picture of the day is Bing’s.")
            }
        }
        for (e in out) if (e.kind == Look2.ROW) items.firstOrNull { it.id == e.id }?.let { was -> val off = was.y + was.lag.v - e.y; if (off != 0f) e.lag.from(off) }
        val old = here.id; items = out; words = said; foot = y; if (here !is Section) { val same = out.firstOrNull { it.id == old }; if (same != null) { here = same; same.f.jump(1f) } else { here = tab; tab.f.to = 1f } }
        val moving = here as? Entry; if (carrying != null && moving != null) follow(moving) else sy.to = clamp(sy.to, 0f, max(0f, foot + 40 - Painter.TALL)); s.wake()
    }

    /** The rows there are to arrange. Only a TV with inputs has a row of them. */
    private fun shown() = s.store.layout.rows.filter { it.kind != RowKind.Inputs || s.store.inputs.isNotEmpty() }

    private var today: String? = null
    /** A show to stand for all of them, and one of the pictures on this TV. */
    private fun show() = s.scene.rows.firstNotNullOfOrNull { r -> r.items.firstNotNullOfOrNull { it.program?.landscapeArt } }
    @Volatile private var picked: String? = null
    private var looked = false
    private fun photo(): String? { if (!looked && LocalPictures.hasPermission(s.context)) { looked = true; s.helpers.execute { picked = LocalPictures.photos(s.context).firstOrNull()?.uri; s.wake() } }; return picked }
    private fun emptyWhy(k: RowKind): String = if (s.scene.rows.any { r -> when (k) { RowKind.TopRow -> r.dock; RowKind.ContinueWatching -> r.id == "watching"; RowKind.Listening -> r.id == Scene.LISTENING; RowKind.Inputs -> r.id == "inputs"; RowKind.AllApps -> r.grid >= 0; else -> r.id == k.name } } || s.store.layout.rows.none { it.kind == k && it.visible }) "" else "Nothing in it yet"

    private fun lock() {
        val l = s.store.layoutStore
        if (s.set.lockSettings) { s.host.main { it.settings.lockSettings = false; it.layoutStore.setPin(null) }; return }
        var first: String? = null; s.over = PinSheet(s, "Choose Four Digits") { pin -> if (first == null) { first = pin; "Enter Them Again" } else if (first == pin) { s.host.main { l.setPin(pin); it.settings.lockSettings = true }; s.say("Settings asks for it now", "lock"); null } else { first = null; "Not the Same. Try Again" } }
    }

    // --------------------------------------------------------------- drawing

    override fun step(dt: Float): Boolean = stills.develop()

    override fun draw(into: Frame?) {
        val b = s.back; b.ready(400f, false, true); val g = s.g; val t = s.type; g.into(into); b.draw(400f, true); val c = b.shown; val d = b.dark; val busy = !b.shows
        if (busy) g.veil(c.ground, if (b.air != null) .12f else .42f); t.say("Settings", Face.TITLE, 30f, 58f, 62f, c.ink, space = -.017f)
        for (n in sections) { val i = s.button(n.x, n.y, n.w, n.h, 21f, n.f.v, false, 1f, c.ink, fill = if (n === tab) (if (d) .13f else .09f) else 0f); badge(n.mark, n.color, n.x + 7, n.y + 7); t.say(n.name, Face.BOLD, 14f, n.x + 46, n.y + 26, i) }
        val y0 = sy.v; t.say(tab.name, Face.HEAD, 17.5f, 310f, 62 - y0, c.ink, clamp(1 - y0 / 40)); val card = if (d) Tone.mix(c.ground, c.container, .62f) else Tone.mix(c.ground, -1, .62f); val body = if (busy) .78f else .92f
        if (tab.id == "about") about(y0)
        for (w in words) { val y = w.y - y0; if (y < -60 || y > Painter.TALL + 30) continue; if (w.row) { g.piece(L, y, WD, 56f, 18f, card, body); badge(w.mark, w.color, L + 14, y + 14); t.say(w.text, Face.BOLD, 14f, L + 54, y + 33, c.ink) } else if (w.head) t.say(w.text, Face.HEAD, 16f, L + 4, y, c.ink) else t.say(w.text, Face.MID, 12.5f, L + 4, y, c.quiet) }
        val at = here; for (it in items) if (it !== at) entry(it, y0, card, body); (at as? Entry)?.let { entry(it, y0, card, body) }
    }

    private fun badge(mark: String, color: Int, x: Float, y: Float) { s.g.piece(x, y, 28f, 28f, 14f, color); s.type.mark(mark, 16f, x + 14, y + 14, -1) }

    private fun entry(it: Entry, y0: Float, card: Int, body: Float) {
        val g = s.g; val t = s.type; val c = s.back.shown; val d = s.back.dark; val x = it.x; val y = it.y + it.lag.v - y0; val f = it.f.v; if (y > Painter.TALL + 20 || y + it.h < -40) return
        when (it.kind) {
            Look2.OPTION -> { val i = s.button(x, y, it.w, it.h, 18f, f, it.on(), 1f, c.ink); t.say(it.name, Face.BOLD, 13f, x + it.w / 2, y + 22.6f, i, align = Type.Align.CENTER) }
            Look2.TILE, Look2.SMALL -> {
                val little = it.kind == Look2.SMALL; val k = 1 + (if (little) .09f else .075f) * f; val w = it.w * k; val h = it.h * k; val cx = x + it.w / 2; val cy = y + it.h / 2; val r = (if (little) 14 else 18) * k; val l = cx - w / 2; val u = cy - h / 2
                if (f > .01f) g.glow(l, u, w, h, r, c.lit, (if (d) .15f else .13f) * clamp(f), 20f); g.piece(l, u, w, h, r, card); val p = it.pic(); if (p != null) g.tile(p, l, u, w, h, r, small = true) else if (it.mark.isNotEmpty()) t.mark(it.mark, 26f, cx, cy, c.quiet, .8f)
                if (it.on()) { val q = if (little) 20f else 24f; g.piece(l + w - q - 7, u + 7, q, q, q / 2, c.primary, 1f, lift = .1f, night = d); t.mark("check", q * .68f, l + w - q / 2 - 7, u + 7 + q / 2, c.onPrimary) }
                t.say(it.name, Face.BOLD, if (little) 12f else 13f, cx, y + it.h + (if (little) 20 else 22) + 4 * f, c.ink, align = Type.Align.CENTER)
            }
            else -> {
                val moving = it.row != null && it.row == carrying; val up = if (moving) 1f else 0f; val i = s.button(x - up * 4, y, it.w + up * 8, it.h, 18f, f, false, 1f, c.ink, card, body, 0f); val my = y + it.h / 2; val a = it.app
                if (a != null) { val p = s.pictures.app(a); p.tex?.let { q -> g.tile(q, x + 12, my - 13.5f, 48f, 27f, 6f, p.k, small = true) } } else badge(it.mark, it.color, x + 14, my - 14)
                val left = x + (if (a != null) 72 else 54); val st = it.state(); val end = x + it.w - (if (it.kind == Look2.GO) 20 else 78)
                t.say(t.short(it.name, Face.BOLD, 14f, 330f), Face.BOLD, 14f, left, my + 5, i); if (st.isNotEmpty()) t.say(t.short(st, Face.MID, 12.5f, 250f), Face.MID, 12.5f, end, my + 4.5f, i, .72f, Type.Align.RIGHT)
                if (it.kind != Look2.GO) { if (moving) { t.mark("up", 20f, x + it.w - 52, my, i); t.mark("down", 20f, x + it.w - 28, my, i) } else {
                    val on = it.on(); val lit = f > .5f; val sx = x + it.w - 62; g.piece(sx, my - 13, 46f, 26f, 13f, if (on) (if (lit) c.litInk else c.primary) else i, if (on) 1f else .2f); g.piece(sx + (if (on) 23 else 3), my - 10, 20f, 20f, 10f, if (on) (if (lit) c.lit else c.onPrimary) else i, if (on) 1f else .8f) } }
            }
        }
    }

    private fun about(y0: Float) {
        val c = s.back.shown; val y = 86 - y0; if (y < -90) return; icon()?.let { s.g.tile(it, L, y, 80f, 80f, 20f, small = true) }
        s.type.say("GlassTV ${Leaving.version(s.context)}", Face.TITLE, 26f, L + 100, y + 38, c.ink, space = -.012f); s.type.say("A home screen for Google TV, by The Glass Maker", Face.MID, 13.5f, L + 100, y + 60, c.quiet)
    }
    private fun icon(): Tex? = s.pictures.icon()

    // ------------------------------------------------------------ the remote

    override fun press(p: Press) {
        val h = here; val c = carrying
        if (c != null) { s.hear(if (p.dy != 0) Sound.MOVE else if (p.arrow) Sound.EDGE else Sound.DROP); if (p.dy != 0) { val all = shown().map { it.kind }; s.host.main { it.layoutStore.moveRow(c, p.dy, all) } } else if (p == Press.OK || p == Press.BACK || p == Press.HOLD) { carrying = null; s.wake() }; return }
        when {
            p == Press.HOME || p == Press.CONTROL -> leave(s) { s.home.first(); if (p == Press.CONTROL) s.over = ControlCenter(s) }
            p == Press.BACK -> if (h is Section) leave(s) else land(tab)
            p == Press.HOLD -> (h as? Entry)?.row?.let { s.hear(Sound.LIFT); carrying = it; s.wake() }
            p == Press.OK -> if (h is Section) items.firstOrNull()?.let(::land) else { val was = h.on(); h.act(); if (tab.id == "sounds") s.hear(Sound.NONE) else if (h.switches) s.hear(if (was && (h as? Entry)?.kind == Look2.SWITCH) Sound.OFF else Sound.ON) }
            h is Section -> if (p == Press.RIGHT) items.firstOrNull()?.let(::land) else if (p.dy != 0) (nearest(sections, h, p) as? Section)?.let { land(it); if (it !== tab) { s.dissolve(); tab = it; sy.jump(0f); build() } }
            // Left and right stay in the row they're in.
            p.arrow -> { val n = nearest(if (p.dx != 0) items.filter { it.y < h.y + h.h && it.y + it.h > h.y } else items, h, p); if (n != null) land(n) else if (p == Press.LEFT) land(tab) }
        }
        s.wake()
    }

    private fun land(it: Spot) {
        // Going over the kinds of sound, each is heard in its own.
        val of = if (it is Entry && it.id.startsWith("k:")) SoundKind.entries.first { k -> it.id == "k:$k" } else null; if (of != null) s.hear(Sound.NONE)
        here.f.to = 0f; here = it; it.f.to = 1f; s.landed(it.name, it.x + it.w / 2, it.w, it.h); if (of != null) s.sound(Sound.MOVE, of)
        if (it is Entry) follow(it)
    }

    /** Keeps [it] in sight: in the middle, where there's enough above and below it for that. */
    private fun follow(it: Entry) { sy.to = if (it.y <= items.first().y + 1) 0f else clamp(it.y - (Painter.TALL - it.h) / 2, 0f, max(0f, foot + 40 - Painter.TALL)) }

    fun close() { s.changed = {}; stills.forget() }

    companion object {
        private const val L = 306f
        private const val WD = 600f
        private val MARKS = listOf("home", "watch", "note", "movie", "headphones", "game", "apps", "input")
        private val HEARD = intArrayOf(R.drawable.sound_droplet, R.drawable.sound_pebble, R.drawable.sound_velvet)
        private val COLORS = longArrayOf(0xFF2F7BF6, 0xFFE5484D, 0xFFB05CE8, 0xFFF0B429, 0xFF3F9A86, 0xFF5E6AD2)

        /** Opens it, past the PIN if there is one. */
        fun open(s: Stage, tab: String = "look") {
            val go = { s.dissolve(); s.page = SettingsPage(s, tab) }
            if (s.set.lockSettings && s.store.layoutStore.hasPin()) s.over = PinSheet(s, "Your PIN") { pin -> if (s.store.layoutStore.checkPin(pin)) { s.over = null; go(); null } else "That’s Not It. Try Again" } else go()
        }

        fun leave(s: Stage, then: () -> Unit = {}) { s.dissolve(); (s.page as? SettingsPage)?.close(); s.page = null; then() }
        init { check(MARKS.size == RowKind.entries.size && Skin.entries.size == Look.entries.size && HEARD.size == SoundKind.entries.size) }
    }
}

/** How fast it's drawing, for anyone who wants to know. */
object Meter { @Volatile var on = false }
