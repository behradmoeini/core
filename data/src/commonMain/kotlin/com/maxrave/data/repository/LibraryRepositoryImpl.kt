package com.maxrave.data.repository

import com.maxrave.data.db.datasource.LocalDataSource
import com.maxrave.domain.data.entities.AlbumEntity
import com.maxrave.domain.data.entities.ArtistEntity
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.entities.PlaylistEntity
import com.maxrave.domain.data.entities.PodcastsEntity
import com.maxrave.domain.data.model.library.playlistPictures
import com.maxrave.domain.repository.LibraryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

internal class LibraryRepositoryImpl(
    private val localDataSource: LocalDataSource,
) : LibraryRepository {
    override fun localPlaylists(): Flow<List<LocalPlaylistEntity>> = localDataSource.observeLocalPlaylists().settled()

    override fun localPlaylistPictures(): Flow<Map<Long, List<String>>> =
        localDataSource
            .observeLocalPlaylistPictures()
            .distinctUntilChanged()
            .map { rows -> rows.groupBy({ it.playlistId }, { it.thumbnail }).mapValues { playlistPictures(it.value) } }
            .flowOn(Dispatchers.IO)

    override fun savedPlaylists(): Flow<List<PlaylistEntity>> = localDataSource.observeSavedPlaylists().settled()

    override fun savedAlbums(): Flow<List<AlbumEntity>> = localDataSource.observeSavedAlbums().settled()

    override fun followedArtists(): Flow<List<ArtistEntity>> = localDataSource.observeFollowedArtists().settled()

    override fun savedPodcasts(): Flow<List<PodcastsEntity>> = localDataSource.observeFavoritePodcasts().settled()

    /** Room asks again for any write to the table; only a list that really changed goes on. */
    private fun <T> Flow<List<T>>.settled(): Flow<List<T>> = distinctUntilChanged().flowOn(Dispatchers.IO)
}
