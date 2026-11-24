package com.ktw.kraigkit.feedback

import com.ktw.kraigkit.appcheck.LimitedUseTokenProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** One HTTP POST of a callable request (the real one is [UrlConnectionCallableHttp]; tests fake it). */
fun interface CallableHttp {
    /** Returns the HTTP status and body; throws [IOException] when the network fails. */
    suspend fun post(url: String, headers: Map<String, String>, body: String): CallableHttpResponse
}

data class CallableHttpResponse(val status: Int, val body: String)

/**
 * iOS `CallableFeedbackTransport` (KraigKit 0.2.9+): calls the host's feedback callable with a
 * **fresh limited-use App Check token on every send**, one fetch per send (the function consumes
 * each token). Android's Functions SDK cannot report the token fetch's failure (it silently sends
 * no token), so the kit speaks the callable protocol itself: `POST` `{"data": …}` to
 * `https://REGION-PROJECT.cloudfunctions.net/NAME` with the token in `X-Firebase-AppCheck`. A
 * failed token fetch ends the send before any call (as iOS). Tokens are never logged or kept.
 *
 * [simulateAppCheckFailure] (debug launch flag) throws an App Check failure with HTTP 403 before
 * any fetch or call, like iOS's.
 */
class CallableFeedbackTransport(
    val functionUrl: String,
    private val tokens: LimitedUseTokenProvider,
    private val http: CallableHttp = UrlConnectionCallableHttp(),
    private val isConfigured: () -> Boolean = { true },
    private val simulateAppCheckFailure: Boolean = false,
    private val now: () -> Long = System::currentTimeMillis,
) : FeedbackTransport {

    override suspend fun submit(payload: FeedbackPayload) {
        if (simulateAppCheckFailure) throw simulatedAppCheckFailure()
        if (!isConfigured()) throw FeedbackCallFailure(FeedbackError.NotConfigured, null)
        val token = try {
            tokens.freshLimitedUseToken()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw FeedbackCallFailure(FeedbackError.AppCheck, FeedbackFailureDetail.appCheckTokenFailure(error))
        }
        val response = try {
            http.post(
                functionUrl,
                mapOf("Content-Type" to "application/json; charset=utf-8", APP_CHECK_HEADER to token),
                CallableJson.encode(mapOf("data" to payload.wire)),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val detail = FeedbackFailureDetail.of(error)
            throw FeedbackCallFailure(FeedbackFailureDetail.classify(detail, nowMillis = now()), detail)
        }
        failure(response)?.let { throw it }
    }

    /** The callable protocol's answer: 200 with `result`, or an `error` with a canonical status. */
    internal fun failure(response: CallableHttpResponse): FeedbackCallFailure? {
        val body = runCatching { CallableJson.parse(response.body) }.getOrNull() as? Map<*, *>
        val error = body?.get("error") as? Map<*, *>
        if (response.status == 200 && error == null && body != null && body.containsKey("result")) return null
        val code = FunctionsErrorCode.fromStatus(error?.get("status") as? String)
            ?: FunctionsErrorCode.fromHttpStatus(response.status).let { if (it == FunctionsErrorCode.OK) FunctionsErrorCode.INTERNAL else it }
        val detail = FeedbackFailureDetail.callable(code, response.status)
        val mentions = FeedbackFailureDetail.mentionsAppCheck(error?.get("message") as? String)
        return FeedbackCallFailure(FeedbackFailureDetail.classify(detail, mentions, now()), detail)
    }

    companion object {
        const val APP_CHECK_HEADER = "X-Firebase-AppCheck"

        /** A callable's public URL (2nd-gen callables answer on the same address). */
        fun functionUrl(projectId: String, region: String, functionName: String): String {
            require(projectId.isNotBlank() && region.isNotBlank() && functionName.isNotBlank())
            return "https://$region-$projectId.cloudfunctions.net/$functionName"
        }

        /** iOS `simulatedAppCheckFailure()`: App Check, HTTP 403. */
        fun simulatedAppCheckFailure(): FeedbackCallFailure = FeedbackCallFailure(
            FeedbackError.AppCheck,
            FeedbackFailureDetail(FeedbackFailureDetail.Link(FeedbackFailureDetail.APP_CHECK_DOMAIN, 0), httpStatus = 403, appCheckCode = 0),
        )
    }
}

/** [CallableHttp] on `HttpURLConnection`, off the main thread. */
class UrlConnectionCallableHttp(
    private val connectTimeoutMillis: Int = 15_000,
    private val readTimeoutMillis: Int = 30_000,
) : CallableHttp {
    override suspend fun post(url: String, headers: Map<String, String>, body: String): CallableHttpResponse =
        withContext(Dispatchers.IO) {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.connectTimeout = connectTimeoutMillis
                connection.readTimeout = readTimeoutMillis
                connection.useCaches = false
                headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                CallableHttpResponse(status, text)
            } finally {
                connection.disconnect()
            }
        }
}

/** The little JSON the callable protocol needs (no Android `org.json`, so it runs in JVM tests). */
internal object CallableJson {
    fun encode(value: Any?): String = StringBuilder().also { write(it, value) }.toString()

    private fun write(out: StringBuilder, value: Any?) {
        when (value) {
            null -> out.append("null")
            is String -> quote(out, value)
            is Boolean, is Int, is Long -> out.append(value.toString())
            is Number -> out.append(value.toDouble().toString())
            is Map<*, *> -> {
                out.append('{')
                value.entries.forEachIndexed { index, (key, item) ->
                    if (index > 0) out.append(',')
                    quote(out, key.toString())
                    out.append(':')
                    write(out, item)
                }
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                value.forEachIndexed { index, item ->
                    if (index > 0) out.append(',')
                    write(out, item)
                }
                out.append(']')
            }
            else -> quote(out, value.toString())
        }
    }

    private fun quote(out: StringBuilder, text: String) {
        out.append('"')
        for (c in text) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (c < ' ') out.append(String.format("\\u%04x", c.code)) else out.append(c)
            }
        }
        out.append('"')
    }

    fun parse(text: String): Any? = Parser(text).run { value().also { skip(); require(i == s.length) } }

    private class Parser(val s: String) {
        var i = 0

        fun skip() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun value(): Any? {
            skip()
            require(i < s.length)
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> num()
            }
        }

        fun literal(word: String, result: Any?): Any? {
            require(s.startsWith(word, i))
            i += word.length
            return result
        }

        fun obj(): Map<String, Any?> {
            val map = linkedMapOf<String, Any?>()
            i++
            skip()
            if (s[i] == '}') { i++; return map }
            while (true) {
                skip()
                val key = str()
                skip()
                require(s[i] == ':')
                i++
                map[key] = value()
                skip()
                when (s[i++]) {
                    ',' -> continue
                    '}' -> return map
                    else -> throw IllegalArgumentException("bad object")
                }
            }
        }

        fun arr(): List<Any?> {
            val list = mutableListOf<Any?>()
            i++
            skip()
            if (s[i] == ']') { i++; return list }
            while (true) {
                list += value()
                skip()
                when (s[i++]) {
                    ',' -> continue
                    ']' -> return list
                    else -> throw IllegalArgumentException("bad array")
                }
            }
        }

        fun str(): String {
            require(s[i] == '"')
            i++
            val out = StringBuilder()
            while (true) {
                val c = s[i++]
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> {
                        when (val e = s[i++]) {
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'u' -> { out.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                            else -> out.append(e)
                        }
                    }
                    else -> out.append(c)
                }
            }
        }

        fun num(): Number {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            val text = s.substring(start, i)
            return text.toLongOrNull() ?: text.toDouble()
        }
    }
}
