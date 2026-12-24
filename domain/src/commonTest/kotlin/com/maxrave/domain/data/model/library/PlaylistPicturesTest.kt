package com.maxrave.domain.data.model.library

import kotlin.test.Test
import kotlin.test.assertEquals

class PlaylistPicturesTest {
    @Test
    fun fourDifferentPicturesMakeASquare() = assertEquals(listOf("a", "b", "c", "d"), playlistPictures(listOf("a", "a", "b", "c", "", "d", "e")))

    @Test
    fun fewerThanFourShowTheFirst() = assertEquals(listOf("a"), playlistPictures(listOf("a", "b", "a", "c")))

    @Test
    fun noPicturesShowNone() = assertEquals(emptyList(), playlistPictures(listOf("", " ")))
}
