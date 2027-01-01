package com.sudu.reader.core.engine.txt

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.charset.Charset

class EncodingDetectorTest {

    @Test
    fun detectsUtf8PlainText() {
        val bytes = "第一章 山雨欲来风满楼\n微风轻拂纸页。".toByteArray(Charsets.UTF_8)
        assertEquals(Charsets.UTF_8, EncodingDetector.detect(bytes))
    }

    @Test
    fun detectsUtf8WithBom() {
        val content = "素读离线阅读器".toByteArray(Charsets.UTF_8)
        val bomBytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + content
        assertEquals(Charsets.UTF_8, EncodingDetector.detect(bomBytes))
    }

    @Test
    fun detectsTruncatedUtf8AtSampleBoundary() {
        val full = "长亭外古道边芳草碧连天".toByteArray(Charsets.UTF_8)
        val truncated = full.copyOf(full.size - 1)
        assertEquals(Charsets.UTF_8, EncodingDetector.detect(truncated, isTruncated = true))
    }

    @Test
    fun detectsGbkChineseNovelBytes() {
        val gbk = Charset.forName("GB18030")
        val bytes = "第一章 江南烟雨\r\n青山隐隐水迢迢，秋尽江南草未凋。".toByteArray(gbk)
        val detected = EncodingDetector.detect(bytes)
        assertEquals("GB18030", detected.name())
    }

    @Test
    fun detectsUtf16LeBom() {
        val text = "Hello 素读".toByteArray(Charsets.UTF_16LE)
        val bomBytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text
        assertEquals(Charsets.UTF_16LE, EncodingDetector.detect(bomBytes))
    }

    @Test
    fun detectsBomlessUtf16LeAndUtf16Be() {
        val sample = "Chapter 1: Hello SuDu Offline Reader\r\nLine 2 text."
        val leBytes = sample.toByteArray(Charsets.UTF_16LE)
        val beBytes = sample.toByteArray(Charsets.UTF_16BE)
        assertEquals(Charsets.UTF_16LE, EncodingDetector.detect(leBytes))
        assertEquals(Charsets.UTF_16BE, EncodingDetector.detect(beBytes))
    }
}
