package com.ktw.kraigkit.share

import java.net.URI

/**
 * [A25] Checks an opened link against the host's App Links host and path (iOS `ChallengeLink.round`
 * / `AppShare.isAppLink` matching): https only, the exact host (no `www.`), the path with or without
 * trailing slashes, case-insensitive. The host supplies both; a missing host trusts nothing.
 * Pure JVM (`java.net.URI`), so it never needs a device to test.
 */
object AppLinkMatcher {

    fun matches(url: String, expectedHost: String?, path: String): Boolean {
        if (expectedHost.isNullOrBlank()) return false
        val uri = parse(url) ?: return false
        if (uri.scheme?.lowercase() != "https") return false
        if (uri.host?.lowercase() != expectedHost.trim().lowercase()) return false
        return normalized(uri.rawPath.orEmpty()) == normalized(path)
    }

    /** The first value of query item [name] (exact name, decoded), or null. */
    fun queryParameter(url: String, name: String): String? {
        val query = parse(url)?.rawQuery ?: return null
        return query.split('&').firstNotNullOfOrNull { part ->
            val key = percentDecode(part.substringBefore('='))
            if (key == name) percentDecode(if (part.contains('=')) part.substringAfter('=') else "") else null
        }
    }

    private fun parse(url: String): URI? = runCatching { URI(url.trim()) }.getOrNull()?.takeIf { it.isAbsolute }

    private fun normalized(path: String): String {
        var p = percentDecode(path).lowercase()
        while (p.length > 1 && p.endsWith("/")) p = p.dropLast(1)
        return p
    }
}
