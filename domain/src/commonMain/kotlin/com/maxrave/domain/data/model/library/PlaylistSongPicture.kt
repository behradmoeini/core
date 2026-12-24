package com.maxrave.domain.data.model.library

/** The picture of one song near the top of a playlist kept on this device. */
data class PlaylistSongPicture(
    val playlistId: Long,
    val thumbnail: String,
)

/** What a playlist without a picture of its own shows: four of its songs' pictures, or one when it has fewer. */
fun playlistPictures(songs: List<String>): List<String> {
    val pictures = songs.filter { it.isNotBlank() }.distinct()
    return if (pictures.size >= 4) pictures.take(4) else pictures.take(1)
}
