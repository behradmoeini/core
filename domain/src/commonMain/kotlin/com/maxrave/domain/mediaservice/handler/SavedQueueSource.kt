package com.maxrave.domain.mediaservice.handler

/**
 * Where a saved queue came from, kept beside its songs so that a queue restored on the next launch is
 * still that playlist, album or radio: it loads its remaining songs, and an album still plays as one.
 */
data class SavedQueueSource(
    val playlistId: String,
    val playlistType: PlaylistType?,
    val continuation: String?,
) {
    fun encode(): String = listOf(playlistType?.name.orEmpty(), playlistId, continuation.orEmpty()).joinToString("\n")

    companion object {
        fun of(data: QueueData.Data): SavedQueueSource =
            SavedQueueSource(data.playlistId.orEmpty(), data.playlistType, data.continuation)

        /** Null when nothing usable was saved, as in a queue with no playlist behind it. */
        fun decode(value: String): SavedQueueSource? {
            val parts = value.split("\n", limit = 3)
            if (parts.size != 3 || parts[1].isEmpty()) return null
            return SavedQueueSource(
                playlistId = parts[1],
                playlistType = PlaylistType.entries.firstOrNull { it.name == parts[0] },
                continuation = parts[2].ifEmpty { null },
            )
        }
    }
}
