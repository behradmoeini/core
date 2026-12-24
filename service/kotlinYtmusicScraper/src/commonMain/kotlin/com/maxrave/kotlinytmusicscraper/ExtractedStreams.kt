package com.maxrave.kotlinytmusicscraper

import com.maxrave.common.ITAG
import com.maxrave.kotlinytmusicscraper.models.response.PlayerResponse

/** YouTube's stream addresses last about six hours; this is for one that does not say. */
private const val DEFAULT_LIFETIME_S = 5 * 60 * 60

/**
 * The formats of a song made from the extractor's addresses alone, for when the player request gave
 * none. Only the formats the app plays are kept. What an address does not say (bitrate, size of the
 * picture) is left at zero.
 */
internal fun extractedStreamingData(
    streams: List<Pair<Int, String>>,
    nowSeconds: Long = kotlin.time.Clock.System.now().epochSeconds,
): PlayerResponse.StreamingData =
    PlayerResponse.StreamingData(
        hlsManifestUrl = null,
        formats = emptyList(),
        adaptiveFormats =
            streams
                .distinctBy { it.first }
                .filter { it.first in ITAG.AUDIO || it.first in ITAG.VIDEO }
                .map { (itag, url) -> extractedFormat(itag, url) },
        expiresInSeconds =
            streams
                .firstNotNullOfOrNull { (_, url) -> queryValue(url, "expire")?.toLongOrNull() }
                ?.let { (it - nowSeconds).coerceAtLeast(0L).toInt() }
                ?: DEFAULT_LIFETIME_S,
    )

private fun extractedFormat(
    itag: Int,
    url: String,
): PlayerResponse.StreamingData.Format {
    val isVideo = itag in ITAG.VIDEO
    return PlayerResponse.StreamingData.Format(
        itag = itag,
        url = url,
        mimeType =
            when {
                isVideo -> "video/mp4; codecs=\"avc1\""
                itag == ITAG.AUDIO_AAC_HIGH -> "audio/mp4; codecs=\"mp4a.40.2\""
                else -> "audio/webm; codecs=\"opus\""
            },
        bitrate = 0,
        width = if (isVideo) 0 else null,
        height = if (isVideo) 0 else null,
        contentLength = queryValue(url, "clen")?.toLongOrNull(),
        quality = "",
        fps = null,
        qualityLabel = null,
        averageBitrate = null,
        audioQuality = null,
        approxDurationMs = null,
        audioSampleRate = null,
        audioChannels = null,
        loudnessDb = null,
        lastModified = null,
        signatureCipher = null,
    )
}

private fun queryValue(
    url: String,
    name: String,
): String? =
    url
        .substringAfter('?', "")
        .split('&')
        .firstOrNull { it.startsWith("$name=") }
        ?.substringAfter('=')
