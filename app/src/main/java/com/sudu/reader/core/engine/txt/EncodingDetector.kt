package com.sudu.reader.core.engine.txt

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

        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return Charsets.UTF_8
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return Charsets.UTF_16LE
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return Charsets.UTF_16BE
        }

        // Detect BOM-less UTF-16LE / UTF-16BE by NUL-byte cadence before UTF-8/GB18030 checks.
        detectBomlessUtf16(bytes)?.let { return it }

        val effectiveLen = if (isTruncated) trimIncompleteUtf8Tail(bytes) else bytes.size
        if (isValidUtf8(bytes, effectiveLen)) {
            return Charsets.UTF_8
        }

        return runCatching { Charset.forName("GB18030") }
            .recoverCatching { Charset.forName("GBK") }
            .getOrDefault(Charsets.UTF_8)
    }

    private fun detectBomlessUtf16(bytes: ByteArray): Charset? {
        val sampleLen = minOf(bytes.size, 4096) and 0x7FFFFFFE // even byte count
        if (sampleLen < 8) return null
        var evenNulls = 0
        var oddNulls = 0
        val pairs = sampleLen / 2
        for (i in 0 until sampleLen step 2) {
            if (bytes[i] == 0.toByte()) evenNulls++
            if (bytes[i + 1] == 0.toByte()) oddNulls++
        }
        // ASCII/Latin/punctuation characters in UTF-16 produce strong NUL cadence on one side
        // (even indices for BE, odd indices for LE), while UTF-8/GB18030 text has no NUL bytes.
        val minSignal = (pairs * 0.25).toInt().coerceAtLeast(3)
        return when {
            oddNulls >= minSignal && evenNulls * 4 < oddNulls -> Charsets.UTF_16LE
            evenNulls >= minSignal && oddNulls * 4 < evenNulls -> Charsets.UTF_16BE
            else -> null
        }
    }

    private fun trimIncompleteUtf8Tail(bytes: ByteArray): Int {
        val len = bytes.size
        if (len == 0) return 0
        val minIndex = (len - 4).coerceAtLeast(0)
        for (i in len - 1 downTo minIndex) {
            val b = bytes[i].toInt() and 0xFF
            if (b and 0x80 == 0) return len
            if (b and 0xC0 != 0x80) {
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
