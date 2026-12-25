package com.kmhmubin.kothagolp.ui.screens.reader.logic

import com.kmhmubin.kothagolp.data.repository.NovelRepository
import com.kmhmubin.kothagolp.domain.model.Chapter
import com.kmhmubin.kothagolp.provider.MainProvider
import com.kmhmubin.kothagolp.ui.screens.reader.model.LoadedChapter

/**
 * Result of a chapter load operation.
 */
sealed class ChapterLoadResult {
    data class Success(val loadedChapter: LoadedChapter) : ChapterLoadResult()
    data class Error(val chapterIndex: Int, val chapter: Chapter, val message: String) : ChapterLoadResult()
}

/**
 * Handles loading individual chapter content.
 * Single responsibility: Load and parse one chapter.
 */
class ChapterLoader(
    private val novelRepository: NovelRepository
) {
    private var currentProvider: MainProvider? = null

    /** When true, strips duplicated titles and credit lines before parsing. */
    @Volatile
    var removeBloat: Boolean = false

    /** Per-novel find → replace rules, applied to text only (never tags/attributes). */
    @Volatile
    var replacements: List<Pair<String, String>> = emptyList()

    /**
     * Configure the loader with the current provider.
     */
    fun configure(provider: MainProvider) {
        currentProvider = provider
    }

    /**
     * Loads and parses chapter content.
     * Content items (text and images) are returned in their original HTML order.
     */
    suspend fun loadChapter(
        chapter: Chapter,
        chapterIndex: Int
    ): ChapterLoadResult {
        val provider = currentProvider
            ?: return ChapterLoadResult.Error(
                chapterIndex = chapterIndex,
                chapter = chapter,
                message = "No provider configured"
            )

        return novelRepository.loadChapterContent(provider, chapter.url)
            .fold(
                onSuccess = { content ->
                    val stripped = if (removeBloat) BloatRemover.strip(content, chapter.name) else content
                    val cleaned = applyReplacements(stripped, replacements)
                    // Parse HTML into ordered content items (text + images interleaved)
                    val orderedContent = TextProcessor.parseHtmlToOrderedContent(cleaned)
                    val isFromCache = novelRepository.isChapterOffline(chapter.url)

                    ChapterLoadResult.Success(
                        LoadedChapter(
                            chapter = chapter,
                            chapterIndex = chapterIndex,
                            contentItems = orderedContent,
                            isLoading = false,
                            isFromCache = isFromCache
                        )
                    )
                },
                onFailure = { error ->
                    ChapterLoadResult.Error(
                        chapterIndex = chapterIndex,
                        chapter = chapter,
                        message = error.message ?: "Failed to load chapter"
                    )
                }
            )
    }

    /**
     * Creates a loading placeholder for a chapter.
     */
    fun createLoadingChapter(chapter: Chapter, chapterIndex: Int): LoadedChapter {
        return LoadedChapter(
            chapter = chapter,
            chapterIndex = chapterIndex,
            contentItems = emptyList(),
            isLoading = true
        )
    }

    /**
     * Creates an error placeholder for a chapter.
     */
    fun createErrorChapter(chapter: Chapter, chapterIndex: Int, error: String): LoadedChapter {
        return LoadedChapter(
            chapter = chapter,
            chapterIndex = chapterIndex,
            contentItems = emptyList(),
            isLoading = false,
            error = error
        )
    }

    companion object {
        /**
         * Literal, case-sensitive replace inside text nodes.
         * ponytail: a phrase split across tags (e.g. "Lin <i>Feng</i>") won't match; walk joined text if users hit it.
         */
        fun applyReplacements(html: String, rules: List<Pair<String, String>>): String {
            val active = rules.filter { it.first.isNotEmpty() }
            if (active.isEmpty()) return html
            val doc = org.jsoup.Jsoup.parseBodyFragment(html)
            doc.outputSettings().prettyPrint(false)
            val body = doc.body()
            body.traverse { node, _ ->
                if (node is org.jsoup.nodes.TextNode) {
                    var text = node.wholeText
                    for ((find, replace) in active) text = text.replace(find, replace)
                    if (text != node.wholeText) node.text(text)
                }
            }
            return body.html()
        }
    }
}
