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

package com.maxrave.kotlinytmusicscraper.extractor

import com.maxrave.common.ITAG
import com.maxrave.kotlinytmusicscraper.models.YouTubeClient
import com.maxrave.ktorext.network.applyAppNetwork
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException
import java.net.Proxy

internal fun List<Pair<Int, String>>.hasRequiredItags(): Boolean {
    val itags = this.mapTo(HashSet()) { it.first }
    val hasAudio = ITAG.AUDIO.any { it in itags }
    val hasVideo = ITAG.VIDEO.any { it in itags }
    return hasAudio && hasVideo
}

private val streamHealthCheckClient: OkHttpClient by lazy {
    OkHttpClient
        .Builder()
        .applyAppNetwork()
        .callTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
        .build()
}

/** What a stream address turned out to be worth, see [checkAudioAddress]. */
internal enum class AddressCheck {
    GOOD,

    /** Serves the start of the file and refuses the rest. The next address for the same song is usually good. */
    ONLY_THE_START,
    REFUSED,
}

/**
 * Fork: asks for the whole audio file (headers only) at the address that will be played.
 *
 * Part of the addresses YouTube gives out serve about the first megabyte and answer 403 to anything
 * past it (measured 2026-12-24: about one song in six, the same address every time it was asked).
 * The player asks for 5 MB at once, so such a song did not start at all. A short request looks fine,
 * and so did the check of one stream picked at random, once per ten minutes, that was here before.
 *
 * A request that got no answer says nothing about the address, so it counts as good.
 */
internal fun List<Pair<Int, String>>.checkAudioAddress(): AddressCheck {
    val url = (firstOrNull { it.first == ITAG.AUDIO_OPUS_MEDIUM } ?: firstOrNull { it.first in ITAG.AUDIO })?.second ?: return AddressCheck.REFUSED
    if (answers(url) { head() }) return AddressCheck.GOOD
    return if (answers(url) { header("Range", "bytes=0-1000") }) AddressCheck.ONLY_THE_START else AddressCheck.REFUSED
}

private fun answers(
    url: String,
    ask: okhttp3.Request.Builder.() -> Unit,
): Boolean =
    runCatching {
        val request =
            okhttp3.Request
                .Builder()
                .url(url)
                .apply(ask)
                .build()
        streamHealthCheckClient.newCall(request).execute().use { it.code in 200..299 }
    }.getOrDefault(true)

class BraveNewPipeDownloaderImpl(
    proxy: Proxy?,
) : Downloader() {
    private val client =
        OkHttpClient
            .Builder()
            .applyAppNetwork()
            .proxy(proxy)
            .build()

    @Throws(IOException::class, ReCaptchaException::class)
    override fun execute(request: Request): Response {
        val httpMethod = request.httpMethod()
        val url = request.url()
        val headers = request.headers()
        val dataToSend = request.dataToSend()

        val requestBuilder =
            okhttp3.Request
                .Builder()
                .method(httpMethod, dataToSend?.toRequestBody())
                .url(url)
                .addHeader("User-Agent", YouTubeClient.USER_AGENT_WEB)

        headers.forEach { (headerName, headerValueList) ->
            if (headerValueList.size > 1) {
                requestBuilder.removeHeader(headerName)
                headerValueList.forEach { headerValue ->
                    requestBuilder.addHeader(headerName, headerValue)
                }
            } else if (headerValueList.size == 1) {
                requestBuilder.header(headerName, headerValueList[0])
            }
        }

        val response = client.newCall(requestBuilder.build()).execute()

        if (response.code == 429) {
            response.close()

            throw ReCaptchaException("reCaptcha Challenge requested", url)
        }

        val responseBodyToReturn = response.body?.string()

        val latestUrl = response.request.url.toString()
        return Response(response.code, response.message, response.headers.toMultimap(), responseBodyToReturn, latestUrl)
    }
}