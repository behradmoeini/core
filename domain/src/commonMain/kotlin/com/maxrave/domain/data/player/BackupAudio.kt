package com.maxrave.domain.data.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** Finds a song somewhere else than YouTube and keeps it as a file on the device. */
interface BackupAudioSource {
    /** The song as a whole audio file on this device, or null when no other service has it. May take some seconds. */
    suspend fun fileFor(videoId: String): String?

    /** The file [fileFor] made earlier, if it is still there. Asks nobody. */
    fun fileReady(videoId: String): String?
}

/**
 * Fork: where a song comes from when YouTube does not hand it over (SoundCloud, for now).
 *
 * The lookup lives in the app module, which the player's modules cannot see, so the app registers
 * itself here at startup, as [com.maxrave.domain.recommendation.OwnRadio] does. With nothing
 * registered a song YouTube refuses fails as it always did.
 *
 * It also serves songs that are only on SoundCloud: their ids carry [PREFIX], YouTube is never asked
 * for them, and everything else in the app treats them as any other song.
 */
@OptIn(ExperimentalTime::class)
object BackupAudio {
    const val PREFIX = "soundcloud-"

    /** Turned down this often within [WINDOW_MS], a song is taken from elsewhere: once can be an address that ran out. */
    private const val REFUSALS = 2
    private const val WINDOW_MS = 10 * 60_000L

    @Volatile
    var source: BackupAudioSource? = null

    /** When YouTube's servers turned down each song's address. */
    private val refusals = MutableStateFlow<Map<String, List<Long>>>(emptyMap())

    /** Songs whose last start came from here. The rest of such a song has to come from the same file. */
    private val serving = MutableStateFlow<Set<String>>(emptySet())

    fun idFor(trackId: Long): String = "$PREFIX$trackId"

    /** A song that is only on SoundCloud. */
    fun isOwn(id: String?): Boolean = id != null && id.startsWith(PREFIX)

    fun trackIdOf(id: String?): Long? = id?.takeIf { isOwn(it) }?.removePrefix(PREFIX)?.toLongOrNull()

    fun turnedDown(
        videoId: String,
        at: Long = now(),
    ) {
        refusals.update { all ->
            val kept = all.mapValues { (_, times) -> times.filter { at - it < WINDOW_MS } }.filterValues { it.isNotEmpty() }
            kept + (videoId to (kept[videoId].orEmpty() + at))
        }
    }

    /** Whether YouTube need not be asked: it does not know the song, or has just turned it down more than once. */
    fun comesFirst(
        videoId: String,
        at: Long = now(),
    ): Boolean = isOwn(videoId) || refusals.value[videoId].orEmpty().count { at - it < WINDOW_MS } >= REFUSALS

    /** The file to play [videoId] from its beginning, or null. Remembers which of the two sources the song now plays from. */
    suspend fun start(videoId: String): String? {
        val file = source?.fileFor(videoId)
        serving.update { if (file != null) it + videoId else it - videoId }
        return file
    }

    /** The song starts from YouTube after all. */
    fun notUsed(videoId: String) {
        if (videoId in serving.value) serving.update { it - videoId }
    }

    /** The file a song that is already playing from here goes on with. */
    fun current(videoId: String): String? = if (videoId in serving.value) source?.fileReady(videoId) else null

    private fun now(): Long = Clock.System.now().toEpochMilliseconds()
}
