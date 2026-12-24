package com.maxrave.domain.utils

import com.maxrave.domain.data.model.searchResult.songs.Artist
import kotlin.test.Test
import kotlin.test.assertEquals

/** Titles as they stand in the daily playlists and in search. */
class VideoCreditTest {
    private fun credit(
        title: String,
        channel: String,
    ): Pair<String, String> = videoCredit(title, listOf(Artist(id = "UC1", name = channel))).let { it.title to it.artists.joinToString { a -> a.name } }

    @Test
    fun dropsUploadWordsAndTheArtistsOwnName() {
        assertEquals("Mahi" to "Roody", credit("Roody - Mahi (Official Music Video)", "Roody"))
        assertEquals("100%" to "Tohi", credit("Tohi - 100%", "Tohi"))
        assertEquals("Vaghti Ke Raft" to "Alireza Dtr", credit("Alireza Dtr - Vaghti Ke Raft ( Audio )", "Alireza Dtr"))
        assertEquals("Blank Space" to "Taylor Swift", credit("Taylor Swift - Blank Space", "TaylorSwiftVEVO"))
        assertEquals("Shape of You" to "Ed Sheeran", credit("Ed Sheeran - Shape of You [Official Video]", "Ed Sheeran"))
    }

    @Test
    fun takesTheArtistFromTheTitleWhenALabelUploaded() {
        assertEquals(
            "Do Rahi" to "Amirabbas Golab",
            credit("Amirabbas Golab - Do Rahi - Official Video ( امیرعباس گلاب - دو راهی - ویدیو )", "Persian Media Group"),
        )
        assertEquals(
            "Doneh Doneh 2" to "Mohsen Ebrahimzadeh",
            credit("Mohsen Ebrahimzadeh - Doneh Doneh 2 I Official Video ( محسن ابراهیم زاده - دونه دونه ۲ )", "Mehdi Kord Music Company"),
        )
    }

    @Test
    fun keepsWhatNamesTheRecording() {
        assertEquals("Bi Vaghfe (Ashcome Remix)" to "Milad Derakhshani", credit("Bi Vaghfe (Ashcome Remix)", "Milad Derakhshani"))
        assertEquals("Fix You - Live at Wembley" to "Coldplay", credit("Fix You - Live at Wembley", "Coldplay"))
        assertEquals("Hello (Live Video)" to "Adele", credit("Hello (Live Video)", "Adele"))
        assertEquals("Trisagion, Pt.I" to "The RIG", credit("Trisagion, Pt.I", "The RIG"))
        assertEquals("Kaj Kola Khan" to "Googoosh", credit("Kaj Kola Khan", "Googoosh - Topic"))
    }

    @Test
    fun aTitleOfNothingButUploadWordsStays() {
        assertEquals("(Official Video)" to "Someone", credit("(Official Video)", "Someone"))
        assertEquals("Video Games" to "Lana Del Rey", credit("Video Games", "Lana Del Rey"))
        assertEquals("Lyrics" to "Quavo", credit("Lyrics", "Quavo"))
    }

    @Test
    fun cleaningTwiceChangesNothing() {
        val once = videoCredit("Roody - Mahi (Official Music Video) | New 2024", listOf(Artist(id = null, name = "RoodyVEVO")))
        assertEquals(once, videoCredit(once.title, once.artists))
    }
}
