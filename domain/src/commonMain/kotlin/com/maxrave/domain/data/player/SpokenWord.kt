package com.maxrave.domain.data.player

import com.maxrave.domain.manager.DataStoreManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Fork: how far each podcast episode and audiobook chapter ([DirectAudio]) has been heard.
 *
 * Written by the player's own handler, so it holds whichever screen is open, or none, and read by
 * the players themselves, so an episode starts at its place instead of jumping there after a moment
 * of its opening.
 */
@OptIn(ExperimentalTime::class)
object SpokenWord {
    const val SKIP_BACK_MS = 15_000L
    const val SKIP_FORWARD_MS = 30_000L

    /** How often the place is written to disk while playing. */
    const val SAVE_INTERVAL_MS = 15_000L

    data class Progress(
        val positionMs: Long,
        val durationMs: Long,
        val updatedAt: Long,
        val finished: Boolean,
    ) {
        /** 0..1, or 0 while the length is unknown. */
        val fraction: Float
            get() =
                when {
                    finished -> 1f
                    durationMs <= 0L -> 0f
                    else -> (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
                }
    }

    private const val STORE_KEY = "spoken_progress"

    /** Where the app kept positions before: one `id<TAB>ms` line each, by URL. */
    private const val LEGACY_KEY = "open_podcast_positions"
    private const val MAX_ENTRIES = 1_000

    /** Less than this heard is a tap, not listening: the episode starts over. */
    private const val MIN_RESUME_MS = 5_000L

    private val _progress = MutableStateFlow<Map<String, Progress>>(emptyMap())

    /** By [DirectAudio.progressKeyOf]. Moves every few seconds while something plays. */
    val progress: StateFlow<Map<String, Progress>> = _progress.asStateFlow()

    private val _isCurrent = MutableStateFlow(false)

    /** Whether what is loaded now is spoken word, which has a speed and pitch of its own. */
    val isCurrent: StateFlow<Boolean> = _isCurrent.asStateFlow()

    private val storeLock = Mutex()
    private var loaded = false

    fun setCurrent(mediaId: String?) {
        _isCurrent.value = DirectAudio.isDirect(mediaId)
    }

    /** Reads what was stored, once per process. Anything noted before that is newer and stays. */
    suspend fun load(dataStoreManager: DataStoreManager) {
        storeLock.withLock {
            if (loaded) return
            val stored =
                decode(dataStoreManager.getString(STORE_KEY).first())
                    ?: decodeLegacy(dataStoreManager.getString(LEGACY_KEY).first())
            _progress.update { stored + it }
            loaded = true
        }
    }

    /** Never writes before [load]: that would replace the stored progress with an almost empty one. */
    suspend fun save(dataStoreManager: DataStoreManager) {
        load(dataStoreManager)
        storeLock.withLock { dataStoreManager.putString(STORE_KEY, encode(_progress.value)) }
    }

    fun of(mediaId: String): Progress? {
        if (!DirectAudio.isDirect(mediaId)) return null
        return find(_progress.value, mediaId)
    }

    /** The same lookup in a snapshot of [progress], for a screen that collected it. */
    fun find(
        progress: Map<String, Progress>,
        mediaId: String,
    ): Progress? = progress[DirectAudio.progressKeyOf(mediaId)] ?: progress[DirectAudio.withoutKey(mediaId)]

    /** Where [mediaId] should start: its place, or 0 when it is unheard, finished, or not spoken word. */
    fun startPositionOf(mediaId: String): Long {
        val known = of(mediaId) ?: return 0L
        return if (known.finished || known.positionMs < MIN_RESUME_MS) 0L else known.positionMs
    }

    /** The player is at [positionMs] of [mediaId]. An unknown length (0 or less) keeps the last known one. */
    fun note(
        mediaId: String,
        positionMs: Long,
        durationMs: Long,
    ) {
        if (!DirectAudio.isDirect(mediaId) || positionMs < 0L) return
        val length = durationMs.takeIf { it > 0L } ?: of(mediaId)?.durationMs ?: 0L
        put(mediaId, Progress(positionMs, length, nowMs(), finished = isAtEnd(positionMs, length)))
    }

    /** Played to its end, or marked as played by the listener. */
    fun markFinished(mediaId: String) {
        if (!DirectAudio.isDirect(mediaId)) return
        val length = of(mediaId)?.durationMs ?: 0L
        put(mediaId, Progress(0L, length, nowMs(), finished = true))
    }

    /** Back to never heard. */
    fun forget(mediaId: String) {
        _progress.update { it - DirectAudio.progressKeyOf(mediaId) - DirectAudio.withoutKey(mediaId) }
    }

    private fun put(
        mediaId: String,
        value: Progress,
    ) {
        _progress.update { it - DirectAudio.withoutKey(mediaId) + (DirectAudio.progressKeyOf(mediaId) to value) }
    }

    /** The closing seconds are goodbyes and music; a very short file has a proportionally shorter end. */
    internal fun isAtEnd(
        positionMs: Long,
        durationMs: Long,
    ): Boolean {
        // A place past the end means the length is not this file's (still the one before it): no answer.
        if (durationMs <= 0L || positionMs > durationMs + 2_000L) return false
        return durationMs - positionMs <= (durationMs / 20).coerceIn(2_000L, 30_000L)
    }

    internal fun encode(progress: Map<String, Progress>): String =
        progress.entries
            .sortedByDescending { it.value.updatedAt }
            .take(MAX_ENTRIES)
            .joinToString("\n") { (key, it) ->
                "$key\t${it.positionMs}\t${it.durationMs}\t${it.updatedAt}\t${if (it.finished) 1 else 0}"
            }

    internal fun decode(stored: String?): Map<String, Progress>? =
        stored
            ?.lineSequence()
            ?.mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size < 5 || parts[0].isEmpty()) return@mapNotNull null
                val position = parts[1].toLongOrNull() ?: return@mapNotNull null
                parts[0] to Progress(position, parts[2].toLongOrNull() ?: 0L, parts[3].toLongOrNull() ?: 0L, parts[4] == "1")
            }?.toMap()

    internal fun decodeLegacy(stored: String?): Map<String, Progress> =
        stored
            .orEmpty()
            .lineSequence()
            .mapNotNull { line ->
                val key = line.substringBefore('\t', "").ifEmpty { return@mapNotNull null }
                val position = line.substringAfter('\t', "").trim().toLongOrNull() ?: return@mapNotNull null
                key to Progress(position, 0L, 0L, finished = false)
            }.toMap()

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()
}
