package com.anychat.app.nativeui.agent

import com.anychat.app.nativeui.network.*
import com.google.gson.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class SearchHit(val title: String, val url: String, val description: String)
data class SearchResult(val query: String, val hits: List<SearchHit>)

internal class WebSearch(private val http: AgentHttp) {
    suspend fun search(provider: String, key: String, query: String): SearchResult {
        val actual = query.trim().take(300)
        require(actual.isNotBlank() && key.isNotBlank())
        val request = if (provider == "exa") {
            Request.Builder().url("https://api.exa.ai/search").header("x-api-key", key)
                .post(jsonObject { addProperty("query", actual); addProperty("numResults", 5) }.toString().toRequestBody("application/json".toMediaType())).build()
        } else {
            val url = "https://api.search.brave.com/res/v1/web/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", actual).addQueryParameter("count", "5").addQueryParameter("safesearch", "strict").build()
            Request.Builder().url(url).header("X-Subscription-Token", key).build()
        }
        val root = http.execute(request).json
        val rows = if (provider == "exa") root.field("results").arr() else root.field("web").obj().field("results").arr()
        val hits = rows.take(5).mapNotNull { item ->
            val row = item.obj()
            val url = row.str("url")?.toHttpUrlOrNull()?.toString() ?: return@mapNotNull null
            SearchHit(row.str("title").orEmpty().ifBlank { url }.take(180), url,
                (row.str("description") ?: row.str("summary") ?: row.str("text")).orEmpty().take(1200))
        }
        return SearchResult(actual, hits)
    }
}
