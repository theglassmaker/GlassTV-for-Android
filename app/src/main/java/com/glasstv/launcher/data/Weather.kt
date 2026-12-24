package com.glasstv.launcher.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

enum class Sky(val label: String) {
    Clear("Clear"), PartlyCloudy("Partly cloudy"), Cloudy("Cloudy"), Fog("Fog"),
    Rain("Rain"), Snow("Snow"), Storm("Thunderstorms")
}

/** A place you picked for the weather (Settings, Clock and Weather). */
data class City(val name: String, val region: String?, val country: String?, val lat: Double, val lon: Double) {
    /** "Gangnam-gu, Seoul, South Korea", without repeats. */
    val label: String get() = listOfNotNull(name, region, country).distinct().joinToString(", ")

    fun encode(): String = JSONObject()
        .put("n", name).put("r", region ?: "").put("c", country ?: "").put("lat", lat).put("lon", lon).toString()

    companion object {
        fun decode(s: String): City? = runCatching {
            val o = JSONObject(s)
            City(o.getString("n"), o.optString("r").ifBlank { null }, o.optString("c").ifBlank { null }, o.getDouble("lat"), o.getDouble("lon"))
        }.getOrNull()
    }
}

/** Right now, for the status bar. */
data class WeatherNow(val temperature: Int, val unit: TempUnit, val sky: Sky, val isDay: Boolean, val place: String?)

data class HourWeather(val time: Long, val temperature: Int, val sky: Sky, val isDay: Boolean, val rainChance: Int?)

data class DayWeather(val date: Long, val high: Int, val low: Int, val sky: Sky, val rainChance: Int?, val sunrise: Long?, val sunset: Long?)

/** Everything the weather panel, the live background and Sunrise-to-sunset need, from one request. */
data class Forecast(
    val now: WeatherNow,
    val feelsLike: Int,
    val humidity: Int?,
    val wind: Int?,
    val windUnit: String,
    val hours: List<HourWeather>,
    val days: List<DayWeather>,
    val fetchedAt: Long
) {
    val sunrise: Long? get() = days.firstOrNull()?.sunrise
    val sunset: Long? get() = days.firstOrNull()?.sunset
}

/**
 * The weather, with no account, key or location permission.
 *
 * Where: the city you picked, or, by default, the TV's rough location from
 * its internet address (ipwho.is, kept for a day; a VPN moves it). What:
 * Open-Meteo's forecast, kept for 30 minutes. Neither service gets anything
 * but the request itself.
 */
object Weather {

    private const val LOCATION_TTL = 24L * 60 * 60 * 1000
    private const val WEATHER_TTL = 30L * 60 * 1000

    /** What Open-Meteo last said, as it said it: in Celsius, and turned into the other kind here. */
    private class Heard(val body: String, val where: String, val place: String?, val at: Long)
    @Volatile private var heard: Heard? = null

    suspend fun forecast(context: Context, unit: TempUnit, city: City? = null): Forecast? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val where = city?.let { "${it.lat},${it.lon}" } ?: "auto"
        heard?.let { if (it.where == where && now - it.at < WEATHER_TTL) return@withContext read(it, unit) }
        val place = city?.let { Place(it.lat, it.lon, it.name) } ?: location(context) ?: return@withContext heard?.let { read(it, unit) }
        val next = runCatching {
            Heard(get(
                "https://api.open-meteo.com/v1/forecast?latitude=${place.lat}&longitude=${place.lon}" +
                    "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,is_day,wind_speed_10m" +
                    "&hourly=temperature_2m,weather_code,is_day,precipitation_probability" +
                    "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,precipitation_probability_max" +
                    "&timezone=auto&forecast_days=7&timeformat=unixtime&temperature_unit=celsius&wind_speed_unit=kmh"
            ), where, place.city, now)
        }.getOrNull()
        val f = next?.let { read(it, unit) }
        if (f != null) { heard = next; f } else heard?.takeIf { it.where == where }?.let { read(it, unit) }
    }

    private fun read(h: Heard, unit: TempUnit): Forecast? = runCatching { parse(JSONObject(h.body), unit, h.place, h.at) }.getOrNull()

    private fun parse(o: JSONObject, unit: TempUnit, city: String?, now: Long): Forecast {
        val american = unit == TempUnit.Fahrenheit
        fun degrees(v: Double) = (if (american) v * 9 / 5 + 32 else v).roundToInt()
        val c = o.getJSONObject("current")
        val current = WeatherNow(
            temperature = degrees(c.getDouble("temperature_2m")),
            unit = unit,
            sky = sky(c.optInt("weather_code", 0)),
            isDay = c.optInt("is_day", 1) == 1,
            place = city
        )
        val hours = ArrayList<HourWeather>()
        o.optJSONObject("hourly")?.let { h ->
            val time = h.getJSONArray("time")
            val temp = h.getJSONArray("temperature_2m")
            val code = h.getJSONArray("weather_code")
            val day = h.optJSONArray("is_day")
            val rain = h.optJSONArray("precipitation_probability")
            val from = now / 1000 - 3600
            for (i in 0 until time.length()) {
                val t = time.getLong(i)
                if (t < from) continue
                if (hours.size >= 25) break
                hours += HourWeather(
                    time = t * 1000,
                    temperature = degrees(temp.optDouble(i, 0.0)),
                    sky = sky(code.optInt(i, 0)),
                    isDay = (day?.optInt(i, 1) ?: 1) == 1,
                    rainChance = rain?.takeUnless { it.isNull(i) }?.optInt(i)
                )
            }
        }
        val days = ArrayList<DayWeather>()
        o.optJSONObject("daily")?.let { d ->
            val time = d.getJSONArray("time")
            for (i in 0 until time.length()) {
                days += DayWeather(
                    date = time.getLong(i) * 1000,
                    high = degrees(d.getJSONArray("temperature_2m_max").optDouble(i, 0.0)),
                    low = degrees(d.getJSONArray("temperature_2m_min").optDouble(i, 0.0)),
                    sky = sky(d.getJSONArray("weather_code").optInt(i, 0)),
                    rainChance = d.optJSONArray("precipitation_probability_max")?.takeUnless { it.isNull(i) }?.optInt(i),
                    sunrise = d.optJSONArray("sunrise")?.optLong(i)?.takeIf { it > 0 }?.times(1000),
                    sunset = d.optJSONArray("sunset")?.optLong(i)?.takeIf { it > 0 }?.times(1000)
                )
            }
        }
        return Forecast(
            now = current,
            feelsLike = degrees(c.optDouble("apparent_temperature", c.getDouble("temperature_2m"))),
            humidity = if (c.has("relative_humidity_2m")) c.optInt("relative_humidity_2m") else null,
            wind = if (c.has("wind_speed_10m")) (c.optDouble("wind_speed_10m") * if (american) .621371 else 1.0).roundToInt() else null,
            windUnit = if (american) "mph" else "km/h",
            hours = hours,
            days = days,
            fetchedAt = now
        )
    }

    private class Place(val lat: Double, val lon: Double, val city: String?)

    private fun location(context: Context): Place? {
        val prefs = context.getSharedPreferences("glasstv", Context.MODE_PRIVATE)
        val at = prefs.getLong("geoAt", 0L)
        if (System.currentTimeMillis() - at < LOCATION_TTL && prefs.contains("geoLat")) {
            return Place(
                prefs.getFloat("geoLat", 0f).toDouble(),
                prefs.getFloat("geoLon", 0f).toDouble(),
                prefs.getString("geoCity", null)
            )
        }
        return runCatching {
            val o = JSONObject(get("https://ipwho.is/?fields=success,latitude,longitude,city"))
            if (!o.optBoolean("success", false)) return@runCatching null
            val place = Place(o.getDouble("latitude"), o.getDouble("longitude"), o.optString("city").ifEmpty { null })
            prefs.edit()
                .putFloat("geoLat", place.lat.toFloat())
                .putFloat("geoLon", place.lon.toFloat())
                .putString("geoCity", place.city)
                .putLong("geoAt", System.currentTimeMillis())
                .apply()
            place
        }.getOrNull()
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000
        c.readTimeout = 10_000
        c.setRequestProperty("User-Agent", "GlassTV")
        return try {
            c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** WMO weather codes, as Open-Meteo reports them. */
    private fun sky(code: Int): Sky = when (code) {
        0, 1 -> Sky.Clear
        2 -> Sky.PartlyCloudy
        3 -> Sky.Cloudy
        45, 48 -> Sky.Fog
        in 51..67, in 80..82 -> Sky.Rain
        in 71..77, 85, 86 -> Sky.Snow
        in 95..99 -> Sky.Storm
        else -> Sky.Cloudy
    }

    /**
     * Cities matching [query], for picking one by hand: Open-Meteo's
     * geocoding, no key, in English. Empty when offline or nothing matches.
     */
    suspend fun searchCities(query: String): List<City> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.length < 2) return@withContext emptyList()
        runCatching {
            val body = get(
                "https://geocoding-api.open-meteo.com/v1/search?count=8&language=en&format=json&name=" +
                    java.net.URLEncoder.encode(q, "UTF-8")
            )
            val arr = JSONObject(body).optJSONArray("results") ?: return@runCatching emptyList()
            (0 until arr.length()).map { i ->
                val r = arr.getJSONObject(i)
                City(
                    name = r.getString("name"),
                    region = r.optString("admin1").ifBlank { null },
                    country = r.optString("country").ifBlank { null },
                    lat = r.getDouble("latitude"),
                    lon = r.getDouble("longitude")
                )
            }
        }.getOrDefault(emptyList())
    }

    /** "3 PM" or "15:00", the TV's way. */
    fun hourLabel(time: Long, use24: Boolean): String =
        SimpleDateFormat(if (use24) "HH:mm" else "h a", Locale.getDefault()).apply { timeZone = TimeZone.getDefault() }.format(time)

}
