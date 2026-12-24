package com.maxrave.domain.data.player

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Fork: a track that is a plain audio file on the web (an RSS podcast episode) rather than a
 * YouTube video. Its id carries the file's URL, so the music player can play it anywhere a
 * YouTube id goes: the stream resolver hands the URL back, the media cache keys on the id, and a
 * stored queue or history row still plays after a restart with nothing else to look up.
 *
 * The id may also carry a key that stays the same when the publisher moves the file (made from the
 * episode's guid), `podcast:<url>.<key>`; a dot never occurs in the encoded URL.
 *
 * Everything that only makes sense for YouTube (related songs, formats, SponsorBlock, watch-time
 * pings, lyrics, scrobbling, listening analytics) is skipped for these ids.
 */
@OptIn(ExperimentalEncodingApi::class)
object DirectAudio {
    const val PREFIX = "podcast:"
    private const val KEY_SEPARATOR = '.'

    private val codec = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)

    fun idFor(
        url: String,
        key: String? = null,
    ): String {
        val base = PREFIX + codec.encode(url.encodeToByteArray())
        return if (key.isNullOrEmpty()) base else "$base$KEY_SEPARATOR$key"
    }

    fun isDirect(id: String?): Boolean = id != null && id.startsWith(PREFIX)

    fun urlOf(id: String?): String? {
        if (!isDirect(id)) return null
        return runCatching { codec.decode(withoutKey(id!!).removePrefix(PREFIX)).decodeToString() }.getOrNull()
    }

    /** The id as it was before ids carried a key: made from the URL alone. */
    fun withoutKey(id: String): String = id.substringBefore(KEY_SEPARATOR)

    /** What listening progress is stored under: the key when the id has one, else the URL's own id. */
    fun progressKeyOf(id: String): String = id.substringAfter(KEY_SEPARATOR, "").ifEmpty { withoutKey(id) }

    /** A name for a downloaded file: the id itself is far longer than a file name may be. */
    fun fileNameOf(id: String): String = "episode-" + stableKey(progressKeyOf(id))

    /** FNV-1a, 64 bits, in hex: short, the same on every platform and in every run. */
    fun stableKey(text: String): String {
        var hash = 0xcbf29ce484222325uL
        text.encodeToByteArray().forEach { byte ->
            hash = hash xor (byte.toInt() and 0xff).toULong()
            hash *= 0x100000001b3uL
        }
        return hash.toString(16).padStart(16, '0')
    }
}
