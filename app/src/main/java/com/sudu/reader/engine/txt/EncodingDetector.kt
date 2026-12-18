package com.sudu.reader.engine.txt

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

object EncodingDetector {

    private const val SAMPLE_SIZE = 64 * 1024

    fun detect(file: File): Charset {
        if (!file.exists() || file.length() == 0L) return Charsets.UTF_8
        val sample = file.inputStream().use { input ->
            val buf = ByteArray(SAMPLE_SIZE.coerceAtMost(file.length().toInt()))
            var total = 0
            while (total < buf.size) {
                val read = input.read(buf, total, buf.size - total)
                if (read <= 0) break
                total += read
            }
            if (total == buf.size) buf else buf.copyOf(total)
        }
        return detect(sample, isTruncated = file.length() > sample.size)
    }

    fun detect(bytes: ByteArray, isTruncated: Boolean = false): Charset {
        if (bytes.isEmpty()) return Charsets.UTF_8

        // 1. Check BOM
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return Charsets.UTF_8
        }
        if (bytes.size >= 2 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xFE.toByte()
        ) {
            return Charsets.UTF_16LE
        }
        if (bytes.size >= 2 &&
            bytes[0] == 0xFE.toByte() &&
            bytes[1] == 0xFF.toByte()
        ) {
            return Charsets.UTF_16BE
        }

        // 2. Strict UTF-8 validation (trim incomplete trailing UTF-8 sequence if truncated)
        val effectiveLen = if (isTruncated) trimIncompleteUtf8Tail(bytes) else bytes.size
        if (isValidUtf8(bytes, effectiveLen)) {
            return Charsets.UTF_8
        }

        // 3. Fallback to GB18030 (superset of GBK and GB2312, covers Chinese TXT novels)
        return runCatching { Charset.forName("GB18030") }
            .recoverCatching { Charset.forName("GBK") }
            .getOrDefault(Charsets.UTF_8)
    }

    private fun trimIncompleteUtf8Tail(bytes: ByteArray): Int {
        val len = bytes.size
        if (len == 0) return 0
        // Walk back up to 3 bytes looking for a UTF-8 lead byte whose sequence extends past len
        val minIndex = (len - 4).coerceAtLeast(0)
        for (i in len - 1 downTo minIndex) {
            val b = bytes[i].toInt() and 0xFF
            if (b and 0x80 == 0) {
                // ASCII byte; everything up to here is complete
                return len
            }
            if (b and 0xC0 != 0x80) {
                // Found a lead byte at index i
                val expectedLen = when {
                    b and 0xE0 == 0xC0 -> 2
                    b and 0xF0 == 0xE0 -> 3
                    b and 0xF8 == 0xF0 -> 4
                    else -> 1
                }
                return if (i + expectedLen > len) i else len
            }
        }
        return len
    }

    private fun isValidUtf8(bytes: ByteArray, length: Int): Boolean {
        if (length <= 0) return true
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes, 0, length))
            true
        } catch (_: Exception) {
            false
        }
    }
}
