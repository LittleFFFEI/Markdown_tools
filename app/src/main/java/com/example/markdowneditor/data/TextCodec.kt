package com.example.markdowneditor.data

import com.example.markdowneditor.model.LineEnding
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.Writer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

object TextCodec {
    data class DecodedText(
        val text: String,
        val lineEnding: LineEnding,
    )

    fun decode(bytes: ByteArray): DecodedText = readDocument(bytes.inputStream())

    internal fun readDocument(
        stream: InputStream,
        unitLimit: Long = Runtime.getRuntime().maxMemory() / 32,
    ): DecodedText {
        val text = StringBuilder()
        val ending = readNormalized(stream, unitLimit) { chars, length ->
            text.append(chars, 0, length)
        }
        return DecodedText(text.toString(), ending)
    }

    /** Compare an existing file without retaining another copy of it while saving. */
    internal fun hashDocument(
        stream: InputStream,
        unitLimit: Long = Runtime.getRuntime().maxMemory() / 32,
    ): String = hashUtf8 { writer ->
        readNormalized(stream, unitLimit) { chars, length -> writer.write(chars, 0, length) }
    }

    /**
     * Decode and normalize in one reusable buffer. Providers can report an incorrect
     * size. Count decoded units and allow for the editor's line tables as we read.
     * The UTF-8 decoder defaults to reporting malformed input.
     */
    private inline fun readNormalized(
        stream: InputStream,
        unitLimit: Long,
        emit: (CharArray, Int) -> Unit,
    ): LineEnding {
        val reader = InputStreamReader(stream, StandardCharsets.UTF_8.newDecoder())
        val chunk = CharArray(DEFAULT_BUFFER_SIZE)
        var first = true
        var previousCr = false
        var crlf = 0
        var lf = 0
        var cost = 0L
        while (true) {
            val count = reader.read(chunk)
            if (count < 0) break
            if (count == 0) continue
            val start = if (first && chunk[0] == '\uFEFF') 1 else 0
            first = false
            var size = 0
            for (i in start until count) {
                val ch = chunk[i]
                if (ch == '\n') {
                    lf++
                    if (previousCr) {
                        crlf++
                        previousCr = false
                        continue
                    }
                }
                previousCr = ch == '\r'
                if (ch == '\n' || previousCr) cost += 8
                chunk[size++] = if (previousCr) '\n' else ch
            }
            cost += size
            if (cost > unitLimit) throw IOException("文档过大，当前设备无法完整打开")
            if (size > 0) emit(chunk, size)
        }
        return if (crlf > 0 && crlf * 2 >= lf) LineEnding.CRLF else LineEnding.LF
    }

    internal fun normalizeLineEndings(text: String): String =
        if ('\r' in text) text.replace("\r\n", "\n").replace('\r', '\n') else text

    fun encode(text: String, lineEnding: LineEnding): ByteArray =
        ByteArrayOutputStream().apply {
            writeDocument(this, normalizeLineEndings(text), lineEnding)
        }.toByteArray()

    /** Write validated LF text without allocating a second full CRLF string or UTF-8 byte array. */
    internal fun writeDocument(stream: OutputStream, normalized: String, lineEnding: LineEnding) {
        val writer = stream.bufferedWriter(StandardCharsets.UTF_8)
        if (lineEnding == LineEnding.LF) {
            writer.write(normalized)
        } else {
            var offset = 0
            while (true) {
                val next = normalized.indexOf('\n', offset)
                if (next < 0) break
                writer.write(normalized, offset, next - offset)
                writer.write(lineEnding.separator)
                offset = next + 1
            }
            writer.write(normalized, offset, normalized.length - offset)
        }
        writer.flush()
    }

    fun sha256(text: String): String = hashUtf8 { it.write(text) }

    private inline fun hashUtf8(write: (Writer) -> Unit): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val sink = object : OutputStream() {
            override fun write(b: Int) = digest.update(b.toByte())
            override fun write(b: ByteArray, off: Int, len: Int) = digest.update(b, off, len)
        }
        // A strict encoder also rejects unpaired UTF-16 surrogates before a file is truncated.
        OutputStreamWriter(sink, StandardCharsets.UTF_8.newEncoder()).buffered().use(write)
        return digest.digest().toHexString()
    }
}
