package com.ktw.kraigkit.share

/**
 * KraigShare stand-in: share-sheet plumbing and link building. The host designs its own
 * card formats and copy.
 */
data class ShareConfig(
    /** Host for App Links / share URLs. */
    val linkHost: String,
    /** Campaign token appended to shared links (`ct`). */
    val campaignToken: String? = null,
) {
    init {
        require(linkHost.isNotBlank()) { "linkHost is required" }
    }
}

/** What to share; [imagePngBytes] is an optional rendered card. */
data class SharePayload(
    val text: String,
    val url: String? = null,
    val imagePngBytes: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean =
        other is SharePayload && text == other.text && url == other.url &&
            imagePngBytes.contentEqualsNullable(other.imagePngBytes)

    override fun hashCode(): Int = 31 * (31 * text.hashCode() + (url?.hashCode() ?: 0)) +
        (imagePngBytes?.contentHashCode() ?: 0)
}

private fun ByteArray?.contentEqualsNullable(other: ByteArray?): Boolean =
    if (this == null || other == null) this === other else contentEquals(other)

interface Sharer {
    fun share(payload: SharePayload)
}
