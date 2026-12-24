package com.maxrave.domain.repository

import com.maxrave.domain.data.entities.AlbumEntity
import com.maxrave.domain.data.entities.ArtistEntity
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.entities.PlaylistEntity
import com.maxrave.domain.data.entities.PodcastsEntity
import kotlinx.coroutines.flow.Flow

/**
 * What the listener keeps, for Your library. Every flow is live and never ends: it emits again when
 * something is saved, removed, renamed or downloaded.
 */
interface LibraryRepository {
    /** The playlists made or imported on this device. */
    fun localPlaylists(): Flow<List<LocalPlaylistEntity>>

    /** YouTube playlists that were saved or downloaded. */
    fun savedPlaylists(): Flow<List<PlaylistEntity>>

    /** Albums that were saved or downloaded. */
    fun savedAlbums(): Flow<List<AlbumEntity>>

    fun followedArtists(): Flow<List<ArtistEntity>>

    /** YouTube podcasts that were saved. */
    fun savedPodcasts(): Flow<List<PodcastsEntity>>
}
