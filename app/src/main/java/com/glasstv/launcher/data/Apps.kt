package com.glasstv.launcher.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import androidx.core.graphics.drawable.toBitmap
import com.glasstv.launcher.look.Hues
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** One launchable app, with everything the home screen draws already prepared. */
class TvApp(
    val packageName: String,
    val component: ComponentName,
    /** The app's own name. A rename lives in the layout, not here. */
    val label: String,
    /** The app's 16:9 TV banner, if it has one. Phone apps usually don't. */
    val banner: Bitmap?,
    val icon: Bitmap,
    /** The color it's known by, out of its banner (or its icon). */
    val hues: Hues,
    /** ApplicationInfo.category, for the category rows. */
    val category: Int,
    val isSystem: Boolean,
    /** True when it registered as a TV app (LEANBACK_LAUNCHER). */
    val isTvApp: Boolean,
    val updatedAt: Long
)

/**
 * Finds every app that can be opened and prepares it for drawing.
 *
 * Fast on purpose. Each app's banner and icon are scaled once to the size
 * they're drawn at (320×180 covers a large tile, lifted) and kept on disk
 * with the color worked out from them, keyed by the app's update time.
 * After a reboot the home screen paints from that cache straight away
 * ([cached]); [load] then checks with PackageManager and only redoes the
 * apps that were installed or updated since.
 */
object AppLoader {

    private const val BANNER_W = 320
    private const val BANNER_H = 180
    private const val ICON_PX = 128

    /** Kept between loads, so coming back home rebuilds nothing. */
    private val memory = HashMap<String, TvApp>()

    private fun dir(context: Context) = File(context.filesDir, "apps").apply { mkdirs() }
    private fun indexFile(context: Context) = File(dir(context), "index.json")
    private fun bannerFile(context: Context, pkg: String) = File(dir(context), "$pkg.banner.png")
    private fun iconFile(context: Context, pkg: String) = File(dir(context), "$pkg.icon.png")

    /** The apps as they were last time, from disk only. Empty on the very first run. */
    @Synchronized
    fun cached(context: Context): List<TvApp> {
        val entries = readIndex(context) ?: return emptyList()
        val out = ArrayList<TvApp>(entries.size)
        for (e in entries) {
            val app = memory[e.pkg] ?: fromDisk(context, e)?.also { memory[e.pkg] = it } ?: continue
            out += app
        }
        return out
    }

    /** Every app that can be opened, as of now. Call off the main thread. */
    @Synchronized
    fun load(context: Context): List<TvApp> {
        val pm = context.packageManager
        val tv = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0)
        val phone = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)

        // One entry per package; the TV activity wins if it has both.
        val found = LinkedHashMap<String, Pair<ResolveInfo, Boolean>>()
        for (r in tv) found.putIfAbsent(r.activityInfo.packageName, r to true)
        for (r in phone) found.putIfAbsent(r.activityInfo.packageName, r to false)
        found.remove(context.packageName)

        val locale = context.resources.configuration.locales[0]?.toLanguageTag().orEmpty()
        val index = readIndex(context)?.takeIf { indexLocale(context) == locale }?.associateBy { it.pkg }.orEmpty()

        var changed = index.size != found.size
        val result = ArrayList<TvApp>(found.size)
        val entries = ArrayList<Entry>(found.size)
        for ((pkg, pair) in found) {
            val (info, isTv) = pair
            val updatedAt = runCatching { pm.getPackageInfo(pkg, 0).lastUpdateTime }.getOrDefault(0L)
            val cls = info.activityInfo.name
            val known = memory[pkg]?.takeIf { it.updatedAt == updatedAt && it.isTvApp == isTv && it.component.className == cls }
            val onDisk = index[pkg]?.takeIf { it.upd == updatedAt && it.tv == isTv && it.cls == cls }
            val app = known
                ?: onDisk?.let { fromDisk(context, it) }
                ?: runCatching { build(context, pm, info, isTv, updatedAt) }.getOrNull()?.also { changed = true }
                ?: continue
            memory[pkg] = app
            result += app
            entries += Entry.of(app)
        }
        memory.keys.retainAll(found.keys)
        if (changed) {
            writeIndex(context, entries, locale)
            // Banners of apps that are gone.
            dir(context).listFiles()?.forEach { f ->
                val pkg = f.name.substringBefore(".banner.png").substringBefore(".icon.png")
                if (f.name != "index.json" && pkg !in found.keys) f.delete()
            }
        }
        return result
    }

    private fun build(context: Context, pm: PackageManager, info: ResolveInfo, isTv: Boolean, updatedAt: Long): TvApp {
        val ai = info.activityInfo
        val appInfo = ai.applicationInfo
        val label = info.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { ai.packageName }

        val bannerDrawable: Drawable? = runCatching { ai.loadBanner(pm) }.getOrNull()
            ?: runCatching { appInfo.loadBanner(pm) }.getOrNull()
        val banner: Bitmap? = bannerDrawable?.let {
            runCatching { it.toBitmap(BANNER_W, BANNER_H, Bitmap.Config.ARGB_8888) }.getOrNull()
        }
        val icon: Bitmap = ai.loadIcon(pm).toBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val hues = Hues.ofBanner(banner ?: icon)

        // To disk for next time. A failed write only costs the next start.
        banner?.let { save(it, bannerFile(context, ai.packageName)) } ?: bannerFile(context, ai.packageName).delete()
        save(icon, iconFile(context, ai.packageName))

        return TvApp(
            packageName = ai.packageName,
            component = ComponentName(ai.packageName, ai.name),
            label = label,
            banner = banner,
            icon = icon,
            hues = hues,
            category = appInfo.category,
            isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
            isTvApp = isTv,
            updatedAt = updatedAt
        )
    }

    private fun fromDisk(context: Context, e: Entry): TvApp? {
        val icon = decode(iconFile(context, e.pkg)) ?: return null
        val banner = if (e.banner) decode(bannerFile(context, e.pkg)) ?: return null else null
        return TvApp(
            packageName = e.pkg,
            component = ComponentName(e.pkg, e.cls),
            label = e.label,
            banner = banner,
            icon = icon,
            hues = Hues(e.accent, e.foot),
            category = e.cat,
            isSystem = e.sys,
            isTvApp = e.tv,
            updatedAt = e.upd
        )
    }

    private fun save(bitmap: Bitmap, file: File) {
        runCatching { FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun decode(file: File): Bitmap? =
        if (!file.exists()) null else runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull()

    // ------------------------------------------------------------ index

    private class Entry(
        val pkg: String,
        val cls: String,
        val label: String,
        val tv: Boolean,
        val sys: Boolean,
        val cat: Int,
        val upd: Long,
        val banner: Boolean,
        val accent: Int,
        val foot: Int
    ) {
        fun json(): JSONObject = JSONObject()
            .put("pkg", pkg).put("cls", cls).put("label", label)
            .put("tv", tv).put("sys", sys).put("cat", cat).put("upd", upd).put("banner", banner)
            .put("accent", accent).put("foot", foot)

        companion object {
            fun of(app: TvApp) = Entry(
                app.packageName, app.component.className, app.label, app.isTvApp, app.isSystem,
                app.category, app.updatedAt, app.banner != null, app.hues.accent, app.hues.foot
            )

            fun parse(o: JSONObject): Entry? {
                // An older build kept a different set of colors: its apps are looked at again, once.
                if (!o.has("accent")) return null
                return Entry(
                    pkg = o.getString("pkg"),
                    cls = o.getString("cls"),
                    label = o.optString("label"),
                    tv = o.optBoolean("tv"),
                    sys = o.optBoolean("sys"),
                    cat = o.optInt("cat", -1),
                    upd = o.optLong("upd"),
                    banner = o.optBoolean("banner"),
                    accent = o.getInt("accent"),
                    foot = o.getInt("foot")
                )
            }
        }
    }

    private fun readIndex(context: Context): List<Entry>? = runCatching {
        val file = indexFile(context)
        if (!file.exists()) return@runCatching null
        val o = JSONObject(file.readText())
        val a = o.getJSONArray("apps")
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { Entry.parse(it) } }
    }.getOrNull()

    private fun indexLocale(context: Context): String? = runCatching {
        JSONObject(indexFile(context).readText()).optString("locale")
    }.getOrNull()

    private fun writeIndex(context: Context, entries: List<Entry>, locale: String) {
        runCatching {
            val o = JSONObject()
                .put("v", 1)
                .put("locale", locale)
                .put("apps", JSONArray().apply { entries.forEach { put(it.json()) } })
            val tmp = File(dir(context), "index.json.tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(indexFile(context))
        }
    }
}
