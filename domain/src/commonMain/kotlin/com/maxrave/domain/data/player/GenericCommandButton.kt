package com.maxrave.domain.data.player

import com.maxrave.domain.mediaservice.handler.RepeatState

sealed class GenericCommandButton {
    data class Like(
        val isLiked: Boolean,
    ) : GenericCommandButton()

    data class Shuffle(
        val isShuffled: Boolean,
    ) : GenericCommandButton()

    data class Repeat(
        val repeatState: RepeatState,
    ) : GenericCommandButton()

    data object Radio : GenericCommandButton()

    /** 15 seconds back and 30 forward, shown for spoken word in place of the music buttons. */
    data object SkipBack : GenericCommandButton()

    data object SkipForward : GenericCommandButton()
}