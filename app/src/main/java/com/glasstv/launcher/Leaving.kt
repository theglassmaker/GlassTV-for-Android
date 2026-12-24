package com.glasstv.launcher

import android.app.Activity
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.glasstv.launcher.data.Inputs
import com.glasstv.launcher.data.TvApp
import com.glasstv.launcher.data.TvInput
import com.glasstv.launcher.data.TvProgram
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Handing off to other apps and to Android. Everything is wrapped: a TV with
 * a cut-down Settings app is the norm, not the exception, and a launcher
 * must never crash because a page it asked for doesn't exist.
 */

/** Every one of these says whether it did anything. */
fun Context.launchApp(app: TvApp): Boolean {
    val category = if (app.isTvApp) Intent.CATEGORY_LEANBACK_LAUNCHER else Intent.CATEGORY_LAUNCHER
    val intent = Intent(Intent.ACTION_MAIN)
        .addCategory(category)
        .setComponent(app.component)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    return tryStart(intent) || launchPackage(app.packageName)
}

fun Context.launchPackage(packageName: String): Boolean {
    val intent = packageManager.getLeanbackLaunchIntentForPackage(packageName)
        ?: packageManager.getLaunchIntentForPackage(packageName) ?: return false
    return tryStart(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/**
 * Opens a show (or album, or episode) where you left it:
 *
 *  1. If its app still has it loaded (paused in the background), that
 *     session is brought back to the front and told to play: it carries on
 *     from the exact second, whatever the app.
 *  2. Otherwise the link the app shared (or, for a YouTube video, that video at the
 *     second you stopped, worked out from what played).
 *  3. Otherwise the app itself, which most video apps resume on their own.
 */
fun Context.openProgram(program: TvProgram, app: TvApp?): Boolean {
    if (program.historyKey != null && resumeSession(program)) return true
    val uri = program.intentUri
    if (uri != null) {
        val intent = runCatching { Intent.parseUri(uri, Intent.URI_INTENT_SCHEME) }.getOrNull()?.cleaned()
        if (intent != null) {
            // A link with no app named opens in the app that shared it, not whatever claims the link.
            if (intent.component == null && intent.`package` == null &&
                tryStart(Intent(intent).setPackage(program.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ) return true
            if (tryStart(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) return true
        }
    }
    return if (app != null) launchApp(app) else launchPackage(program.packageName)
}

/**
 * A link another app handed over, made safe to start as GlassTV: no
 * permission grants riding along, no hidden second intent.
 */
private fun Intent.cleaned(): Intent = apply {
    selector = null
    flags = flags and (
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        ).inv()
    clipData = null
}

/** Android's own pages, and what they're for. */
object Leaving {

    /** Asks Android for the pictures on this TV, or for what apps share: set by the activity while it's there. */
    var askPictures: (() -> Unit)? = null
    var askShows: (() -> Unit)? = null

    fun info(c: Context, pkg: String) = c.tryStart(page(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.fromParts("package", pkg, null)))
    fun uninstall(c: Context, pkg: String) = c.tryStart(page(Intent.ACTION_DELETE).setData(Uri.parse("package:$pkg")))
    fun accessibility(c: Context) = c.tryStart(page(Settings.ACTION_ACCESSIBILITY_SETTINGS)) || settings(c)
    /** Notification access, which is what lets GlassTV see what's playing. */
    fun media(c: Context) = c.tryStart(page(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) || settings(c)
    fun wifi(c: Context) = c.tryStart(page(Settings.ACTION_WIFI_SETTINGS)) || settings(c)
    /** Display and sound, on Google TV: picture, resolution, audio. */
    fun display(c: Context) = c.tryStart(page(Settings.ACTION_SOUND_SETTINGS)) || c.tryStart(page(Settings.ACTION_DISPLAY_SETTINGS)) || settings(c)
    fun saver(c: Context) = c.tryStart(page(Settings.ACTION_DREAM_SETTINGS)) || settings(c)
    fun settings(c: Context) = c.tryStart(page(Settings.ACTION_SETTINGS))
    fun web(c: Context, url: String) = c.tryStart(page(Intent.ACTION_VIEW).setData(Uri.parse(url)))
    fun input(c: Context, input: TvInput) = c.tryStart(Inputs.intent(input))

    /**
     * Remotes and accessories. Google TV's Settings has no page for the usual
     * Bluetooth action (it falls back to the main page), so: its own page where
     * there is one, then a Bluetooth page if the TV really has one, then pairing
     * a new accessory, then Settings.
     */
    fun bluetooth(c: Context): Boolean {
        val accessories = "com.android.tv.settings.accessories.sliceprovider"
        if (runCatching { c.packageManager.resolveContentProvider(accessories, 0) }.getOrNull() != null) {
            if (c.tryStart(page("android.settings.SLICE_SETTINGS").putExtra("TAG_TARGET_URI", "content://$accessories/general").putExtra("TAG_SCREEN_TITLE", "Remotes & Accessories"))) return true
        }
        fun who(action: String) = runCatching { c.packageManager.resolveActivity(Intent(action), 0)?.activityInfo?.name }.getOrNull()
        val target = who(Settings.ACTION_BLUETOOTH_SETTINGS)
        if (target != null && target != who(Settings.ACTION_SETTINGS) && c.tryStart(page(Settings.ACTION_BLUETOOTH_SETTINGS))) return true
        return c.tryStart(page("com.google.android.intent.action.CONNECT_INPUT")) || settings(c)
    }

    private fun page(action: String) = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun version(c: Context): String = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull().orEmpty()

    /**
     * Android 13 and later gray out the accessibility switch for apps installed
     * from a file ("restricted setting"). Installed over adb or from a store, it
     * isn't. True when that block is on, so setup can say how to lift it.
     */
    fun blocked(c: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT < 33) return false
        val ops = c.getSystemService(android.app.AppOpsManager::class.java) ?: return false
        val mode = ops.unsafeCheckOpNoThrow("android:access_restricted_settings", android.os.Process.myUid(), c.packageName)
        mode == android.app.AppOpsManager.MODE_ERRORED || mode == android.app.AppOpsManager.MODE_IGNORED
    }.getOrDefault(false)

    const val BLOCKED = "Android is blocking the Home button’s switch because GlassTV was installed from a file. Run this once from a computer and try again: adb shell appops set com.glasstv.launcher ACCESS_RESTRICTED_SETTINGS allow"

    private val scope = kotlinx.coroutines.MainScope()
    /** Backs everything up, and says where it went, or null. */
    fun backUp(store: com.glasstv.launcher.data.LauncherStore, done: (String?) -> Unit) { scope.launch { done(store.backupNow()) } }
    /** Puts the backup at [uri] back, and says whether it could be read. */
    fun restore(store: com.glasstv.launcher.data.LauncherStore, uri: String, done: (Boolean) -> Unit) { scope.launch { val d = withContext(Dispatchers.IO) { com.glasstv.launcher.data.Backup.read(store.context, uri) }; done(d != null && store.restore(d)) } }
}

internal fun Context.tryStart(intent: Intent): Boolean =
    try {
        // From the Home button's service there's no screen of GlassTV's own to go on from.
        if (this !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        true
    } catch (e: Exception) {
        false
    }

/** Step 1 of [openProgram]: a live session in the same app, playing the same thing. */
private fun Context.resumeSession(program: TvProgram): Boolean {
    val manager = getSystemService(MediaSessionManager::class.java) ?: return false
    val sessions = runCatching {
        manager.getActiveSessions(ComponentName(this, MediaListenerService::class.java))
    }.getOrNull() ?: return false
    val c = sessions.firstOrNull { it.packageName == program.packageName && sameThing(it, program) } ?: return false
    val shown = c.sessionActivity?.let { pi ->
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                // Android 14 lets another app's PendingIntent start an activity only if the sender says so.
                val options = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                pi.send(this, 0, null, null, null, null, options.toBundle())
            } else {
                pi.send()
            }
            true
        }.getOrDefault(false)
    } ?: false
    if (!shown) {
        val launch = packageManager.getLeanbackLaunchIntentForPackage(program.packageName)
            ?: packageManager.getLaunchIntentForPackage(program.packageName)
            ?: return false
        if (!tryStart(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) return false
    }
    runCatching { c.transportControls.play() }
    return true
}

private fun sameThing(c: MediaController, program: TvProgram): Boolean {
    val md = c.metadata ?: return false
    val title = md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.takeIf { it.isNotBlank() }
        ?: md.getString(MediaMetadata.METADATA_KEY_TITLE)
    val album = md.getString(MediaMetadata.METADATA_KEY_ALBUM)
    return title.equals(program.title, ignoreCase = true) || album.equals(program.title, ignoreCase = true)
}
