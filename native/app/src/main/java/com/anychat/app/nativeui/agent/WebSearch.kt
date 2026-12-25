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

internal class PageFetcher {
    suspend fun fetch(url: String): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val parsed = url.trim().toHttpUrlOrNull() ?: error("Invalid URL")
        require(parsed.scheme == "http" || parsed.scheme == "https") { "Only http and https URLs are supported" }
        val client = okhttp3.OkHttpClient.Builder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        val request = Request.Builder().url(parsed)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36")
            .header("Accept", "text/html,application/xhtml+xml,application/json,text/plain;q=0.9,*/*;q=0.8")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            val type = response.body?.contentType()?.toString().orEmpty().lowercase()
            val source = response.body?.source() ?: error("Empty response")
            require(!source.request(MAX_PAGE_CHARS * 4L + 1)) { "Page is too large" }
            val raw = source.readUtf8(MAX_PAGE_CHARS * 4L + 1).take(MAX_PAGE_CHARS * 4)
            if (type.contains("html") || raw.trimStart().startsWith("<")) cleanHtml(raw).take(MAX_PAGE_CHARS) else raw.take(MAX_PAGE_CHARS)
        }
    }

    private fun cleanHtml(html: String): String {
        var text = html.replace(Regex("(?is)<(script|style|noscript|svg)[^>]*>.*?</\\1>"), " ")
        text = text.replace(Regex("(?is)<(br|/p|/div|/li|/h[1-6]|/tr)[^>]*>"), "\n")
        text = text.replace(Regex("(?s)<[^>]+>"), " ")
        text = text.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'").replace("&rsquo;", "'").replace("&mdash;", "—")
        text = text.replace(Regex("[ \\t]+"), " ").replace(Regex("\\n\\s*\\n+"), "\n\n")
        return text.trim()
    }

    private companion object { const val MAX_PAGE_CHARS = 32_000 }
}
