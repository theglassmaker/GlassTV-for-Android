package com.glasstv.launcher.data

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.view.KeyEvent
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationManagerCompat
import com.glasstv.launcher.MediaListenerService
import kotlin.math.abs

/** What's playing right now, in any app, as a snapshot. */
class Playing(
    val packageName: String,
    val appLabel: String,
    val title: String,
    val artist: String?,
    val art: Bitmap?,
    /** Says which picture [art] is: the same one still, when the player hands it over again. */
    val artKey: String,
    val artUri: String?,
    val isPlaying: Boolean,
    /** Position at [positionTime] (elapsedRealtime). */
    val position: Long,
    val positionTime: Long,
    val speed: Float,
    val duration: Long,
    val canSkipNext: Boolean,
    val canSkipPrevious: Boolean
) {
    fun positionNow(): Long {
        if (!isPlaying) return position
        val moved = ((SystemClock.elapsedRealtime() - positionTime) * speed).toLong()
        val now = position + moved
        return if (duration > 0L) now.coerceIn(0L, duration) else now.coerceAtLeast(0L)
    }

    /** Whether [other] says nothing new: the same thing, playing on from where it would be by now anyway. */
    fun same(other: Playing) = packageName == other.packageName && appLabel == other.appLabel && title == other.title && artist == other.artist && artKey == other.artKey && artUri == other.artUri &&
        isPlaying == other.isPlaying && duration == other.duration && speed == other.speed && canSkipNext == other.canSkipNext && canSkipPrevious == other.canSkipPrevious && abs(positionNow() - other.positionNow()) < 1_500L
}

/**
 * Follows the active media session (whatever app it belongs to)
 * and says what it is, with play/pause and skip.
 *
 * Needs notification access for MediaListenerService; without it
 * [hasAccess] is false and the Control Center offers to open that setting.
 */
class NowPlaying(private val context: Context) {

    var current: Playing? by told(null)
        private set

    var hasAccess: Boolean by told(false)
        private set

    private val component = ComponentName(context, MediaListenerService::class.java)
    private val manager: MediaSessionManager? = context.getSystemService(MediaSessionManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var controller: MediaController? = null
    private var listening = false

    /*
     * Players say where they are every second or so, and asking a session for its
     * metadata hands over a fresh copy of the picture every time. So it's only asked
     * for when it has changed, and a picture that turns out to be the one that's
     * already there stays there.
     */
    private var said: MediaMetadata? = null
    private var art: Bitmap? = null
    private var artKey = ""
    private var artOf = ""

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        pick(list.orEmpty())
    }

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
        override fun onMetadataChanged(metadata: MediaMetadata?) { hear(metadata); refresh() }
        override fun onSessionDestroyed() = refreshSessions()
    }

    fun start() {
        hasAccess = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        val m = manager
        if (!hasAccess || m == null) {
            stop()
            current = null
            return
        }
        if (!listening) {
            try {
                m.addOnActiveSessionsChangedListener(sessionsListener, component, main)
                listening = true
            } catch (e: SecurityException) {
                hasAccess = false
                return
            }
        }
        refreshSessions()
    }

    fun stop() {
        if (listening) {
            runCatching { manager?.removeOnActiveSessionsChangedListener(sessionsListener) }
            listening = false
        }
        controller?.let { c -> runCatching { c.unregisterCallback(callback) } }
        controller = null
    }

    fun playPause() {
        val c = controller ?: return
        val actions = c.playbackState?.actions ?: 0L
        val playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
        val can = if (playing) PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE else PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE
        if (actions and can != 0L) {
            if (playing) c.transportControls.pause() else c.transportControls.play()
        } else {
            mediaKey(c, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }
    }

    /*
     * Next and previous go as media keys, the way the remote's buttons do,
     * not as direct commands: some players ignore
     * a skip from another app's controller but always answer the keys.
     */
    fun next() {
        controller?.let { mediaKey(it, KeyEvent.KEYCODE_MEDIA_NEXT) }
    }

    fun previous() {
        controller?.let { mediaKey(it, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
    }

    private fun mediaKey(c: MediaController, code: Int) {
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0)
        val up = KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0)
        // Through the system, exactly as the remote's own button arrives (players trust that most);
        // straight to the session if the system won't take it; a plain command as the last resort.
        val viaSystem = runCatching {
            val audio = context.getSystemService(AudioManager::class.java) ?: error("no audio")
            audio.dispatchMediaKeyEvent(down)
            audio.dispatchMediaKeyEvent(up)
        }.isSuccess
        if (!viaSystem) {
            val viaSession = runCatching { c.dispatchMediaButtonEvent(down) && c.dispatchMediaButtonEvent(up) }.getOrDefault(false)
            if (!viaSession) runCatching {
                when (code) {
                    KeyEvent.KEYCODE_MEDIA_NEXT -> c.transportControls.skipToNext()
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS -> c.transportControls.skipToPrevious()
                    else -> c.transportControls.play()
                }
            }
        }
        // Some players only report the new track a moment later.
        main.postDelayed({ hear(controller?.metadata); refresh() }, 400L)
    }

    private fun refreshSessions() {
        val list: List<MediaController> = try {
            manager?.getActiveSessions(component).orEmpty()
        } catch (e: SecurityException) {
            emptyList()
        }
        pick(list)
    }

    private fun pick(list: List<MediaController>) {
        val chosen = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list.firstOrNull { it.metadata != null }
        if (chosen?.sessionToken != controller?.sessionToken) {
            controller?.let { c -> runCatching { c.unregisterCallback(callback) } }
            controller = chosen
            chosen?.registerCallback(callback, main)
        }
        hear(chosen?.metadata); refresh()
    }

    /** What the session says is on, and its picture, if that's another one than before. */
    private fun hear(md: MediaMetadata?) {
        said = md; val b = md?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val what = "${controller?.packageName} ${md?.getString(MediaMetadata.METADATA_KEY_TITLE)}"
        // Some leave it out for a moment, and then say it all again.
        if (b == null) { if (what != artOf) { art = null; artKey = "" }; return }
        val small = scaled(b); val key = small?.let(::look).orEmpty(); artOf = what; if (key == artKey && art != null) return
        art = small; artKey = key
    }

    /** What a picture looks like, in short: its shape, and a hundred places in it. */
    private fun look(b: Bitmap): String {
        var h = 17L; for (y in 0 until 10) for (x in 0 until 10) h = h * 1_000_003L + b.getPixel((b.width - 1) * x / 9, (b.height - 1) * y / 9)
        return "${b.width}x${b.height}:" + java.lang.Long.toHexString(h)
    }

    private fun refresh() {
        val c = controller
        val md = said
        val title = md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.takeIf { it.isNotBlank() }
            ?: md?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
        if (c == null || md == null || title == null) {
            current = null
            return
        }
        val artist = listOf(
            MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,
            MediaMetadata.METADATA_KEY_ARTIST,
            MediaMetadata.METADATA_KEY_ALBUM_ARTIST
        ).firstNotNullOfOrNull { key -> md.getString(key)?.takeIf { it.isNotBlank() } }

        val artUri = listOf(
            MediaMetadata.METADATA_KEY_ART_URI,
            MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
            MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI
        ).firstNotNullOfOrNull { key -> md.getString(key)?.takeIf { it.isNotBlank() } }

        val state = c.playbackState
        val actions = state?.actions ?: 0L
        val playing = state?.state == PlaybackState.STATE_PLAYING || state?.state == PlaybackState.STATE_BUFFERING
        val next = Playing(
            packageName = c.packageName,
            appLabel = appLabel(c.packageName),
            title = title,
            artist = artist,
            art = art,
            artKey = artKey,
            artUri = if (art == null) artUri else null,
            isPlaying = playing,
            position = state?.position ?: 0L,
            positionTime = state?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime(),
            speed = state?.playbackSpeed?.takeIf { it > 0f } ?: 1f,
            duration = md.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L),
            canSkipNext = (actions and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L,
            canSkipPrevious = (actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L
        )
        if (current?.same(next) != true) current = next
    }

    /** Small enough to keep, and one that can be looked at: some players hand over one that only the graphics chip can read. */
    private fun scaled(from: Bitmap): Bitmap? = runCatching {
        val max = 400
        val source = if (from.config == Bitmap.Config.HARDWARE) from.copy(Bitmap.Config.ARGB_8888, false) else from
        if (source.width > max || source.height > max) {
            val s = max.toFloat() / maxOf(source.width, source.height)
            Bitmap.createScaledBitmap(source, (source.width * s).toInt().coerceAtLeast(1), (source.height * s).toInt().coerceAtLeast(1), true)
        } else {
            source
        }
    }.getOrNull()

    private val labels = HashMap<String, String>()
    private fun appLabel(pkg: String): String = labels.getOrPut(pkg) {
        runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
    }
}
