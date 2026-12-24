package com.glasstv.launcher.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.math.abs

/** Something GlassTV saw play: a show or video, or (Listening) an album or episode. */
data class Watched(
    val key: String,
    val packageName: String,
    val title: String,
    /** The channel, show, artist or episode line the app gave, if any. */
    val subtitle: String?,
    /** A file GlassTV saved the artwork to, or the app's own artwork URL. */
    val art: String?,
    val artIsPortrait: Boolean,
    val position: Long,
    val duration: Long,
    val updatedAt: Long,
    /** The app's own id for it (often a video's id). */
    val mediaId: String? = null,
    /** Album or podcast art: shown square, not cropped to 16:9. */
    val square: Boolean = false,
    /** A podcast episode rather than music: for the Podcasts row when music and podcasts are apart. */
    val podcast: Boolean = false
) {
    fun toProgram(): TvProgram = TvProgram(
        id = -abs(key.hashCode().toLong()) - 1,
        packageName = packageName,
        title = title,
        subtitle = subtitle,
        description = null,
        landscapeArt = if (artIsPortrait || square) null else art,
        portraitArt = if (artIsPortrait || square) art else null,
        intentUri = deepLink(),
        progress = if (duration > 0L) (position.toFloat() / duration).coerceIn(0f, 1f) else null,
        remainingMillis = if (duration > 0L) (duration - position).coerceAtLeast(0L) else null,
        lastEngaged = updatedAt,
        weight = 0,
        historyKey = key,
        squareArt = square
    )

    /**
     * Where OK goes when the app's session is gone: for YouTube, the exact
     * video at the second you left it; for anything else, nothing (the app).
     */
    private fun deepLink(): String? {
        if (packageName !in Sources.YouTube.packages) return null
        val id = youTubeId(mediaId, art) ?: return null
        val at = if (duration > 0L) "&t=${(position / 1000).coerceAtLeast(0)}s" else ""
        return Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$id$at"))
            .setPackage(packageName)
            .toUri(Intent.URI_INTENT_SCHEME)
    }

    companion object {
        private val ID = Regex("^[A-Za-z0-9_-]{11}$")
        private val THUMB = Regex("ytimg\\.com/(?:vi|vi_webp)/([A-Za-z0-9_-]{11})/")
        private val WATCH = Regex("[?&]v=([A-Za-z0-9_-]{11})")

        /** YouTube's media id is usually the video id; failing that, it's in the thumbnail's address. */
        fun youTubeId(mediaId: String?, art: String?): String? =
            mediaId?.takeIf { ID.matches(it) }
                ?: mediaId?.let { WATCH.find(it)?.groupValues?.get(1) }
                ?: art?.let { THUMB.find(it)?.groupValues?.get(1) }
    }
}

/**
 * A short list of what GlassTV saw play, kept on this TV.
 *
 * Google TV fills its own Continue Watching from Google's servers, so most
 * apps there never write to the TV provider that other launchers can read.
 * But every app that plays tells Android what's playing (that's how the
 * remote's play button and Google Assistant work), and GlassTV already has
 * notification access for the Control Center. So it keeps two short lists:
 *
 *   Watching   video apps: Continue Watching
 *   Listening  the Glass family's own audio apps:
 *              Recently Played and Continue Listening, until those apps
 *              share their own rows (see Family.kt)
 *
 * In files in GlassTV's own storage, and switchable off in Settings,
 * Shows, which also clears them.
 */
open class PlayHistory(private val dirName: String, private val max: Int, private val dropFinished: Boolean) {

    /** Watched to here (or within the last two minutes of something long) counts as finished. */
    private val done = 0.95f

    var items: List<Watched> by told(emptyList())
        private set

    private var loaded = false
    private val listeners = ArrayList<() -> Unit>()

    fun addListener(l: () -> Unit) { listeners += l }

    private fun dir(context: Context) = File(context.filesDir, dirName).apply { mkdirs() }
    private fun file(context: Context) = File(dir(context), "history.json")

    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        items = runCatching { read(file(context)) }.getOrDefault(emptyList())
    }

    fun remove(context: Context, key: String) {
        ensureLoaded(context)
        val gone = items.firstOrNull { it.key == key } ?: return
        items = items - gone
        gone.art?.takeIf { it.startsWith("file://") }?.let { File(it.removePrefix("file://").substringBefore('?')).delete() }
        save(context)
    }

    /** Drops entries that shouldn't be here (music that got into Continue Watching before 0.6). */
    fun removeWhere(context: Context, test: (Watched) -> Boolean) {
        ensureLoaded(context)
        val keep = items.filterNot(test)
        if (keep.size == items.size) return
        items = keep
        save(context)
    }

    fun clear(context: Context) {
        items = emptyList()
        dir(context).listFiles()?.forEach { it.delete() }
        notifyChanged()
    }

    /** Called by the recorder, on the main thread, as playback changes. */
    internal fun record(context: Context, w: Watched, persist: Boolean) {
        ensureLoaded(context)
        val rest = items.filterNot { it.key == w.key }
        val long = w.duration > 600_000L
        val finished = dropFinished && w.duration > 0L &&
            (w.position >= w.duration * done || (long && w.duration - w.position < 120_000L))
        items = if (finished) rest else (listOf(w) + rest).take(max)
        if (persist || finished) save(context)
    }

    private fun save(context: Context) {
        val list = items
        runCatching {
            val arr = JSONArray()
            for (w in list) {
                arr.put(
                    JSONObject()
                        .put("k", w.key).put("p", w.packageName).put("t", w.title)
                        .put("s", w.subtitle ?: JSONObject.NULL).put("a", w.art ?: JSONObject.NULL)
                        .put("ap", w.artIsPortrait).put("pos", w.position).put("dur", w.duration).put("u", w.updatedAt)
                        .put("m", w.mediaId ?: JSONObject.NULL).put("sq", w.square).put("pc", w.podcast)
                )
            }
            val tmp = File(file(context).path + ".tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(file(context))
            // Art no entry points to any more.
            val keep = list.mapNotNull { it.art?.removePrefix("file://")?.substringBefore('?') }.toSet()
            dir(context).listFiles()?.forEach { f -> if (f.name.endsWith(".jpg") && f.path !in keep) f.delete() }
        }
        notifyChanged()
    }

    private fun notifyChanged() = listeners.forEach { runCatching { it() } }

    private fun read(f: File): List<Watched> {
        if (!f.exists()) return emptyList()
        val arr = JSONArray(f.readText())
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Watched(
                key = o.getString("k"),
                packageName = o.getString("p"),
                title = o.getString("t"),
                subtitle = o.optString("s").takeIf { !o.isNull("s") && it.isNotBlank() },
                art = o.optString("a").takeIf { !o.isNull("a") && it.isNotBlank() },
                artIsPortrait = o.optBoolean("ap", false),
                position = o.optLong("pos"),
                duration = o.optLong("dur"),
                updatedAt = o.optLong("u"),
                mediaId = o.optString("m").takeIf { !o.isNull("m") && it.isNotBlank() },
                square = o.optBoolean("sq", false),
                podcast = o.optBoolean("pc", false)
            )
        }
    }

    // ------------------------------------------------------------ artwork

    internal fun saveArt(context: Context, key: String, bitmap: Bitmap): String? = runCatching {
        val name = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)
        val f = File(dir(context), "$name.jpg")
        val max = 640
        val scaled = if (bitmap.width > max) {
            val s = max.toFloat() / bitmap.width
            Bitmap.createScaledBitmap(bitmap, max, (bitmap.height * s).toInt().coerceAtLeast(1), true)
        } else {
            bitmap
        }
        FileOutputStream(f).use { scaled.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        "file://${f.path}?v=${f.lastModified()}"
    }.getOrNull()
}

/** Continue Watching, from what plays in video apps. */
object WatchHistory : PlayHistory("history", max = 40, dropFinished = true)

/** Recently Played and Continue Listening, from the Glass family's audio apps. */
object ListenHistory : PlayHistory("listening", max = 30, dropFinished = true)

/**
 * Watches every media session while notification access is on, and feeds
 * the two histories. Started by MediaListenerService, so it runs whichever
 * app is in front, and costs nothing between changes: it only wakes when a
 * session's state or metadata changes, plus a save every 30 seconds of play.
 */
class PlaybackRecorder(private val context: Context, private val component: ComponentName) {

    private enum class Kind { Watch, Listen }

    private val manager: MediaSessionManager? = context.getSystemService(MediaSessionManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val watched = HashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
    private val lastSave = HashMap<String, Long>()
    private val artFor = HashMap<String, String?>()

    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { list -> track(list.orEmpty()) }

    fun start() {
        WatchHistory.ensureLoaded(context)
        ListenHistory.ensureLoaded(context)
        // Songs recorded before music was told apart from shows.
        WatchHistory.removeWhere(context) { w -> isAudio(w.packageName) || (w.square && w.duration in 1L until SONG_MAX) }
        val m = manager ?: return
        runCatching {
            m.addOnActiveSessionsChangedListener(sessions, component, main)
            track(m.getActiveSessions(component))
        }
    }

    fun stop() {
        runCatching { manager?.removeOnActiveSessionsChangedListener(sessions) }
        watched.values.forEach { (c, cb) -> runCatching { c.unregisterCallback(cb) } }
        watched.clear()
    }

    private fun track(list: List<MediaController>) {
        val tokens = list.map { it.sessionToken }.toSet()
        // Sessions that ended: unhook (their last state was already recorded).
        watched.keys.filter { it !in tokens }.forEach { t ->
            watched.remove(t)?.let { (c, cb) -> runCatching { c.unregisterCallback(cb) } }
        }
        for (c in list) {
            if (c.sessionToken in watched) continue
            val kind = kindOf(c.packageName) ?: continue
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) = capture(c, kind)
                override fun onMetadataChanged(metadata: MediaMetadata?) = capture(c, kind)
                override fun onSessionDestroyed() = capture(c, kind, ending = true)
            }
            runCatching { c.registerCallback(cb, main) }
            watched[c.sessionToken] = c to cb
            capture(c, kind)
        }
    }

    private fun capture(c: MediaController, kind: Kind, ending: Boolean = false) {
        if (!LauncherStore.get(context).settings.rememberWatching) return
        val md = c.metadata ?: return
        val title = md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.takeIf { it.isNotBlank() }
            ?: md.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
            ?: return
        val state = c.playbackState ?: return
        val playing = state.state == PlaybackState.STATE_PLAYING
        // Only things that actually played: an app's idle "now showing" metadata doesn't count.
        if (state.state == PlaybackState.STATE_NONE || state.state == PlaybackState.STATE_ERROR) return
        val duration = md.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
        val album = md.getString(MediaMetadata.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() }
        val artist = listOf(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            .firstNotNullOfOrNull { k -> md.getString(k)?.takeIf { it.isNotBlank() } }
        // A podcast: from a podcast app, or anything long (a song past twelve minutes is rare).
        val podcast = kind == Kind.Listen && (Family.isPodcastApp(context, c.packageName) || duration >= SONG_MAX)
        // A song (short, with an album) is remembered as its album; an episode as itself.
        val song = kind == Kind.Listen && !podcast && album != null && duration in 1L until 15 * 60_000L

        // Music from an app that isn't a music app (a video app, a browser, a TV's own player)
        // stays out of Continue Watching: shows and films don't come with an album, a
        // "Topic" channel or square cover art on a four-minute track.
        if (kind == Kind.Watch) {
            val squareCover = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)?.let { abs(it.height - it.width) < it.width * 0.15f } == true
            val music = album != null ||
                artist?.endsWith(" - Topic") == true ||
                artist?.contains("VEVO", ignoreCase = true) == true ||
                (squareCover && duration in 1L until SONG_MAX)
            if (music) return
        }

        // A short clip, trailer or preview isn't worth continuing (songs are different).
        if (!song && duration in 1L until 90_000L) return
        var position = state.position
        if (playing) position += ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong()
        if (!song && position < 15_000L && duration > 0L) return // barely started

        val shownTitle = if (song) album!! else title
        val subtitle = if (song) {
            artist
        } else {
            listOf(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM)
                .firstNotNullOfOrNull { k -> md.getString(k)?.takeIf { it.isNotBlank() && it != title } }
        }
        val key = c.packageName + "|" + (if (song) "album:" else "") + shownTitle.lowercase()
        val mediaId = md.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)?.takeIf { it.isNotBlank() }

        // Artwork: the app's URL if it gives one, else the bitmap it hands over, saved once.
        val history = if (kind == Kind.Watch) WatchHistory else ListenHistory
        val artUri = listOf(
            MediaMetadata.METADATA_KEY_ART_URI,
            MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
            MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI
        ).firstNotNullOfOrNull { k -> md.getString(k)?.takeIf { it.startsWith("http") } }
        val bitmap = md.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val art = artUri ?: artFor.getOrPut(key) { bitmap?.let { history.saveArt(context, key, it) } }
            ?: history.items.firstOrNull { it.key == key }?.art
        val portrait = bitmap != null && artUri == null && bitmap.height > bitmap.width * 1.15f
        // Music and podcast art is square; so is any bitmap that's about as tall as it is wide.
        val square = kind == Kind.Listen || (bitmap != null && artUri == null && abs(bitmap.height - bitmap.width) < bitmap.width * 0.15f)

        val now = System.currentTimeMillis()
        val due = now - (lastSave[key] ?: 0L) > 30_000L
        val persist = !playing || ending || due
        if (persist) lastSave[key] = now
        history.record(
            context,
            Watched(
                key, c.packageName, shownTitle, subtitle, art, portrait && !square,
                if (song) 0L else position.coerceAtLeast(0L),
                if (song) 0L else duration,
                now, mediaId, square, podcast
            ),
            persist
        )
    }

    /** Music and podcast apps go to Listening; the rest to Watching. */
    private fun kindOf(pkg: String): Kind? {
        if (pkg == context.packageName) return null
        if (Family.isAudioFamily(context, pkg) || isAudio(pkg)) return Kind.Listen
        return Kind.Watch
    }

    private fun isAudio(pkg: String): Boolean {
        if (pkg in AUDIO_APPS) return true
        val info = runCatching { context.packageManager.getApplicationInfo(pkg, 0) }.getOrNull() ?: return false
        return info.category == ApplicationInfo.CATEGORY_AUDIO
    }

    private companion object {
        /** Longer than this, a square-covered track is more likely a podcast or a concert than a song. */
        const val SONG_MAX = 12 * 60_000L

        /** Music and podcast apps that don't all file themselves as audio. */
        val AUDIO_APPS = setOf(
            "com.naver.vibe", "com.kakao.music", "com.apple.android.music.tv",
            "com.qobuz.music", "com.plexapp.plexamp", "com.audible.application",
            "com.deezer.android.tv", "com.tidal.android.tv", "com.iheartradio.android.tv",
            "com.spotify.tv.android", "com.spotify.music",
            "com.google.android.youtube.tvmusic", "com.google.android.apps.youtube.music",
            "com.apple.android.music", "com.amazon.music.tv", "com.amazon.mp3",
            "com.iloen.melon", "com.ktmusic.geniemusic", "com.skplanet.musicmate", "com.neowiz.android.bugs",
            "com.soundcloud.android", "deezer.android.tv", "com.aspiro.tidal",
            "com.pandora.android", "tunein.player",
            "au.com.shiftyjelly.pocketcasts", "com.google.android.apps.podcasts"
        )
    }
}
