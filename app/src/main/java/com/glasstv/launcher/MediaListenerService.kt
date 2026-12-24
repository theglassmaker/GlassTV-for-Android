package com.glasstv.launcher

import android.content.ComponentName
import android.service.notification.NotificationListenerService
import com.glasstv.launcher.data.PlaybackRecorder

/**
 * Exists so GlassTV can see what's playing.
 *
 * Android hands out the list of active media sessions (title, artwork,
 * play/pause) to apps with notification access, and this service is what
 * that access is granted to. It doesn't read or keep any notifications.
 *
 * While it's connected it also runs the [PlaybackRecorder], which keeps
 * Continue Watching from what plays in video apps (see WatchHistory).
 */
class MediaListenerService : NotificationListenerService() {

    private var recorder: PlaybackRecorder? = null

    override fun onListenerConnected() {
        super.onListenerConnected()
        recorder?.stop()
        recorder = PlaybackRecorder(applicationContext, ComponentName(this, MediaListenerService::class.java)).also { it.start() }
    }

    override fun onListenerDisconnected() {
        recorder?.stop()
        recorder = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        recorder?.stop()
        recorder = null
        super.onDestroy()
    }
}
