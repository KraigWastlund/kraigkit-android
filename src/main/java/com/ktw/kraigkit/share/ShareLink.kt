package com.ktw.kraigkit.share

import java.net.URLEncoder

/**
 * KraigShare stand-in ([A25], iOS `ShareLinkConfig`): values the host owns. The kit hard-codes no
 * domain, path, store listing or provider token.
 */
data class ShareLinkConfig(
    /** App Links host, such as `links.example.com`. No scheme and no path. Blank = no App Links. */
    val universalLinkHost: String,
    /** Where a link goes when there is no usable host (a store listing). Null = no fallback. */
    val storeFallback: StoreFallback? = null,
    /** Store campaign provider token (`pt`). Null until the host has one. Never logged. */
    val providerToken: String? = null,
    val scheme: String = "https",
)

/**
 * Builds the store link used when there is no App Links host, from the share's campaign items
 * (`pt`, `ct`, in that order). Hosts pass their own listing; [playStore] and [appStore] are helpers.
 */
fun interface StoreFallback {
    fun url(campaignItems: List<Pair<String, String>>): String?

    companion object {
        private val packageName = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

        /**
         * `https://play.google.com/store/apps/details?id=<package>&referrer=<ct/pt>`: the campaign
         * items ride in Play's install referrer (`ct=…&pt=…`, URL-encoded), Play's stand-in for the
         * App Store's `ct` / `pt`. Null when [packageName] isn't a package name.
         */
        fun playStore(packageName: String): StoreFallback = StoreFallback { items ->
            val pkg = packageName.trim()
            if (!StoreFallback.packageName.matches(pkg)) return@StoreFallback null
            val referrer = items.joinToString("&") { (k, v) -> "$k=${percentEncode(v)}" }
            buildString {
                append("https://play.google.com/store/apps/details?id=").append(pkg)
                if (referrer.isNotEmpty()) append("&referrer=").append(percentEncode(referrer))
            }
        }

        /** iOS KraigShare's `https://apps.apple.com/app/id<id>?pt=…&ct=…&mt=8`. A leading `id` is stripped. */
        fun appStore(appId: String): StoreFallback = StoreFallback { items ->
            var id = appId.trim()
            if (id.lowercase().startsWith("id") && id.length > 2 && id.drop(2).all(Char::isAsciiDigit)) id = id.drop(2)
            if (id.isEmpty() || !id.all(Char::isAsciiDigit)) return@StoreFallback null
            "https://apps.apple.com/app/id$id?" + (items + ("mt" to "8")).joinToString("&") { (k, v) -> "$k=${percentEncode(v)}" }
        }
    }
}

/** Where a share is going (iOS `ShareDestination`). [campaignToken] is its default `ct`. */
enum class ShareDestination(val campaignSlug: String) {
    messages("messages"),
    instagramStories("instagram-stories"),
    facebookStories("facebook-stories"),
    tiktok("tiktok"),
    x("x"),
    threads("threads"),
    whatsApp("whatsapp"),
    mail("mail"),
    slack("slack"),
    /** Save Image. */
    photos("photos"),
    copy("copy"),
    other("other"),
    ;

    /** Default `ct`: `share-<destination>`. */
    val campaignToken: String get() = "share-$campaignSlug"
}

/** How `ct` is chosen for one share (iOS `ShareCampaign`). */
sealed class ShareCampaign {
    abstract fun token(destination: ShareDestination): String

    /** `<prefix>-<destination>` (default `share-messages` …). */
    data class PerDestination(val prefix: String = "share") : ShareCampaign() {
        override fun token(destination: ShareDestination): String {
            val slug = destination.campaignSlug
            val clean = sanitize(prefix) ?: "share"
            val room = MAX_LENGTH - slug.length - 1
            if (room <= 0) return slug.take(MAX_LENGTH)
            val head = clean.take(room).trimEnd('-', '_').ifEmpty { "share" }
            return "$head-$slug"
        }
    }

    /** One token for every destination, such as a settings share's. */
    data class Exact(val raw: String) : ShareCampaign() {
        override fun token(destination: ShareDestination): String =
            sanitize(raw) ?: PerDestination().token(destination)
    }

    companion object {
        const val MAX_LENGTH = 40

        /** Letters, digits, `-` and `_`, trimmed of leading / trailing `-` `_`, at most 40. Empty → null. */
        fun sanitize(raw: String): String? {
            var value = raw.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.trim('-', '_')
            if (value.length > MAX_LENGTH) value = value.take(MAX_LENGTH).trimEnd('-', '_')
            return value.ifEmpty { null }
        }
    }
}

/** Builds the App Link and the store fallback (iOS `ShareLinkBuilder`). Every share uses one of these. */
class ShareLinkBuilder(val config: ShareLinkConfig) {

    /** The link that opens the app when it's installed. Null when the host is missing or not a host. */
    fun universalLink(path: String, destination: ShareDestination, campaign: ShareCampaign = ShareCampaign.PerDestination()): String? {
        val host = sanitizedHost(config.universalLinkHost) ?: return null
        val (cleanPath, existing) = split(path)
        val items = existing + campaignItems(destination, campaign)
        val scheme = config.scheme.trim().lowercase().takeIf { it == "https" || it == "http" } ?: "https"
        val query = items.joinToString("&") { (k, v) -> "${percentEncode(k)}=${percentEncode(v)}" }
        return "$scheme://$host${encodePath(cleanPath)}" + if (query.isEmpty()) "" else "?$query"
    }

    /** The host's store listing with the same campaign items, or null without one. */
    fun storeFallback(destination: ShareDestination, campaign: ShareCampaign = ShareCampaign.PerDestination()): String? =
        config.storeFallback?.url(campaignItems(destination, campaign))

    /** The App Link when the host is usable, else the store fallback. */
    fun sharedUrl(path: String, destination: ShareDestination, campaign: ShareCampaign = ShareCampaign.PerDestination()): String? =
        universalLink(path, destination, campaign) ?: storeFallback(destination, campaign)

    /** `caption — link` for targets that take text. The link is left out when none can be built. */
    fun textFallback(caption: String, path: String, destination: ShareDestination, campaign: ShareCampaign = ShareCampaign.PerDestination()): String {
        val trimmed = caption.trim()
        val url = sharedUrl(path, destination, campaign) ?: return trimmed
        return if (trimmed.isEmpty()) url else "$trimmed — $url"
    }

    private fun campaignItems(destination: ShareDestination, campaign: ShareCampaign): List<Pair<String, String>> {
        val token = config.providerToken?.trim().orEmpty()
        return buildList {
            if (token.isNotEmpty()) add("pt" to token)
            add("ct" to campaign.token(destination))
        }
    }

    companion object {
        /** iOS `sanitizedHost`: a bare lower-case host name, or null. */
        fun sanitizedHost(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.contains('@') || trimmed.any(Char::isWhitespace)) return null
            var value = trimmed
            value.indexOf("://").takeIf { it >= 0 }?.let { value = value.substring(it + 3) }
            value = value.substringBefore('/').substringBefore(':').lowercase()
            if (value.isEmpty()) return null
            val isName = value.all { it.isLetterOrDigit() || it == '.' || it == '-' }
            if (!isName || value.startsWith(".") || value.endsWith(".") || value.contains("..")) return null
            return value
        }

        /** The path (always starting `/`) and its own query items minus `pt` / `ct` / `mt`. */
        internal fun split(raw: String): Pair<String, List<Pair<String, String>>> {
            var value = raw.trim()
            Regex("^[A-Za-z][A-Za-z0-9+.-]*://[^/?#]+").find(value)?.let { value = value.substring(it.range.last + 1) }
            val path = value.substringBefore('?').ifEmpty { "/" }.let { if (it.startsWith("/")) it else "/$it" }
            val query = if (value.contains('?')) value.substringAfter('?') else ""
            val items = query.split('&').filter { it.isNotEmpty() }.map { part ->
                percentDecode(part.substringBefore('=')) to percentDecode(if (part.contains('=')) part.substringAfter('=') else "")
            }.filter { it.first.lowercase() !in setOf("pt", "ct", "mt") }
            return path to items
        }

        private fun encodePath(path: String): String =
            path.split('/').joinToString("/") { percentEncode(it) }
    }
}

/** RFC 3986 percent-encoding: unreserved characters stay, everything else is `%XX` of its UTF-8. */
internal fun percentEncode(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20").replace("%7E", "~").replace("*", "%2A")

/** Decodes `%XX` (and `+` as a space); a malformed value is kept as it is. */
internal fun percentDecode(value: String): String =
    runCatching { java.net.URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrDefault(value)

private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'
