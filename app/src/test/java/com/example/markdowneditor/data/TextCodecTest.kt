package com.example.markdowneditor.data

import com.example.markdowneditor.model.LineEnding
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TextCodecTest {
    @Test
    fun decodesUtf8BomAndNormalizesCrlf() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val bytes = bom + "第一行\r\n第二行\r\n".toByteArray(Charsets.UTF_8)

        val decoded = TextCodec.decode(bytes)

        assertEquals("第一行\n第二行\n", decoded.text)
        assertEquals(LineEnding.CRLF, decoded.lineEnding)
    }

    @Test
    fun encodesRequestedLineEndingWithoutBom() {
        val bytes = TextCodec.encode("a\nb\n", LineEnding.CRLF)

        assertArrayEquals("a\r\nb\r\n".toByteArray(Charsets.UTF_8), bytes)
        assertFalse(
            bytes.take(3) == listOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()),
        )
    }

    @Test(expected = CharacterCodingException::class)
    fun rejectsMalformedUtf8() {
        TextCodec.decode(byteArrayOf(0xC3.toByte(), 0x28))
    }

    @Test
    fun decoderHandlesSplitCrLfBomSurrogatesAndOversizedSizeHints() {
        val text = "a".repeat(DEFAULT_BUFFER_SIZE - 2)
        val bytes = "\uFEFF$text\r\n甲😀\r\nend\r".toByteArray()
        val source = object : ByteArrayInputStream(bytes) {
            override fun available(): Int = Int.MAX_VALUE
        }
        val decoded = TextCodec.readDocument(source)
        assertEquals("$text\n甲😀\nend\n", decoded.text)
        assertEquals(LineEnding.CRLF, decoded.lineEnding)
        assertEquals("a\n\nb\n", TextCodec.decode("a\r\r\nb\n".toByteArray()).text)
        assertEquals("\uFEFF正文", TextCodec.decode("\uFEFF\uFEFF正文".toByteArray()).text)
    }

    @Test
    fun documentBudgetRejectsTheWholeReadRatherThanReturningAPrefix() {
        val source = "a".repeat(4 * DEFAULT_BUFFER_SIZE).byteInputStream()
        val error = runCatching { TextCodec.readDocument(source, unitLimit = 50) }.exceptionOrNull()
        assertEquals(true, error is IOException)
        assertEquals(true, source.available() > 0)
        val lines = runCatching { TextCodec.readDocument("\n".repeat(12).byteInputStream(), 50) }
        assertEquals(true, lines.exceptionOrNull() is IOException)
        assertEquals("abc", TextCodec.readDocument("abc".byteInputStream(), 3).text)
    }

    @Test
    fun streamingDigestAndWriterMatchTheDecodedTextAcrossChunks() {
        val splitPair = "a".repeat(DEFAULT_BUFFER_SIZE - 1) + "😀"
        val text = splitPair + "\r\n" + "甲乙\r丙\r\n丁\n".repeat(14000) + "末尾😀"
        val source = "\uFEFF$text".toByteArray()
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val expected = MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray()).toHexString()
        assertEquals(normalized, TextCodec.readDocument(source.inputStream()).text)
        assertEquals(expected, TextCodec.hashDocument(source.inputStream()))
        assertEquals(expected, TextCodec.sha256(normalized))
        for (ending in LineEnding.entries) {
            val output = ByteArrayOutputStream()
            TextCodec.writeDocument(output, normalized, ending)
            assertArrayEquals(normalized.replace("\n", ending.separator).toByteArray(), output.toByteArray())
            assertEquals(expected, TextCodec.hashDocument(output.toByteArray().inputStream()))
        }
    }

    @Test
    fun digestValidatesLimitAndBothEncodings() {
        val empty = TextCodec.sha256("")
        assertEquals(empty, TextCodec.hashDocument("\uFEFF".byteInputStream(), unitLimit = 0))
        assertEquals(TextCodec.sha256("\n"), TextCodec.hashDocument("\r\n".byteInputStream(), 9))
        val limited = runCatching { TextCodec.hashDocument("a\r\n".byteInputStream(), 9) }
        assertEquals(true, limited.exceptionOrNull() is IOException)
        val malformed = runCatching { TextCodec.hashDocument(byteArrayOf(-61, 40).inputStream()) }
        assertEquals(true, malformed.exceptionOrNull() is CharacterCodingException)
        for (s in listOf("\uDC00", "x\uD800", "\uD800a", "x".repeat(8191) + "\uD800")) {
            assertEquals(true, runCatching { TextCodec.sha256(s) }.exceptionOrNull() is CharacterCodingException)
        }
    }

    @Test
    fun hashIsStable() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            TextCodec.sha256("abc"),
        )
    }
}
