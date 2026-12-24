/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Copyright (C) 2023-present maxrave-dev and contributors
 *
 * Licensed under the GNU General Public License v3.0 with additional terms
 * under section 7 (see the LICENSE file). In short:
 * - Do not use this code in closed-source or non-GPL software. Any software
 *   that includes it and is distributed must be released, with its full
 *   source code, under the GPL v3.
 * - Keep this notice intact and show "Based on SimpMusic by maxrave-dev"
 *   in the app's About or Credits screen.
 * - Give modified versions a different name, application ID and icon, and do
 *   not use the SimpMusic name or logo.
 * - Do not use this code to train, fine-tune or evaluate AI models.
 *
 * Violations will be reported, including DMCA takedown notices to the
 * hosting service or app store.
 */

package com.maxrave.data.repository

import com.maxrave.data.db.datasource.LocalDataSource
import com.maxrave.data.mapping.toDomainSearchSuggestions
import com.maxrave.data.parser.parsePodcast
import com.maxrave.data.parser.search.parseSearchAlbum
import com.maxrave.data.parser.search.parseSearchArtist
import com.maxrave.data.parser.search.parseSearchOverview
import com.maxrave.data.parser.search.parseSearchPlaylist
import com.maxrave.data.parser.search.parseSearchSong
import com.maxrave.data.parser.search.parseSearchVideo
import com.maxrave.data.search.SearchGate
import com.maxrave.domain.data.entities.SearchHistory
import com.maxrave.domain.data.model.searchResult.SearchKind
import com.maxrave.domain.data.model.searchResult.SearchOutcome
import com.maxrave.domain.data.model.searchResult.SearchOverview
import com.maxrave.domain.data.model.searchResult.SearchPageResult
import com.maxrave.domain.data.model.searchResult.SearchPriority
import com.maxrave.domain.data.model.searchResult.SearchSuggestions
import com.maxrave.domain.data.model.searchResult.albums.AlbumsResult
import com.maxrave.domain.data.model.searchResult.artists.ArtistsResult
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import com.maxrave.domain.data.model.searchResult.songs.SongsResult
import com.maxrave.domain.data.model.searchResult.videos.VideosResult
import com.maxrave.domain.data.type.SearchResultType
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.kotlinytmusicscraper.YouTube
import com.maxrave.kotlinytmusicscraper.pages.SearchResult
import com.maxrave.logger.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
internal class SearchRepositoryImpl(
    private val localDataSource: LocalDataSource,
    private val youTube: YouTube,
) : SearchRepository {
    private val gate = SearchGate(now = { Clock.System.now().toEpochMilliseconds() }, isRefusal = youTube::isRefusal)

    override fun getSearchHistory(): Flow<List<SearchHistory>> =
        flow {
            emit(localDataSource.getSearchHistory())
        }.flowOn(Dispatchers.IO)

    override fun insertSearchHistory(searchHistory: SearchHistory): Flow<Long> =
        flow {
            // Removed first, so a search made again moves to the end of the list, its newest place.
            localDataSource.deleteSearchHistory(searchHistory.query)
            emit(localDataSource.insertSearchHistory(searchHistory))
        }.flowOn(Dispatchers.IO)

    override suspend fun deleteSearchHistory() =
        withContext(Dispatchers.IO) {
            localDataSource.deleteSearchHistory()
        }

    override suspend fun deleteSearchHistory(query: String) =
        withContext(Dispatchers.IO) {
            localDataSource.deleteSearchHistory(query)
        }

    override suspend fun searchOverview(
        query: String,
        exact: Boolean,
    ): SearchOutcome<SearchOverview> =
        withContext(Dispatchers.IO) {
            gate
                .search(SearchPriority.USER) { youTube.searchOverview(query, exact) }
                .read("overview") { parseSearchOverview(it) }
        }

    override suspend fun searchPage(
        kind: SearchKind,
        query: String,
        continuation: String?,
        priority: SearchPriority,
    ): SearchOutcome<SearchPageResult> =
        withContext(Dispatchers.IO) {
            gate
                .search(priority) {
                    if (continuation == null) youTube.search(query, kind.filter()) else youTube.searchContinuation(continuation)
                }.read(kind.name) { SearchPageResult(it.itemsOf(kind), it.continuation) }
        }

    private inline fun <T, R> SearchOutcome<T>.read(
        what: String,
        parse: (T) -> R,
    ): SearchOutcome<R> =
        when (this) {
            is SearchOutcome.Found ->
                runCatching { SearchOutcome.Found(parse(value)) }
                    .getOrElse {
                        Logger.w(TAG, "Could not read a $what search: ${it.message}")
                        SearchOutcome.Failed(it.message.orEmpty())
                    }

            is SearchOutcome.Blocked -> this
            is SearchOutcome.Failed -> this.also { Logger.w(TAG, "A $what search failed: $message") }
        }

    private fun SearchKind.filter(): YouTube.SearchFilter =
        when (this) {
            SearchKind.SONG -> YouTube.SearchFilter.FILTER_SONG
            SearchKind.VIDEO -> YouTube.SearchFilter.FILTER_VIDEO
            SearchKind.ALBUM -> YouTube.SearchFilter.FILTER_ALBUM
            SearchKind.ARTIST -> YouTube.SearchFilter.FILTER_ARTIST
            SearchKind.PLAYLIST -> YouTube.SearchFilter.FILTER_COMMUNITY_PLAYLIST
            SearchKind.FEATURED_PLAYLIST -> YouTube.SearchFilter.FILTER_FEATURED_PLAYLIST
            SearchKind.PODCAST -> YouTube.SearchFilter.FILTER_PODCAST
        }

    private fun SearchResult.itemsOf(kind: SearchKind): List<SearchResultType> =
        when (kind) {
            SearchKind.SONG -> parseSearchSong(this)
            SearchKind.VIDEO -> parseSearchVideo(this)
            SearchKind.ALBUM -> parseSearchAlbum(this)
            SearchKind.ARTIST -> parseSearchArtist(this)
            SearchKind.PLAYLIST, SearchKind.FEATURED_PLAYLIST -> parseSearchPlaylist(this)
            SearchKind.PODCAST -> parsePodcast(listPodcast)
        }

    /** The first page of a filtered search, in the shape the older callers read. */
    private inline fun <reified T : SearchResultType> firstPage(
        kind: SearchKind,
        query: String,
    ): Flow<Resource<ArrayList<T>>> =
        flow<Resource<ArrayList<T>>> {
            when (val outcome = searchPage(kind, query)) {
                is SearchOutcome.Found -> emit(Resource.Success(ArrayList(outcome.value.items.filterIsInstance<T>())))
                is SearchOutcome.Blocked -> emit(Resource.Error("YouTube is refusing searches from this connection"))
                is SearchOutcome.Failed -> emit(Resource.Error(outcome.message))
            }
        }.flowOn(Dispatchers.IO)

    override fun getSearchDataSong(query: String): Flow<Resource<ArrayList<SongsResult>>> = firstPage(SearchKind.SONG, query)

    override fun getSearchDataVideo(query: String): Flow<Resource<ArrayList<VideosResult>>> = firstPage(SearchKind.VIDEO, query)

    override fun getSearchDataPodcast(query: String): Flow<Resource<ArrayList<PlaylistsResult>>> = firstPage(SearchKind.PODCAST, query)

    override fun getSearchDataFeaturedPlaylist(query: String): Flow<Resource<ArrayList<PlaylistsResult>>> =
        firstPage(SearchKind.FEATURED_PLAYLIST, query)

    override fun getSearchDataArtist(query: String): Flow<Resource<ArrayList<ArtistsResult>>> = firstPage(SearchKind.ARTIST, query)

    override fun getSearchDataAlbum(query: String): Flow<Resource<ArrayList<AlbumsResult>>> = firstPage(SearchKind.ALBUM, query)

    override fun getSearchDataPlaylist(query: String): Flow<Resource<ArrayList<PlaylistsResult>>> = firstPage(SearchKind.PLAYLIST, query)

    override fun getSuggestQuery(query: String): Flow<Resource<SearchSuggestions>> =
        flow {
            youTube
                .getYTMusicSearchSuggestions(query)
                .onSuccess {
                    emit(Resource.Success(it.toDomainSearchSuggestions()))
                }.onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    Logger.d("Suggest", "Error: ${e.message}")
                    emit(Resource.Error<SearchSuggestions>(e.message.toString()))
                }
        }.flowOn(Dispatchers.IO)

    private companion object {
        const val TAG = "Search"
    }
}
