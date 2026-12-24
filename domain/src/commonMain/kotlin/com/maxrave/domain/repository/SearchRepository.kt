package com.maxrave.domain.repository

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
import com.maxrave.domain.utils.Resource
import kotlinx.coroutines.flow.Flow

interface SearchRepository {
    fun getSearchHistory(): Flow<List<SearchHistory>>

    fun insertSearchHistory(searchHistory: SearchHistory): Flow<Long>

    suspend fun deleteSearchHistory()

    /** Forgets one search. */
    suspend fun deleteSearchHistory(query: String)

    /**
     * The unfiltered search, in one request. [exact] searches the words as typed when YouTube Music
     * would otherwise correct them.
     */
    suspend fun searchOverview(
        query: String,
        exact: Boolean = false,
    ): SearchOutcome<SearchOverview>

    /** One page of a filtered search: the first, or the one [continuation] stands for. */
    suspend fun searchPage(
        kind: SearchKind,
        query: String,
        continuation: String? = null,
        priority: SearchPriority = SearchPriority.USER,
    ): SearchOutcome<SearchPageResult>

    // The flows below answer with the first page only; [searchPage] reads on.
    fun getSearchDataSong(query: String): Flow<Resource<ArrayList<SongsResult>>>

    fun getSearchDataVideo(query: String): Flow<Resource<ArrayList<VideosResult>>>

    fun getSearchDataPodcast(query: String): Flow<Resource<ArrayList<PlaylistsResult>>>

    fun getSearchDataFeaturedPlaylist(query: String): Flow<Resource<ArrayList<PlaylistsResult>>>

    fun getSearchDataArtist(query: String): Flow<Resource<ArrayList<ArtistsResult>>>

    fun getSearchDataAlbum(query: String): Flow<Resource<ArrayList<AlbumsResult>>>

    fun getSearchDataPlaylist(query: String): Flow<Resource<ArrayList<PlaylistsResult>>>

    fun getSuggestQuery(query: String): Flow<Resource<SearchSuggestions>>
}