package com.sudu.reader.pluginapi

import kotlinx.coroutines.flow.Flow

/**
 * Scoped persistent key-value storage automatically isolated by plugin ID.
 *
 * Plugins can store global preferences ([GLOBAL_SCOPE]) or per-book records ([bookScope])
 * without ever modifying Room database entities or writing schema migrations.
 * When a book is deleted from the library, core automatically clears [bookScope] for every plugin.
 */
interface PluginStorage {
    fun observeScope(scope: String = GLOBAL_SCOPE): Flow<Map<String, String>>

    suspend fun get(key: String, scope: String = GLOBAL_SCOPE): String?

    suspend fun getAll(scope: String = GLOBAL_SCOPE): Map<String, String>

    suspend fun put(key: String, value: String, scope: String = GLOBAL_SCOPE)

    suspend fun delete(key: String, scope: String = GLOBAL_SCOPE)

    suspend fun clearScope(scope: String)

    companion object {
        const val GLOBAL_SCOPE: String = "global"
        fun bookScope(bookId: Long): String = "book:$bookId"
    }
}

/**
 * Pure-Kotlin, zero-dependency record codec for storing flat Map<String, String> values
 * inside [PluginStorage]. Works identically on Android devices and JVM unit tests.
 */
object SimpleRecordCodec {
    fun encode(fields: Map<String, String>): String {
        val sb = StringBuilder()
        var first = true
        for ((k, v) in fields) {
            if (!first) sb.append('\n')
            first = false
            sb.append(escape(k)).append('=').append(escape(v))
        }
        return sb.toString()
    }

    fun decode(raw: String): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        val map = linkedMapOf<String, String>()
        for (line in raw.split('\n')) {
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = unescape(line.substring(0, eq))
            val value = unescape(line.substring(eq + 1))
            map[key] = value
        }
        return map
    }

    private fun escape(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '=' -> sb.append("\\e")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun unescape(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '\\' && i + 1 < input.length) {
                when (input[i + 1]) {
                    '\\' -> sb.append('\\')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    'e' -> sb.append('=')
                    else -> sb.append(input[i + 1])
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }
}
