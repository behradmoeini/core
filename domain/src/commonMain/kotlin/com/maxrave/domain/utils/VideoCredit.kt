package com.maxrave.domain.utils

import com.maxrave.domain.data.model.searchResult.songs.Artist

/** The song and the people a video's own title and channel name stand for; see [videoCredit]. */
data class VideoCredit(
    val title: String,
    val artists: List<Artist>,
)

/**
 * What a YouTube video is called as a song. Uploaders write for a search page: "Roody - Mahi (Official
 * Music Video) | New 2024", by "RoodyVEVO". A music app shows "Mahi" by "Roody".
 *
 * - Words about the upload go ("(Official Video)", "[4K]", "| Lyrics"); words that name the recording
 *   (live, remix, a cover) stay.
 * - "Artist - Title" is split. When the channel is that artist the name is only dropped; when it is
 *   somebody else (a label, a fan) the name in the title is the artist.
 * - A title this leaves empty, or one it does not understand, is kept as it was.
 */
fun videoCredit(
    title: String,
    channel: List<Artist>,
): VideoCredit {
    val people = channel.map { it.copy(name = channelArtist(it.name)) }
    val clean = withoutUploadWords(title)
    val parts = clean.split(SPLIT, limit = 2).map { it.trim() }
    if (parts.size < 2 || parts.any { it.isEmpty() }) return VideoCredit(clean, people)
    val (left, right) = parts
    return when {
        people.any { samePerson(it.name, left) } -> VideoCredit(right, people)

        // "Mahi - Roody": the other way round.
        people.any { samePerson(it.name, right) } -> VideoCredit(left, people)

        // "Song - Live at Wembley", "Song - Remix": the right side is about the recording.
        trackVersionTags(right).isNotEmpty() && trackVersionTags(left).isEmpty() && right.split(' ').size <= 4 -> VideoCredit(clean, people)

        left.split(' ').size <= MAX_NAME_WORDS -> VideoCredit(right, listOf(Artist(id = null, name = left)))

        else -> VideoCredit(clean, people)
    }
}

/** "TaylorSwiftVEVO" is Taylor Swift, "Ebi - Topic" is Ebi. */
fun channelArtist(name: String): String {
    val plain = name.removeSuffix(" - Topic").trim()
    if (!plain.endsWith("VEVO", ignoreCase = true)) return plain.ifEmpty { name }
    return plain
        .dropLast(4)
        .trim()
        .replace(CAMEL, "$1 $2")
        .ifEmpty { name }
}

private fun withoutUploadWords(title: String): String {
    var clean =
        BRACKETS.replace(title) { match ->
            val inside = match.value
            // "( محسن ابراهیم زاده - دونه دونه )": the whole title again, in the other script.
            val again = SPLIT.containsMatchIn(inside) && SPLIT.containsMatchIn(title.replace(inside, ""))
            if (again || (UPLOAD_WORDS.containsMatchIn(inside) && trackVersionTags(inside).isEmpty())) " " else inside
        }
    // "Mahi | Official Video | New 2024": everything after the bar once one part of it is about the upload.
    val bar = clean.indexOfAny(charArrayOf('|', '｜'))
    if (bar > 0 && UPLOAD_WORDS.containsMatchIn(clean.substring(bar)) && trackVersionTags(clean.substring(bar)).isEmpty()) clean = clean.substring(0, bar)
    clean = TRAILING.replace(clean, "")
    clean = clean.replace(SPACES, " ").trim().trimEnd('-', '–', '—', '|', '｜', ',').trim()
    return clean.ifEmpty { title.trim() }
}

private fun samePerson(
    a: String,
    b: String,
): Boolean {
    val left = letters(a)
    return left.isNotEmpty() && left == letters(b)
}

private fun letters(name: String): String = name.lowercase().removeSuffix(" official").filter { it.isLetterOrDigit() }

private const val MAX_NAME_WORDS = 5
private val SPLIT = Regex("\\s+[-–—]\\s+")
private val SPACES = Regex("\\s+")
private val CAMEL = Regex("(\\p{Ll})(\\p{Lu})")
private val BRACKETS = Regex("[(\\[【][^()\\[\\]【】]*[)\\]】]")
private const val UPLOAD = "official|lyrics?|audio|video|visuali[sz]er|music video|m/?v|hd|hq|4k|1080p|clip|موزیک ویدیو|موزیک ویدئو|لیریک"
private val UPLOAD_WORDS = Regex("(?<![\\p{L}\\d])(?:$UPLOAD)(?![\\p{L}\\d])", RegexOption.IGNORE_CASE)
private val TRAILING =
    Regex(
        "[\\s\\-–—|]+(?:I\\s+)?(?:official\\s+(?:music\\s+|lyrics?\\s+|4k\\s+|hd\\s+)?(?:video|audio|visuali[sz]er|m/?v|clip)|music\\s+video|lyrics?\\s+video|(?:official\\s+)?m/v)\\s*(?:hd|hq|4k)?\\s*$",
        RegexOption.IGNORE_CASE,
    )
