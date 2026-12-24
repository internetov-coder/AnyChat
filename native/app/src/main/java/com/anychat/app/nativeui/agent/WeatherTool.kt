package com.anychat.app.nativeui.agent

import com.google.gson.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

internal class WeatherTool(private val http: AgentHttp) {
    suspend fun forecast(city: String, days: Int): JsonObject {
        require(city.length in 2..100 && days in 1..7)
        val search = "https://geocoding-api.open-meteo.com/v1/search".toHttpUrl().newBuilder()
            .addQueryParameter("name", city).addQueryParameter("count", "1").build()
        val place = http.execute(Request.Builder().url(search).build()).json?.getAsJsonArray("results")?.firstOrNull()?.asJsonObject
            ?: error("Location not found")
        val latitude = place.get("latitude").asDouble
        val longitude = place.get("longitude").asDouble
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
        val url = "https://api.open-meteo.com/v1/forecast".toHttpUrl().newBuilder()
            .addQueryParameter("latitude", latitude.toString()).addQueryParameter("longitude", longitude.toString())
            .addQueryParameter("timezone", "auto").addQueryParameter("forecast_days", days.toString())
            .addQueryParameter("current", "temperature_2m,weather_code,wind_speed_10m")
            .addQueryParameter("daily", "weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max").build()
        val forecast = http.execute(Request.Builder().url(url).build()).json ?: error("No forecast returned")
        return JsonObject().apply {
            for (field in listOf("name", "admin1", "country")) place.get(field)?.let { add(field, it) }
            addProperty("source", "Open-Meteo")
            for (field in listOf("timezone", "current", "current_units", "daily", "daily_units")) forecast.get(field)?.let { add(field, it) }
        }
    }
}
