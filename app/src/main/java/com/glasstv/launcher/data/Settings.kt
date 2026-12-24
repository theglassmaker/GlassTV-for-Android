package com.glasstv.launcher.data

import android.content.SharedPreferences

/** The three looks, as in GlassCast. */
enum class Look(val label: String) { Glass("Material Glass"), Original("Original"), SeaGlass("Sea Glass") }

/** Material Glass's two finishes. */
enum class Finish(val label: String) { Frosted("Frosted"), Liquid("Liquid") }

enum class Appearance(val label: String) { Light("Light"), Dark("Dark"), Auto("Auto") }

/** The glow round what the remote is on. */
enum class Glow(val label: String) { Color("App’s Color"), Soft("Soft White"), Off("Off") }

/** App tile size, which is also how many fit across: 7, 6 or 5. */
enum class TileSize(val label: String, val columns: Int) { Small("Small", 7), Medium("Medium", 6), Large("Large", 5) }

enum class Names(val label: String) { OnFocus("When Selected"), Always("Always"), Never("Never") }

/** How much of a picture behind everything comes through. */
enum class Dim(val label: String) { None("None"), Light("A Little"), Medium("Some"), Strong("A Lot") }

/** What the remote sounds like: a drop on water, something small and dry, or something deep and soft. */
enum class SoundKind(val label: String) { Droplet("Droplet"), Pebble("Pebble"), Velvet("Velvet") }

/** How loud the remote's sounds are, of what the TV's volume allows. */
enum class Loud(val label: String, val loud: Float) { Off("Off", 0f), Soft("Soft", .22f), Medium("Medium", .45f), Full("Loud", .9f) }

enum class ClockStyle(val label: String) { Auto("Auto"), H12("12-Hour"), H24("24-Hour"), Off("Off") }

enum class TempUnit(val label: String) { Celsius("°C"), Fahrenheit("°F") }

/** What the screensaver shows. */
enum class AmbientSource(val label: String) { Home("Same as Home"), Weather("Live Weather"), Wallpapers("Wallpapers"), Shows("Shows"), Photos("Your Pictures"), Clock("Just the Clock") }

/** How long nobody has to have pressed anything before it starts by itself. */
enum class SaverAfter(val label: String, val minutes: Int) { Never("Never", 0), M2("2 min", 2), M5("5 min", 5), M10("10 min", 10), M20("20 min", 20) }

/** When it has the TV go to sleep: when the TV would have, or after so many hours. */
enum class SaverOff(val label: String, val minutes: Int) { TV("As Usual", -1), H1("1 hour", 60), H2("2 hours", 120), Never("Never", 0) }

/** How long each picture stays. */
enum class SaverEvery(val label: String, val seconds: Int) { S10("10 s", 10), S20("20 s", 20), M1("1 min", 60), M5("5 min", 300) }

enum class SaverClock(val label: String) { Off("Off"), Small("Small"), Large("Large") }

enum class SaverPlace(val label: String) { Corner("Corner"), Middle("Middle") }

/** How many pixels it's drawn with. */
enum class Sharp(val label: String, val wide: Int) { Auto("Auto", 0), Full("1080p", 1920), Less("900p", 1600), Least("720p", 1280) }

/** A row the home screen can show, in the order the person chose. */
enum class RowKind(val label: String) {
    TopRow("Dock"),
    ContinueWatching("Continue Watching"),
    Listening("Music and Podcasts"),
    Video("Video Apps"),
    Music("Music Apps"),
    Games("Games"),
    AllApps("All Apps"),
    Inputs("Inputs")
}

/**
 * Every preference GlassTV has, saved as it changes.
 *
 * Values are stored by name, so reordering or adding some never scrambles what
 * someone already chose, and a name that's no longer known falls back to the
 * default. What an older build stored is read as it is, or as the nearest thing
 * there is now. [quiet]: the TV's own sounds are switched off.
 */
class Settings(private val prefs: SharedPreferences, quiet: Boolean = false) {

    private val all = ArrayList<Kept<*>>()

    // ---- how it looks
    var look by saved("look", Look.Glass)
    var finish by saved("finish", Finish.Frosted)
    var appearance by saved("appearance", Appearance.Dark)
    var glow by saved("glow", Glow.Color)
    var tileSize by saved("tileSize", TileSize.Medium)
    var names by saved("names", Names.OnFocus)
    /** Everything still gets where it's going, without the bounce, and the weather holds still. */
    var lessMotion by flag("lessMotion") { prefs.getString("motion", null) == "Reduced" }

    // ---- what's behind it
    /**
     * What's behind the home screen: [SHOWS] (the colors of what the remote is
     * on), [LIVE] (the weather outside), a sky by its name, or "wall:" and one of
     * the pictures (Wallpapers).
     */
    var behind by text("behind") {
        when (prefs.getString("background", null)) { "Wallpaper" -> WALL + (prefs.getString("wallpaper", null) ?: Wallpapers.DEFAULT_ID); "LiveWeather" -> LIVE; else -> SHOWS }
    }
    /** The weather out of photographs, rather than drawn. */
    var realSky by flag("realSky") { false }
    var dim by saved("dim", Dim.Light)
    /** The picture of what's on in an app, above the dock. */
    var previews by flag("previews") { prefs.getString("background", null) != "Colour" }

    // ---- the corner
    var clock by saved("clock", ClockStyle.Auto)
    var showDate by flag("date") { true }
    var weather by flag("weather") { true }
    var tempUnit by saved("tempUnit", TempUnit.Celsius)
    var nowPlayingPill by flag("nowPlayingPill") { true }
    /** The Gemini button. */
    var searchButton by flag("searchButton") { true }
    var typeButton by flag("typeButton") { true }

    // ---- the screensaver
    var ambientSource by saved("ambientSource", AmbientSource.Home)
    var saverAfter by saved("saverAfter", SaverAfter.M5)
    var saverOff by saved("saverOff", SaverOff.TV)
    var saverEvery by saved("saverEvery", SaverEvery.S20)
    /** The pictures come closer, slowly. */
    var saverZoom by flag("saverZoom") { true }
    var saverDim by saved("saverDim", Dim.None)
    var saverClock by saved("saverClock", if (prefs.getBoolean("ambientClock", true)) SaverClock.Large else SaverClock.Off)
    var saverPlace by saved("saverPlace", SaverPlace.Corner)
    var saverDate by flag("saverDate") { true }
    var saverWeather by flag("saverWeather") { true }
    var saverPlaying by flag("saverPlaying") { true }
    /** What the picture is of, for a show. */
    var saverName by flag("saverName") { true }

    // ---- how it's drawn
    var sharp by saved("sharp", Sharp.Auto)
    /** What this TV was found to keep up with, for Auto. */
    var managed by saved("managed", Sharp.Full)

    // ---- how it sounds
    /** A TV whose own sounds are switched off starts out without these as well. */
    var sounds by saved("sounds", if (quiet) Loud.Off else Loud.Medium)
    var soundKind by saved("soundKind", SoundKind.Pebble)

    // ---- opening by itself
    /** After the TV has started, and whenever it wakes up. */
    var openAtStart by flag("openAtStart") { true }
    var openOnWake by flag("openOnWake") { false }

    // ---- Control Center
    /** Holding Home in an app opens it there, over that app, and not in GlassTV. */
    var aboveApps by flag("aboveApps") { true }
    /** Another button that opens it, by Android's number for it. 0 when it's only Home. */
    var controlKey by number("controlKey") { 0 }

    // ---- the rest
    var lockSettings by flag("lockSettings") { false }
    /** Keep a Continue Watching list from what plays in video apps (notification access). */
    var rememberWatching by flag("rememberWatching") { true }
    /** What's been looked for lately, newest first, a line each. */
    var searched by text("searched") { "" }
    /** Look for a newer GlassTV now and then. */
    var updates by flag("updates") { true }
    /** True once first-time setup has been through (or skipped). */
    var onboarded by flag("onboarded") { false }

    /** A city picked for the weather, or null for automatic (from the internet address). */
    private var city by told(prefs.getString("weatherCity", null)?.let { City.decode(it) })
    val weatherCity: City? get() = city
    fun setWeatherCity(c: City?) {
        city = c
        val e = prefs.edit()
        if (c == null) e.remove("weatherCity") else e.putString("weatherCity", c.encode())
        e.apply()
    }

    /** Apps switched off in Settings: their shows stay out of every row. */
    private var off: Set<String> by told(prefs.getStringSet("disabledSources", null)?.toSet() ?: emptySet())
    val disabledSources: Set<String> get() = off
    fun setSourcesEnabled(packages: Collection<String>, on: Boolean) {
        off = if (on) off - packages.toSet() else off + packages
        prefs.edit().putStringSet("disabledSources", HashSet(off)).apply()
    }

    // ------------------------------------------------------------ keeping them

    /** Everything read again from disk: after a backup is restored. */
    fun reload() {
        all.forEach { it.read() }
        city = prefs.getString("weatherCity", null)?.let { City.decode(it) }
        off = prefs.getStringSet("disabledSources", null)?.toSet() ?: emptySet()
    }

    /** One preference: read once, and saved whenever it's changed. */
    private class Kept<T>(private val from: () -> T, private val to: (T) -> Unit) : kotlin.properties.ReadWriteProperty<Any?, T> {
        @Volatile private var value: T = from()
        fun read() { value = from(); Changes.tell() }
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>): T = value
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: T) {
            if (this.value == value) return
            this.value = value
            to(value)
            Changes.tell()
        }
    }

    private fun <T> kept(from: () -> T, to: (T) -> Unit) = Kept(from, to).also { all += it }
    private inline fun <reified E : Enum<E>> saved(key: String, default: E) = kept({ prefs.getString(key, null)?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default }) { v: E -> prefs.edit().putString(key, v.name).apply() }
    private fun flag(key: String, default: () -> Boolean) = kept({ if (prefs.contains(key)) prefs.getBoolean(key, false) else default() }) { v: Boolean -> prefs.edit().putBoolean(key, v).apply() }
    private fun number(key: String, default: () -> Int) = kept({ if (prefs.contains(key)) prefs.getInt(key, 0) else default() }) { v: Int -> prefs.edit().putInt(key, v).apply() }
    private fun text(key: String, default: () -> String) = kept({ prefs.getString(key, null) ?: default() }) { v: String -> prefs.edit().putString(key, v).apply() }

    companion object {
        const val SHOWS = "art"
        const val LIVE = "LIVE"
        const val WALL = "wall:"
    }
}
