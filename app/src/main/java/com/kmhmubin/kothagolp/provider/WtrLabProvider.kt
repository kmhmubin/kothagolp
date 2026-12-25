package com.kmhmubin.kothagolp.provider

import com.kmhmubin.kothagolp.R
import com.kmhmubin.kothagolp.domain.model.Chapter
import com.kmhmubin.kothagolp.domain.model.FilterOption
import com.kmhmubin.kothagolp.domain.model.MainPageResult
import com.kmhmubin.kothagolp.domain.model.Novel
import com.kmhmubin.kothagolp.domain.model.NovelDetails
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.nodes.Entities

/**
 * WTR-LAB — machine/AI translations of Chinese/Korean/Japanese web novels (Next.js site).
 *
 * Site map:
 *  - browse/search: /en/novel-finder?orderBy=&order=desc&page=N[&gi=genreId&gc=or][&text=q]
 *                   -> __NEXT_DATA__ props.pageProps.series[] (10 per page) + count
 *  - details:       /en/novel/{rawId}/{slug} -> __NEXT_DATA__ props.pageProps.serie.serie_data
 *  - chapter list:  /api/chapters/{rawId}?start=a&end=b -> chapters[] {order,title,locked}
 *  - content:       POST /api/reader/get {raw_id, chapter_no, translate:"ai"|"web", language}
 *                   -> content_url; GET it -> data.data.body[] (paragraphs) with glossary
 *                   placeholders "※N⛬" resolved from data.data.glossary_data.terms[N][0].
 *  Locked chapters answer code 1401 "You are not logged in!", and some novel pages redirect
 *  guests to /en/auth/login; neither is readable without an account.
 */
class WtrLabProvider : MainProvider() {

    override val name = "WTR-LAB"
    override val mainUrl = "https://wtr-lab.com"
    override val iconRes = R.drawable.ic_provider_wtrlab
    override val hasMainPage = true
    override val ratingScale = RatingScale.FIVE_STAR

    override val orderBys = listOf(
        FilterOption("Update Date", "update"),
        FilterOption("Addition Date", "date"),
        FilterOption("Weekly View", "weekly_rank"),
        FilterOption("Monthly View", "monthly_rank"),
        FilterOption("All-Time View", "view"),
        FilterOption("Chapter Count", "chapter"),
        FilterOption("Rating", "rating"),
        FilterOption("Name", "name")
    )

    // Genre ids (the `gi` filter); verified gi=20 returns only series with genre 20.
    override val tags = listOf(
        FilterOption("All", ""),
        FilterOption("Action", "1"),
        FilterOption("Adventure", "2"),
        FilterOption("Comedy", "3"),
        FilterOption("Drama", "4"),
        FilterOption("Fantasy", "5"),
        FilterOption("Harem", "6"),
        FilterOption("Sci-fi", "13"),
        FilterOption("Xianxia", "20"),
        FilterOption("Xuanhuan", "21")
    )

    private suspend fun fetch(url: String): String {
        val response = get(url)
        if (response.isCloudflareBlocked) throw Exception("Cloudflare challenge on $name — open in WebView to verify")
        return response.text
    }

    private fun nextData(html: String): JSONObject? {
        val json = Regex("""<script id="__NEXT_DATA__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.groupValues?.get(1) ?: return null
        return JSONObject(json).optJSONObject("props")?.optJSONObject("pageProps")
    }

    /** Titles embed "%{Shown Text|base64 original}" markers; keep the shown text. */
    private fun cleanTitle(s: String) = s.replace(Regex("""%\{([^|}]*)\|[^}]*\}"""), "$1").trim()

    private fun parseSeries(arr: JSONArray?): List<Novel> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            val rawId = obj.optLong("raw_id", 0L).takeIf { it > 0 } ?: return@mapNotNull null
            val data = obj.optJSONObject("data") ?: return@mapNotNull null
            val title = cleanTitle(data.optString("title")).takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val count = obj.optInt("chapter_count", 0)
            Novel(
                name = title,
                url = "$mainUrl/en/novel/$rawId/${obj.optString("slug")}",
                posterUrl = data.optString("image").takeIf { it.isNotBlank() },
                rating = obj.optDouble("rating", 0.0).takeIf { it > 0 }?.let { (it / 5 * 1000).toInt() },
                latestChapter = if (count > 0) "$count Chapters" else null,
                apiName = name
            )
        }
    }

    override suspend fun loadMainPage(
        page: Int, orderBy: String?, tag: String?, extraFilters: Map<String, String>
    ): MainPageResult {
        val url = buildString {
            append("$mainUrl/en/novel-finder?orderBy=${orderBy?.ifBlank { null } ?: "update"}&order=desc&page=$page")
            tag?.takeIf { it.isNotBlank() }?.let { append("&gi=$it&gc=or") }
        }
        val props = nextData(fetch(url)) ?: return MainPageResult(url, emptyList(), false)
        val novels = parseSeries(props.optJSONArray("series"))
        return MainPageResult(url, novels, hasNextPage = page * 10 < props.optInt("count", 0))
    }

    override suspend fun search(query: String): List<Novel> {
        val q = java.net.URLEncoder.encode(query.trim(), "UTF-8")
        return parseSeries(nextData(fetch("$mainUrl/en/novel-finder?text=$q"))?.optJSONArray("series"))
    }

    /** Accepts /en/novel/{rawId}/{slug} and the legacy /en/serie-{rawId}/{slug}. */
    private fun rawIdOf(url: String) = Regex("""(?:novel/|serie-)(\d+)""").find(url)?.groupValues?.get(1)

    override suspend fun load(url: String): NovelDetails? {
        val rawId = rawIdOf(url) ?: return null
        // slug is required: /en/novel/{id}/ alone 404s; legacy /en/serie-… URLs redirect here
        val response = get(fixUrl(url.substringBefore("?"))!!)
        if (response.isCloudflareBlocked) throw Exception("Cloudflare challenge on $name — open in WebView to verify")
        val props = nextData(response.text)
        val serieData = props?.optJSONObject("serie")?.optJSONObject("serie_data")
        if (serieData == null) {
            // Some novels redirect guests to /en/auth/login?type=needs_login
            if (props?.has("providers") == true) throw Exception("This $name novel requires a logged-in account")
            return null
        }
        val data = serieData.optJSONObject("data") ?: return null
        val slug = serieData.optString("slug")
        val tagsArr = props.optJSONArray("tags")
        val tags = (0 until (tagsArr?.length() ?: 0)).mapNotNull {
            tagsArr!!.optJSONObject(it)?.optString("title")?.takeIf { t -> t.isNotBlank() }
        }
        return NovelDetails(
            url = "$mainUrl/en/novel/$rawId/$slug",
            name = cleanTitle(data.optString("title")).ifBlank { return null },
            chapters = loadChapters(rawId, slug),
            author = data.optString("author").takeIf { it.isNotBlank() },
            posterUrl = data.optString("image").takeIf { it.isNotBlank() },
            synopsis = data.optString("description").takeIf { it.isNotBlank() },
            tags = tags.ifEmpty { null },
            rating = serieData.optDouble("rating", 0.0).takeIf { it > 0 }?.let { (it / 5 * 1000).toInt() },
            peopleVoted = serieData.optInt("total_rate", 0).takeIf { it > 0 },
            status = when (serieData.optInt("status", -1)) { 0 -> "Ongoing"; 1 -> "Completed"; else -> null },
            views = serieData.optInt("view", 0).takeIf { it > 0 }
        )
    }

    private suspend fun loadChapters(rawId: String, slug: String): List<Chapter> {
        val chapters = mutableListOf<Chapter>()
        var start = 1
        while (true) {
            val end = start + BATCH - 1
            val arr = JSONObject(fetch("$mainUrl/api/chapters/$rawId?start=$start&end=$end"))
                .optJSONArray("chapters") ?: break
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val order = c.optInt("order", 0).takeIf { it > 0 } ?: continue
                val title = c.optString("title").trim()
                val lock = if (c.optBoolean("locked")) " 🔒" else ""
                chapters.add(
                    Chapter(
                        name = (if (title.isNotBlank()) "#$order: $title" else "Chapter $order") + lock,
                        url = "$mainUrl/en/novel/$rawId/$slug/chapter-$order",
                        dateOfRelease = c.optString("updated_at").take(10).takeIf { it.isNotBlank() }
                    )
                )
            }
            if (arr.length() < BATCH) break
            start += BATCH
        }
        return chapters.distinctBy { it.url }
    }

    override suspend fun loadChapterContent(url: String): String? {
        val rawId = rawIdOf(url) ?: return null
        val chapterNo = Regex("""chapter-(\d+)""").find(url)?.groupValues?.get(1) ?: return null
        var lastError = "No content"
        for (service in listOf("ai", "web")) {
            val body = JSONObject()
                .put("translate", service).put("language", "en")
                .put("raw_id", rawId.toLong()).put("chapter_no", chapterNo.toLong())
                .put("retry", false).put("force_retry", false)
            val resp = postJson(
                "$mainUrl/api/reader/get", body.toString(),
                mapOf("Referer" to url, "Origin" to mainUrl, "Accept" to "application/json")
            )
            if (resp.isCloudflareBlocked) throw Exception("Cloudflare challenge on $name — open in WebView to verify")
            val json = runCatching { JSONObject(resp.text) }.getOrNull() ?: continue
            if (!json.optBoolean("success")) {
                lastError = json.optString("error").ifBlank { "Chapter unavailable" }
                if (json.optInt("code") == 1401) lastError = "Locked chapter: requires a logged-in WTR-LAB account"
                continue
            }
            val contentUrl = json.optString("content_url").takeIf { it.isNotBlank() } ?: continue
            val inner = JSONObject(fetch(fixUrl(contentUrl)!!)).optJSONObject("data")?.optJSONObject("data") ?: continue
            val paragraphs = inner.optJSONArray("body") ?: continue
            val terms = inner.optJSONObject("glossary_data")?.optJSONArray("terms")
            val placeholder = Regex("""※(\d+)[⛬〓]""")
            return buildString {
                for (i in 0 until paragraphs.length()) {
                    val p = paragraphs.optString(i)
                    if (p.isBlank() || p == "[image]") continue
                    val text = placeholder.replace(p) { m ->
                        terms?.optJSONArray(m.groupValues[1].toInt())?.optString(0)?.takeIf { it.isNotBlank() } ?: m.value
                    }
                    append("<p>").append(Entities.escape(text)).append("</p>\n")
                }
            }.ifBlank { null }
        }
        throw Exception(lastError)
    }

    private companion object {
        const val BATCH = 1000
    }
}
