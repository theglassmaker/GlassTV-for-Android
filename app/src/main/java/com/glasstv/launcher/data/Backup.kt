package com.glasstv.launcher.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import androidx.core.content.res.ResourcesCompat
import com.glasstv.launcher.R
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** What a backup holds, read back for the restore prompt. */
class BackupData(
    val createdAt: Long,
    val version: String,
    val prefs: JSONObject,
    val banners: Map<String, ByteArray>,
    val wallpaper: ByteArray?
) {
    val summary: String
        get() {
            val layout = prefs.optJSONObject("layout")?.optString("v")?.let { runCatching { JSONObject(it) }.getOrNull() }
            val top = layout?.optJSONArray("topRow")?.length() ?: 0
            val folders = layout?.optJSONArray("folders")?.length() ?: 0
            return listOfNotNull(
                "$top on the dock",
                folders.takeIf { it > 0 }?.let { "$it ${if (it == 1) "folder" else "folders"}" },
                banners.size.takeIf { it > 0 }?.let { "$it ${if (it == 1) "banner" else "banners"}" },
                if (wallpaper != null) "your wallpaper" else null
            ).joinToString(", ")
        }
}

/**
 * Backups as pictures.
 *
 * Google TV has no file manager, and since Android 13 an app can't read
 * back a plain file another install made, but it can read pictures. So a
 * backup is a PNG: a card you can look at (the date, the look, your Top
 * Row), with everything inside it in a private chunk: every setting, the
 * layout (Top Row, folders, rows, renames, locks), your banners and your
 * own wallpaper. It goes to Pictures/GlassTV. Send it to a phone
 * to keep it; send it back to a TV to restore.
 *
 * The data survives being copied as a file. It doesn't survive being
 * re-saved or compressed (a chat app sending it as a photo), which is said
 * on the card itself.
 */
object Backup {

    /** The chunk: ancillary, private, safe to copy ("glTv"). */
    private val CHUNK = byteArrayOf('g'.code.toByte(), 'l'.code.toByte(), 'T'.code.toByte(), 'v'.code.toByte())
    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    const val NAME_PREFIX = "GlassTV backup"
    /** What older builds called them. */
    private const val OLD_PREFIX = "Glass TV backup"
    private const val FOLDER = "Pictures/GlassTV"

    /** Lookups and caches that belong to this TV, not to the setup. */
    private val SKIP = setOf("geoLat", "geoLon", "geoCity", "geoAt", "dailyUrl", "dailyDay", "askedTvAccess", "onboarded", "assistantBy", "assistantNot", "searchBy", "geminiBy", "geminiNot", "openedFor", "searched", "saverBefore", "updateLooked", "updateTold", "updateGiven", "updateAsked", "versionWas", "managed")

    // ------------------------------------------------------------ making one

    /** Writes a backup to Pictures/GlassTV. Returns where, for the person, or null if it failed. */
    fun save(context: Context, apps: List<TvApp>, layout: HomeLayout, settings: Settings): String? {
        if (Build.VERSION.SDK_INT < 29) return null
        val data = gzip(collect(context).toString().toByteArray())
        val png = withChunk(card(context, apps, layout, settings), data)
        val name = "$NAME_PREFIX " + SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(Date()) + ".png"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, FOLDER)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = runCatching { resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull() ?: return null
        return runCatching {
            resolver.openOutputStream(uri)?.use { it.write(png) } ?: error("no stream")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            "$FOLDER/$name"
        }.getOrElse {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    private fun collect(context: Context): JSONObject {
        val prefs = context.getSharedPreferences("glasstv", Context.MODE_PRIVATE)
        val p = JSONObject()
        for ((k, v) in prefs.all) {
            if (k in SKIP || v == null) continue
            val entry = JSONObject()
            when (v) {
                is String -> entry.put("t", "s").put("v", v)
                is Boolean -> entry.put("t", "b").put("v", v)
                is Int -> entry.put("t", "i").put("v", v)
                is Long -> entry.put("t", "l").put("v", v)
                is Float -> entry.put("t", "f").put("v", v.toDouble())
                is Set<*> -> entry.put("t", "ss").put("v", org.json.JSONArray(v.map { it.toString() }))
                else -> continue
            }
            p.put(k, entry)
        }
        val banners = JSONObject()
        File(context.filesDir, "banners").listFiles()?.filter { it.name.endsWith(".png") }?.forEach { f ->
            banners.put(f.name.removeSuffix(".png"), Base64.encodeToString(f.readBytes(), Base64.NO_WRAP))
        }
        val wall = Wallpapers.customFile(context).takeIf { it.exists() }?.readBytes()
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
        return JSONObject()
            .put("v", 1)
            .put("app", version)
            .put("at", System.currentTimeMillis())
            .put("prefs", p)
            .put("banners", banners)
            .put("wallpaper", wall?.let { Base64.encodeToString(it, Base64.NO_WRAP) } ?: JSONObject.NULL)
    }

    /** The picture: the date, the look, your Top Row's banners, and how to restore. */
    private fun card(context: Context, apps: List<TvApp>, layout: HomeLayout, settings: Settings): Bitmap {
        val w = 1280
        val h = 720
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val accent = 0xFF3F8CF0.toInt()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), 0xFF0B1022.toInt(), 0xFF1A1F3A.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = RadialGradient(w * 0.82f, h * 0.18f, w * 0.55f, intArrayOf(accent and 0xB3FFFFFF.toInt(), accent and 0x00FFFFFF), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = RadialGradient(w * 0.1f, h * 1.0f, w * 0.5f, intArrayOf(0x553FD0C9, 0x003FD0C9), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = null

        val display = ResourcesCompat.getFont(context, R.font.google_sans_display_700)
        val text = ResourcesCompat.getFont(context, R.font.google_sans_text_500)
        paint.color = 0xFFFFFFFF.toInt()
        paint.typeface = display
        paint.textSize = 96f
        paint.letterSpacing = -0.03f
        c.drawText("GlassTV", 80f, 170f, paint)
        paint.typeface = text
        paint.letterSpacing = 0f
        paint.textSize = 27f
        paint.color = 0xB3FFFFFF.toInt()
        c.drawText("Backup from " + SimpleDateFormat("MMMM d, yyyy, h:mm a", Locale.getDefault()).format(Date()), 84f, 222f, paint)

        paint.letterSpacing = 0f
        paint.textSize = 28f
        paint.color = 0xE6FFFFFF.toInt()
        val look = settings.look.label + (if (settings.look == Look.Glass) ", ${settings.finish.label}" else "")
        c.drawText(look, 84f, 300f, paint)
        val banners = File(context.filesDir, "banners").listFiles()?.size ?: 0
        val line = listOfNotNull(
            "${layout.topRow.size} on the dock",
            layout.folders.size.takeIf { it > 0 }?.let { "$it ${if (it == 1) "folder" else "folders"}" },
            banners.takeIf { it > 0 }?.let { "$it custom ${if (it == 1) "banner" else "banners"}" },
            layout.hidden.size.takeIf { it > 0 }?.let { "$it hidden" }
        ).joinToString(", ")
        c.drawText(line, 84f, 342f, paint)

        // The Top Row, as it is.
        val byPkg = apps.associateBy { it.packageName }
        val row = layout.topRow.mapNotNull { e -> byPkg[e] ?: layout.folderOf(e)?.apps?.firstNotNullOfOrNull { byPkg[it] } }.take(7)
        var x = 84f
        val tw = 144f
        val th = 81f
        for (app in row) {
            val src = app.banner ?: app.icon
            val r = RectF(x, 420f, x + tw, 420f + th)
            c.save()
            val path = android.graphics.Path().apply { addRoundRect(r, 14f, 14f, android.graphics.Path.Direction.CW) }
            c.clipPath(path)
            paint.color = app.hues.accent
            c.drawRect(r, paint)
            if (app.banner != null) {
                c.drawBitmap(src, null, r, paint)
            } else {
                val s = 48f
                c.drawBitmap(src, null, RectF(r.centerX() - s / 2, r.centerY() - s / 2, r.centerX() + s / 2, r.centerY() + s / 2), paint)
            }
            c.restore()
            x += tw + 18f
        }

        paint.textSize = 19f
        paint.color = 0x99FFFFFF.toInt()
        c.drawText("To restore: Settings, This TV, Restore a Backup.", 84f, 600f, paint)
        c.drawText("Your setup is stored inside this picture. Send it as a file: apps that compress photos lose it.", 84f, 632f, paint)
        return bmp
    }

    // ------------------------------------------------------------ finding and reading

    /** Backups on this TV, newest first. Off the main thread. */
    fun list(context: Context): List<LocalPicture> =
        LocalPictures.list(context, 400).filter { isOne(it.name) }

    /** Whether a picture by this name is a backup. */
    fun isOne(name: String) = name.startsWith(NAME_PREFIX) || name.startsWith(OLD_PREFIX)

    fun read(context: Context, uri: String): BackupData? = runCatching {
        val bytes = context.contentResolver.openInputStream(android.net.Uri.parse(uri))?.use { it.readBytes() } ?: return null
        val raw = chunk(bytes) ?: return null
        val o = JSONObject(String(gunzip(raw)))
        val banners = HashMap<String, ByteArray>()
        o.optJSONObject("banners")?.let { b -> b.keys().forEach { k -> banners[k] = Base64.decode(b.getString(k), Base64.NO_WRAP) } }
        BackupData(
            createdAt = o.optLong("at"),
            version = o.optString("app"),
            prefs = o.optJSONObject("prefs") ?: JSONObject(),
            banners = banners,
            wallpaper = if (o.isNull("wallpaper")) null else o.optString("wallpaper").takeIf { it.isNotEmpty() }?.let { Base64.decode(it, Base64.NO_WRAP) }
        )
    }.getOrNull()

    /**
     * Replaces the setup with [data]: settings and layout, banners, wallpaper.
     * This TV's own bits (its location, whether setup has run) stay as they are.
     * Written with commit() so it's all on disk before everything is re-read.
     */
    fun restore(context: Context, data: BackupData): Boolean = runCatching {
        val prefs = context.getSharedPreferences("glasstv", Context.MODE_PRIVATE)
        val keep = SKIP.associateWith { prefs.all[it] }
        val e = prefs.edit().clear()
        keep.forEach { (k, v) ->
            when (v) {
                is String -> e.putString(k, v); is Boolean -> e.putBoolean(k, v)
                is Long -> e.putLong(k, v); is Float -> e.putFloat(k, v); is Int -> e.putInt(k, v)
            }
        }
        for (k in data.prefs.keys()) {
            val entry = data.prefs.optJSONObject(k) ?: continue
            when (entry.optString("t")) {
                "s" -> e.putString(k, entry.optString("v"))
                "b" -> e.putBoolean(k, entry.optBoolean("v"))
                "i" -> e.putInt(k, entry.optInt("v"))
                "l" -> e.putLong(k, entry.optLong("v"))
                "f" -> e.putFloat(k, entry.optDouble("v").toFloat())
                "ss" -> entry.optJSONArray("v")?.let { a -> e.putStringSet(k, (0 until a.length()).map { a.optString(it) }.toSet()) }
            }
        }
        e.commit()
        val bannerDir = File(context.filesDir, "banners").apply { mkdirs() }
        bannerDir.listFiles()?.forEach { it.delete() }
        data.banners.forEach { (pkg, bytes) -> File(bannerDir, "$pkg.png").writeBytes(bytes) }
        val wall = Wallpapers.customFile(context)
        if (data.wallpaper != null) {
            wall.parentFile?.mkdirs()
            wall.writeBytes(data.wallpaper)
        }
        true
    }.getOrDefault(false)

    // ------------------------------------------------------------ the PNG chunk

    private fun withChunk(bitmap: Bitmap, data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        val png = out.toByteArray()
        // Insert before IEND (the last 12 bytes of any PNG).
        val iend = png.size - 12
        val chunk = ByteBuffer.allocate(12 + data.size)
        chunk.putInt(data.size)
        chunk.put(CHUNK)
        chunk.put(data)
        val crc = CRC32().apply { update(CHUNK); update(data) }
        chunk.putInt(crc.value.toInt())
        return png.copyOfRange(0, iend) + chunk.array() + png.copyOfRange(iend, png.size)
    }

    private fun chunk(png: ByteArray): ByteArray? {
        if (png.size < 8 || !png.copyOfRange(0, 8).contentEquals(PNG_SIGNATURE)) return null
        var i = 8
        val buf = ByteBuffer.wrap(png)
        while (i + 12 <= png.size) {
            val len = buf.getInt(i)
            if (len < 0 || i + 12 + len > png.size) return null
            val type = png.copyOfRange(i + 4, i + 8)
            if (type.contentEquals(CHUNK)) return png.copyOfRange(i + 8, i + 8 + len)
            i += 12 + len
        }
        return null
    }

    private fun gzip(b: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()
    private fun gunzip(b: ByteArray): ByteArray = GZIPInputStream(b.inputStream()).use { it.readBytes() }
}
