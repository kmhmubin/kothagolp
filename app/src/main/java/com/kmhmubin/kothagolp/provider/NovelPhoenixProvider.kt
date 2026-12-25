package com.kmhmubin.kothagolp.provider

import com.kmhmubin.kothagolp.R
import com.kmhmubin.kothagolp.domain.model.Chapter
import com.kmhmubin.kothagolp.domain.model.FilterOption
import com.kmhmubin.kothagolp.domain.model.MainPageResult
import com.kmhmubin.kothagolp.domain.model.Novel
import com.kmhmubin.kothagolp.domain.model.NovelDetails
import kotlinx.coroutines.delay
import org.json.JSONObject
import org.jsoup.nodes.Document

/**
 * Novel Phoenix — server-rendered HTML (same theme family as NovelFire, but /novel/ paths).
 *
 * Site map:
 *  - browse:   /genre-{genre}/sort-{popular|new|trending}/status-{all|ongoing|completed}/all-novel?page=N
 *  - search:   /ajax/searchLive?keyword=&type=title -> JSON data[] {slug,title,total_chapter}
 *  - details:  /novel/{slug}
 *  - chapters: /novel/{slug}/chapters?page=N  (100 per page, ul.chapter-list)
 *  - content:  /novel/{slug}/chapter-N -> #content
 *  - covers:   /server-1/{slug}.jpg
 */
class NovelPhoenixProvider : MainProvider() {

    override val name = "Novel Phoenix"
    override val mainUrl = "https://novelphoenix.com"
    override val iconRes = R.drawable.ic_provider_novelphoenix
    override val hasMainPage = true
    override val ratingScale = RatingScale.FIVE_STAR

    override val orderBys = listOf(
        FilterOption("Popular", "popular"),
        FilterOption("New", "new"),
        FilterOption("Trending", "trending"),
        FilterOption("Completed", "popular|completed"),
        FilterOption("Ongoing", "popular|ongoing")
    )

    override val tags = listOf(
        "All" to "all", "Action" to "action", "Adult" to "adult", "Adventure" to "adventure",
        "Comedy" to "comedy", "Drama" to "drama", "Eastern" to "eastern", "Ecchi" to "ecchi",
        "Fan-fiction" to "fan-fiction", "Fantasy" to "fantasy", "Game" to "game",
        "Gender Bender" to "gender-bender", "Harem" to "harem", "Historical" to "historical",
        "Horror" to "horror", "Isekai" to "isekai", "Josei" to "josei", "Magic" to "magic",
        "Martial Arts" to "martial-arts", "Mature" to "mature", "Mecha" to "mecha",
        "Military" to "military", "Mystery" to "mystery", "Psychological" to "psychological",
        "Reincarnation" to "reincarnation", "Romance" to "romance", "School Life" to "school-life",
        "Sci-fi" to "sci-fi", "Seinen" to "seinen", "Shoujo" to "shoujo", "Shounen" to "shounen",
        "Slice of Life" to "slice-of-life", "Smut" to "smut", "Sports" to "sports",
        "Supernatural" to "supernatural", "System" to "system", "Tragedy" to "tragedy",
        "Urban" to "urban", "Video Games" to "video-games", "War" to "war", "Wuxia" to "wuxia",
        "Xianxia" to "xianxia", "Xuanhuan" to "xuanhuan", "Yaoi" to "yaoi", "Yuri" to "yuri"
    ).map { (label, value) -> FilterOption(label, value) }

    private suspend fun doc(url: String): Document {
        val response = get(url)
        if (response.isCloudflareBlocked) throw Exception("Cloudflare challenge on $name — open in WebView to verify")
        // Cloudflare rate limit (error 1015): ~16 quick requests get a 429 "Access denied" page.
        if (response.code == 429) throw Exception("$name is rate limiting requests — wait a minute and retry")
        return response.document
    }

    private fun slugOf(url: String) = url.substringAfter("/novel/").substringBefore("/").substringBefore("?")
    private fun cover(slug: String) = "$mainUrl/server-1/$slug.jpg"

    override suspend fun loadMainPage(
        page: Int, orderBy: String?, tag: String?, extraFilters: Map<String, String>
    ): MainPageResult {
        val (sort, status) = (orderBy?.ifBlank { null } ?: "popular").split("|").let { it[0] to (it.getOrNull(1) ?: "all") }
        val genre = tag?.ifBlank { null } ?: "all"
        val url = "$mainUrl/genre-$genre/sort-$sort/status-$status/all-novel?page=$page"
        val document = doc(url)
        val novels = document.select("li.novel-item").mapNotNull { li ->
            val a = li.selectFirstOrNull("a[href*=/novel/]") ?: return@mapNotNull null
            val slug = slugOf(a.attr("href")).ifBlank { return@mapNotNull null }
            Novel(
                name = a.attr("title").ifBlank { li.selectFirstOrNull(".novel-title")?.text().orEmpty() },
                url = "$mainUrl/novel/$slug",
                posterUrl = cover(slug),
                rating = li.selectFirstOrNull("._br")?.text()?.trim()?.toFloatOrNull()?.let { (it / 5 * 1000).toInt() },
                latestChapter = li.selectFirstOrNull(".novel-stats")?.textOrNull(),
                apiName = name
            )
        }
        return MainPageResult(url, novels, hasNextPage = document.selectFirstOrNull("a[rel=next]") != null)
    }

    override suspend fun search(query: String): List<Novel> {
        val q = java.net.URLEncoder.encode(query.trim(), "UTF-8")
        val response = get("$mainUrl/ajax/searchLive?keyword=$q&type=title", mapOf("X-Requested-With" to "XMLHttpRequest"))
        if (response.isCloudflareBlocked) throw Exception("Cloudflare challenge on $name — open in WebView to verify")
        val data = JSONObject(response.text).optJSONArray("data") ?: return emptyList()
        return (0 until data.length()).mapNotNull { i ->
            val o = data.optJSONObject(i) ?: return@mapNotNull null
            val slug = o.optString("slug").ifBlank { return@mapNotNull null }
            Novel(
                name = o.optString("title"),
                url = "$mainUrl/novel/$slug",
                posterUrl = cover(slug),
                latestChapter = o.optInt("total_chapter").takeIf { it > 0 }?.let { "$it Chapters" },
                apiName = name
            )
        }
    }

    override suspend fun load(url: String): NovelDetails? {
        val slug = slugOf(url).ifBlank { return null }
        val document = doc("$mainUrl/novel/$slug")
        val title = document.selectFirstOrNull("h1.novel-title")?.textOrNull() ?: return null
        return NovelDetails(
            url = "$mainUrl/novel/$slug",
            name = title,
            chapters = loadChapters(slug),
            author = document.selectFirstOrNull(".author [itemprop=author]")?.textOrNull(),
            posterUrl = cover(slug),
            synopsis = document.select(".summary .content p").joinToString("\n\n") { it.text() }.ifBlank { null },
            tags = document.select(".categories a").map { it.text() }.ifEmpty { null },
            rating = document.selectFirstOrNull(".my-rating[data-rating]")?.attr("data-rating")?.toFloatOrNull()
                ?.let { (it / 5 * 1000).toInt() },
            status = when {
                document.selectFirstOrNull(".header-stats .completed") != null -> "Completed"
                document.selectFirstOrNull(".header-stats .ongoing") != null -> "Ongoing"
                else -> null
            }
        )
    }

    private fun parseChapterPage(document: Document): List<Chapter> =
        document.select("ul.chapter-list a[href*=/chapter-]").map { a ->
            val no = a.selectFirstOrNull(".chapter-no")?.text()?.trim().orEmpty()
            val title = a.selectFirstOrNull(".chapter-title")?.text()?.trim().orEmpty()
            Chapter(name = listOf(no, title).filter { it.isNotBlank() }.joinToString(" - ").ifBlank { a.text() }, url = fixUrl(a.attr("href"))!!)
        }

    private suspend fun loadChapters(slug: String): List<Chapter> {
        val base = "$mainUrl/novel/$slug/chapters"
        val first = doc(base)
        val lastPage = first.select("a[href*=chapters?page=]")
            .mapNotNull { it.attr("href").substringAfter("page=").toIntOrNull() }.maxOrNull() ?: 1
        val chapters = parseChapterPage(first).toMutableList()
        // Sequential at ~1 req/s: Cloudflare 429s after ~16 rapid requests (measured), so a
        // 3000-chapter novel takes ~30s. No page-size parameter exists to batch this.
        for (p in 2..lastPage) {
            delay(PAGE_DELAY_MS)
            chapters += parseChapterPage(doc("$base?page=$p"))
        }
        return chapters.distinctBy { it.url }
    }

    override suspend fun loadChapterContent(url: String): String? {
        val content = doc(url).selectFirstOrNull("#content") ?: return null
        content.select("script, ins, iframe, div, style").remove()
        return content.html().trim().ifBlank { null }
    }

    private companion object {
        const val PAGE_DELAY_MS = 700L
    }
}
