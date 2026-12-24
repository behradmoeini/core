package com.maxrave.media3.utils

import okhttp3.OkHttpClient

/** One client for playing and downloading, so a song reuses the connection the one before it opened. */
internal val mediaHttpClient: OkHttpClient by lazy { OkHttpClient() }
