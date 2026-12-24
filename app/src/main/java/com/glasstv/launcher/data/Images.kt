package com.glasstv.launcher.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Show artwork and wallpapers, loaded the plain way: https through
 * HttpURLConnection, everything else through the content resolver. What's
 * downloaded is kept (cacheDir, 80 MB), so a restart doesn't ask for it again.
 * No image library: this is all the image loading GlassTV does.
 *
 * Everything here is slow. It's called on the stage's helpers (Pictures.kt).
 */
object Images {

    private const val DISK_LIMIT = 80L * 1024 * 1024

    /** [uri], no more than twice as wide as [wide] pixels, or null if it can't be had. */
    fun load(context: Context, uri: String, wide: Int): Bitmap? {
        val bytes = runCatching { bytes(context, uri) }.getOrNull() ?: return null
        return runCatching { decode(bytes, wide) }.getOrNull()
    }

    private fun bytes(context: Context, uri: String): ByteArray? {
        val parsed = Uri.parse(uri)
        val scheme = parsed.scheme?.lowercase()
        // A file's own time is on the end of its address, to tell a new picture from the old one.
        if (scheme == "file") return parsed.path?.let { File(it).takeIf(File::exists)?.readBytes() }
        if (scheme != "http" && scheme != "https") return context.contentResolver.openInputStream(parsed)?.use { it.readBytes() }
        val file = diskFile(context, uri)
        if (file.exists()) {
            file.setLastModified(System.currentTimeMillis())
            return file.readBytes()
        }
        val c = URL(uri).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000
        c.readTimeout = 12_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "GlassTV")
        val data = try {
            if (c.responseCode !in 200..299) return null
            c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + "." + Thread.currentThread().id + ".tmp")
            tmp.writeBytes(data)
            tmp.renameTo(file)
            trimDisk(file.parentFile)
        }
        return data
    }

    private fun diskFile(context: Context, uri: String): File {
        val digest = MessageDigest.getInstance("SHA-1").digest(uri.toByteArray())
        return File(File(context.cacheDir, "art"), digest.joinToString("") { "%02x".format(it) })
    }

    /** Oldest-touched first, until the folder is under its limit. */
    private fun trimDisk(dir: File?) {
        val files = dir?.listFiles() ?: return
        var total = files.sumOf { it.length() }
        if (total <= DISK_LIMIT) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= DISK_LIMIT * 3 / 4) break
            total -= f.length()
            f.delete()
        }
    }

    private fun decode(bytes: ByteArray, wide: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1
        while (o.outWidth / (sample * 2) >= wide) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
