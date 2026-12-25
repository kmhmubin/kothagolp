package com.kmhmubin.kothagolp.provider

import androidx.annotation.DrawableRes
import com.kmhmubin.kothagolp.data.remote.NetworkClient
import com.kmhmubin.kothagolp.domain.model.FilterGroup
import com.kmhmubin.kothagolp.domain.model.FilterOption
import com.kmhmubin.kothagolp.domain.model.MainPageResult
import com.kmhmubin.kothagolp.domain.model.Novel
import com.kmhmubin.kothagolp.domain.model.NovelDetails
import com.kmhmubin.kothagolp.domain.model.UserReview
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Abstract base class for novel providers/sources.
 */
abstract class MainProvider {

    abstract val name: String
    abstract val mainUrl: String

    open val hasMainPage: Boolean = true
    open val hasReviews: Boolean = false

    open val tags: List<FilterOption> = emptyList()
    open val orderBys: List<FilterOption> = emptyList()
    open val extraFilterGroups: List<FilterGroup> = emptyList()
    open val ratingScale: RatingScale = RatingScale.TEN_POINT

    /**
     * Rate limiting (milliseconds between requests)
     */
    open val rateLimitTime: Long = 0L

    /**
     * Optional icon resource for the provider.
     * If null, initials will be displayed instead.
     */
    @get:DrawableRes
    open val iconRes: Int? = null

    /** URL to provider icon image. Used by dynamically loaded APK providers. Takes priority over iconRes. */
    open val iconUrl: String? = null

    // ============================================================
    // ABSTRACT METHODS - Must be implemented by each provider
    // ============================================================

    abstract suspend fun loadMainPage(
        page: Int,
        orderBy: String? = null,
        tag: String? = null,
        extraFilters: Map<String, String> = emptyMap()
    ): MainPageResult

    abstract suspend fun search(query: String): List<Novel>

    abstract suspend fun load(url: String): NovelDetails?

    abstract suspend fun loadChapterContent(url: String): String?

    // ============================================================
    // OPTIONAL METHODS - Override if provider supports reviews
    // ============================================================

    /**
     * Load user reviews for a novel.
     * Override this method if the provider supports reviews.
     *
     * @param url Novel URL
     * @param page Page number (1-indexed)
     * @param showSpoilers Whether to include spoiler content
     * @return List of user reviews
     */
    open suspend fun loadReviews(
        url: String,
        page: Int,
        showSpoilers: Boolean = false
    ): List<UserReview> = emptyList()

    // ============================================================
    // HELPER METHODS
    // ============================================================

    /**
     * Perform GET request
     */
    protected suspend fun get(
        url: String,
        headers: Map<String, String> = emptyMap()
    ): NetworkClient.NetworkResponse {
        return NetworkClient.get(url, headers)
    }

    /**
     * Perform POST request
     */
    protected suspend fun post(
        url: String,
        data: Map<String, String> = emptyMap(),
        headers: Map<String, String> = emptyMap()
    ): NetworkClient.NetworkResponse {
        return NetworkClient.post(url, data, headers)
    }

    /**
     * Perform POST request with JSON body
     */
    protected suspend fun postJson(
        url: String,
        json: String,
        headers: Map<String, String> = emptyMap()
    ): NetworkClient.NetworkResponse {
        return NetworkClient.postJson(url, json, headers)
    }

    /**
     * Fix relative URL to absolute URL
     */
    protected fun fixUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null

        return when {
            url.startsWith("http") -> url
            url.startsWith("//") -> "https:$url"
            url.startsWith("/") -> "$mainUrl$url"
            else -> "$mainUrl/$url"
        }
    }

    // ============================================================
    // JSOUP EXTENSION HELPERS
    // ============================================================

    protected fun Document.selectFirstOrNull(cssQuery: String): Element? {
        return this.select(cssQuery).firstOrNull()
    }

    protected fun Element.selectFirstOrNull(cssQuery: String): Element? {
        return this.select(cssQuery).firstOrNull()
    }

    protected fun Element.textOrNull(): String? {
        val text = this.text().trim()
        return if (text.isBlank()) null else text
    }

    protected fun Element.attrOrNull(attributeKey: String): String? {
        val value = this.attr(attributeKey).trim()
        return if (value.isBlank()) null else value
    }

    // ============================================================
    // PROVIDER REGISTRY
    // ============================================================

    companion object {
        private val providers = mutableListOf<MainProvider>()
        private val providersFlow = kotlinx.coroutines.flow.MutableStateFlow<List<MainProvider>>(emptyList())

        @Synchronized
        fun register(provider: MainProvider) {
            val existingIndex = providers.indexOfFirst { it.name == provider.name }
            if (existingIndex >= 0) {
                providers[existingIndex] = provider  // APK version replaces bundled
            } else {
                providers.add(provider)
            }
            providersFlow.value = providers.toList()
        }

        /**
         * Sources removed from the app because the site died. Library entries
         * that still carry these names stay readable from cache and migratable;
         * anything that would *discover* new novels must skip them.
         */
        val retiredNames: Set<String> = setOf("NovelCool", "NovelFire", "ReChapters")

        /** Legacy provider names -> current names, for sources that rebranded. */
        private val nameAliases = mutableMapOf<String, String>()

        @Synchronized
        fun registerAlias(legacyName: String, currentName: String) {
            nameAliases[legacyName] = currentName
        }

        @Synchronized
        fun getProviders(): List<MainProvider> = providers.toList()

        @Synchronized
        fun getProvider(name: String): MainProvider? =
            providers.find { it.name == name }
                ?: nameAliases[name]?.let { current -> providers.find { it.name == current } }

        fun providersState(): kotlinx.coroutines.flow.StateFlow<List<MainProvider>> = providersFlow

        @Synchronized
        fun clearAll() {
            providers.clear()
            providersFlow.value = emptyList()
        }
    }
}

enum class RatingScale(val maxValue: Float) {
    FIVE_STAR(5f),
    TEN_POINT(10f),
    HUNDRED_POINT(100f)
}