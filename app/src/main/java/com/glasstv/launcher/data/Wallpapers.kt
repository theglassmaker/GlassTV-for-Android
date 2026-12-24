package com.glasstv.launcher.data

import android.content.Context
import com.glasstv.launcher.R
import com.glasstv.launcher.look.Hues
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.io.File
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A picture GlassTV can have behind everything: one that ships with it, today's,
 * or your own. Some have a second one for a light look, and know their colors.
 */
class Wallpaper(val id: String, val name: String, val resId: Int?, val light: Int? = null, val hues: Hues? = null)

/**
 * The built-in wallpapers (drawn for GlassTV at 1080p, no photos of
 * anyone's), Bing's picture of the day (fetched at most once a day, only
 * while it's in use), and a picture of your own.
 */
object Wallpapers {
    const val DEFAULT_ID = "aurora"
    const val DAILY_ID = "daily"
    const val CUSTOM_ID = "custom"

    private fun hues(a: Long, f: Long) = Hues(a.toInt(), f.toInt())

    val all = listOf(
        // GlassCast's.
        Wallpaper("cookies", "Cookies", R.drawable.pic_cookies, R.drawable.pic_cookies_light, hues(0xFF9B4ED0, 0xFF5B4A9C)),
        Wallpaper("dewdrops", "Dewdrops", R.drawable.pic_dewdrops, R.drawable.pic_dewdrops_light, hues(0xFF8A6FE0, 0xFF4D4480)),
        Wallpaper("glass_petals", "Glass Petals", R.drawable.pic_glass_petals, R.drawable.pic_glass_petals_light, hues(0xFFD0567A, 0xFF5A4A94)),
        Wallpaper("lemon_grove", "Lemon Grove", R.drawable.pic_lemon_grove, R.drawable.pic_lemon_grove_light, hues(0xFFD8A81E, 0xFF5F7A34)),
        Wallpaper("wildflowers", "Wildflowers", R.drawable.pic_wildflowers, R.drawable.pic_wildflowers_light, hues(0xFFD4503C, 0xFF3F7A48)),
        Wallpaper("kelp_garden", "Kelp Garden", R.drawable.pic_kelp_garden, R.drawable.pic_kelp_garden_light, hues(0xFF3F9A86, 0xFF3A6A7A)),
        // GlassTV's own.
        Wallpaper("aurora", "Aurora", R.drawable.wall_aurora),
        Wallpaper("glass", "Glasswork", R.drawable.wall_glass),
        Wallpaper("seaglass", "Sea Glass", R.drawable.wall_seaglass),
        Wallpaper("ridge", "Northbound", R.drawable.wall_ridge),
        Wallpaper("tide", "Low Tide", R.drawable.wall_tide),
        Wallpaper("moon", "Moonrise", R.drawable.wall_moon),
        Wallpaper("dunes", "Atlas", R.drawable.wall_dunes),
        Wallpaper("bloom", "Bloom", R.drawable.wall_bloom),
        Wallpaper("lagoon", "Lagoon", R.drawable.wall_lagoon),
        Wallpaper("haze", "Haze", R.drawable.wall_haze),
        Wallpaper("graphite", "Graphite", R.drawable.wall_graphite),
        Wallpaper(DAILY_ID, "Picture of the Day", null),
        Wallpaper(CUSTOM_ID, "Your Own", null)
    )

    fun byId(id: String): Wallpaper = all.firstOrNull { it.id == id } ?: all.first()

    /** Where a picture of your own is kept (copied in, so it never needs storage access again). */
    fun customFile(context: Context): File = File(File(context.filesDir, "wallpaper"), "custom.jpg")

    /**
     * "android.resource://…" for a built-in and a file URI for your own (with
     * its time, so a new picture isn't mistaken for the old one in the cache),
     * so the image loader treats them all alike.
     */
    fun uriFor(context: Context, w: Wallpaper, dark: Boolean = true): String? = when {
        w.resId != null -> "android.resource://${context.packageName}/${if (dark) w.resId else w.light ?: w.resId}"
        w.id == CUSTOM_ID -> customFile(context).takeIf { it.exists() }?.let { "file://${it.path}?v=${it.lastModified()}" }
        else -> null
    }

    /** Today's picture's URL, cached in prefs for the day. Null if offline. */
    suspend fun dailyUrl(context: Context): String? = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("glasstv", Context.MODE_PRIVATE)
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val cached = prefs.getString("dailyUrl", null)
        if (cached != null && prefs.getString("dailyDay", null) == today) return@withContext cached
        val url = runCatching {
            val c = URL("https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=1&mkt=en-US").openConnection() as HttpURLConnection
            c.connectTimeout = 8_000
            c.readTimeout = 10_000
            val body = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            val path = JSONObject(body).getJSONArray("images").getJSONObject(0).getString("url")
            // Ask for the 1920×1080 rendition rather than whatever size the API defaults to.
            "https://www.bing.com" + path.replace(Regex("_\\d+x\\d+\\."), "_1920x1080.")
        }.getOrNull()
        if (url != null) prefs.edit().putString("dailyUrl", url).putString("dailyDay", today).apply()
        url ?: cached
    }
}
