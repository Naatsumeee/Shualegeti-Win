package com.examhelper.shua.data.ingest

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

object TextDecoder {
    fun decode(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        if (bytes.size >= 3 && bytes[0].toInt() and 0xFF == 0xEF &&
            bytes[1].toInt() and 0xFF == 0xBB && bytes[2].toInt() and 0xFF == 0xBF
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            if (b0 == 0xFE && b1 == 0xFF) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        decodeStrict(bytes, Charsets.UTF_8)?.let { return it }
        return runCatching { decodeStrict(bytes, Charset.forName("GB18030")) }.getOrNull()
            ?: String(bytes, Charsets.UTF_8)
    }

    private fun decodeStrict(bytes: ByteArray, charset: Charset): String? = try {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    /**
     * 判断 PDF 文字层是否明显乱码：未映射字符、控制字符或私有区字符占比过高时，
     * 视为不可用文字层并回退 OCR。极短文本不做判断，避免误伤正常单字符页。
     */
    fun looksGarbled(text: String): Boolean {
        val sample = text.trim()
        if (sample.length < 8) return false
        var total = 0
        var replacement = 0
        var control = 0
        var privateUse = 0
        for (ch in sample) {
            if (ch.isWhitespace()) continue
            total++
            val code = ch.code
            when {
                ch == '\uFFFD' -> replacement++
                code < 0x20 || code in 0x7F..0x9F || code in 0xD800..0xDFFF -> control++
                code in 0xE000..0xF8FF || code in 0xF0000..0xFFFFD || code in 0x100000..0x10FFFD ->
                    privateUse++
            }
        }
        if (total == 0) return false
        return replacement.toDouble() / total >= 0.08 ||
            control.toDouble() / total >= 0.10 ||
            privateUse.toDouble() / total >= 0.35
    }
}
