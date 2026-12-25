package com.kmhmubin.kothagolp.provider

import android.util.Base64
import android.webkit.CookieManager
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
 * Fiction Zone — Nuxt front end over a JSON API at api.fictionzone.net/api/v1.
 *
 * API map (GET, JSON envelope {success, message, data}):
 *  - browse/search: /platform/browse?page=&page_size=20&sort_by=&sort_order=desc[&genre_ids=][&search=]
 *                   -> data.novels[] (image is a base64-encoded URL), data.pagination.has_next
 *  - details:       /platform/novel-details?slug=
 *  - chapter list:  /platform/chapter-lists?novel_id= -> data.chapters[] (whole list, one call)
 *  - content:       /platform/reader?chapter_id= -> data.chapter.content (plain text, \n\n paragraphs)
 *
 * Guests only get a preview of each chapter ("Please, Login to continue reading."), and
 * novels imported from Chinese sites (fq-/qimao- slugs) list no chapters at all until logged in.
 * Logging in on fictionzone.net in the WebView stores the fz_access_token cookie, which is sent
 * as a Bearer token.
 */
class FictionZoneProvider : MainProvider() {

    override val name = "Fiction Zone"
    override val mainUrl = "https://fictionzone.net"
    override val iconRes = R.drawable.ic_provider_fictionzone
    override val hasMainPage = true
    override val ratingScale = RatingScale.FIVE_STAR

    private val api = "https://api.fictionzone.net/api/v1"

    // "Bookmarked" first: the default "newest" order is dominated by imported novels guests can't read.
    override val orderBys = listOf(
        FilterOption("Bookmarked", "bookmark_count"),
        FilterOption("Latest", "chapter_last_created_at"),
        FilterOption("Newest", "created_at")
    )

    override val tags = listOf(
        FilterOption("All", ""),
        FilterOption("Fan-Fiction", "3"),
        FilterOption("Fantasy", "1"),
        FilterOption("Games & Virtual Reality", "61"),
        FilterOption("Historical", "59"),
        FilterOption("Military & Espionage", "60"),
        FilterOption("Romance", "8"),
        FilterOption("Sci-Fi", "6"),
        FilterOption("Sports", "62"),
        FilterOption("Suspense & Horror", "63"),
        FilterOption("Urban", "2")
    )

    private fun authHeaders(): Map<String, String> {
        val token = runCatching { CookieManager.getInstance().getCookie(mainUrl) }.getOrNull()
            ?.split(";")?.map { it.trim() }
            ?.firstOrNull { it.startsWith("fz_access_token=") }
            ?.substringAfter("=")?.let { java.net.URLDecoder.decode(it, "UTF-8") }
            ?.takeIf { it.isNotBlank() }
        return buildMap {
            put("Accept", "application/json")
            put("Origin", mainUrl)
            put("Referer", "$mainUrl/")
            token?.let { put("Authorization", "Bearer $it") }
        }
    }

    private suspend fun call(path: String): JSONObject {
        val response = get("$api$path", authHeaders())
        if (response.isCloudflareBlocked) throw Exception("Cloudflare challenge on $name — open in WebView to verify")
        val json = JSONObject(response.text)
        if (!json.optBoolean("success")) throw Exception(json.optString("message").ifBlank { "$name request failed" })
        return json
    }

    private fun decodeImage(b64: String?): String? {
        if (b64.isNullOrBlank()) return null
        if (b64.startsWith("http")) return b64
        return runCatching { String(Base64.decode(b64.replace('-', '+').replace('_', '/'), Base64.DEFAULT)) }
            .getOrNull()?.takeIf { it.startsWith("http") }
    }

    private fun rating(v: Double) = v.takeIf { it > 0 }?.let { (it / 5 * 1000).toInt().coerceIn(0, 1000) }

    private fun parseNovels(arr: JSONArray?): List<Novel> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val slug = o.optString("slug").ifBlank { return@mapNotNull null }
            Novel(
                name = o.optString("title"),
                url = "$mainUrl/novel/$slug",
                posterUrl = decodeImage(o.optString("image")),
                rating = rating(o.optDouble("rating", 0.0)),
                latestChapter = o.optInt("chapter_count").takeIf { it > 0 }?.let { "$it Chapters" },
                apiName = name
            )
        }
    }

    private suspend fun browse(params: String): Pair<List<Novel>, Boolean> {
        val data = call("/platform/browse?page_size=20&$params").optJSONObject("data") ?: return emptyList<Novel>() to false
        return parseNovels(data.optJSONArray("novels")) to (data.optJSONObject("pagination")?.optBoolean("has_next") == true)
    }

    override suspend fun loadMainPage(
        page: Int, orderBy: String?, tag: String?, extraFilters: Map<String, String>
    ): MainPageResult {
        val params = buildString {
            append("page=$page&sort_by=${orderBy?.ifBlank { null } ?: "bookmark_count"}&sort_order=desc")
            tag?.takeIf { it.isNotBlank() }?.let { append("&genre_ids=$it") }
        }
        val (novels, hasNext) = browse(params)
        return MainPageResult("$api/platform/browse?$params", novels, hasNext)
    }

    override suspend fun search(query: String): List<Novel> {
        val q = java.net.URLEncoder.encode(query.trim(), "UTF-8")
        return browse("page=1&search=$q&sort_by=relevance&sort_order=desc").first
    }

    private fun slugOf(url: String) = url.substringAfter("/novel/").substringBefore("/").substringBefore("?")

    override suspend fun load(url: String): NovelDetails? {
        val slug = slugOf(url).ifBlank { return null }
        val d = call("/platform/novel-details?slug=$slug").optJSONObject("data") ?: return null
        val novelId = d.optString("id").ifBlank { return null }
        fun names(key: String) = d.optJSONArray(key)?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name")?.takeIf { n -> n.isNotBlank() } }
        }.orEmpty()
        val author = d.optJSONArray("contributors")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }
                .firstOrNull { it.optString("role") == "author" }?.optString("display_name")
        }
        val chapters = call("/platform/chapter-lists?novel_id=$novelId")
            .optJSONObject("data")?.optJSONArray("chapters")?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    val c = a.optJSONObject(i) ?: return@mapNotNull null
                    val id = c.optString("chapter_id").ifBlank { return@mapNotNull null }
                    Chapter(
                        name = c.optString("title").ifBlank { "Chapter ${c.optInt("chapter_number")}" },
                        url = "$mainUrl/novel/$slug/$id",
                        dateOfRelease = c.optString("published_date").take(10).ifBlank { null }
                    )
                }
            }.orEmpty()
        return NovelDetails(
            url = "$mainUrl/novel/$slug",
            name = d.optString("title").ifBlank { return null },
            chapters = chapters,
            author = author?.ifBlank { null },
            posterUrl = decodeImage(d.optString("image")),
            synopsis = d.optString("synopsis").ifBlank { null },
            tags = (names("genres") + names("tags")).distinct().ifEmpty { null },
            rating = rating(d.optDouble("rating", 0.0)),
            peopleVoted = d.optInt("rating_count").takeIf { it > 0 },
            status = when (d.optInt("status")) { 1 -> "Ongoing"; 2 -> "Completed"; else -> null }
        )
    }

    override suspend fun loadChapterContent(url: String): String? {
        val chapterId = url.substringBefore("?").trimEnd('/').substringAfterLast("/")
        val json = call("/platform/reader?chapter_id=$chapterId")
        val content = json.optJSONObject("data")?.optJSONObject("chapter")?.optString("content")
            ?.takeIf { it.isNotBlank() } ?: return null
        val html = content.split(Regex("\n+")).map { it.trim() }.filter { it.isNotEmpty() }
            .joinToString("\n") { "<p>${Entities.escape(it)}</p>" }
        val preview = json.optString("message").contains("login", ignoreCase = true)
        return if (preview) "$html\n<p><i>[Preview only — log in to Fiction Zone in the WebView to read the full chapter.]</i></p>" else html
    }
}
