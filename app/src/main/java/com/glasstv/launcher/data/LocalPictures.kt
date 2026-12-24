package com.glasstv.launcher.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.glasstv.launcher.look.Hues
import java.io.File
import java.io.FileOutputStream

/** A picture on the TV's storage (Downloads, Pictures…), as MediaStore lists it. */
data class LocalPicture(val uri: String, val name: String, val width: Int, val height: Int)

/**
 * Pictures on the TV, for wallpapers and app banners of your own.
 *
 * Google TV has no file browser, so GlassTV lists what Android's media
 * index knows about: anything sent over from a phone, on a
 * USB stick, or downloaded. The chosen picture is copied into GlassTV's
 * own storage, so it keeps working even if the original is deleted and
 * never needs storage access again.
 */
object LocalPictures {

    val permission: String
        get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /** Newest first. Call off the main thread. */
    fun list(context: Context, limit: Int = 300): List<LocalPicture> {
        val out = ArrayList<LocalPicture>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT
        )
        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, null, null,
                MediaStore.Images.Media.DATE_ADDED + " DESC"
            )?.use { c ->
                val id = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val name = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val w = c.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
                val h = c.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
                while (c.moveToNext() && out.size < limit) {
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(id))
                    out += LocalPicture(uri.toString(), c.getString(name).orEmpty(), c.getInt(w), c.getInt(h))
                }
            }
        }
        return out
    }

    /** Those that are big enough for the whole screen, and aren't GlassTV's own backups. */
    fun photos(context: Context): List<LocalPicture> = list(context, 800).filter { (it.width >= 900 || it.height >= 900) && !Backup.isOne(it.name) }

    /** Decodes [uri] at no more than [maxWidth] wide, full color. */
    fun decode(context: Context, uri: String, maxWidth: Int): Bitmap? = runCatching {
        val u = Uri.parse(uri)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = context.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        if (bmp.width > maxWidth) {
            Bitmap.createScaledBitmap(bmp, maxWidth, (bmp.height * maxWidth.toFloat() / bmp.width).toInt().coerceAtLeast(1), true)
        } else {
            bmp
        }
    }.getOrNull()

    /** The middle of [src] at [w]×[h] (cover, like ContentScale.Crop). */
    fun cover(src: Bitmap, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val scale = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
        val cw = (w / scale).toInt()
        val ch = (h / scale).toInt()
        val x = (src.width - cw) / 2
        val y = (src.height - ch) / 2
        Canvas(out).drawBitmap(src, Rect(x, y, x + cw, y + ch), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    /** Copies [uri] in as the custom wallpaper. */
    fun setWallpaper(context: Context, uri: String): Boolean {
        val bmp = decode(context, uri, 1920) ?: return false
        val f = Wallpapers.customFile(context)
        f.parentFile?.mkdirs()
        return runCatching {
            val tmp = File(f.path + ".tmp")
            FileOutputStream(tmp).use { bmp.compress(Bitmap.CompressFormat.JPEG, 94, it) }
            tmp.renameTo(f)
        }.getOrDefault(false)
    }
}

/**
 * Banners of your own for any app, from a picture on the TV. Applied over
 * whatever the app ships; the colors (glow, light, shelf) come from your
 * picture too. Reset from the app's hold menu.
 */
object CustomBanners {

    private const val W = 640
    private const val H = 360

    private class Cached(val source: TvApp, val stamp: Long, val result: TvApp)
    private val memory = HashMap<String, Cached>()

    private fun dir(context: Context) = File(context.filesDir, "banners").apply { mkdirs() }
    fun file(context: Context, pkg: String) = File(dir(context), "$pkg.png")
    fun has(context: Context, pkg: String) = file(context, pkg).exists()

    /** [apps] with any custom banners swapped in. Same instances as last time when nothing changed. Off the main thread. */
    @Synchronized
    fun apply(context: Context, apps: List<TvApp>): List<TvApp> {
        val present = dir(context).listFiles()?.associate { it.name.removeSuffix(".png") to it.lastModified() }.orEmpty()
        memory.keys.retainAll(present.keys)
        if (present.isEmpty()) return apps
        return apps.map { app ->
            val stamp = present[app.packageName] ?: return@map app
            val hit = memory[app.packageName]
            if (hit != null && hit.source === app && hit.stamp == stamp) return@map hit.result
            val bmp = runCatching { BitmapFactory.decodeFile(file(context, app.packageName).path) }.getOrNull() ?: return@map app
            bmp.prepareToDraw()
            val result = TvApp(
                packageName = app.packageName,
                component = app.component,
                label = app.label,
                banner = bmp,
                icon = app.icon,
                hues = Hues.ofBanner(bmp),
                category = app.category,
                isSystem = app.isSystem,
                isTvApp = app.isTvApp,
                updatedAt = app.updatedAt
            )
            memory[app.packageName] = Cached(app, stamp, result)
            result
        }
    }

    fun set(context: Context, pkg: String, uri: String): Boolean {
        val src = LocalPictures.decode(context, uri, 1280) ?: return false
        val banner = LocalPictures.cover(src, W, H)
        return runCatching {
            val f = file(context, pkg)
            val tmp = File(f.path + ".tmp")
            FileOutputStream(tmp).use { banner.compress(Bitmap.CompressFormat.PNG, 100, it) }
            tmp.renameTo(f)
        }.getOrDefault(false)
    }

    fun clear(context: Context, pkg: String) {
        file(context, pkg).delete()
    }
}
