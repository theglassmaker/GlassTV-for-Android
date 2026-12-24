package com.glasstv.launcher.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings as AndroidSettings
import androidx.core.app.NotificationManagerCompat
import com.glasstv.launcher.HomeKeyService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Everything the home screen shows. One per process, on the main thread.
 *
 * Two rules keep it fast. It starts from the disk cache, so a reboot shows the
 * home screen at once. And it only ever replaces something when it really
 * changed (Changes says so), so coming back home from an app does nothing
 * unless an app or a show changed meanwhile.
 */
class LauncherStore private constructor(val context: Context) {

    private val prefs = context.getSharedPreferences("glasstv", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loadJob: Job? = null

    val settings = Settings(prefs, runCatching { android.provider.Settings.System.getInt(context.contentResolver, android.provider.Settings.System.SOUND_EFFECTS_ENABLED, 1) == 0 }.getOrDefault(false))
    val layoutStore = LayoutStore(prefs)
    val layout: HomeLayout get() = layoutStore.layout

    var apps: List<TvApp> by told(emptyList())
        private set

    /** Continue Watching, from every app that publishes it. */
    var watchNext: List<TvProgram> by told(emptyList())
        private set

    /** Each app's featured items, for the shelf. */
    var previews: Map<String, List<TvProgram>> by told(emptyMap())
        private set

    /** The Featured row: a few from every app, in turn. */
    var featured: List<TvProgram> by told(emptyList())
        private set

    var inputs: List<TvInput> by told(emptyList())
        private set

    /** Apps that can be handed words to look for. */
    var takers: List<Taker> by told(emptyList())
        private set

    /** Everything apps share, before Settings switches any of them off. */
    private var sharedWatchNext: List<TvProgram> = emptyList()
    private var sharedPreviews: Map<String, List<TvProgram>> = emptyMap()

    /** How many shows each app is sharing right now (with what GlassTV saw play), for Settings. */
    var sharing: Map<String, Int> by told(emptyMap())
        private set
    private var providerCounts: Map<String, Int> = emptyMap()

    /** Rows from the Glass family: what its apps share, or what GlassTV saw them play. */
    var familyRows: List<FamilyRow> by told(emptyList())
        private set
    private var sharedFamily: List<FamilyRow> = emptyList()
    private var familySharers: Set<String> = emptySet()
    private var installedPackages: Set<String> = emptySet()

    /** What the TV provider said last time, for Settings. */
    var providerReport: String by told("")
        private set

    /** Bumped when your own wallpaper is replaced, so the screen reloads it. */
    var wallpaperStamp: Long by told(0L)
        private set

    /** The weather, when anything that uses it is on (status bar, live background, appearance). */
    var forecast: Forecast? by told(null)
        private set

    /** False until apps are on screen; the screen waits for it to place focus. */
    var loaded: Boolean by told(false)
        private set

    /** Whether the Home button reaches GlassTV (the accessibility service, or a real default). */
    var homeReady: Boolean by told(false)
        private set

    /** Whether Android lets GlassTV read other apps' shows (READ_TV_LISTINGS). */
    var tvAccess: Boolean by told(false)
        private set

    /** Whether GlassTV can see what's playing (notification access). */
    var mediaAccess: Boolean by told(false)
        private set

    val nowPlaying = NowPlaying(context)

    init {
        WatchHistory.ensureLoaded(context)
        ListenHistory.ensureLoaded(context)
        // Called on the main thread whenever something new plays (or is forgotten).
        WatchHistory.addListener { applySources() }
        ListenHistory.addListener { applyFamily() }
    }

    /** The name shown for an app: the person's rename, or the app's own. */
    fun labelOf(app: TvApp): String = layout.renamed[app.packageName] ?: app.label

    fun reload() {
        loadJob?.cancel()
        loadJob = scope.launch {
            if (apps.isEmpty()) {
                val cached = withContext(Dispatchers.IO) { CustomBanners.apply(context, AppLoader.cached(context)) }
                if (cached.isNotEmpty() && apps.isEmpty()) {
                    apps = cached
                    loaded = true
                }
            }
            val list = withContext(Dispatchers.IO) { CustomBanners.apply(context, AppLoader.load(context)) }
            if (list != apps) apps = list
            if (!layout.topRowChosen) seedTopRow(list)
            loaded = true

            tvAccess = TvContent.hasPermission(context)
            val installed = list.mapTo(HashSet()) { it.packageName }
            val next = withContext(Dispatchers.IO) { TvContent.watchNext(context, installed) }
            val featuredByApp = withContext(Dispatchers.IO) { TvContent.previews(context, installed) }
            val tvInputs = withContext(Dispatchers.IO) { Inputs.list(context) }
            val sharers = withContext(Dispatchers.IO) { Family.sharers(context).keys }
            val asked = withContext(Dispatchers.IO) { Finding.takers(context, list) }
            val fromFamily = withContext(Dispatchers.IO) { Family.read(context, installed) }
            sharedWatchNext = next
            sharedPreviews = featuredByApp
            val counts = HashMap<String, Int>()
            next.forEach { counts.merge(it.packageName, 1) { a, b -> a + b } }
            featuredByApp.forEach { (pkg, list) -> counts.merge(pkg, list.size) { a, b -> a + b } }
            providerCounts = counts
            providerReport = TvContent.lastReport
            installedPackages = installed
            familySharers = sharers
            sharedFamily = fromFamily
            applySources()
            applyFamily()
            if (tvInputs != inputs) inputs = tvInputs
            if (asked.map { it.packageName } != takers.map { it.packageName }) takers = asked
        }
    }

    /**
     * Rebuilds Continue Watching, the shelves and Featured from what apps
     * share, leaving out any app switched off in Settings. No
     * reading involved, so a switch takes effect at once.
     */
    private fun applySources() {
        val off = settings.disabledSources
        // What apps share, and what GlassTV saw play, as one list: newest first, once each.
        val seen = if (settings.rememberWatching) WatchHistory.items.map { it.toProgram() } else emptyList()
        // When both have the same thing, the newest wins, but keeps the app's own link if
        // the other had one (some share a link straight back to the episode).
        val all = (sharedWatchNext + seen)
            .filter { it.packageName !in off }
            .groupBy { it.packageName + "|" + it.title.lowercase() }
            .values
            .map { same ->
                val newest = same.maxBy { it.lastEngaged }
                val link = newest.intentUri ?: same.firstNotNullOfOrNull { it.intentUri }
                if (link != newest.intentUri) newest.copy(intentUri = link) else newest
            }
            .sortedByDescending { it.lastEngaged }
        val row = TvContent.continueWatching(all)
        val counts = HashMap(providerCounts)
        seen.forEach { counts.merge(it.packageName, 1) { a, b -> a + b } }
        if (counts != sharing) sharing = counts
        val byApp = sharedPreviews.filterKeys { it !in off }
        if (row != watchNext) watchNext = row
        if (byApp != previews) previews = byApp
        val next = TvContent.featured(byApp, row)
        if (next != featured) featured = next
    }

    /**
     * The family rows: each sharing app's own, then for family apps that don't
     * share yet, one built from what played. A row title two apps both use
     * gets the app's name after it.
     */
    private fun applyFamily() {
        val rows = sharedFamily.filter { it.packageName !in layout.hidden }
        val counts = rows.groupingBy { it.title }.eachCount()
        val labels = apps.associate { it.packageName to labelOf(it) }
        val named = rows.map { r ->
            if ((counts[r.title] ?: 0) > 1) r.copy(title = r.title + " in " + (labels[r.packageName] ?: "")) else r
        }
        if (named != familyRows) familyRows = named
    }

    /**
     * The Music & podcasts row (or rows), from what played in audio apps that
     * don't share their own. Read by the home screen, which redraws it as
     * [ListenHistory] or the together/apart setting changes.
     */
    fun listeningRows(): List<FamilyRow> {
        if (!settings.rememberWatching) return emptyList()
        return Family.listeningRows(
            items = ListenHistory.items,
            sharing = familySharers,
            installed = installedPackages,
            hidden = layout.hidden,
            together = settings.listenRows == ListenRows.Together,
            isPodcast = { w -> w.podcast || w.duration >= 12 * 60_000L || Family.isPodcastApp(context, w.packageName) }
        )
    }

    /** Settings, Shows: an app's shows in or out of every row. */
    fun setSourcesEnabled(packages: Collection<String>, on: Boolean) {
        settings.setSourcesEnabled(packages, on)
        applySources()
    }

    /** Settings, Shows, Remember What I Watch. Off also forgets everything. */
    fun setRememberWatching(on: Boolean) {
        settings.rememberWatching = on
        if (!on) {
            WatchHistory.clear(context)
            ListenHistory.clear(context)
        }
        applySources()
        applyFamily()
    }

    fun forgetWatched(key: String) {
        WatchHistory.remove(context, key)
        ListenHistory.remove(context, key)
    }

    fun clearWatched() {
        WatchHistory.clear(context)
        ListenHistory.clear(context)
    }

    /** Refreshes [forecast] (cached for 30 minutes underneath). */
    fun refreshWeather() {
        scope.launch {
            val f = Weather.forecast(context, settings.tempUnit, settings.weatherCity)
            if (f != null && f != forecast) forecast = f
        }
    }

    /** Settings, This TV, Back Up Now. Returns where it went, or null. */
    suspend fun backupNow(): String? = withContext(Dispatchers.IO) { Backup.save(context, apps, layout, settings) }

    /** Restores [data] in place: settings, layout, banners and wallpaper, then everything is re-read. */
    suspend fun restore(data: BackupData): Boolean {
        val ok = withContext(Dispatchers.IO) { Backup.restore(context, data) }
        if (ok) {
            settings.reload()
            layoutStore.reload()
            wallpaperStamp = System.currentTimeMillis()
            reload()
        }
        return ok
    }

    /** Your own banner for [pkg] from a picture on the TV; null clears it. */
    fun setBanner(pkg: String, pictureUri: String?) {
        scope.launch {
            withContext(Dispatchers.IO) {
                if (pictureUri == null) CustomBanners.clear(context, pkg) else CustomBanners.set(context, pkg, pictureUri)
            }
            reload()
        }
    }

    fun hasCustomBanner(pkg: String) = CustomBanners.has(context, pkg)

    /** Copies a picture on the TV in as the wallpaper, and switches to it. */
    fun setCustomWallpaper(pictureUri: String) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) { LocalPictures.setWallpaper(context, pictureUri) }
            if (ok) {
                settings.behind = Settings.WALL + Wallpapers.CUSTOM_ID
                wallpaperStamp = System.currentTimeMillis()
            }
        }
    }

    fun refreshAccess() {
        homeReady = isHomeServiceOn(context) || isDefaultHome(context)
        tvAccess = TvContent.hasPermission(context)
        mediaAccess = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    }

    /** True once GlassTV has asked for TV listings, so it never nags on every start. */
    var askedForTvAccess: Boolean
        get() = prefs.getBoolean(KEY_ASKED_TV, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ASKED_TV, value).apply()
        }

    /** Settings, Home Screen, Reset the Dock: back to the suggested apps. */
    fun resetTopRow() {
        layoutStore.clearFolders()
        seedTopRow(apps)
    }

    /**
     * The first dock: the big streaming apps if they're installed, in this
     * order, then other TV apps the person installed themselves, up to six.
     * Only until it's first changed.
     */
    private fun seedTopRow(list: List<TvApp>) {
        val installed = list.associateBy { it.packageName }
        val picks = LinkedHashSet<String>()
        PREFERRED.filterTo(picks) { it in installed }
        list.filter { it.isTvApp && !it.isSystem }
            .sortedBy { it.label.lowercase() }
            .forEach { if (picks.size < 6) picks.add(it.packageName) }
        if (picks.size < 4) {
            list.filter { it.isTvApp }.forEach { if (picks.size < 6) picks.add(it.packageName) }
        }
        layoutStore.seedTopRow(picks.take(6))
    }

    companion object {
        private const val KEY_ASKED_TV = "askedTvAccess"

        private val PREFERRED = listOf(
            "com.google.android.youtube.tv",
            "com.nuvio.tv",
            "com.nuvio.app",
            "com.apple.atve.androidtv.appletv",
            "com.coupang.mobile.play",
            "com.netflix.ninja",
            "com.disney.disneyplus",
            "com.amazon.amazonvideo.livingroom",
            "com.wbd.stream",
            "com.plexapp.android",
            "com.spotify.tv.android",
            "com.google.android.youtube.tvmusic",
            "com.glasscast.app",
            "tv.twitch.android.app"
        )

        @Volatile
        private var instance: LauncherStore? = null

        fun get(context: Context): LauncherStore =
            instance ?: synchronized(this) {
                instance ?: LauncherStore(context.applicationContext).also { instance = it }
            }

        fun isHomeServiceOn(context: Context): Boolean {
            val enabled = AndroidSettings.Secure.getString(
                context.contentResolver, AndroidSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val ours = ComponentName(context, HomeKeyService::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == ours }
        }

        /** True on boxes where GlassTV really is the chosen launcher (Shield, set over adb…). */
        fun isDefaultHome(context: Context): Boolean {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved = context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
            return resolved?.activityInfo?.packageName == context.packageName
        }
    }
}
