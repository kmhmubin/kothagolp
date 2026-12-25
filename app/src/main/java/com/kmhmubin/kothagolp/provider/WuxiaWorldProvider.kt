package com.kmhmubin.kothagolp.provider

import android.webkit.CookieManager
import com.kmhmubin.kothagolp.R
import com.kmhmubin.kothagolp.data.remote.NetworkClient
import com.kmhmubin.kothagolp.domain.model.Chapter
import com.kmhmubin.kothagolp.domain.model.FilterOption
import com.kmhmubin.kothagolp.domain.model.MainPageResult
import com.kmhmubin.kothagolp.domain.model.Novel
import com.kmhmubin.kothagolp.domain.model.NovelDetails
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * WuxiaWorld: official, licensed translations. Same model as Webnovel: free chapters
 * read for everyone, paid chapters show a 🔒 and only the site's preview unless the
 * user signs in (source WebView) with an account that owns/unlocked them.
 *
 * The site talks gRPC-web (protobuf) to api2.wuxiaworld.com, no auth needed for free data:
 *  - Novels/SearchNovels   browse + search, cursor = last novel id (searchAfterId)
 *  - Novels/GetNovel       details by slug
 *  - Chapters/GetChapterList  every chapter grouped in volumes; pricingInfo.isFree marks free ones
 *  - Chapters/GetChapter   content by novel + chapter slug
 *
 * Sign-in: the site keeps its OIDC access token in localStorage, not a cookie. The source
 * WebView copies it into the [TOKEN_COOKIE] cookie on wuxiaworld.com after the user logs in
 * (see ProviderWebViewScreen), and every API call sends it as a Bearer token.
 * ponytail: no refresh-token flow; when the token expires calls fall back to guest until the
 * user opens the WebView again. Add OIDC refresh if users complain.
 */
class WuxiaWorldProvider : MainProvider() {

    override val name = "WuxiaWorld"
    override val mainUrl = "https://www.wuxiaworld.com"
    override val iconRes = R.drawable.ic_provider_wuxiaworld
    override val hasMainPage = true

    private val api = "https://api2.wuxiaworld.com/wuxiaworld.api.v2"

    override val tags = listOf(FilterOption("All", "")) + listOf(
        "Action", "Alchemy", "Cheat Systems", "Comedy", "Crafting", "Cultivation", "Dungeon Crawling",
        "Fantasy", "Kingdom Building", "LitRPG", "Mature", "Modern Setting", "Mystery", "Pets",
        "Political Intrigue", "Post-apocalyptic", "Reincarnator", "Romance", "Sci-fi", "Slice of Life",
        "Superpowers", "Thriller", "Tragedy", "Virtual Reality", "Wuxia", "Xianxia", "Xuanhuan"
    ).map { FilterOption(it, it) }

    // SearchNovelsRequest.SortType values
    override val orderBys = listOf(
        FilterOption("Popular", "1"),
        FilterOption("Trending", "7"),
        FilterOption("New", "2"),
        FilterOption("Rating", "6"),
        FilterOption("Most Chapters", "3"),
        FilterOption("Name", "4")
    )

    /** "filters:page" -> searchAfterId for that page (the last novel id of the previous page). */
    private val cursors = ConcurrentHashMap<String, Int>()

    // ------------------------------------------------------------------ gRPC-web

    private fun token(): String? = runCatching { CookieManager.getInstance().getCookie(mainUrl) }.getOrNull()
        ?.split(";")?.map { it.trim() }
        ?.firstOrNull { it.startsWith("$TOKEN_COOKIE=") }
        ?.substringAfter("=")?.takeIf { it.isNotBlank() }

    private suspend fun call(method: String, message: ByteArray): Pb {
        val token = token()
        return try {
            send(method, message, token)
        } catch (e: GrpcException) {
            // Expired or revoked sign-in: carry on as a guest rather than failing.
            if (token != null && e.status == 16) {
                android.util.Log.d("WuxiaWorld", "token rejected, retrying as guest")
                send(method, message, null)
            } else throw e
        }
    }

    private suspend fun send(method: String, message: ByteArray, token: String?): Pb {
        val headers = buildMap {
            put("x-grpc-web", "1")
            put("Origin", mainUrl)
            put("Referer", "$mainUrl/")
            token?.let { put("Authorization", "Bearer $it") }
        }
        val body = ByteArrayOutputStream().apply {
            write(0); write(message.size ushr 24); write(message.size ushr 16); write(message.size ushr 8); write(message.size)
            write(message)
        }.toByteArray()
        val bytes = NetworkClient.postBytes("$api.$method", body, "application/grpc-web+proto", headers)
        // Frames: [flag][len:4][payload]; flag 0x00 = message, 0x80 = trailers ("grpc-status:N\r\n...")
        var i = 0
        var data: ByteArray? = null
        var trailers = ""
        while (i + 5 <= bytes.size) {
            val flag = bytes[i].toInt() and 0xFF
            val len = ((bytes[i + 1].toInt() and 0xFF) shl 24) or ((bytes[i + 2].toInt() and 0xFF) shl 16) or
                ((bytes[i + 3].toInt() and 0xFF) shl 8) or (bytes[i + 4].toInt() and 0xFF)
            val payload = bytes.copyOfRange(i + 5, minOf(bytes.size, i + 5 + len))
            if (flag and 0x80 == 0) data = payload else trailers = String(payload)
            i += 5 + len
        }
        val status = Regex("grpc-status:\\s*(\\d+)").find(trailers)?.groupValues?.get(1)?.toInt() ?: 0
        if (data == null && status != 0) {
            val msg = Regex("grpc-message:\\s*(.*)").find(trailers)?.groupValues?.get(1)?.trim()
            throw GrpcException(status, "$name: ${msg ?: "request failed ($status)"}")
        }
        return Pb.parse(data ?: ByteArray(0))
    }

    private class GrpcException(val status: Int, message: String) : Exception(message)

    // ------------------------------------------------------------------ listing

    private fun parseNovels(resp: Pb): List<Novel> = resp.messages(1).mapNotNull { n ->
        val slug = n.string(3) ?: return@mapNotNull null
        Novel(
            name = n.string(2) ?: return@mapNotNull null,
            url = "$mainUrl/novel/$slug",
            posterUrl = n.message(10)?.string(1),
            apiName = name
        )
    }

    private fun searchRequest(title: String?, sort: Int, genre: String?, afterId: Int?, count: Int) = PbWriter().apply {
        title?.let { message(1, PbWriter().string(1, it)) }
        int(3, -1) // NovelItem.Status.All
        int(4, sort)
        int(5, if (sort == 4) 0 else 1) // Name ascending, everything else descending
        afterId?.let { message(6, PbWriter().int(1, it)) }
        int(7, count)
        genre?.let { message(10, PbWriter().string(1, it)) }
    }.bytes()

    override suspend fun loadMainPage(
        page: Int, orderBy: String?, tag: String?, extraFilters: Map<String, String>
    ): MainPageResult {
        val sort = orderBy?.toIntOrNull() ?: 1
        val genre = tag?.takeIf { it.isNotBlank() }
        val key = "$sort|$genre"
        val afterId = if (page <= 1) null else cursors["$key:$page"]
            ?: return MainPageResult(url = mainUrl, novels = emptyList(), hasNextPage = false)
        val resp = call("Novels/SearchNovels", searchRequest(null, sort, genre, afterId, PAGE_SIZE))
        val items = resp.messages(1)
        items.lastOrNull()?.int(1)?.let { cursors["$key:${page + 1}"] = it }
        return MainPageResult(
            url = "$mainUrl/novels",
            novels = parseNovels(resp),
            hasNextPage = items.size >= PAGE_SIZE
        )
    }

    override suspend fun search(query: String): List<Novel> {
        val q = query.trim().replace(Regex("\\s+"), " ").ifEmpty { return emptyList() }
        return parseNovels(call("Novels/SearchNovels", searchRequest(q, 1, null, null, 50)))
    }

    // ------------------------------------------------------------------ details

    private fun slugsFromUrl(url: String): List<String> =
        url.substringBefore("?").replace(Regex("^https?://[^/]+"), "").trim('/').split("/")
            .let { if (it.firstOrNull() == "novel") it.drop(1) else it }

    override suspend fun load(url: String): NovelDetails? {
        val slug = slugsFromUrl(url).firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val novel = call("Novels/GetNovel", PbWriter().string(2, slug).bytes()).message(1) ?: return null
        val id = novel.int(1) ?: return null
        val synopsis = (novel.message(9)?.string(1) ?: novel.message(8)?.string(1))?.let { html ->
            val body = org.jsoup.Jsoup.parse(html).body()
            body.select("p").map { it.text() }.filter { it.isNotBlank() }.joinToString("\n\n").ifBlank { body.text() }
        }?.takeIf { it.isNotBlank() }
        val status = when (novel.int(4) ?: 0) {
            0 -> "Completed"
            1 -> "Ongoing"
            2 -> "On Hiatus"
            else -> null
        }
        return NovelDetails(
            url = "$mainUrl/novel/$slug",
            name = novel.string(2) ?: return null,
            chapters = loadChapters(id, slug),
            author = novel.message(13)?.string(1)?.takeIf { it.isNotBlank() },
            posterUrl = novel.message(10)?.string(1),
            synopsis = synopsis,
            tags = novel.strings(16).ifEmpty { null },
            status = status
        )
    }

    private suspend fun loadChapters(novelId: Int, novelSlug: String): List<Chapter> {
        val resp = call("Chapters/GetChapterList", PbWriter().int(1, novelId).bytes())
        return resp.messages(1).sortedBy { it.int(3) ?: 0 }.flatMap { group ->
            group.messages(6).mapNotNull { ch ->
                val chapterSlug = ch.string(3) ?: return@mapNotNull null
                val title = ch.string(2)?.takeIf { it.isNotBlank() } ?: chapterSlug
                Chapter(
                    name = if (hasAccess(ch)) title else "$title 🔒",
                    url = "$mainUrl/novel/$novelSlug/$chapterSlug"
                )
            }
        }
    }

    /** Free chapter, or the signed-in user owns / unlocked it (chapter, novel or subscription). */
    private fun hasAccess(chapter: Pb): Boolean {
        if (chapter.message(20)?.bool(1) == true) return true // pricingInfo.isFree
        val user = chapter.message(16) ?: return false // relatedUserInfo, only sent when signed in
        return listOf(1, 2, 4, 5).any { user.message(it)?.bool(1) == true }
    }

    // ------------------------------------------------------------------ content

    override suspend fun loadChapterContent(url: String): String? {
        val parts = slugsFromUrl(url)
        if (parts.size < 2) return null
        val bySlugs = PbWriter().string(1, parts[0]).string(2, parts[1])
        val request = PbWriter().message(1, PbWriter().message(2, bySlugs))
        val chapter = call("Chapters/GetChapter", request.bytes()).message(1) ?: return null
        val content = chapter.message(5)?.string(1)?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (hasAccess(chapter)) return content
        val note = if (token() == null) {
            "This is a paid chapter, so only a preview is shown. Sign in to WuxiaWorld from this source's web view to read chapters you own."
        } else {
            "This is a paid chapter you haven't unlocked yet, so only a preview is shown. Unlock it on WuxiaWorld, then reload."
        }
        return "$content<hr><p><em>🔒 $note</em></p>"
    }

    companion object {
        /** Cookie on wuxiaworld.com holding the signed-in user's OIDC access token. */
        const val TOKEN_COOKIE = "kg_ww_token"
        private const val PAGE_SIZE = 30

        /** JS run in the source WebView: the site's OIDC access token from localStorage, or "". */
        const val TOKEN_JS = "(function(){try{for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);" +
            "if(k.indexOf('oidc.user:')===0){var u=JSON.parse(localStorage.getItem(k));" +
            "if(u&&u.access_token)return u.access_token;}}}catch(e){}return '';})()"
    }
}

/** Minimal protobuf wire-format reader: just what the WuxiaWorld responses need. */
internal class Pb private constructor(private val fields: List<Pair<Int, Any>>) {
    fun int(n: Int): Int? = (fields.lastOrNull { it.first == n }?.second as? Long)?.toInt()
    fun bool(n: Int): Boolean? = (fields.lastOrNull { it.first == n }?.second as? Long)?.let { it != 0L }
    fun string(n: Int): String? = (fields.lastOrNull { it.first == n }?.second as? ByteArray)?.let { String(it) }
    fun strings(n: Int): List<String> = fields.filter { it.first == n }.mapNotNull { (it.second as? ByteArray)?.let(::String) }
    fun message(n: Int): Pb? = (fields.lastOrNull { it.first == n }?.second as? ByteArray)?.let { parse(it) }
    fun messages(n: Int): List<Pb> = fields.filter { it.first == n }.mapNotNull { (it.second as? ByteArray)?.let(::parse) }

    companion object {
        fun parse(b: ByteArray): Pb {
            val out = mutableListOf<Pair<Int, Any>>()
            var i = 0
            fun varint(): Long {
                var r = 0L; var s = 0
                while (i < b.size) {
                    val c = b[i++].toInt() and 0xFF
                    r = r or ((c and 0x7F).toLong() shl s); s += 7
                    if (c < 0x80) break
                }
                return r
            }
            while (i < b.size) {
                val key = varint()
                val field = (key ushr 3).toInt()
                when ((key and 7).toInt()) {
                    0 -> out += field to varint()
                    1 -> i += 8
                    2 -> {
                        val len = varint().toInt()
                        if (len < 0 || i + len > b.size) break
                        out += field to b.copyOfRange(i, i + len); i += len
                    }
                    5 -> i += 4
                    else -> break // groups/unknown: stop rather than misread
                }
            }
            return Pb(out)
        }
    }
}

/** Minimal protobuf writer for the request messages. */
internal class PbWriter {
    private val out = ByteArrayOutputStream()
    private fun varint(v: Long) {
        var x = v
        while (true) {
            if (x and 0x7FL.inv() == 0L) { out.write(x.toInt()); return }
            out.write(((x and 0x7F) or 0x80).toInt()); x = x ushr 7
        }
    }
    private fun bytesField(n: Int, b: ByteArray) { varint((n shl 3 or 2).toLong()); varint(b.size.toLong()); out.write(b) }
    fun int(n: Int, v: Int) = apply { varint((n shl 3).toLong()); varint(v.toLong()) } // negatives sign-extend, as int32 should
    fun string(n: Int, s: String) = apply { bytesField(n, s.toByteArray()) }
    fun message(n: Int, m: PbWriter) = apply { bytesField(n, m.bytes()) }
    fun bytes(): ByteArray = out.toByteArray()
}
