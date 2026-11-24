package com.ktw.kraigkit.logging

/**
 * iOS KraigLogging `LogRedactor`: strips emails, tokens and key-like secrets from text that is
 * allowed to be logged or sent. Names and free-typed text are not detectable here, so callers
 * never log a player's typed text at all. Same rules, same order, same placeholders as iOS.
 */
object LogRedactor {
    /** Placeholder for a value that must never be logged. */
    const val PRIVATE_PLACEHOLDER = "<private>"

    /** Placeholder left where an email address was removed. */
    const val EMAIL_PLACEHOLDER = "<redacted-email>"

    /** Placeholder left where a token or key-like secret was removed. */
    const val SECRET_PLACEHOLDER = "<redacted-secret>"

    private class Rule(pattern: String, val template: String, ignoreCase: Boolean = false) {
        val regex = if (ignoreCase) Regex(pattern, RegexOption.IGNORE_CASE) else Regex(pattern)
    }

    /** Longer or more specific shapes run first so a later pass cannot see the secret. */
    private val rules = listOf(
        Rule("""-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z ]*PRIVATE KEY-----""", SECRET_PLACEHOLDER),
        Rule("""\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b""", SECRET_PLACEHOLDER),
        Rule("""\bAIza[0-9A-Za-z_-]{35}\b""", SECRET_PLACEHOLDER),
        Rule("""\bAKIA[0-9A-Z]{16}\b""", SECRET_PLACEHOLDER),
        Rule("""\b(?:sk|rk|pk)_(?:live|test)_[A-Za-z0-9]{8,}\b""", SECRET_PLACEHOLDER),
        Rule("""\bgh(?:p|o|u|s|r)_[A-Za-z0-9]{20,}\b""", SECRET_PLACEHOLDER),
        Rule("""\bgithub_pat_[A-Za-z0-9_]{20,}\b""", SECRET_PLACEHOLDER),
        Rule("""\bxox[baprs]-[A-Za-z0-9-]{10,}\b""", SECRET_PLACEHOLDER),
        Rule("""\b[Bb]earer\s+[A-Za-z0-9\-._~+/]+=*""", "Bearer $SECRET_PLACEHOLDER"),
        Rule(
            """\b(access[_-]?token|refresh[_-]?token|id[_-]?token|auth[_-]?token|api[_-]?key|apikey|private[_-]?key|client[_-]?secret|authorization|password|passwd|pwd|secret|token)\b(\s*[:=]\s*)(["']?)([^\s"'&,]+)""",
            "$1$2$3$SECRET_PLACEHOLDER",
            ignoreCase = true,
        ),
        Rule(
            """([?&](?:access_token|refresh_token|id_token|api_key|apikey|token|secret|password|code)=)([^&#\s]+)""",
            "$1$SECRET_PLACEHOLDER",
            ignoreCase = true,
        ),
        Rule("""[A-Z0-9._%+\-]+@[A-Z0-9.\-]+\.[A-Z]{2,}""", EMAIL_PLACEHOLDER, ignoreCase = true),
        Rule("""\b[0-9a-fA-F]{32,}\b""", SECRET_PLACEHOLDER),
        Rule("""\b(?=[A-Za-z0-9+/]*[A-Za-z])(?=[A-Za-z0-9+/]*[0-9])[A-Za-z0-9+/]{40,}={0,2}\b""", SECRET_PLACEHOLDER),
        Rule("""\b(?=[A-Za-z0-9_-]*[A-Za-z])(?=[A-Za-z0-9_-]*[0-9])[A-Za-z0-9_-]{40,}\b""", SECRET_PLACEHOLDER),
    )

    /** Replaces emails and key-like secrets, then folds newlines into spaces (one log line). */
    fun redact(text: String): String {
        var result = text
        for (rule in rules) result = rule.regex.replace(result, rule.template)
        if (result.any { it == '\n' || it == '\r' }) {
            result = result.replace("\r\n", " ").replace("\n", " ").replace("\r", " ")
        }
        return result
    }
}
