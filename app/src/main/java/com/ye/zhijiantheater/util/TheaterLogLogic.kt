package com.ye.zhijiantheater.util

import java.security.MessageDigest
import java.util.ArrayDeque

object TheaterLogRedactor {
    private const val MASK = "[REDACTED]"
    private const val KEYS = "access[-_]?key|api[-_]?key|authorization|x-agy-app-key|token|secret|password|key"
    private val sensitive = Regex("(?i)^(?:$KEYS)$")
    private val query = Regex("""(?i)([?&](?:key|access_key|api_key|token)=)[^&#\s]+""")
    private val controls = Regex("""[\p{Cntrl}\p{Zl}\p{Zp}]""")
    private val credential = Regex("""(?i)(?:\bBearer\s+|\bsk-)[^\s"',;&?#}\]]+""")
    private val assignment = Regex(
        """(?i)((?<![\w-])["']?(?:$KEYS)["']?\s*[:=]\s*)(?:"(?:[^"\\]++|\\.)*+(?:"|$)|'(?:[^'\\]++|\\.)*+(?:'|$)|(?:Basic\s+|Bearer\s+)?[^\s&;,}\r\n]+)"""
    )

    fun redact(value: String): String = query.replace(value.take(4096)) { it.groupValues[1] + MASK }
        .let { text -> assignment.replace(text) { it.groupValues[1] + MASK } }
        .let { credential.replace(it, MASK) }
        .replace(controls, " ").take(200)

    private val identifiers = setOf("projectid", "sessionid", "requestid")

    fun fingerprint(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).take(8).joinToString("") { "%02x".format(it) }

    fun field(key: String, value: Any?): String = when {
        sensitive.matches(key.trim()) -> MASK
        key.lowercase() in identifiers -> fingerprint(value?.toString().orEmpty())
        else -> redact(value?.toString().orEmpty())
    }
}

class TheaterLogRing(private val capacity: Int = 400) {
    private val lines = ArrayDeque<String>()
    init { require(capacity > 0) }

    @Synchronized fun append(line: String) {
        if (lines.size == capacity) lines.removeFirst()
        lines.addLast(line)
    }

    @Synchronized fun entries(): List<String> = lines.toList()
    fun formatDump(): String = entries().joinToString("\n")
    @Synchronized fun clear() = lines.clear()
}
