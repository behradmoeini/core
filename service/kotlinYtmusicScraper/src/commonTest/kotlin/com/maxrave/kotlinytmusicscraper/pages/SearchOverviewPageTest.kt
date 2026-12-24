package com.maxrave.kotlinytmusicscraper.pages

import com.maxrave.kotlinytmusicscraper.models.AlbumItem
import com.maxrave.kotlinytmusicscraper.models.ArtistItem
import com.maxrave.kotlinytmusicscraper.models.PlaylistItem
import com.maxrave.kotlinytmusicscraper.models.SongItem
import com.maxrave.kotlinytmusicscraper.models.VideoItem
import com.maxrave.kotlinytmusicscraper.models.response.SearchResponse
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class SearchOverviewPageTest {
    @OptIn(ExperimentalSerializationApi::class)
    private val json =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

    private fun page(text: String) = SearchOverviewPage.from(json.decodeFromString<SearchResponse>(text))

    @Test
    fun theCardIsTheTopResultWithItsOwnRows() {
        val page = page(SearchOverviewFixtures.SHAPE_OF_YOU)
        val top = assertIs<VideoItem>(page.top)
        assertEquals("Shape of You", top.title)
        assertEquals(listOf("Ed Sheeran"), top.artists.map { it.name })
        assertEquals(4 * 60 + 24, top.duration)
        assertEquals(3, page.topMore.size)
        assertEquals(listOf("Ed Sheeran", "Diljit Dosanjh"), assertIs<VideoItem>(page.topMore.first()).artists.map { it.name })
    }

    @Test
    fun eachRowBecomesWhatItLinksTo() {
        val items = page(SearchOverviewFixtures.SHAPE_OF_YOU).items
        assertEquals(
            listOf(SongItem::class, VideoItem::class, ArtistItem::class, AlbumItem::class, PlaylistItem::class),
            items.map { it::class },
        )
        assertEquals(listOf("Ed Sheeran"), (items[0] as SongItem).artists.map { it.name })
        assertEquals(2014, (items[3] as AlbumItem).year)
    }

    @Test
    fun profilesEpisodesAndPodcastsAreLeftOut() {
        val titles = page(SearchOverviewFixtures.SHAPE_OF_YOU).items.map { it.title }
        assertEquals(false, titles.any { it == "飛踢佑" || it == "Dan Reads: Song Lyrics" })
    }

    @Test
    fun aCorrectedSpellingIsReportedAndLabelsInAnotherLanguageDoNotMatter() {
        val page = page(SearchOverviewFixtures.MISSPELLED)
        assertEquals("shadmehr aghili", page.showingResultsFor)
        assertNull(page.didYouMean)
        assertEquals("Shadmehr Aghili", assertIs<ArtistItem>(page.top).title)
        // Rows under an artist's card name no artist: they are that artist's.
        val songs = page.topMore.map { assertIs<SongItem>(it) }
        assertEquals(listOf("Bi Ehsas", "Ghazi", "Bavar"), songs.map { it.title })
        assertEquals(setOf("Shadmehr Aghili"), songs.flatMap { it.artists }.map { it.name }.toSet())
        assertEquals(193, songs.first().duration)
    }
}
