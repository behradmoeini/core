/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Copyright (C) 2023-present maxrave-dev and contributors
 *
 * Licensed under the GNU General Public License v3.0 with additional terms
 * under section 7 (see the LICENSE file). In short:
 * - Do not use this code in closed-source or non-GPL software. Any software
 *   that includes it and is distributed must be released, with its full
 *   source code, under the GPL v3.
 * - Keep this notice intact and show "Based on SimpMusic by maxrave-dev"
 *   in the app's About or Credits screen.
 * - Give modified versions a different name, application ID and icon, and do
 *   not use the SimpMusic name or logo.
 * - Do not use this code to train, fine-tune or evaluate AI models.
 *
 * Violations will be reported, including DMCA takedown notices to the
 * hosting service or app store.
 */

package com.simpmusic.media_jvm.download

import com.maxrave.common.MERGING_DATA_TYPE
import com.maxrave.domain.data.entities.DownloadState
import com.maxrave.domain.data.player.BackupAudio
import com.maxrave.domain.data.player.DirectAudio
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.mediaservice.handler.DownloadHandler
import com.maxrave.domain.notification.DesktopNotificationManager
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.repository.StreamRepository
import com.maxrave.domain.utils.isLive
import com.maxrave.domain.utils.toTrack
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import com.maxrave.domain.data.entities.PendingDownloadEntity
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "DownloadUtils"

// Not localised: this module sits below the UI layer and has no access to compose resources. If the
// notification text needs translating, the label has to be passed down from the caller instead.
private const val DOWNLOAD_STARTED_TITLE = "Downloading"
private const val DOWNLOAD_FINISHED_TITLE = "Download complete"
private const val DOWNLOAD_FAILED_TITLE = "Download failed"
private const val ACTIVE_DOWNLOAD_NOTIFICATION_ID = "downloads.active"
private const val DOWNLOAD_RESULT_NOTIFICATION_ID = "downloads.result"
private const val MAX_REDIRECTS = 8
private const val DIRECT_AUDIO_TIMEOUT_MS = 30_000

internal class DownloadUtils(
    private val dataStoreManager: DataStoreManager,
    private val streamRepository: StreamRepository,
    private val songRepository: SongRepository,
    private val desktopNotificationManager: DesktopNotificationManager,
) : DownloadHandler {
    private val coroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private var _downloads = MutableStateFlow<Map<String, Pair<DownloadHandler.Download?, DownloadHandler.Download?>>>(emptyMap())

    // Audio / Video
    override val downloads: StateFlow<Map<String, Pair<DownloadHandler.Download?, DownloadHandler.Download?>>>
        get() = _downloads
    /**
     * Per-track download state, keyed by videoId.
     *
     * This is a SECOND state, separate from `SongEntity.downloadState`, and the only one the
     * playlist-level UI reads: `LocalPlaylistViewModel.downloadFullPlaylistState` derives a
     * playlist's state purely from this map. It used to be initialised here and never written
     * again on Desktop, and because an empty map makes both `all { == DOWNLOADED }` and
     * `any { == DOWNLOADING }` false, every playlist resolved to STATE_NOT_DOWNLOADED — the
     * download button stayed on its idle icon for the whole transfer, with no error anywhere,
     * while the songs really did download through the per-song state.
     */
    private val _downloadTask = MutableStateFlow<Map<String, Int>>(emptyMap())
    override val downloadTask: StateFlow<Map<String, Int>> get() = _downloadTask

    /** Publishes [state] for [videoId], or drops the entry when [state] is null. */
    private fun publishDownloadTask(
        videoId: String,
        state: Int?,
    ) {
        _downloadTask.update { current ->
            if (state == null) current - videoId else current + (videoId to state)
        }
    }

    val downloadingVideoIds = MutableStateFlow<MutableSet<String>>(mutableSetOf())

    /** The download running for each song, so Pause all can stop it. */
    private val running = ConcurrentHashMap<String, Job>()

    override suspend fun downloadTrack(
        videoId: String,
        title: String,
        thumbnail: String,
    ) = startDownload(videoId, title, thumbnail, honourPause = true)

    /** [honourPause] is false for Retry: a song the user retries starts even while Pause all holds others. */
    private suspend fun startDownload(
        videoId: String,
        title: String,
        thumbnail: String,
        honourPause: Boolean,
    ) {
        val song = songRepository.getSongById(videoId).lastOrNull()
        // Every download path ends here, so this is where a broadcast already known to be live is
        // turned away. One not known yet fails inside YouTube.download, which checks the stream.
        if (song?.isLive == true) {
            Logger.i(TAG, "$videoId is a live stream, not downloading")
            songRepository.updateDownloadState(videoId, DownloadState.STATE_NOT_DOWNLOADED)
            publishDownloadTask(videoId, null)
            return
        }
        // Fork: a podcast episode is not a YouTube video but one plain file, fetched as it is.
        DirectAudio.urlOf(videoId)?.let { url ->
            downloadDirectAudio(videoId, url, title)
            return
        }
        if (song != null) {
            // While Pause all holds, a new download waits with the rest until Resume.
            if (honourPause && songRepository.getPendingDownloads(PendingDownloadEntity.PAUSED).isNotEmpty()) {
                songRepository.setPendingDownload(videoId, PendingDownloadEntity.PAUSED, title, thumbnail)
                songRepository.updateDownloadState(videoId, DownloadState.STATE_NOT_DOWNLOADED)
                publishDownloadTask(videoId, null)
                return
            }
            if (!File(getDownloadPath()).exists()) {
                File(getDownloadPath()).mkdirs()
            }
            // Its own job, so Pause all can stop this download without cancelling the caller, which
            // still waits for it: a caller queuing a playlist one song at a time keeps doing so. Started
            // only once registered, and everything it changes happens inside it, so a Pause all that
            // cancels it before it starts leaves nothing behind.
            val job =
                coroutineScope.launch(start = CoroutineStart.LAZY) {
                    // Asked for again: no longer waiting for Retry.
                    songRepository.clearPendingDownload(videoId)
                    songRepository.updateDownloadState(
                        videoId,
                        DownloadState.STATE_DOWNLOADING,
                    )
                    publishDownloadTask(videoId, DownloadState.STATE_DOWNLOADING)
                    onDownloadStarted(videoId, title)
                    songRepository
                        .downloadToFile(
                            song.toTrack(),
                            path = getDownloadPath() + File.separator + videoId,
                            videoId = videoId,
                            isVideo = false,
                        ).collect { state ->
                            // Fork: YouTube did not hand it over, so another service is asked before giving up.
                            if (state.isError && keepFromBackup(videoId)) {
                                songRepository.updateDownloadState(videoId, DownloadState.STATE_DOWNLOADED)
                                publishDownloadTask(videoId, DownloadState.STATE_DOWNLOADED)
                                onDownloadFinished(videoId, title, succeeded = true)
                            } else if (state.isError) {
                                songRepository.updateDownloadState(
                                    videoId,
                                    DownloadState.STATE_NOT_DOWNLOADED,
                                )
                                publishDownloadTask(videoId, DownloadState.STATE_NOT_DOWNLOADED)
                                songRepository.setPendingDownload(videoId, PendingDownloadEntity.FAILED, title, thumbnail)
                                onDownloadFinished(videoId, title, succeeded = false)
                            } else if (state.isDone) {
                                songRepository.updateDownloadState(
                                    videoId,
                                    DownloadState.STATE_DOWNLOADED,
                                )
                                publishDownloadTask(videoId, DownloadState.STATE_DOWNLOADED)
                                onDownloadFinished(videoId, title, succeeded = true)
                            }
                        }
                }
            // One download per song: a second request for it (a playlist update and a tap) waits for the
            // first instead of writing the same file beside it, where Pause all could not reach it.
            val existing = running.putIfAbsent(videoId, job)
            if (existing != null) {
                job.cancel()
                existing.join()
                return
            }
            // Off the list when the job itself ends, not when this caller stops waiting: a caller cancelled
            // meanwhile (its screen closed) leaves the download running, and Pause all must still see it.
            job.invokeOnCompletion { running.remove(videoId, job) }
            job.start()
            job.join()
        }
    }

    /** Pause all presses so far: a Resume or Retry still going through its rows when one comes in pauses the rest. */
    @Volatile
    private var pauseCount = 0

    override suspend fun pauseAll() {
        pauseCount++
        running.entries.toList().forEach { (videoId, job) ->
            songRepository.setPendingDownload(videoId, PendingDownloadEntity.PAUSED)
            job.cancelAndJoin()
            // The download may have finished while the row above was written: then it stays, whole.
            if (songRepository.getSongById(videoId).first()?.downloadState == DownloadState.STATE_DOWNLOADED) {
                songRepository.clearPendingDownload(videoId)
                return@forEach
            }
            // The part written so far is dropped: Resume starts the song over.
            File(getDownloadPath()).listFiles()?.filter { it.name.contains(videoId) }?.forEach { it.delete() }
            songRepository.updateDownloadState(videoId, DownloadState.STATE_NOT_DOWNLOADED)
            publishDownloadTask(videoId, null)
            onDownloadStopped(videoId)
        }
        // Still waiting in a Resume or Retry: paused with the rest (that loop then pauses each in turn).
        songRepository.getPendingDownloads(PendingDownloadEntity.QUEUED).forEach {
            songRepository.setPendingDownload(it.videoId, PendingDownloadEntity.PAUSED, it.title, it.thumbnail)
        }
    }

    override suspend fun resumeAll() = requeue(PendingDownloadEntity.PAUSED)

    override suspend fun retryFailed() = requeue(PendingDownloadEntity.FAILED)

    /**
     * Resume and Retry, one song at a time as a playlist is downloaded. The rows become QUEUED and
     * each leaves as its song starts (downloadTrack clears it), so quitting midway leaves the rest on
     * the list: the next start pauses them again.
     */
    private suspend fun requeue(reason: Int) {
        val pausesBefore = pauseCount
        // All of it in the downloads' own scope: a screen closed while the rows are written (its scope
        // cancelled) must not leave rows marked QUEUED that nothing hands over any more.
        coroutineScope.launch {
            val rows = songRepository.getPendingDownloads(reason)
            rows.forEach { songRepository.setPendingDownload(it.videoId, PendingDownloadEntity.QUEUED, it.title, it.thumbnail) }
            rows.forEach { row ->
                // Pause all came in while this ran (maybe before every row above was written): what it
                // has not started waits with the rest.
                if (pauseCount != pausesBefore) {
                    if (songRepository.getPendingDownloads(PendingDownloadEntity.QUEUED).any { it.videoId == row.videoId }) {
                        songRepository.setPendingDownload(row.videoId, PendingDownloadEntity.PAUSED, row.title, row.thumbnail)
                    }
                    return@forEach
                }
                // Only while still waiting: a song removed meanwhile (its row gone) or paused again by
                // Pause all (its row back to PAUSED) is not started from this old list.
                if (songRepository.getPendingDownloads(PendingDownloadEntity.QUEUED).none { it.videoId == row.videoId }) {
                    return@forEach
                }
                startDownload(row.videoId, row.title, row.thumbnail.orEmpty(), honourPause = reason != PendingDownloadEntity.FAILED)
                // A song downloadTrack turned away (gone, live) never started: its row goes too.
                if (songRepository.getPendingDownloads(PendingDownloadEntity.QUEUED).any { it.videoId == row.videoId }) {
                    songRepository.clearPendingDownload(row.videoId)
                }
            }
        }
    }

    init {
        coroutineScope.launch {
            songRepository.getPendingDownloads(PendingDownloadEntity.QUEUED).forEach {
                songRepository.setPendingDownload(it.videoId, PendingDownloadEntity.PAUSED, it.title, it.thumbnail)
            }
            // Downloading when the app last quit: nothing runs it any more. Its part is dropped, as Pause
            // all drops it, and it waits for Resume (the playlist update skips a song still marked downloading).
            songRepository.getDownloadingSongs().first().orEmpty()
                .filterNot { running.containsKey(it.videoId) }
                .forEach { song ->
                    File(getDownloadPath()).listFiles()?.filter { it.name.contains(song.videoId) }?.forEach { it.delete() }
                    songRepository.updateDownloadState(song.videoId, DownloadState.STATE_NOT_DOWNLOADED)
                    songRepository.setPendingDownload(song.videoId, PendingDownloadEntity.PAUSED, song.title, song.thumbnails)
                }
        }
    }

    /** The song as another service has it, put where a download belongs. False when none has it. */
    private suspend fun keepFromBackup(videoId: String): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val file = BackupAudio.source?.fileFor(videoId)?.let(::File) ?: return@withContext false
                val folder = File(getDownloadPath()).apply { mkdirs() }
                // What is left of YouTube's half file goes, or it would be found first.
                folder.listFiles()?.filter { it.name.contains(videoId) }?.forEach { it.delete() }
                val part = File(folder, "$videoId.part")
                file.copyTo(part, overwrite = true)
                part.renameTo(File(folder, "$videoId.m4a"))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Logger.e(TAG, "Backup download failed: ${e.message}")
                false
            }
        }

    /** One at a time: an episode is tens of megabytes, and a whole book is dozens of them. */
    private val directAudioLock = Mutex()

    private suspend fun downloadDirectAudio(
        id: String,
        url: String,
        title: String,
    ) {
        if (_downloadTask.value[id] == DownloadState.STATE_DOWNLOADING) return
        songRepository.updateDownloadState(id, DownloadState.STATE_DOWNLOADING)
        publishDownloadTask(id, DownloadState.STATE_DOWNLOADING)
        onDownloadStarted(id, title)
        val done =
            directAudioLock.withLock {
                withContext(Dispatchers.IO) {
                    val folder = File(getDownloadPath()).apply { mkdirs() }
                    // Under another name until it is whole, so half a file is never played as an episode.
                    val part = File(folder, DirectAudio.fileNameOf(id) + ".part")
                    try {
                        val connection = openFollowingRedirects(url)
                        connection.inputStream.use { input ->
                            part.outputStream().use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    // Taken back meanwhile (removeDownload clears the entry).
                                    if (_downloadTask.value[id] != DownloadState.STATE_DOWNLOADING) return@withContext null
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    output.write(buffer, 0, read)
                                }
                            }
                        }
                        val expected = connection.contentLengthLong
                        if (part.length() == 0L || (expected > 0L && part.length() < expected)) error("incomplete file")
                        val target = File(folder, DirectAudio.fileNameOf(id))
                        target.delete()
                        part.renameTo(target)
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        Logger.e(TAG, "Episode download failed: ${e.message}")
                        false
                    } finally {
                        part.delete()
                    }
                }
            }
        val state = if (done == true) DownloadState.STATE_DOWNLOADED else DownloadState.STATE_NOT_DOWNLOADED
        songRepository.updateDownloadState(id, state)
        publishDownloadTask(id, state)
        onDownloadFinished(id, title, succeeded = done == true)
    }

    /** Podcast hosts redirect from http to https and back, which HttpURLConnection does not follow by itself. */
    private fun openFollowingRedirects(url: String): HttpURLConnection {
        var current = URL(url)
        repeat(MAX_REDIRECTS) {
            val connection = current.openConnection() as HttpURLConnection
            connection.connectTimeout = DIRECT_AUDIO_TIMEOUT_MS
            connection.readTimeout = DIRECT_AUDIO_TIMEOUT_MS
            connection.instanceFollowRedirects = false
            val code = connection.responseCode
            if (code !in 300..399) {
                if (code !in 200..299) error("HTTP $code")
                return connection
            }
            val location = connection.getHeaderField("Location") ?: error("redirect without an address")
            connection.disconnect()
            current = URL(current, location)
        }
        error("too many redirects")
    }

    // ===== Desktop download notifications =====
    //
    // Grouped per batch, the same way Android collapses every queued download into the single
    // foreground-service notification rather than one per track. One notification goes out when the
    // queue goes from idle to busy, and one summary replaces it when the queue drains.
    //
    // Progress cannot be tracked the way Android does: NotificationHandle only exposes dismiss(),
    // there is no update, and desktop notifications carry no progress bar. So the opening
    // notification says work started, and the closing one says how it went.

    private val batchLock = Any()
    private val activeDownloads = mutableSetOf<String>()
    private var batchCompleted = 0
    private var batchFailed = 0
    private var batchTotal = 0
    private var lastSongTitle = ""

    private fun onDownloadStarted(
        videoId: String,
        songTitle: String,
    ) = synchronized(batchLock) {
        val wasIdle = activeDownloads.isEmpty()
        activeDownloads += videoId
        Logger.d(TAG, "Download started: $videoId (active=${activeDownloads.size}, batchOpening=$wasIdle)")
        if (wasIdle) {
            batchCompleted = 0
            batchFailed = 0
            batchTotal = 0
            lastSongTitle = songTitle
            // Only one track is known at this point, so name it. If more join the batch, the
            // closing notification switches to a count.
            desktopNotificationManager.post(
                id = ACTIVE_DOWNLOAD_NOTIFICATION_ID,
                title = DOWNLOAD_STARTED_TITLE,
                message = songTitle,
            )
        }
        batchTotal++
    }

    /** A download stopped by Pause all: off the batch, counted neither as done nor as failed. */
    private fun onDownloadStopped(videoId: String) =
        synchronized(batchLock) {
            activeDownloads -= videoId
            batchTotal--
            if (activeDownloads.isEmpty()) desktopNotificationManager.dismiss(ACTIVE_DOWNLOAD_NOTIFICATION_ID)
        }

    private fun onDownloadFinished(
        videoId: String,
        songTitle: String,
        succeeded: Boolean,
    ) = synchronized(batchLock) {
        activeDownloads -= videoId
        lastSongTitle = songTitle
        if (succeeded) batchCompleted++ else batchFailed++
        if (activeDownloads.isEmpty()) {
            // Clear the "started" notification so the tray shows one line about this batch, not two.
            desktopNotificationManager.dismiss(ACTIVE_DOWNLOAD_NOTIFICATION_ID)
            // A single-track batch says which track — that is what the user was waiting on. Several
            // tracks can only be summarised, since one notification cannot list them all.
            val summary =
                when {
                    batchTotal == 1 -> lastSongTitle
                    batchCompleted == 0 -> "$batchFailed failed"
                    batchFailed == 0 -> "$batchCompleted songs downloaded"
                    else -> "$batchCompleted downloaded, $batchFailed failed"
                }
            desktopNotificationManager.post(
                id = DOWNLOAD_RESULT_NOTIFICATION_ID,
                title = if (batchCompleted == 0) DOWNLOAD_FAILED_TITLE else DOWNLOAD_FINISHED_TITLE,
                message = summary,
            )
        }
    }

    override fun removeDownload(videoId: String) {
        coroutineScope.launch { songRepository.clearPendingDownload(videoId) }
        if (DirectAudio.isDirect(videoId)) {
            publishDownloadTask(videoId, null)
            coroutineScope.launch {
                File(getDownloadPath(), DirectAudio.fileNameOf(videoId)).delete()
                songRepository.updateDownloadState(videoId, DownloadState.STATE_NOT_DOWNLOADED)
            }
            return
        }
        File(getDownloadPath())
            .listFiles()
            .filter {
                it.name.contains(videoId)
            }.forEach {
                it.delete()
                publishDownloadTask(videoId, null)
                coroutineScope.launch {
                    songRepository.updateDownloadState(
                        videoId,
                        DownloadState.STATE_NOT_DOWNLOADED,
                    )
                }
            }
    }

    override fun removeAllDownloads() {
        coroutineScope.launch { songRepository.clearPendingDownloads() }
        _downloadTask.value = emptyMap()
        // An episode's file name does not give its id back, so their rows are reset by a list of them.
        coroutineScope.launch {
            songRepository.getDownloadedSpokenWord().first().forEach {
                songRepository.updateDownloadState(it.videoId, DownloadState.STATE_NOT_DOWNLOADED)
            }
        }
        File(getDownloadPath()).listFiles().forEach {
            it.delete()
            coroutineScope.launch {
                songRepository.updateDownloadState(
                    it.name.split(".").first().removePrefix(
                        MERGING_DATA_TYPE.VIDEO,
                    ),
                    DownloadState.STATE_NOT_DOWNLOADED,
                )
            }
        }
    }
}

fun getDownloadPath(): String = System.getProperty("user.home") + File.separator + ".simpmusic" + File.separator + "downloads"
