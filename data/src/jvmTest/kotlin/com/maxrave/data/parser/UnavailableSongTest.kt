package com.maxrave.data.parser

import com.maxrave.kotlinytmusicscraper.models.MusicResponsiveListItemRenderer
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Rows as YouTube Music sent them for a playlist where 33 of 59 songs were greyed out (2026-12-24). */
class UnavailableSongTest {
    @OptIn(ExperimentalSerializationApi::class)
    private val json =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

    private fun row(
        policy: String,
        titleLink: String,
    ) = json.decodeFromString<MusicResponsiveListItemRenderer>(
        """{$policy "flexColumns":[
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Tasnife Jane Jahan"$titleLink}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Mohammadreza Shajarian"}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Nava"}]}}}
        ],"playlistItemData":{"videoId":"abc"}}""",
    )

    private val grey = row(""""musicItemRendererDisplayPolicy":"MUSIC_ITEM_RENDERER_DISPLAY_POLICY_GREY_OUT",""", "")
    private val normal = row("", ""","navigationEndpoint":{"watchEndpoint":{"videoId":"abc"}}""")

    @Test
    fun aGreyedOutRowIsUnavailable() {
        assertTrue(grey.isUnavailable)
        assertFalse(normal.isUnavailable)
    }

    @Test
    fun theTitleIsNeverTakenForTheArtist() {
        listOf(grey, normal).forEach { row ->
            assertEquals(listOf("Mohammadreza Shajarian"), parseSongArtistsAt(row, findSongColumns(row).artistIndex).map { it.name })
        }
    }
}
