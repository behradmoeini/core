package com.maxrave.kotlinytmusicscraper.pages

import com.maxrave.kotlinytmusicscraper.models.AlbumItem
import com.maxrave.kotlinytmusicscraper.models.Artist
import com.maxrave.kotlinytmusicscraper.models.ArtistItem
import com.maxrave.kotlinytmusicscraper.models.MusicCardShelfRenderer
import com.maxrave.kotlinytmusicscraper.models.MusicResponsiveListItemRenderer
import com.maxrave.kotlinytmusicscraper.models.PlaylistItem
import com.maxrave.kotlinytmusicscraper.models.Run
import com.maxrave.kotlinytmusicscraper.models.SongItem
import com.maxrave.kotlinytmusicscraper.models.VideoItem
import com.maxrave.kotlinytmusicscraper.models.YTItem
import com.maxrave.kotlinytmusicscraper.models.oddElements
import com.maxrave.kotlinytmusicscraper.models.response.SearchResponse
import com.maxrave.kotlinytmusicscraper.models.splitBySeparator
import com.maxrave.kotlinytmusicscraper.utils.parseTime

/**
 * The unfiltered search page: YouTube Music's top result, then songs, videos, artists, albums and
 * playlists in its own order.
 *
 * Rows are told apart by what they link to, never by their label: "Song" reads "ترانه" when the
 * account's language is Persian. Profiles and podcast rows are left out.
 */
data class SearchOverviewPage(
    val top: YTItem?,
    val topMore: List<YTItem>,
    val items: List<YTItem>,
    val showingResultsFor: String?,
    val didYouMean: String?,
) {
    companion object {
        private const val SONG = "MUSIC_VIDEO_TYPE_ATV"
        private const val EPISODE = "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"
        private const val EXPLICIT = "MUSIC_EXPLICIT_BADGE"

        fun from(response: SearchResponse): SearchOverviewPage {
            val sections =
                response.contents
                    ?.tabbedSearchResultsRenderer
                    ?.tabs
                    ?.firstOrNull()
                    ?.tabRenderer
                    ?.content
                    ?.sectionListRenderer
                    ?.contents
                    .orEmpty()
            val card = sections.firstNotNullOfOrNull { it.musicCardShelfRenderer }
            val top = card?.let(::cardItem)
            val inSections = sections.flatMap { it.itemSectionRenderer?.contents.orEmpty() }
            // Shelves are how the page was drawn before, and still is for some accounts.
            val inShelves = sections.flatMap { it.musicShelfRenderer?.contents.orEmpty() }.mapNotNull { it.musicResponsiveListItemRenderer }
            return SearchOverviewPage(
                top = top,
                topMore =
                    card
                        ?.contents
                        .orEmpty()
                        .mapNotNull { row -> row.musicResponsiveListItemRenderer?.let { item(it, cardArtist = top as? ArtistItem, inCard = true) } },
                items = (inSections.mapNotNull { it.musicResponsiveListItemRenderer } + inShelves).mapNotNull { item(it) },
                showingResultsFor = inSections.firstNotNullOfOrNull { it.showingResultsForRenderer?.query },
                didYouMean = inSections.firstNotNullOfOrNull { it.didYouMeanRenderer?.query },
            )
        }

        private fun cardItem(card: MusicCardShelfRenderer): YTItem? {
            val title = card.title.runs?.joinToString("") { it.text }?.takeIf { it.isNotBlank() } ?: return null
            val thumbnail = card.thumbnail.musicThumbnailRenderer?.getThumbnailUrl() ?: return null
            val segments = card.subtitle.runs.orEmpty().splitBySeparator()
            val explicit = card.subtitleBadges?.any { it.musicInlineBadgeRenderer?.icon?.iconType == EXPLICIT } == true
            val watch = card.onTap.watchEndpoint
            val browse = card.onTap.browseEndpoint
            return when {
                watch != null -> {
                    playable(
                        id = watch.videoId ?: return null,
                        title = title,
                        segments = segments,
                        labelled = true,
                        fallbackArtist = null,
                        videoType = watch.watchEndpointMusicSupportedConfigs?.watchEndpointMusicConfig?.musicVideoType,
                        thumbnail = thumbnail,
                        explicit = explicit,
                    )
                }

                browse?.isArtistEndpoint == true -> {
                    ArtistItem(
                        id = browse.browseId,
                        title = title,
                        thumbnail = thumbnail,
                        shuffleEndpoint = card.playlistOf("MUSIC_SHUFFLE"),
                        radioEndpoint = card.playlistOf("MIX"),
                        subscribers = segments.getOrNull(1)?.joinToString("") { it.text },
                    )
                }

                browse?.isAlbumEndpoint == true -> {
                    AlbumItem(
                        browseId = browse.browseId,
                        playlistId =
                            card.buttons
                                ?.firstNotNullOfOrNull { it.buttonRenderer?.command?.watchPlaylistEndpoint?.playlistId }
                                .orEmpty(),
                        title = title,
                        artists = artists(segments, labelled = true),
                        year = segments.lastOrNull()?.singleOrNull()?.text?.toIntOrNull(),
                        thumbnail = thumbnail,
                        explicit = explicit,
                    )
                }

                browse?.browseId?.startsWith("VL") == true -> {
                    val play = card.buttons?.firstNotNullOfOrNull { it.buttonRenderer?.command?.watchPlaylistEndpoint } ?: return null
                    PlaylistItem(
                        id = browse.browseId.removePrefix("VL"),
                        title = title,
                        author = artists(segments, labelled = true).firstOrNull(),
                        songCountText = segments.lastOrNull()?.joinToString("") { it.text },
                        thumbnail = thumbnail,
                        playEndpoint = play,
                        shuffleEndpoint = play,
                    )
                }

                else -> null
            }
        }

        private fun MusicCardShelfRenderer.playlistOf(icon: String) =
            buttons?.firstOrNull { it.buttonRenderer?.icon?.iconType == icon }?.buttonRenderer?.command?.watchPlaylistEndpoint

        private fun item(
            row: MusicResponsiveListItemRenderer,
            cardArtist: ArtistItem? = null,
            inCard: Boolean = false,
        ): YTItem? {
            if (row.isArtist || row.isAlbum) return browseRow(row)
            if (row.isPlaylist) return browseRow(row)
            // A profile, a show, or anything else that opens a page this list has no use for.
            if (row.navigationEndpoint?.browseEndpoint != null) return null
            if (row.musicVideoType == EPISODE) return null
            val title = row.text(0)?.joinToString("") { it.text }?.takeIf { it.isNotBlank() } ?: return null
            return playable(
                id = row.videoId ?: return null,
                title = title,
                segments = row.text(1).orEmpty().splitBySeparator(),
                labelled = !inCard,
                fallbackArtist = cardArtist?.let { Artist(it.title, it.id) },
                videoType = row.musicVideoType,
                thumbnail = row.thumbnail?.musicThumbnailRenderer?.getThumbnailUrl() ?: return null,
                explicit = row.badges?.any { it.musicInlineBadgeRenderer?.icon?.iconType == EXPLICIT } == true,
                views = row.text(2)?.joinToString("") { it.text },
                isLive = row.isLive,
            )
        }

        private fun browseRow(row: MusicResponsiveListItemRenderer): YTItem? {
            val id = row.navigationEndpoint?.browseEndpoint?.browseId ?: return null
            val title = row.text(0)?.joinToString("") { it.text }?.takeIf { it.isNotBlank() } ?: return null
            val thumbnail = row.thumbnail?.musicThumbnailRenderer?.getThumbnailUrl() ?: return null
            val segments = row.text(1).orEmpty().splitBySeparator()
            val menu = row.menu?.menuRenderer?.items.orEmpty()

            fun menuPlaylist(icon: String) =
                menu
                    .firstOrNull { it.menuNavigationItemRenderer?.icon?.iconType == icon }
                    ?.menuNavigationItemRenderer
                    ?.navigationEndpoint
                    ?.watchPlaylistEndpoint
            return when {
                row.isArtist ->
                    ArtistItem(
                        id = id,
                        title = title,
                        thumbnail = thumbnail,
                        shuffleEndpoint = menuPlaylist("MUSIC_SHUFFLE"),
                        radioEndpoint = menuPlaylist("MIX"),
                        subscribers = segments.getOrNull(1)?.joinToString("") { it.text },
                    )

                row.isAlbum ->
                    AlbumItem(
                        browseId = id,
                        playlistId = row.playlistId.orEmpty(),
                        title = title,
                        artists = artists(segments, labelled = true),
                        year = segments.lastOrNull()?.singleOrNull()?.text?.toIntOrNull(),
                        thumbnail = thumbnail,
                        explicit = row.badges?.any { it.musicInlineBadgeRenderer?.icon?.iconType == EXPLICIT } == true,
                    )

                else -> {
                    val play =
                        row.overlay
                            ?.musicItemThumbnailOverlayRenderer
                            ?.content
                            ?.musicPlayButtonRenderer
                            ?.playNavigationEndpoint
                            ?.watchPlaylistEndpoint
                    PlaylistItem(
                        id = id.removePrefix("VL"),
                        title = title,
                        author = artists(segments, labelled = true).firstOrNull(),
                        songCountText = segments.getOrNull(2)?.joinToString("") { it.text },
                        thumbnail = thumbnail,
                        playEndpoint = play,
                        shuffleEndpoint = menuPlaylist("MUSIC_SHUFFLE") ?: play ?: return null,
                        radioEndpoint = menuPlaylist("MIX"),
                    )
                }
            }
        }

        private fun playable(
            id: String,
            title: String,
            segments: List<List<Run>>,
            labelled: Boolean,
            fallbackArtist: Artist?,
            videoType: String?,
            thumbnail: String,
            explicit: Boolean,
            views: String? = null,
            isLive: Boolean = false,
        ): YTItem? {
            if (videoType == EPISODE) return null
            // A song listed under its artist's card names no artist: "Song • 3:13".
            val linked = segments.any { it.isArtistLink() }
            val credited = if (!linked && fallbackArtist != null) listOf(fallbackArtist) else artists(segments, labelled)
            val duration = segments.firstNotNullOfOrNull { segment -> segment.singleOrNull()?.text?.takeIf { ":" in it }?.parseTime() }
            return if (videoType == SONG) {
                SongItem(
                    id = id,
                    title = title,
                    artists = credited,
                    duration = duration,
                    thumbnail = thumbnail,
                    explicit = explicit,
                    musicVideoType = videoType,
                    isLive = isLive,
                )
            } else {
                VideoItem(
                    id = id,
                    title = title,
                    artists = credited,
                    duration = duration,
                    thumbnail = thumbnail,
                    explicit = explicit,
                    view = views ?: segments.firstOrNull { it.singleOrNull()?.isViews() == true }?.single()?.text,
                    musicVideoType = videoType,
                    isLive = isLive,
                )
            }
        }

        private fun List<Run>.isArtistLink() = any { it.navigationEndpoint?.browseEndpoint?.browseId?.startsWith("UC") == true }

        private fun Run.isViews() = navigationEndpoint == null && text.any { it.isDigit() } && ":" !in text

        /** The people a row credits: the part that links to a channel, else the part after the label. */
        private fun artists(
            segments: List<List<Run>>,
            labelled: Boolean,
        ): List<Artist> {
            val credit = segments.firstOrNull { it.isArtistLink() } ?: segments.getOrNull(if (labelled) 1 else 0) ?: return emptyList()
            return credit
                .oddElements()
                .filter { ":" !in it.text && it.text.isNotBlank() }
                .map { Artist(name = it.text, id = it.navigationEndpoint?.browseEndpoint?.browseId) }
        }

        private fun MusicResponsiveListItemRenderer.text(column: Int): List<Run>? =
            flexColumns
                .getOrNull(column)
                ?.musicResponsiveListItemFlexColumnRenderer
                ?.text
                ?.runs
    }
}
