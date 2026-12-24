package com.maxrave.domain.data.model.searchResult

import com.maxrave.domain.data.type.SearchResultType

/**
 * What a YouTube Music search came back with. A refused or failed search is its own answer, never an
 * empty list: "nothing was found" and "nobody could look" need different words on screen, and a caller
 * that sends many searches must be able to stop after the first refusal.
 */
sealed class SearchOutcome<out T> {
    data class Found<T>(
        val value: T,
    ) : SearchOutcome<T>()

    /** YouTube is refusing searches from this connection (403 or 429). It passes by itself with time. */
    data object Blocked : SearchOutcome<Nothing>()

    /** The search did not get through: offline, a timeout, or an answer that could not be read. */
    data class Failed(
        val message: String,
    ) : SearchOutcome<Nothing>()

    fun valueOrNull(): T? = (this as? Found)?.value
}

/** Who is asking. A search someone typed goes out at once; the app's own searches wait their turn. */
enum class SearchPriority { USER, BACKGROUND }

/** One filter of YouTube Music's search page. */
enum class SearchKind { SONG, VIDEO, ALBUM, ARTIST, PLAYLIST, FEATURED_PLAYLIST, PODCAST }

/** One page of a filtered search. [continuation] asks for the next one; null means this was the last. */
data class SearchPageResult(
    val items: List<SearchResultType>,
    val continuation: String?,
)

/** The unfiltered search: one request that answers with the best match and a mix of everything else. */
data class SearchOverview(
    /** YouTube Music's "Top result" card. */
    val top: SearchResultType?,
    /** What the card lists under the top result: an artist's best songs, or other versions. */
    val topMore: List<SearchResultType>,
    /** The rest, in YouTube Music's own order. */
    val items: List<SearchResultType>,
    /** The spelling YouTube Music searched for instead ("shadmher aghilii" → "shadmehr aghili"). */
    val showingResultsFor: String? = null,
    /** A spelling YouTube Music offers without having used it. */
    val didYouMean: String? = null,
)
