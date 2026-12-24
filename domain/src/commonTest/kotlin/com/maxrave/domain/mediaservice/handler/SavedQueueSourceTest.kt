package com.maxrave.domain.mediaservice.handler

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SavedQueueSourceTest {
    @Test
    fun keepsPlaylistTypeAndContinuation() {
        val source = SavedQueueSource("PLabc", PlaylistType.ALBUM, "token=/+\nsecond line")
        assertEquals(source, SavedQueueSource.decode(source.encode()))
        val finished = SavedQueueSource("RDAMVMabc", PlaylistType.RADIO, null)
        assertEquals(finished, SavedQueueSource.decode(finished.encode()))
    }

    @Test
    fun ignoresWhatItCannotUse() {
        assertNull(SavedQueueSource.decode(""))
        assertNull(SavedQueueSource.decode("PLAYLIST"))
        assertNull(SavedQueueSource.decode(SavedQueueSource.of(QueueData.Data()).encode()))
        assertNull(SavedQueueSource.decode("NOT_A_TYPE\nPLabc\n")?.playlistType)
    }
}
