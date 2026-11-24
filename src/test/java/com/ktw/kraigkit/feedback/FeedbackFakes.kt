package com.ktw.kraigkit.feedback

import com.ktw.kraigkit.appcheck.LimitedUseTokenProvider
import com.ktw.kraigkit.logging.KraigLogger
import com.ktw.kraigkit.logging.LogEntry
import com.ktw.kraigkit.logging.LogLevel
import java.io.IOException

/** A fake App Check: every fetch is a new token; can fail like an unregistered debug token. */
class FakeAppCheck(var failure: Exception? = null) : LimitedUseTokenProvider {
    var fetches = 0
        private set

    override suspend fun freshLimitedUseToken(): String {
        fetches += 1
        failure?.let { throw it }
        return "fake-limited-use-token-$fetches"
    }
}

/** A fake Functions endpoint speaking the callable protocol. */
class FakeFunctions(var response: CallableHttpResponse = ok, var networkFailure: IOException? = null) : CallableHttp {
    data class Call(val url: String, val headers: Map<String, String>, val body: String)

    val calls = mutableListOf<Call>()

    override suspend fun post(url: String, headers: Map<String, String>, body: String): CallableHttpResponse {
        calls += Call(url, headers, body)
        networkFailure?.let { throw it }
        return response
    }

    companion object {
        val ok = CallableHttpResponse(200, """{"result":{"ok":true}}""")
        fun error(http: Int, status: String, message: String = "") =
            CallableHttpResponse(http, """{"error":{"status":"$status","message":"$message"}}""")
    }
}

/** A log spy: every line anybody wrote. */
class SpyLog : KraigLogger {
    val lines = mutableListOf<String>()
    override fun log(level: LogLevel, category: String, message: String) {
        lines += "$category $message"
    }
    override fun recentEntries(): List<LogEntry> = emptyList()
}

/** A clock tests move by hand. */
class FakeClock(var millis: Long = 1_700_000_000_000) {
    fun advance(seconds: Long) {
        millis += seconds * 1000
    }
}

class MapKeyValues : FeedbackKeyValues {
    val map = linkedMapOf<String, String>()
    override fun getString(key: String): String? = map[key]
    override fun putString(key: String, value: String) {
        map[key] = value
    }
    override fun remove(key: String) {
        map.remove(key)
    }
}

val dummyDevice = FeedbackDeviceInfo(
    appId = "com.example.dummy",
    version = "1.0",
    build = "1",
    systemVersion = "Android 15 (API 35)",
    deviceModel = "Example Phone",
    channel = FeedbackChannel.TESTING,
)
