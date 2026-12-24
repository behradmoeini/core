package com.maxrave.data.parser.search

import com.maxrave.domain.utils.videoCredit
import com.maxrave.domain.data.model.searchResult.SearchOverview
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.data.model.searchResult.songs.Thumbnail
import com.maxrave.domain.data.model.searchResult.videos.VideosResult
import com.maxrave.domain.data.type.SearchResultType
import com.maxrave.domain.utils.LIVE_RESULT_TYPE
import com.maxrave.kotlinytmusicscraper.models.AlbumItem
import com.maxrave.kotlinytmusicscraper.models.ArtistItem
import com.maxrave.kotlinytmusicscraper.models.PlaylistItem
import com.maxrave.kotlinytmusicscraper.models.SongItem
import com.maxrave.kotlinytmusicscraper.models.VideoItem
import com.maxrave.kotlinytmusicscraper.models.YTItem
import com.maxrave.kotlinytmusicscraper.pages.SearchOverviewPage
import com.maxrave.kotlinytmusicscraper.pages.SearchResult

internal fun parseSearchOverview(page: SearchOverviewPage): SearchOverview =
    SearchOverview(
        top = page.top?.toResult(),
        topMore = page.topMore.mapNotNull { it.toResult() },
        items = page.items.mapNotNull { it.toResult() },
        showingResultsFor = page.showingResultsFor,
        didYouMean = page.didYouMean,
    )

private fun YTItem.toResult(): SearchResultType? {
    val one = SearchResult(items = listOf(this), listPodcast = emptyList())
    return when (this) {
        is SongItem -> parseSearchSong(one).firstOrNull()
        is AlbumItem -> parseSearchAlbum(one).firstOrNull()?.let { if (year == null) it.copy(year = "") else it }
        is ArtistItem -> parseSearchArtist(one).firstOrNull()
        is PlaylistItem -> parseSearchPlaylist(one).firstOrNull()
        is VideoItem -> toVideo()
    }
}

private fun VideoItem.toVideo(): VideosResult {
    val credit = videoCredit(title, artists.map { Artist(id = it.id, name = it.name) })
    return VideosResult(
        artists = credit.artists,
        category = "Video",
        duration = duration?.let { "${(it / 60).toString().padStart(2, '0')}:${(it % 60).toString().padStart(2, '0')}" }.orEmpty(),
        durationSeconds = duration ?: 0,
        resultType = if (isLive) LIVE_RESULT_TYPE else "Video",
        thumbnails = listOf(Thumbnail(306, Regex("([wh])120").replace(thumbnail, "$1544"), 544)),
        title = credit.title,
        videoId = id,
        videoType = musicVideoType,
        views = view,
        year = "",
    )
}
