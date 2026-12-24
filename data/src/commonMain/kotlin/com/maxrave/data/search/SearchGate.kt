package com.maxrave.data.search

import com.maxrave.domain.data.model.searchResult.SearchOutcome
import com.maxrave.domain.data.model.searchResult.SearchPriority
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The one door every YouTube Music search goes through.
 *
 * YouTube answers a burst of searches with 403 and keeps refusing that connection for a while: one
 * fresh start used to send about 120 in 16 seconds, and then the search page itself found nothing.
 *
 * - [SearchPriority.BACKGROUND] searches (matching songs a catalogue named) leave one at a time, at least
 *   [spacingMs] apart. After a refusal they are not sent at all until the pause is over: the first is
 *   [FIRST_PAUSE_MS] and each further one doubles, up to [MAX_PAUSE_MS].
 * - [SearchPriority.USER] searches never wait, and are tried even during a pause. One that gets through
 *   ends the pause.
 */
internal class SearchGate(
    private val now: () -> Long,
    private val spacingMs: Long = SPACING_MS,
    private val isRefusal: (Throwable) -> Boolean,
) {
    private val turn = Mutex()
    private val state = Mutex()
    private var lastSentAt = Long.MIN_VALUE / 2
    private var pausedAt = Long.MIN_VALUE
    private var pausedUntil = 0L
    private var nextPauseMs = FIRST_PAUSE_MS

    suspend fun <T> search(
        priority: SearchPriority,
        block: suspend () -> Result<T>,
    ): SearchOutcome<T> {
        if (priority == SearchPriority.BACKGROUND) {
            if (isPaused()) return SearchOutcome.Blocked
            turn.withLock {
                // Asked again once it is this one's turn: the search before it may have been refused.
                if (isPaused()) return SearchOutcome.Blocked
                val wait = state.withLock { lastSentAt + spacingMs - now() }
                if (wait > 0) delay(wait)
                state.withLock { lastSentAt = now() }
            }
        } else {
            state.withLock { lastSentAt = now() }
        }
        val sentAt = now()
        val result = block()
        val error = result.exceptionOrNull()
        return when {
            error == null -> {
                state.withLock {
                    pausedUntil = 0L
                    nextPauseMs = FIRST_PAUSE_MS
                }
                @Suppress("UNCHECKED_CAST")
                SearchOutcome.Found(result.getOrNull() as T)
            }
            error is CancellationException -> throw error
            isRefusal(error) -> {
                refused(sentAt)
                SearchOutcome.Blocked
            }
            else -> SearchOutcome.Failed(error.message ?: error::class.simpleName.orEmpty())
        }
    }

    private suspend fun isPaused(): Boolean = state.withLock { now() < pausedUntil }

    private suspend fun refused(sentAt: Long) =
        state.withLock {
            // Several searches in flight are refused together: that is one refusal, not several.
            if (sentAt <= pausedAt) return@withLock
            val duringPause = now() < pausedUntil
            pausedAt = now()
            // A search someone typed during the pause and saw refused restarts it, but does not lengthen it.
            pausedUntil = maxOf(pausedUntil, pausedAt + if (duringPause) FIRST_PAUSE_MS else nextPauseMs)
            if (!duringPause) nextPauseMs = (nextPauseMs * 2).coerceAtMost(MAX_PAUSE_MS)
            Logger.w("SearchGate", "YouTube is refusing searches; the app's own are paused for ${(pausedUntil - pausedAt) / 60_000} min")
        }

    companion object {
        const val SPACING_MS = 400L
        const val FIRST_PAUSE_MS = 5 * 60_000L
        const val MAX_PAUSE_MS = 60 * 60_000L
    }
}
