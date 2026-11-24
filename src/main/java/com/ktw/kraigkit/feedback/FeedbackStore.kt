package com.ktw.kraigkit.feedback

import java.util.UUID

/** iOS `FeedbackTransport`: sends one payload or throws [FeedbackCallFailure] / [FeedbackError]-carrying failures. */
fun interface FeedbackTransport {
    suspend fun submit(payload: FeedbackPayload)
}

/** iOS `FeedbackStateStoring`: the draft, the rate-limit key and the recent send times. */
interface FeedbackStateStoring {
    var draft: String

    /** A random id for the server's rate limit. Reading it counts as use. */
    val rateLimitKey: String

    /** Recent send times, epoch milliseconds. */
    var submissionTimes: List<Long>
}

object FeedbackStateDefaults {
    /** iOS `UserDefaultsFeedbackStore.defaultIdleInterval`: one hour. */
    const val IDLE_SECONDS: Long = 60 * 60
}

/** iOS `MemoryFeedbackStore` (tests). */
class MemoryFeedbackStore(
    override var draft: String = "",
    override var rateLimitKey: String = UUID.randomUUID().toString(),
    override var submissionTimes: List<Long> = emptyList(),
) : FeedbackStateStoring

/** The few key-value calls [KeyValueFeedbackStore] needs (the host adapts its own store). */
interface FeedbackKeyValues {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

/**
 * iOS `UserDefaultsFeedbackStore`: keys under the host's [prefix]. The rate-limit key is a random
 * UUID replaced after [idleSeconds] with no read (or when it has no last-used time), so sends hours
 * or days apart cannot be tied together. There is no install id or user id.
 */
class KeyValueFeedbackStore(
    private val values: FeedbackKeyValues,
    private val prefix: String,
    private val idleSeconds: Long = FeedbackStateDefaults.IDLE_SECONDS,
    private val now: () -> Long = System::currentTimeMillis,
    private val newKey: () -> String = { UUID.randomUUID().toString() },
) : FeedbackStateStoring {
    init {
        require(prefix.isNotBlank()) { "prefix is required" }
    }

    private val draftKey get() = prefix + "draft"
    private val rateKeyName get() = prefix + "rateLimitKey"
    private val usedAtName get() = prefix + "rateLimitUsedAt"
    private val submissionsName get() = prefix + "submissions"

    override var draft: String
        get() = values.getString(draftKey) ?: ""
        set(value) {
            if (value.isEmpty()) values.remove(draftKey) else values.putString(draftKey, value)
        }

    override val rateLimitKey: String
        get() {
            val moment = now()
            val existing = values.getString(rateKeyName)
            val usedAt = values.getString(usedAtName)?.toLongOrNull()
            if (!existing.isNullOrEmpty() && usedAt != null && moment - usedAt < idleSeconds * 1000) {
                values.putString(usedAtName, moment.toString())
                return existing
            }
            val created = newKey()
            values.putString(rateKeyName, created)
            values.putString(usedAtName, moment.toString())
            return created
        }

    override var submissionTimes: List<Long>
        get() = values.getString(submissionsName).orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }
        set(value) {
            if (value.isEmpty()) values.remove(submissionsName) else values.putString(submissionsName, value.joinToString(","))
        }
}
