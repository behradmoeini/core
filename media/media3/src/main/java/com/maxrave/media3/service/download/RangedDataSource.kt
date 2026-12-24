package com.maxrave.media3.service.download

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener

/**
 * Reads a file from YouTube's media servers in ranges of [rangeLength], one after the other, and hands it
 * on as one file. Asked for a whole song in one go, those servers send it at little more than playing
 * speed; a bounded range comes as fast as the connection allows, which is why playback asks that way too.
 *
 * Any other address, and any request that already has a length, goes through as it is.
 *
 * [onRejected] is told the media id when the server turns the address down (403, 410), so that the next
 * try asks for a new one instead of failing on the same one for good.
 */
@UnstableApi
internal class RangedDataSource(
    private val upstream: DataSource,
    private val rangeLength: Long,
    private val onRejected: (mediaId: String) -> Unit,
) : DataSource {
    /** The request being served in ranges, null while passing through. */
    private var whole: DataSpec? = null
    private var total = 0L
    private var done = 0L
    private var leftInRange = 0L

    override fun open(dataSpec: DataSpec): Long {
        whole = null
        if (dataSpec.length != C.LENGTH_UNSET.toLong() || dataSpec.uri.host?.endsWith(MEDIA_HOST) != true) {
            return openUpstream(dataSpec)
        }
        val opened = openUpstream(dataSpec.subrange(0, rangeLength))
        val size = fileSize() ?: return opened
        whole = dataSpec
        total = size - dataSpec.position
        done = 0
        leftInRange = minOf(rangeLength, total)
        return total
    }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        val request = whole ?: return upstream.read(buffer, offset, length)
        if (length == 0) return 0
        if (done >= total) return C.RESULT_END_OF_INPUT
        if (leftInRange == 0L) {
            upstream.close()
            leftInRange = minOf(rangeLength, total - done)
            openUpstream(request.subrange(done, leftInRange))
        }
        val read = upstream.read(buffer, offset, minOf(length.toLong(), leftInRange).toInt())
        // Ended before the range did: said as it is, so that a cut-off file is never taken for a whole one.
        if (read == C.RESULT_END_OF_INPUT) throw java.io.EOFException("Range ended $leftInRange bytes early")
        done += read
        leftInRange -= read
        return read
    }

    private fun openUpstream(dataSpec: DataSpec): Long =
        try {
            upstream.open(dataSpec)
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            if (e.responseCode == 403 || e.responseCode == 410) dataSpec.key?.let(onRejected)
            throw e
        }

    /** The size of the whole file, from "Content-Range: bytes 0-99/1234"; null when the server sent no range. */
    private fun fileSize(): Long? =
        upstream.responseHeaders.entries
            .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
            ?.value
            ?.firstOrNull()
            ?.substringAfterLast('/')
            ?.toLongOrNull()

    override fun close() {
        whole = null
        upstream.close()
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    class Factory(
        private val upstream: DataSource.Factory,
        private val rangeLength: Long = 10 * 512 * 1024L,
        private val onRejected: (mediaId: String) -> Unit,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = RangedDataSource(upstream.createDataSource(), rangeLength, onRejected)
    }

    private companion object {
        const val MEDIA_HOST = ".googlevideo.com"
    }
}
