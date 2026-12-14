package com.fulpr.terrarium

import android.content.Context
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.TimeZone

/**
 * Погода и геолокация по IP — всё из интернета, без ключей:
 *  - ipwho.is / ipapi.co — город и координаты
 *  - open-meteo.com — текущая погода, восход и закат
 */
object WeatherRepo {

    private const val PREFS = "fulpr"
    private const val TTL_MS = 10 * 60 * 1000L
    private const val LOC_TTL_MS = 24 * 60 * 60 * 1000L

    data class Weather(
        val city: String,
        val temp: Double,
        val feels: Double,
        val wind: Double,
        val code: Int,
        val sunriseMin: Float,
        val sunsetMin: Float,
        val utcOffset: Long,
        val fetchedAt: Long
    )

    class Card(
        val city: String,
        val temp: String,
        val cond: String,
        val extra: String,
        val phase: String
    )

    private class Loc(val lat: Double, val lon: Double, val city: String)

    // ------------------------------------------------------------ публичное

    fun cached(ctx: Context): Weather? {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("weather", null)
            ?: return null
        return try {
            fromJson(JSONObject(raw))
        } catch (e: Exception) {
            null
        }
    }

    /** Блокирующий вызов — только из фонового потока. При ошибке сети вернёт последнее сохранённое. */
    @Synchronized
    fun load(ctx: Context, force: Boolean = false): Weather? {
        val old = cached(ctx)
        if (!force && old != null && System.currentTimeMillis() - old.fetchedAt < TTL_MS) return old
        return try {
            val fresh = fetch(ctx)
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString("weather", toJson(fresh).toString()).apply()
            fresh
        } catch (e: Exception) {
            old
        }
    }

    fun stateFor(w: Weather?): TerrariumState = TerrariumState(
        minuteOfDay(w),
        w?.sunriseMin ?: 420f,
        w?.sunsetMin ?: 1140f,
        w?.let { skyFor(it.code) } ?: Sky.CLEAR
    )

    /** Минуты от полуночи по времени города, для которого получена погода. */
    fun minuteOfDay(w: Weather?): Float {
        val now = System.currentTimeMillis()
        val offset: Long = w?.utcOffset ?: (TimeZone.getDefault().getOffset(now) / 1000L)
        val sec = (((now / 1000L + offset) % 86400L) + 86400L) % 86400L
        return sec / 60f
    }

    fun skyFor(code: Int): Sky = when (code) {
        0 -> Sky.CLEAR
        1, 2 -> Sky.PARTLY
        3 -> Sky.CLOUDY
        45, 48 -> Sky.FOG
        in 51..57, in 61..67, in 80..82 -> Sky.RAIN
        in 71..77, 85, 86 -> Sky.SNOW
        95, 96, 99 -> Sky.STORM
        else -> Sky.CLOUDY
    }

    fun conditionText(code: Int): String = when (code) {
        0 -> "Ясно"
        1 -> "Преимущественно ясно"
        2 -> "Переменная облачность"
        3 -> "Пасмурно"
        45, 48 -> "Туман"
        in 51..57 -> "Морось"
        61, 63, 65 -> "Дождь"
        66, 67 -> "Ледяной дождь"
        71, 73, 75 -> "Снег"
        77 -> "Снежные зёрна"
        in 80..82 -> "Ливень"
        85, 86 -> "Снегопад"
        95, 96, 99 -> "Гроза"
        else -> "Облачно"
    }

    fun card(w: Weather?): Card {
        val st = stateFor(w)
        val m = st.minuteOfDay.toInt()
        val time = String.format(Locale.US, "%02d:%02d", m / 60, m % 60)
        val phase = "$time · ${st.phaseLabel()}"
        if (w == null) {
            return Card("Загрузка…", "--°", "Ищу погоду в интернете", "", phase)
        }
        return Card(
            w.city,
            fmtTemp(w.temp),
            conditionText(w.code),
            "Ощущается ${fmtTemp(w.feels)} · ветер ${Math.round(w.wind)} м/с",
            phase
        )
    }

    // ------------------------------------------------------------- внутреннее

    private fun fmtTemp(d: Double): String {
        val r = Math.round(d).toInt()
        return if (r > 0) "+$r°" else "$r°"
    }

    private fun fetch(ctx: Context): Weather {
        val loc = location(ctx)
        val url = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=${loc.lat}&longitude=${loc.lon}" +
            "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m" +
            "&daily=sunrise,sunset&timezone=auto&forecast_days=1&wind_speed_unit=ms"
        val j = JSONObject(httpGet(url))
        val cur = j.getJSONObject("current")
        val daily = j.getJSONObject("daily")
        return Weather(
            city = loc.city,
            temp = cur.getDouble("temperature_2m"),
            feels = cur.getDouble("apparent_temperature"),
            wind = cur.getDouble("wind_speed_10m"),
            code = cur.getInt("weather_code"),
            sunriseMin = hm(daily.getJSONArray("sunrise").getString(0)),
            sunsetMin = hm(daily.getJSONArray("sunset").getString(0)),
            utcOffset = j.optLong("utc_offset_seconds", 0L),
            fetchedAt = System.currentTimeMillis()
        )
    }

    /** "2026-12-15T07:32" -> минуты от полуночи. */
    private fun hm(iso: String): Float {
        val parts = iso.substring(iso.indexOf('T') + 1).split(":")
        return parts[0].toInt() * 60f + parts[1].toInt()
    }

    private fun location(ctx: Context): Loc {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ts = sp.getLong("loc_ts", 0L)
        val lat = sp.getString("lat", null)
        val lon = sp.getString("lon", null)
        val city = sp.getString("city", null)
        if (lat != null && lon != null && city != null && System.currentTimeMillis() - ts < LOC_TTL_MS) {
            return Loc(lat.toDouble(), lon.toDouble(), city)
        }
        val found = ipLookup()
        if (found != null) {
            sp.edit()
                .putString("lat", found.lat.toString())
                .putString("lon", found.lon.toString())
                .putString("city", found.city)
                .putLong("loc_ts", System.currentTimeMillis())
                .apply()
            return found
        }
        // не вышло определить город — берём последний известный или Владивосток
        if (lat != null && lon != null && city != null) return Loc(lat.toDouble(), lon.toDouble(), city)
        return Loc(43.1155, 131.8855, "Владивосток")
    }

    private fun ipLookup(): Loc? {
        val sources = listOf("https://ipwho.is/?lang=ru", "https://ipapi.co/json/")
        for (u in sources) {
            try {
                val j = JSONObject(httpGet(u))
                if (j.has("success") && !j.optBoolean("success", true)) continue
                if (!j.has("latitude") || !j.has("longitude")) continue
                val name = j.optString("city", "")
                return Loc(
                    j.getDouble("latitude"),
                    j.getDouble("longitude"),
                    if (name.isBlank()) "Ваш город" else name
                )
            } catch (e: Exception) {
                // пробуем следующий источник
            }
        }
        return null
    }

    private fun httpGet(u: String): String {
        val conn = URL(u).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("User-Agent", "fulpr-terrarium/1.0")
        try {
            if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun toJson(w: Weather): JSONObject = JSONObject()
        .put("city", w.city)
        .put("temp", w.temp)
        .put("feels", w.feels)
        .put("wind", w.wind)
        .put("code", w.code)
        .put("sr", w.sunriseMin.toDouble())
        .put("ss", w.sunsetMin.toDouble())
        .put("off", w.utcOffset)
        .put("at", w.fetchedAt)

    private fun fromJson(j: JSONObject): Weather = Weather(
        city = j.getString("city"),
        temp = j.getDouble("temp"),
        feels = j.getDouble("feels"),
        wind = j.getDouble("wind"),
        code = j.getInt("code"),
        sunriseMin = j.getDouble("sr").toFloat(),
        sunsetMin = j.getDouble("ss").toFloat(),
        utcOffset = j.getLong("off"),
        fetchedAt = j.getLong("at")
    )
}
