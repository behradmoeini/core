package com.maxrave.data.parser.search

import com.maxrave.domain.utils.videoCredit
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.data.model.searchResult.songs.Thumbnail
import com.maxrave.domain.data.model.searchResult.videos.VideosResult
import com.maxrave.domain.utils.LIVE_RESULT_TYPE
import com.maxrave.kotlinytmusicscraper.models.SongItem
import com.maxrave.kotlinytmusicscraper.pages.SearchResult

internal fun parseSearchVideo(result: SearchResult): ArrayList<VideosResult> {
    val songsResult: ArrayList<VideosResult> = arrayListOf()
    result.items.forEach {
        val song = it as SongItem
        val credit = videoCredit(song.title, song.artists.map { artist -> Artist(id = artist.id, name = artist.name) })
        songsResult.add(
            VideosResult(
                artists = credit.artists,
                category = "Video",
                duration = if (song.duration != null) "%02d:%02d".format(song.duration!! / 60, song.duration!! % 60) else "",
                durationSeconds = song.duration ?: 0,
                resultType = if (song.isLive) LIVE_RESULT_TYPE else "Video",
                thumbnails = listOf(Thumbnail(306, Regex("([wh])120").replace(song.thumbnail, "$1544"), 544)),
                title = credit.title,
                videoId = song.id,
                videoType = song.musicVideoType,
                views = null,
                year = "",
            ),
        )
    }
    return songsResult
}