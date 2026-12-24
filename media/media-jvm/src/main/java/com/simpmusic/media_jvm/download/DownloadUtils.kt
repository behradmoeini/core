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

    override suspend fun downloadTrack(
        videoId: String,
        title: String,
        thumbnail: String,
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
            songRepository.updateDownloadState(
                videoId,
                DownloadState.STATE_DOWNLOADING,
            )
            publishDownloadTask(videoId, DownloadState.STATE_DOWNLOADING)
            onDownloadStarted(videoId, title)
            if (!File(getDownloadPath()).exists()) {
                File(getDownloadPath()).mkdirs()
            }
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
