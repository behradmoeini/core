package com.maxrave.media3.utils

import com.maxrave.ktorext.network.applyAppNetwork
import okhttp3.OkHttpClient

/**
 * One client for playing and downloading, so a song reuses the connection the one before it opened.
 * It carries the app's network settings (proxy, Secure DNS, "Downloaded music only"), read per connection.
 */
internal val mediaHttpClient: OkHttpClient by lazy { OkHttpClient.Builder().applyAppNetwork().build() }
