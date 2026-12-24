package com.maxrave.domain.utils

/**
 * [url] with `http://` turned into `https://`, unless it points at this device or the network it is
 * on. A self-hosted server at home rarely has a certificate; anywhere else an API key sent over plain
 * http can be read by everyone on the way.
 */
fun httpsUnlessLocal(url: String): String {
    val trimmed = url.trim()
    if (!trimmed.startsWith("http://", ignoreCase = true)) return trimmed
    val rest = trimmed.substring("http://".length)
    // What stands before an "@" is a user name, never the host.
    val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
    val host = if (authority.startsWith("[")) authority.substringBefore(']').drop(1) else authority.substringBefore(':')
    return if (isLocalHost(host)) trimmed else "https://$rest"
}

/** This device, a private, link-local or carrier-grade (Tailscale) address, `.local`, or a bare name. */
fun isLocalHost(host: String): Boolean {
    val name = host.trim().trimEnd('.').lowercase()
    if (name.isEmpty()) return false
    if (':' in name) return isLocalIpv6(name.substringBefore('%'))
    val parts = name.split('.')
    if (parts.all { part -> part.isNotEmpty() && part.all { it in '0'..'9' } }) {
        val numbers = parts.map { it.toIntOrNull() ?: return false }
        if (numbers.size != 4 || numbers.any { it > 255 }) return false
        val (a, b) = numbers
        return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 169 && b == 254) || (a == 100 && b in 64..127)
    }
    return parts.size == 1 || LOCAL_SUFFIXES.any { name.endsWith(it) }
}

private fun isLocalIpv6(address: String): Boolean {
    if (address == "::1") return true
    val first = address.substringBefore(':').toIntOrNull(16) ?: return false
    // fc00::/7 (private) and fe80::/10 (link-local)
    return first in 0xfc00..0xfdff || first in 0xfe80..0xfebf
}

private val LOCAL_SUFFIXES = listOf(".local", ".localhost", ".lan", ".home.arpa", ".internal")
